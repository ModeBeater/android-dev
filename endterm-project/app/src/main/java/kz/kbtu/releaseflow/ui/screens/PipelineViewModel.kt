package kz.kbtu.releaseflow.ui.screens

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kz.kbtu.releaseflow.data.repository.CiException
import kz.kbtu.releaseflow.data.repository.CiRepository
import kz.kbtu.releaseflow.data.repository.ReleaseRepository
import kz.kbtu.releaseflow.domain.model.CiJob
import kz.kbtu.releaseflow.domain.model.CiPipeline
import kz.kbtu.releaseflow.domain.model.CiStatus
import kz.kbtu.releaseflow.domain.model.Platform
import kz.kbtu.releaseflow.domain.model.ReleaseStage
import kz.kbtu.releaseflow.ui.UiMessage
import kz.kbtu.releaseflow.ui.navigation.Routes

data class PipelineUiState(
    val title: String = "",
    val project: String = "",
    val pipelineLabel: String = "",
    val pipeline: CiPipeline? = null,
    val jobs: List<CiJob> = emptyList(),
    val selectedJobId: Long? = null,
    val trace: List<String> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
    val lastRefreshAt: Long? = null,
    val playing: Set<Long> = emptySet(),
    val message: UiMessage? = null,
) {
    val selectedJob: CiJob?
        get() = jobs.firstOrNull { it.id == selectedJobId }

    /** Jobs of this track's platform first, then the rest (tests, report…), in pipeline order. */
    fun jobsFor(platform: Platform): List<CiJob> = jobs.sortedBy { if (it.platform == platform) 0 else 1 }

    val isLive: Boolean
        get() = pipeline?.status?.isFinished == false || selectedJob?.status?.isFinished == false
}

/**
 * A real GitLab pipeline: its status and jobs, and the log of the selected job — all plain
 * REST reads, refreshed every few seconds while something is still running (polling, the
 * counterpart of the WebSocket push used by the simulated log).
 */
class PipelineViewModel(
    savedStateHandle: SavedStateHandle,
    private val releaseRepository: ReleaseRepository,
    private val ci: CiRepository,
) : ViewModel() {

    private val releaseId: Int = checkNotNull(savedStateHandle[Routes.RELEASE_ID_ARG])
    val platform: Platform = Platform.valueOf(checkNotNull(savedStateHandle[Routes.PLATFORM_ARG]))

    private val _uiState = MutableStateFlow(PipelineUiState())
    val uiState: StateFlow<PipelineUiState> = _uiState.asStateFlow()

    private var pipelineId: Long? = null
    private var polling: Job? = null
    private var userPickedJob = false      // once the user chose (or closed) a log, stop auto-selecting the running job

    init {
        viewModelScope.launch {
            val release = releaseRepository.release(releaseId)
            val app = release?.let { releaseRepository.app(it.appId) }
            val stage = release?.track(platform)?.stage
            val label = (stage as? ReleaseStage.Building)?.pipeline ?: (stage as? ReleaseStage.BuildFailed)?.pipeline
            pipelineId = label?.let { CiPipeline.idFromLabel(it) }
            _uiState.update {
                it.copy(
                    title = listOfNotNull(app?.name, release?.version, platform.label).joinToString(" · "),
                    project = app?.ciProject ?: "",
                    pipelineLabel = label ?: "",
                    loading = pipelineId != null,
                    error = if (pipelineId == null) "This track is not linked to a GitLab pipeline" else null,
                )
            }
            if (pipelineId != null) startPolling()
        }
    }

    private fun startPolling() {
        polling?.cancel()
        polling = viewModelScope.launch {
            while (isActive) {
                refresh()
                delay(if (_uiState.value.isLive) 4_000 else 20_000)
            }
        }
    }

    /** One round: pipeline, jobs and (if a job is selected) its trace. */
    suspend fun refresh() {
        val project = _uiState.value.project
        val id = pipelineId ?: return
        try {
            val pipeline = ci.pipeline(project, id)
            val jobs = ci.jobs(project, id)
            val selected = _uiState.value.selectedJobId
                ?: jobs.firstOrNull { it.platform == platform && it.status == CiStatus.Running }?.takeIf { !userPickedJob }?.id
            val trace = selected?.let { jobId -> cleanTrace(ci.trace(project, jobId)) }
            _uiState.update {
                it.copy(
                    pipeline = pipeline,
                    jobs = jobs,
                    selectedJobId = selected,
                    trace = trace ?: it.trace,
                    loading = false,
                    error = null,
                    lastRefreshAt = System.currentTimeMillis(),
                )
            }
        } catch (e: CiException) {
            _uiState.update { it.copy(loading = false, error = e.message) }
        }
    }

    fun refreshNow() = viewModelScope.launch { refresh() }

    fun selectJob(jobId: Long) {
        userPickedJob = true
        if (_uiState.value.selectedJobId == jobId) {
            _uiState.update { it.copy(selectedJobId = null, trace = emptyList()) }
            return
        }
        _uiState.update { it.copy(selectedJobId = jobId, trace = emptyList()) }
        viewModelScope.launch {
            try {
                val lines = cleanTrace(ci.trace(_uiState.value.project, jobId))
                _uiState.update { if (it.selectedJobId == jobId) it.copy(trace = lines) else it }
            } catch (e: CiException) {
                _uiState.update { it.copy(message = UiMessage(System.nanoTime(), e.message ?: "Could not load the log")) }
            }
        }
    }

    /** Runs a manual job (the build jobs of the ProsperPay pipeline are manual on feature branches). */
    fun playJob(jobId: Long) {
        if (jobId in _uiState.value.playing) return
        _uiState.update { it.copy(playing = it.playing + jobId) }
        viewModelScope.launch {
            try {
                val job = ci.playJob(_uiState.value.project, jobId)
                _uiState.update { it.copy(message = UiMessage(System.nanoTime(), "${job.name} started"), selectedJobId = jobId, trace = emptyList()) }
                refresh()
            } catch (e: CiException) {
                _uiState.update { it.copy(message = UiMessage(System.nanoTime(), e.message ?: "Could not start the job")) }
            } finally {
                _uiState.update { it.copy(playing = it.playing - jobId) }
            }
        }
    }

    fun onMessageShown(id: Long) = _uiState.update { if (it.message?.id == id) it.copy(message = null) else it }

    companion object {
        private val ansi = Regex("""\u001B\[[0-9;?]*[ -/]*[@-~]""")
        private val sectionMarker = Regex("""section_(start|end):\d+:[A-Za-z0-9_]+(\[[^]]*])?""")

        /** GitLab traces carry ANSI colours and section markers; the phone shows plain lines, last 400. */
        fun cleanTrace(raw: String): List<String> = raw
            .replace(ansi, "")
            .replace(sectionMarker, "")
            .replace("\r\n", "\n")
            .replace('\r', '\n')          // progress output rewrites the line; show each state on its own line
            .split('\n')
            .map { it.trimEnd() }
            .filter { it.isNotBlank() }
            .takeLast(400)
    }
}
