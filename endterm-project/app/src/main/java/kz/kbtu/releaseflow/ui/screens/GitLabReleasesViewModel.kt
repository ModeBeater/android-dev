package kz.kbtu.releaseflow.ui.screens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kz.kbtu.releaseflow.data.repository.CiException
import kz.kbtu.releaseflow.data.repository.CiRepository
import kz.kbtu.releaseflow.data.repository.ReleaseRepository
import kz.kbtu.releaseflow.domain.model.CiShippedVersion
import kz.kbtu.releaseflow.domain.model.Platform
import kz.kbtu.releaseflow.domain.model.ReleaseStage
import kz.kbtu.releaseflow.domain.model.StageEvent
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
                GitLabListState.Success(ci.shippedVersions(project, PRODUCTION_REF), PRODUCTION_REF)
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
        _uiState.update { it.copy(tracking = it.tracking + version) }
        viewModelScope.launch {
            try {
                val project = checkNotNull(_uiState.value.project)
                val listing = releaseRepository.listing(appId)
                val platforms = shipped.platforms.keys.ifEmpty { Platform.entries.toSet() }
                val createdAt = shipped.firstPipeline.createdAt ?: System.currentTimeMillis()

                val builds = platforms.associateWith { platform ->
                    val buildJob = shipped.platforms[platform]?.buildJob
                    val resolved = buildJob?.let { job -> runCatching { ci.resolvedBuildNumber(project, job.id) }.getOrNull() }
                    resolved ?: shipped.pubspecBuild ?: shipped.firstPipeline.number.toString()
                }

                val histories = platforms.associateWith { platform -> history(platform, shipped, listing?.version, listing?.releasedAt) }

                val first = shipped.firstPipeline
                val notes = buildString {
                    append("Imported from GitLab: production pipeline ${first.label}")
                    if (first.sha.isNotBlank()) append(" (").append(first.sha.take(8)).append(")")
                    if (shipped.pipelines.size > 1) append(", ${shipped.pipelines.size} pipelines for this version")
                }

                releaseRepository.importRelease(
                    appId = appId,
                    version = version,
                    builds = builds,
                    notes = notes,
                    createdAt = createdAt,
                    histories = histories,
                    checklistDone = shipped.deployedAnywhere,
                )
                showMessage("Now tracking $version")
            } catch (e: CiException) {
                showMessage(e.message ?: "Could not read the build logs")
            } catch (e: IllegalArgumentException) {
                showMessage(e.message ?: "Could not create the release")
            } finally {
                _uiState.update { it.copy(tracking = it.tracking - version) }
            }
        }
    }

    fun onMessageShown(id: Long) = _uiState.update { if (it.message?.id == id) it.copy(message = null) else it }

    private fun showMessage(text: String) = _uiState.update { it.copy(message = UiMessage(System.nanoTime(), text)) }

    companion object {
        /** The ProsperPay branch whose pipelines build and deploy the store flavor. */
        const val PRODUCTION_REF = "production"

        /**
         * The real stage history of one platform, oldest first. Only facts: Draft when the
         * production pipeline was created, Building with the pipeline id when the build job
         * started, Testing when the deploy job finished, Live on iOS only when the App Store
         * listing is on this very version (its release date comes from iTunes).
         */
        fun history(platform: Platform, shipped: CiShippedVersion, storeVersion: String?, storeReleasedAt: Long?): List<StageEvent> {
            val ship = shipped.platforms[platform]
            val pipeline = ship?.pipeline ?: shipped.firstPipeline
            val createdAt = pipeline.createdAt ?: System.currentTimeMillis()
            val events = mutableListOf(StageEvent(ReleaseStage.Draft, createdAt, "production pipeline ${pipeline.label} created"))
            var last = createdAt
            fun add(stage: ReleaseStage, at: Long?, note: String) {
                last = maxOf(last, at ?: last)
                events += StageEvent(stage, last, note)
            }
            if (ship == null) return events
            add(ReleaseStage.Building(pipeline.label), ship.buildJob?.startedAt ?: pipeline.createdAt, ship.buildJob?.name ?: "build job")
            val deployedAt = ship.deployedAt ?: return events
            add(ReleaseStage.Testing(platform.testingChannel), deployedAt, "${ship.deployJob?.name} succeeded")
            if (platform == Platform.IOS && storeVersion == shipped.version && storeReleasedAt != null) {
                add(ReleaseStage.Live, storeReleasedAt, "App Store release date (iTunes)")
            }
            return events
        }
    }
}
