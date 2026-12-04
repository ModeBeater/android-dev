package kz.kbtu.releaseflow.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kz.kbtu.releaseflow.data.auth.AuthRepository
import kz.kbtu.releaseflow.data.repository.CiException
import kz.kbtu.releaseflow.data.repository.CiRepository
import kz.kbtu.releaseflow.data.repository.ReleaseData
import kz.kbtu.releaseflow.data.repository.ReleaseRepository
import kz.kbtu.releaseflow.data.repository.SettingsRepository
import kz.kbtu.releaseflow.domain.model.Platform
import kz.kbtu.releaseflow.domain.model.Release
import kz.kbtu.releaseflow.domain.model.ReleaseStage
import kz.kbtu.releaseflow.domain.model.TrackAction
import kz.kbtu.releaseflow.domain.model.compareWithStore
import kz.kbtu.releaseflow.domain.service.ReleaseStats
import kz.kbtu.releaseflow.domain.service.Transition
import kz.kbtu.releaseflow.ui.navigation.Routes

/**
 * Holds the screen state and the application logic shared by every screen.
 *
 * Scoped to the Activity (created in [ReleaseFlowApp] above the NavHost), so it survives
 * navigation between screens and configuration changes. It collects the repository's
 * `Flow` once: every database write anywhere in the app — a screen, the sync worker —
 * ends up here as a new [ReleaseUiState]. The UI only reads [uiState] and calls the event
 * methods; the ViewModel never touches Compose or Android UI classes.
 */
