package kz.kbtu.releaseflow.data.repository

import kz.kbtu.releaseflow.data.remote.CreatePipelineRequest
import kz.kbtu.releaseflow.data.remote.GitLabApi
import kz.kbtu.releaseflow.data.remote.GitLabJobDto
import kz.kbtu.releaseflow.data.remote.GitLabPipelineDto
import kz.kbtu.releaseflow.data.remote.Network
import kz.kbtu.releaseflow.data.remote.PipelineVariable
import kz.kbtu.releaseflow.domain.model.CiBranch
import kz.kbtu.releaseflow.domain.model.CiJob
import kz.kbtu.releaseflow.domain.model.CiPipeline
import kz.kbtu.releaseflow.domain.model.CiProject
import kz.kbtu.releaseflow.domain.model.CiStatus
import retrofit2.HttpException
import java.io.IOException
import java.time.OffsetDateTime

/** Thrown by [CiRepository] with a message the UI can show as is. */
class CiException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * The CI server as the app sees it. The interface hides GitLab's API shape (ids vs paths,
 * trigger tokens vs personal tokens) from the gateway, the worker and the screens.
 */
interface CiRepository {
    /** True when a host and a token are configured (Settings or local.properties). */
    suspend fun isConfigured(): Boolean

    /** Where the current configuration points, for the Settings screen. */
    suspend fun config(): GitLabConfig

    /** Connects with the current settings and returns the server version, or throws [CiException]. */
    suspend fun testConnection(): String

    suspend fun project(project: String): CiProject

    /** Up to 100 branches, newest commit first (the dialog shows the top of the list). */
    suspend fun branches(project: String, search: String? = null): List<CiBranch>
    suspend fun pipelines(project: String, ref: String? = null): List<CiPipeline>
    suspend fun pipeline(project: String, pipelineId: Long): CiPipeline
    suspend fun jobs(project: String, pipelineId: Long): List<CiJob>
    suspend fun trace(project: String, jobId: Long): String

    /** Starts a pipeline on `ref`; uses the trigger token when there is one, the personal token otherwise. */
    suspend fun startPipeline(project: String, ref: String, variables: Map<String, String> = emptyMap()): CiPipeline

    /** Runs a manual job; needs a token with the `api` scope. */
    suspend fun playJob(project: String, jobId: Long): CiJob
}

/**
 * GitLab implementation. Every call reads the configuration first, so a host or token
 * changed on the Settings screen is used by the very next request; the Retrofit instance is
 * rebuilt only when the host changes.
 */
class GitLabCiRepository(private val settings: SettingsRepository) : CiRepository {

    @Volatile
    private var cached: Pair<String, GitLabApi>? = null

    @Volatile
    private var currentToken: String? = null

    override suspend fun isConfigured(): Boolean = settings.gitLab().isConfigured

    override suspend fun config(): GitLabConfig = settings.gitLab()

    private suspend fun api(): GitLabApi {
        val config = settings.gitLab()
        if (!config.isConfigured) throw CiException("GitLab is not configured — add the host and a token in Settings")
        currentToken = config.token
        val host = Network.normalizeHost(config.host)
        cached?.let { (cachedHost, api) -> if (cachedHost == host) return api }
        return Network.gitLabApi(host) { currentToken }.also { cached = host to it }
    }

    override suspend fun testConnection(): String = call { "GitLab " + api().version().version }

    override suspend fun project(project: String): CiProject = call {
        api().project(project).let { CiProject(it.id, it.name, it.pathWithNamespace, it.webUrl, it.defaultBranch) }
    }

    override suspend fun branches(project: String, search: String?): List<CiBranch> = call {
        api().branches(project, search)
            .map {
                CiBranch(
                    name = it.name,
                    isDefault = it.default,
                    isProtected = it.protected,
                    lastCommitAt = it.commit?.committedDate.toEpochMillis(),
                    lastCommitTitle = it.commit?.title?.takeIf { title -> title.isNotBlank() },
                    lastCommitAuthor = it.commit?.authorName,
                )
            }
            .sortedByDescending { it.lastCommitAt ?: 0L }
    }

    override suspend fun pipelines(project: String, ref: String?): List<CiPipeline> = call {
        api().pipelines(project, ref).map { it.toDomain() }
    }

    override suspend fun pipeline(project: String, pipelineId: Long): CiPipeline = call {
        api().pipeline(project, pipelineId).toDomain()
    }

    override suspend fun jobs(project: String, pipelineId: Long): List<CiJob> = call {
        api().jobs(project, pipelineId).map { it.toDomain() }.sortedBy { it.id }
    }

    override suspend fun trace(project: String, jobId: Long): String = call {
        api().trace(project, jobId).use { it.string() }
    }

    override suspend fun startPipeline(project: String, ref: String, variables: Map<String, String>): CiPipeline = call {
        val config = settings.gitLab()
        val api = api()
        val dto = if (config.triggerToken.isNotBlank()) {
            api.trigger(project, config.triggerToken, ref, variables.mapKeys { (key, _) -> "variables[$key]" })
        } else {
            api.createPipeline(project, CreatePipelineRequest(ref, variables.map { (key, value) -> PipelineVariable(key, value) }))
        }
        dto.toDomain()
    }

    override suspend fun playJob(project: String, jobId: Long): CiJob = call { api().play(project, jobId).toDomain() }

    /** Turns transport and HTTP errors into one readable [CiException]. */
    private inline fun <T> call(block: () -> T): T = try {
        block()
    } catch (e: HttpException) {
        val hint = when (e.code()) {
            401 -> "token is invalid or expired"
            403 -> "token lacks the scope for this call (reads need read_api, starting pipelines and running jobs need api or a trigger token)"
            404 -> "project, pipeline or job not found — check the project path and that the token can see it"
            400 -> e.response()?.errorBody()?.string()?.take(200) ?: "bad request"
            else -> "HTTP ${e.code()}"
        }
        throw CiException("GitLab: $hint", e)
    } catch (e: IOException) {
        throw CiException("GitLab is unreachable: ${e.message ?: "network error"}", e)
    }
}

// ---- DTO → domain ---------------------------------------------------------------------

private fun GitLabPipelineDto.toDomain() = CiPipeline(
    id = id,
    number = if (iid > 0) iid else id,
    status = CiStatus.parse(status),
    ref = ref,
    sha = sha,
    webUrl = webUrl,
    createdAt = createdAt.toEpochMillis(),
    updatedAt = updatedAt.toEpochMillis(),
    durationSec = duration,
)

private fun GitLabJobDto.toDomain() = CiJob(
    id = id,
    name = name,
    stage = stage,
    status = CiStatus.parse(status),
    webUrl = webUrl,
    durationSec = duration?.toInt(),
    allowFailure = allowFailure,
)

/** ISO-8601 with offset ("2026-09-13T10:15:30.000+05:00"); null when absent or malformed. */
private fun String?.toEpochMillis(): Long? = this?.let {
    runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
}
