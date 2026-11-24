package kz.kbtu.releaseflow.domain.model

/** Status of a CI pipeline or job, as GitLab reports it (`status` field). */
enum class CiStatus(val label: String, val isFinished: Boolean, val isRed: Boolean = false) {
    Created("created", false),
    WaitingForResource("waiting", false),
    Preparing("preparing", false),
    Pending("pending", false),
    Running("running", false),
    Scheduled("scheduled", false),
    Manual("manual", false),
    Success("success", true),
    Failed("failed", true, isRed = true),
    Canceled("canceled", true, isRed = true),
    Skipped("skipped", true),
    Unknown("unknown", false);

    /** The job actually started (as opposed to a manual job nobody pressed, or a skipped one). */
    val hasRun: Boolean
        get() = this == Running || this == Success || this == Failed || this == Canceled

    companion object {
        fun parse(raw: String?): CiStatus = when (raw) {
            "created" -> Created
            "waiting_for_resource" -> WaitingForResource
            "preparing" -> Preparing
            "pending" -> Pending
            "running" -> Running
            "scheduled" -> Scheduled
            "manual" -> Manual
            "success" -> Success
            "failed" -> Failed
            "canceled", "cancelled" -> Canceled
            "skipped" -> Skipped
            else -> Unknown
        }
    }
}

/** A CI project (GitLab), identified by its numeric id or "group/name" path. */
data class CiProject(
    val id: Long,
    val name: String,
    val path: String,
    val webUrl: String,
    val defaultBranch: String?,
)

/**
 * One pipeline run. GitLab shows and links pipelines by their global `id` ("#1234"), which is
 * also what the API takes; `number` is the per-project counter (`iid`), shown as "run 57".
 */
data class CiPipeline(
    val id: Long,
    val number: Long,
    val status: CiStatus,
    val ref: String,
    val sha: String,
    val webUrl: String,
    val createdAt: Long?,
    val updatedAt: Long?,
    val durationSec: Int?,
) {
    val label: String
        get() = "#$id"

    companion object {
        /** "#1234" → 1234; null for the simulation's "pipeline-…" ids. */
        fun idFromLabel(label: String): Long? = label.removePrefix("#").toLongOrNull()
    }
}

/** One job of a pipeline (a `.gitlab-ci.yml` entry). */
data class CiJob(
    val id: Long,
    val name: String,
    val stage: String,
    val status: CiStatus,
    val webUrl: String?,
    val durationSec: Int?,
    val allowFailure: Boolean,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
) {
    /** The colon-separated parts of the job name: `deploy:mobile:ios:prod` → [deploy, mobile, ios, prod]. */
    private val segments: List<String>
        get() = name.lowercase().split(':').map { it.trim() }

    /**
     * Which platform this job builds or deploys, by naming convention: a segment `ios` or
     * `android` (`build:mobile:ios:dev`, and the older `deploy:android:prod`). Web-view and
     * other non-mobile jobs have no platform.
     */
    val platform: Platform?
        get() = when {
            "webview" in segments || "web" in segments -> null
            "ios" in segments -> Platform.IOS
            "android" in segments -> Platform.ANDROID
            else -> null
        }

    val isBuild: Boolean get() = segments.firstOrNull() == "build"
    val isDeploy: Boolean get() = segments.firstOrNull() == "deploy"

    /** `prod` jobs ship the store flavor; `dev` jobs ship the test flavor. */
    val isProd: Boolean get() = "prod" in segments || "production" in segments
}

/** A branch of the repository, offered when starting a build; newest commit first in the list. */
data class CiBranch(
    val name: String,
    val isDefault: Boolean,
    val isProtected: Boolean,
    val lastCommitAt: Long? = null,
    val lastCommitTitle: String? = null,
    val lastCommitAuthor: String? = null,
) {
    /** The ProsperPay rules: build jobs exist on feature/fix/hotfix branches and on production. */
    val buildsRun: Boolean
        get() = name == "production" || name.startsWith("feature") || name.startsWith("fix") || name.startsWith("hotfix")
}

/** What one production pipeline did for one platform: the build job and, if it ran, the deploy job. */
data class CiShipment(val pipeline: CiPipeline, val buildJob: CiJob?, val deployJob: CiJob?) {
    val built: Boolean
        get() = buildJob?.status == CiStatus.Success

    val deployedAt: Long?
        get() = deployJob?.takeIf { it.status == CiStatus.Success }?.let { it.finishedAt ?: pipeline.updatedAt }
}

/**
 * A version as it appears on the production branch: read from `pubspec.yaml` at the commit of
 * each pipeline. `pipelines` are all production pipelines of that version, newest first.
 */
data class CiShippedVersion(
    val version: String,
    val pubspecBuild: String?,
    val pipelines: List<CiPipeline>,
    val platforms: Map<Platform, CiShipment>,
) {
    val firstPipeline: CiPipeline
        get() = pipelines.last()

    val deployedAnywhere: Boolean
        get() = platforms.values.any { it.deployedAt != null }
}