class ReleaseViewModel(
    private val repository: ReleaseRepository,
    private val settings: SettingsRepository,
    private val ci: CiRepository,
    private val auth: AuthRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(ReleaseUiState())
    val uiState: StateFlow<ReleaseUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            repository.data.collect { data -> _uiState.update { it.applyData(data) } }
        }
        viewModelScope.launch {
            settings.settings.collect { current -> _uiState.update { it.copy(gitLab = current.gitLab) } }
        }
        viewModelScope.launch {
            auth.state.collect { current -> _uiState.update { it.copy(auth = current) } }
        }
    }

    // -------------------------------------------------------------------
    // Roles
    // -------------------------------------------------------------------

    /**
     * Every write goes through here: a guest gets a message instead of a change. The screens
     * hide the controls too, but the rule lives in one place and holds for every caller.
     */
    private fun requireSignedIn(what: String): String? {
        val user = _uiState.value.auth.profile
        if (user == null) showMessage("Sign in to $what")
        return user?.label
    }

    // -------------------------------------------------------------------
    // Releases
    // -------------------------------------------------------------------

    /** Creates the release, waits until it is visible in the state, then navigates to it (replacing the form). */
    fun createRelease(appId: Int, version: String, builds: Map<Platform, String>, plannedAt: Long?, notes: String) = command {
        requireSignedIn("create releases") ?: return@command
        val id = repository.createRelease(appId, version.trim(), builds, plannedAt, notes.trim())
        awaitInState { data -> data.releases.any { it.id == id } }
        navigateTo(Routes.release(id), popUpTo = Routes.NEW_RELEASE)
    }

    /** Deletes the release with its tracks, history and checklist (the screen has already navigated away). */
    fun deleteRelease(releaseId: Int) = command {
        requireSignedIn("delete releases") ?: return@command
        repository.deleteRelease(releaseId)
        showMessage("Release deleted")
    }

    fun toggleChecklistItem(releaseId: Int, itemId: Int) = command {
        requireSignedIn("edit the checklist") ?: return@command
        repository.toggleChecklistItem(releaseId, itemId)
    }

    fun addChecklistItem(releaseId: Int, title: String, platform: Platform?) = command {
        requireSignedIn("edit the checklist") ?: return@command
        repository.addChecklistItem(releaseId, title, platform)
        showMessage("Checklist item added")
    }

    // -------------------------------------------------------------------
    // Workflow
    // -------------------------------------------------------------------

    /**
     * Runs a workflow action. External ones (CI / store) mark the track as processing so
     * the screen shows a spinner while the (simulated) request is in flight.
     */
    fun runAction(releaseId: Int, platform: Platform, action: TrackAction, percent: Int? = null) {
        val actor = requireSignedIn("move releases through the workflow") ?: return
        when {
            action == TrackAction.StartBuild -> startBuild(releaseId, platform, ref = null, trigger = false)
            action.isExternal -> external(releaseId, platform) {
                describe(platform, repository.applyExternalAction(releaseId, platform, action, actor))
            }
            else -> command {
                val stage = repository.applyAction(releaseId, platform, action, percent, actor)
                showMessage("${platform.label}: ${action.label.lowercase()} — ${stage.label}")
            }
        }
    }

    /**
     * Starts a build. For an app linked to a GitLab project this either triggers a new
     * pipeline on `ref` (`trigger = true`) or attaches the track to the latest pipeline of
     * that branch; for other apps the simulation answers and both arguments are ignored.
     */
    fun startBuild(releaseId: Int, platform: Platform, ref: String?, trigger: Boolean) {
        val actor = requireSignedIn("start builds") ?: return
        external(releaseId, platform) {
            val transition = repository.startBuild(releaseId, platform, ref, trigger, actor)
            describeBuild(platform, transition)
        }
    }

    private fun describeBuild(platform: Platform, transition: Transition): String =
        "${platform.label}: ${transition.stage.label} ${(transition.stage as? ReleaseStage.Building)?.pipeline.orEmpty()}" +
            (transition.note?.let { " — $it" } ?: "")

    /**
     * Loads the project's branches for the "Start build" dialog (newest commit first). Cached
     * in the state per project; `force` reloads, e.g. after a network error.
     */
    fun loadBranches(project: String, force: Boolean = false) {
        val current = _uiState.value.branches
        if (!force && current is BranchListState.Loaded && current.project == project) return
        if (current is BranchListState.Loading && current.project == project) return
        _uiState.update { it.copy(branches = BranchListState.Loading(project)) }
        viewModelScope.launch {
            val result = try {
                BranchListState.Loaded(project, ci.branches(project))
            } catch (e: CiException) {
                BranchListState.Error(project, e.message ?: "Could not load branches")
            }
            _uiState.update { if ((it.branches as? BranchListState.Loading)?.project == project) it.copy(branches = result) else it }
        }
    }

    private fun describe(platform: Platform, transition: Transition): String {
        val stage = transition.stage
        val base = when (stage) {
            is ReleaseStage.Rejected -> "${platform.label}: rejected — ${stage.reason}"
            ReleaseStage.Approved -> "${platform.label}: approved, ready to release"
            is ReleaseStage.Testing -> "${platform.label}: build is in ${stage.channel}"
            is ReleaseStage.BuildFailed -> "${platform.label}: build failed — ${stage.reason}"
            else -> "${platform.label}: ${stage.label}"
        }
        return transition.note?.let { "$base — $it" } ?: base
    }

    /**
     * Runs a request to CI or the store: the track is marked as processing (spinner) until
     * the request returns, and the returned text goes to the snackbar. Errors of the network
     * layer ([CiException]) and of the domain rules become messages, never crashes.
     */
    private fun external(releaseId: Int, platform: Platform, block: suspend () -> String) {
        val key = "$releaseId:${platform.name}"
        if (key in _uiState.value.processing) return
        _uiState.update { it.copy(processing = it.processing + key) }
        viewModelScope.launch {
            try {
                showMessage(block())
            } catch (e: CiException) {
                showMessage(e.message ?: "CI request failed")
            } catch (e: IllegalStateException) {
                showMessage(e.message ?: "Operation is not allowed now")
            } catch (e: IllegalArgumentException) {
                showMessage(e.message ?: "Invalid input")
            } finally {
                _uiState.update { it.copy(processing = it.processing - key) }
            }
        }
    }

    // -------------------------------------------------------------------
    // One-shot events
    // -------------------------------------------------------------------

    fun onMessageShown(id: Long) = _uiState.update {
        if (it.message?.id == id) it.copy(message = null) else it
    }

    fun onNavigated(id: Long) = _uiState.update {
        if (it.navigation?.id == id) it.copy(navigation = null) else it
    }

    private fun showMessage(text: String) = _uiState.update {
        it.copy(message = UiMessage(id = System.nanoTime(), text = text))
    }

    private fun navigateTo(route: String, popUpTo: String? = null) = _uiState.update {
        it.copy(navigation = NavigationEvent(id = System.nanoTime(), route = route, popUpTo = popUpTo))
    }

    // -------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------

    /** Runs a suspending command on the repository; domain validation errors become snackbar messages. */
    private fun command(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (e: IllegalArgumentException) {
            showMessage(e.message ?: "Invalid input")
        } catch (e: IllegalStateException) {
            showMessage(e.message ?: "Operation is not allowed now")
        }
    }

    /** Waits (briefly) until Room has delivered a snapshot that satisfies [predicate]. */
    private suspend fun awaitInState(predicate: (ReleaseData) -> Boolean) {
        withTimeoutOrNull(2_000) { repository.data.first(predicate) }
    }

    private fun ReleaseUiState.applyData(data: ReleaseData): ReleaseUiState {
        val appsById = data.apps.associateBy { it.id }
        val releaseUis = data.releases
            .map { it.toUi(appsById[it.appId]?.name ?: "Unknown app", appsById[it.appId]?.ciProject) }
            .sortedByDescending { it.createdAt }
        val appUis = data.apps.map { app ->
            val listing = data.listings[app.id]
            AppUi(
                id = app.id,
                name = app.name,
                bundleId = app.bundleId,
                packageName = app.packageName,
                githubRepo = app.githubRepo,
                ciProject = app.ciProject,
                monogram = app.monogram,
                releases = releaseUis.filter { it.appId == app.id },
                listing = listing,
                storeComparison = listing?.let { compareWithStore(it.version, data.releases.filter { r -> r.appId == app.id }, Platform.IOS) },
            )
        }
        return copy(
            loaded = true,
            apps = appUis,
            releases = releaseUis,
            stats = ReleaseStats.compute(data.apps, data.releases),
            now = System.currentTimeMillis(),
        )
    }

    private fun Release.toUi(appName: String, ciProject: String?) = ReleaseUi(
        id = id,
        appId = appId,
        appName = appName,
        ciProject = ciProject,
        version = version,
        createdAt = createdAt,
        plannedAt = plannedAt,
        notes = notes,
        tracks = tracks.map { track ->
            TrackUi(
                releaseId = id,
                platform = track.platform,
                buildNumber = track.buildNumber,
                stage = track.stage,
                enteredAt = track.enteredAt,
                history = track.history,
                actions = track.actions,
            )
        },
        checklist = checklist,
    )
}
