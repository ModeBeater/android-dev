package kz.kbtu.releaseflow.data.repository

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kz.kbtu.releaseflow.data.remote.CreatePipelineRequest
import kz.kbtu.releaseflow.data.remote.GitLabApi
import kz.kbtu.releaseflow.data.remote.GitLabJobDto
import kz.kbtu.releaseflow.data.remote.GitLabPipelineDto
import kz.kbtu.releaseflow.data.remote.Network
import kz.kbtu.releaseflow.data.remote.retryOnNetwork
import kz.kbtu.releaseflow.data.remote.PipelineVariable
import kz.kbtu.releaseflow.domain.model.CiBranch
import kz.kbtu.releaseflow.domain.model.CiJob
import kz.kbtu.releaseflow.domain.model.CiPipeline
import kz.kbtu.releaseflow.domain.model.CiProject
import kz.kbtu.releaseflow.domain.model.CiShipment
import kz.kbtu.releaseflow.domain.model.CiShippedVersion
import kz.kbtu.releaseflow.domain.model.CiStatus
import kz.kbtu.releaseflow.domain.model.Platform
import retrofit2.HttpException
import java.io.IOException
import java.time.OffsetDateTime
import java.util.Optional
import java.util.concurrent.ConcurrentHashMap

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

    /**
     * The versions that went through the production branch, newest first: pipelines of `ref`
     * grouped by the `version:` of `pubspec.yaml` at their commit, with the build and deploy
     * jobs found for each platform.
     */
    suspend fun shippedVersions(project: String, ref: String = "production"): List<CiShippedVersion>

    /** The build number fastlane resolved in a build job ("Resolved version → 1.3.0+61"), from its log. */
    suspend fun resolvedBuildNumber(project: String, jobId: Long): String?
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

    /** `pubspec.yaml` version per commit sha; a commit's file never changes, so this never expires. */
    private val pubspecCache = ConcurrentHashMap<String, Optional<Pair<String, String?>>>()

    override suspend fun shippedVersions(project: String, ref: String): List<CiShippedVersion> = call {
        val api = api()
        // 1. Every pipeline of the branch. Its status is useless here: with manual build jobs a
        //    pipeline that shipped iOS still reads "manual" while the Android job waits.
        val pipelines = api.pipelines(project, ref, perPage = 100).map { it.toDomain() }
        // 2. Their jobs (parallel): keep the pipelines where a mobile build or deploy job actually ran.
        val withJobs = coroutineScope {
            pipelines.map { pipeline -> async { pipeline to api.jobs(project, pipeline.id).map { it.toDomain() } } }.awaitAll()
        }.filter { (_, jobs) -> jobs.any { it.platform != null && (it.isBuild || it.isDeploy) && it.status.hasRun } }
        // 3. The version of each such commit (parallel; cached by sha) → group by version.
        val versioned = coroutineScope {
            withJobs.map { (pipeline, jobs) -> async { Triple(pipeline, jobs, pubspecVersion(api, project, pipeline.sha)) } }.awaitAll()
        }.mapNotNull { (pipeline, jobs, version) -> version?.let { Triple(pipeline, jobs, it) } }
        versioned.groupBy { it.third.first }.map { (version, entries) ->
            val ordered = entries.sortedBy { it.first.createdAt ?: 0L }            // oldest first: the first deploy wins
            val platforms = Platform.entries.mapNotNull { platform ->
                var best: CiShipment? = null
                for ((pipeline, jobs, _) in ordered) {
                    val mine = jobs.filter { it.platform == platform && it.status.hasRun }
                    val builds = mine.filter { it.isBuild }.sortedByDescending { it.isProd }
                    val build = builds.firstOrNull { it.status == CiStatus.Success } ?: builds.firstOrNull()
                    val deploys = mine.filter { it.isDeploy }.sortedByDescending { it.isProd }
                    val deploy = deploys.firstOrNull { it.status == CiStatus.Success } ?: deploys.firstOrNull()   // a red deploy is information too
                    if (build == null && deploy == null) continue
                    val candidate = CiShipment(pipeline, build, deploy)
                    best = when {
                        best == null -> candidate
                        best.deployedAt == null && candidate.deployedAt != null -> candidate
                        best.deployedAt == null && !best.built && candidate.built -> candidate
                        else -> best
                    }
                    if (best.deployedAt != null) break
                }
                best?.let { platform to it }
            }.toMap()
            CiShippedVersion(version, entries.first().third.second, ordered.map { it.first }.asReversed(), platforms)
        }.sortedByDescending { it.firstPipeline.createdAt ?: 0L }
    }

    private suspend fun pubspecVersion(api: GitLabApi, project: String, sha: String): Pair<String, String?>? {
        pubspecCache[sha]?.let { return it.orElse(null) }
        val parsed = try {
            val text = api.fileRaw(project, "pubspec.yaml", sha).use { it.string() }
            pubspecVersionRegex.find(text)?.let { it.groupValues[1] to it.groupValues[2].takeIf { b -> b.isNotBlank() } }
        } catch (e: HttpException) {
            if (e.code() == 404) null else throw e          // no pubspec at that commit: not a Flutter version
        }
        pubspecCache[sha] = Optional.ofNullable(parsed)
        return parsed
    }

    override suspend fun resolvedBuildNumber(project: String, jobId: Long): String? = call {
        val log = api().trace(project, jobId).use { it.string() }
        resolvedVersionRegex.find(log)?.groupValues?.get(2)
            ?: resolvedNumberRegex.find(log)?.groupValues?.get(1)
            ?: buildNumberArgRegex.find(log)?.groupValues?.get(1)      // "$ flutter build ios … --build-number 61"
    }

    /** Retries transient failures, then turns transport and HTTP errors into one readable [CiException]. */
    private suspend fun <T> call(block: suspend () -> T): T = try {
        retryOnNetwork { block() }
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

private val pubspecVersionRegex = Regex("""^version:\s*([0-9]+(?:\.[0-9]+)*)(?:\+([0-9A-Za-z.]+))?""", RegexOption.MULTILINE)
private val resolvedVersionRegex = Regex("""Resolved version \S* ?([0-9][0-9.]*)\+([0-9]+)""")
private val resolvedNumberRegex = Regex("""RESOLVED_BUILD_NUMBER=([0-9]+)""")
private val buildNumberArgRegex = Regex("""--build-number[ =]+([0-9]+)""")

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
    startedAt = startedAt.toEpochMillis(),
    finishedAt = finishedAt.toEpochMillis(),
)

/** ISO-8601 with offset ("2026-09-13T10:15:30.000+05:00"); null when absent or malformed. */
private fun String?.toEpochMillis(): Long? = this?.let {
    runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull()
}
