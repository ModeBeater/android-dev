package kz.kbtu.releaseflow.ui.screens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kz.kbtu.releaseflow.data.auth.AuthRepository
import kz.kbtu.releaseflow.data.repository.CiException
import kz.kbtu.releaseflow.data.repository.CiRepository
import kz.kbtu.releaseflow.data.repository.ReleaseRepository
import kz.kbtu.releaseflow.data.repository.ShippedVersionImporter
import kz.kbtu.releaseflow.domain.model.CiShippedVersion
import kz.kbtu.releaseflow.ui.UiMessage
import kz.kbtu.releaseflow.ui.navigation.Routes

sealed interface GitLabListState {
    data object Loading : GitLabListState
    data class Success(val versions: List<CiShippedVersion>, val ref: String) : GitLabListState
    data class Error(val message: String) : GitLabListState
    data object NoProject : GitLabListState
}

data class GitLabReleasesUiState(
    val appName: String = "",
    val project: String? = null,
    val list: GitLabListState = GitLabListState.Loading,
    val isRefreshing: Boolean = false,
    val trackedVersions: Set<String> = emptySet(),
    val tracking: Set<String> = emptySet(),          // versions being imported right now
    val message: UiMessage? = null,
)

/**
 * What actually shipped, according to GitLab: the production pipelines of the app's project,
 * grouped by the version `pubspec.yaml` had at each commit. "Track" turns one into a release
 * whose history is real — pipeline id and start time, the deploy job's finish time, and the
 * App Store release date (iTunes) when the store is on that version.
 */
class GitLabReleasesViewModel(
    savedStateHandle: SavedStateHandle,
    private val releaseRepository: ReleaseRepository,
    private val ci: CiRepository,
    private val importer: ShippedVersionImporter,
    private val auth: AuthRepository,
) : ViewModel() {

    val appId: Int = checkNotNull(savedStateHandle[Routes.APP_ID_ARG])

    private val _uiState = MutableStateFlow(GitLabReleasesUiState())
    val uiState: StateFlow<GitLabReleasesUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            releaseRepository.data.collect { data ->
                val app = data.apps.firstOrNull { it.id == appId }
                _uiState.update {
                    it.copy(
                        appName = app?.name ?: "",
                        project = app?.ciProject,
                        trackedVersions = data.releases.filter { r -> r.appId == appId }.map { r -> r.version }.toSet(),
                    )
                }
            }
        }
        load()
    }

    fun load() = fetch(refreshing = false)

    fun refresh() = fetch(refreshing = true)

    private fun fetch(refreshing: Boolean) {
        viewModelScope.launch {
            val project = releaseRepository.app(appId)?.ciProject
            if (project.isNullOrBlank()) {
                _uiState.update { it.copy(list = GitLabListState.NoProject, isRefreshing = false) }
                return@launch
            }
            _uiState.update { it.copy(isRefreshing = refreshing, list = if (refreshing) it.list else GitLabListState.Loading) }
            val result = try {
                GitLabListState.Success(ci.shippedVersions(project, ShippedVersionImporter.PRODUCTION_REF), ShippedVersionImporter.PRODUCTION_REF)
            } catch (e: CiException) {
                GitLabListState.Error(e.message ?: "Could not load the pipelines")
            }
            _uiState.update { it.copy(list = result, isRefreshing = false) }
        }
    }

    /** Imports a shipped version as a tracked release with its real CI history. */
    fun track(shipped: CiShippedVersion) {
        val version = shipped.version
        if (version in _uiState.value.tracking) return
        if (auth.currentUser() == null) {
            showMessage("Sign in to import versions")
            return
        }
        val all = (_uiState.value.list as? GitLabListState.Success)?.versions ?: return
        _uiState.update { it.copy(tracking = it.tracking + version) }
        viewModelScope.launch {
            try {
                val app = checkNotNull(releaseRepository.app(appId)) { "Unknown app" }
                importer.import(app, shipped, all, releaseRepository.listing(appId))
                showMessage("Now tracking $version")
            } catch (e: CiException) {
                showMessage(e.message ?: "Could not read the build logs")
            } catch (e: IllegalArgumentException) {
                showMessage(e.message ?: "Could not create the release")
            } catch (e: IllegalStateException) {
                showMessage(e.message ?: "Could not create the release")
            } finally {
                _uiState.update { it.copy(tracking = it.tracking - version) }
            }
        }
    }

    /** Imports every version that is not tracked yet. */
    fun trackAll() {
        if (auth.currentUser() == null) {
            showMessage("Sign in to import versions")
            return
        }
        val all = (_uiState.value.list as? GitLabListState.Success)?.versions ?: return
        val missing = all.filter { it.version !in _uiState.value.trackedVersions }.map { it.version }
        if (missing.isEmpty() || _uiState.value.tracking.isNotEmpty()) return
        _uiState.update { it.copy(tracking = it.tracking + missing) }
        viewModelScope.launch {
            try {
                val app = checkNotNull(releaseRepository.app(appId)) { "Unknown app" }
                val result = importer.importAll(app)
                showMessage(if (result.imported.isEmpty()) "Nothing new on production" else "Imported ${result.imported.joinToString()}")
            } catch (e: CiException) {
                showMessage(e.message ?: "Could not read GitLab")
            } catch (e: IllegalStateException) {
                showMessage(e.message ?: "Could not import")
            } finally {
                _uiState.update { it.copy(tracking = it.tracking - missing.toSet()) }
            }
        }
    }

    fun onMessageShown(id: Long) = _uiState.update { if (it.message?.id == id) it.copy(message = null) else it }

    private fun showMessage(text: String) = _uiState.update { it.copy(message = UiMessage(System.nanoTime(), text)) }
}
