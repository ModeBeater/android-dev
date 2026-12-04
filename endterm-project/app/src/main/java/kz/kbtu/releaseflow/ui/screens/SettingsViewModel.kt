package kz.kbtu.releaseflow.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kz.kbtu.releaseflow.data.auth.AuthRepository
import kz.kbtu.releaseflow.data.repository.CiException
import kz.kbtu.releaseflow.data.repository.CiRepository
import kz.kbtu.releaseflow.data.repository.GitLabConfig
import kz.kbtu.releaseflow.data.repository.ReleaseRepository
import kz.kbtu.releaseflow.data.repository.Settings
import kz.kbtu.releaseflow.data.repository.SettingsRepository
import kz.kbtu.releaseflow.data.work.StoreSyncWorker
import kz.kbtu.releaseflow.data.work.SyncScheduler
import kz.kbtu.releaseflow.domain.model.AuthState
import kz.kbtu.releaseflow.ui.UiMessage

data class SettingsUiState(
    val auth: AuthState = AuthState.Loading,
    val settings: Settings = Settings(),
    val manualState: WorkInfo.State? = null,        // the "Sync now" request
    val manualResult: String? = null,               // its output data (summary) when finished
    val periodicState: WorkInfo.State? = null,      // the scheduled request
    val periodicNextRunAt: Long? = null,
    val resetting: Boolean = false,
    val gitLabDraft: GitLabConfig? = null,          // the integration form while it is being edited
    val gitLabTesting: Boolean = false,
    val gitLabTestResult: String? = null,
    val message: UiMessage? = null,
) {
    /** What the form shows: the draft while editing, the saved configuration otherwise. */
    val gitLabForm: GitLabConfig
        get() = gitLabDraft ?: settings.gitLab

    val gitLabDirty: Boolean
        get() = gitLabDraft != null && gitLabDraft != settings.gitLab

    val isSyncing: Boolean
        get() = manualState == WorkInfo.State.RUNNING || manualState == WorkInfo.State.ENQUEUED

    val isSignedIn: Boolean
        get() = auth.isSignedIn
}

/**
 * Settings = DataStore (what the user chose) + WorkManager (what the system is doing with
 * it). Both are Flows; `combine` merges them into one state and `stateIn` turns that into
 * a `StateFlow` that is only collected while a screen observes it.
 */
class SettingsViewModel(
    private val settingsRepository: SettingsRepository,
    private val syncScheduler: SyncScheduler,
    private val releaseRepository: ReleaseRepository,
    private val ciRepository: CiRepository,
    private val authRepository: AuthRepository,
) : ViewModel() {

    private val local = MutableStateFlow(SettingsUiState())

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsRepository.settings,
        syncScheduler.manualStatus,
        syncScheduler.periodicStatus,
        authRepository.state,
        local,
    ) { settings, manual, periodic, auth, localState ->
        localState.copy(
            auth = auth,
            settings = settings,
            manualState = manual?.state,
            manualResult = manual?.outputData?.getString(StoreSyncWorker.KEY_SUMMARY),
            periodicState = periodic?.state,
            periodicNextRunAt = periodic?.nextScheduleTimeMillis?.takeIf { it != Long.MAX_VALUE },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SettingsUiState())

    fun setSyncEnabled(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.setSyncEnabled(enabled)
        if (enabled) syncScheduler.schedulePeriodic(uiState.value.settings.syncIntervalMinutes) else syncScheduler.cancelPeriodic()
    }

    fun setSyncInterval(minutes: Int) = viewModelScope.launch {
        settingsRepository.setSyncInterval(minutes)
        if (uiState.value.settings.syncEnabled) syncScheduler.schedulePeriodic(minutes)
    }

    fun setNotificationsEnabled(enabled: Boolean) = viewModelScope.launch {
        settingsRepository.setNotificationsEnabled(enabled)
    }

    fun setStoreCountry(country: String) = viewModelScope.launch {
        settingsRepository.setStoreCountry(country)
    }

    fun syncNow() = syncScheduler.syncNow()

    // ---- GitLab integration -------------------------------------------------------

    fun onGitLabChange(transform: (GitLabConfig) -> GitLabConfig) = local.update {
        it.copy(gitLabDraft = transform(it.gitLabForm), gitLabTestResult = null)
    }

    fun saveGitLab() = viewModelScope.launch {
        val draft = local.value.gitLabDraft ?: return@launch
        settingsRepository.setGitLab(draft)
        local.update { it.copy(gitLabDraft = null, message = UiMessage(System.nanoTime(), "GitLab settings saved")) }
    }

    /** Back to the `local.properties` defaults (or empty when there are none). */
    fun clearGitLab() = viewModelScope.launch {
        settingsRepository.clearGitLab()
        local.update { it.copy(gitLabDraft = null, gitLabTestResult = null, message = UiMessage(System.nanoTime(), "GitLab settings cleared")) }
    }

    /** Saves the draft first (the repository reads DataStore), then asks the server for its version. */
    fun testGitLab() = viewModelScope.launch {
        local.value.gitLabDraft?.let { settingsRepository.setGitLab(it) }
        local.update { it.copy(gitLabDraft = null, gitLabTesting = true, gitLabTestResult = null) }
        val result = try {
            "Connected: " + ciRepository.testConnection()
        } catch (e: CiException) {
            e.message ?: "Connection failed"
        }
        local.update { it.copy(gitLabTesting = false, gitLabTestResult = result) }
    }

    fun clearLocalData() = viewModelScope.launch {
        local.update { it.copy(resetting = true) }
        releaseRepository.clearAll()
        local.update { it.copy(resetting = false, message = UiMessage(System.nanoTime(), "Local data deleted")) }
    }

    fun onMessageShown(id: Long) = local.update { if (it.message?.id == id) it.copy(message = null) else it }
}
