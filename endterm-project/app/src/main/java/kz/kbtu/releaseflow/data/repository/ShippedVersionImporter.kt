package kz.kbtu.releaseflow.data.repository

import kz.kbtu.releaseflow.domain.model.CiShippedVersion
import kz.kbtu.releaseflow.domain.model.MobileApp
import kz.kbtu.releaseflow.domain.model.Platform
import kz.kbtu.releaseflow.domain.model.ReleaseStage
import kz.kbtu.releaseflow.domain.model.StageEvent
import kz.kbtu.releaseflow.domain.model.StoreListing
import kz.kbtu.releaseflow.domain.model.compareVersions

/** What one run of [ShippedVersionImporter.importAll] did. */
data class ImportResult(val imported: List<String>, val skipped: Int, val total: Int)

/**
 * Turns what GitLab knows about the production branch into tracked releases with a real
 * history. Used by the "Shipped on GitLab" screen (one version or all), by the app screen
 * (automatic sync when it opens) and by the background worker.
 *
 * Only facts and clearly marked inferences go into the history:
 * - Draft / Building — the production pipeline's creation and build-job start (GitLab);
 * - Testing — the deploy job's finish time (GitLab); Build failed when the build or deploy job went red;
 * - Live on iOS when the App Store listing is on that version — the store's release date (iTunes);
 * - Live for a version that a newer one has since replaced on production — at its own deploy
 *   time, with the note "inferred: superseded by …", because a version that was shipped and
 *   then succeeded by another one is no longer waiting for anything.
 */
class ShippedVersionImporter(
    private val releases: ReleaseRepository,
    private val ci: CiRepository,
) {

    /** All versions on `production` and the ones the app does not track yet. Throws [CiException] when GitLab cannot be read. */
    suspend fun missing(app: MobileApp): Pair<List<CiShippedVersion>, List<CiShippedVersion>> {
        val project = requireNotNull(app.ciProject) { "${app.name} has no GitLab project" }
        val shipped = ci.shippedVersions(project, PRODUCTION_REF)
        val existing = releases.versionsOf(app.id)
        return shipped to shipped.filter { it.version !in existing }
    }

    /** Imports every version on `production` that is not tracked yet; returns what happened. */
    suspend fun importAll(app: MobileApp): ImportResult {
        val (all, missing) = missing(app)
        val listing = releases.listing(app.id)
        val imported = mutableListOf<String>()
        for (shipped in missing) {
            try {
                import(app, shipped, all, listing)
                imported += shipped.version
            } catch (e: IllegalArgumentException) {
                // already tracked meanwhile (two screens syncing at once): fine
            }
        }
        return ImportResult(imported, skipped = all.size - missing.size, total = all.size)
    }

    /**
     * Imports one version. `all` (the whole shipped list) is needed to know whether a newer
     * version has since replaced this one on each platform.
     */
    suspend fun import(app: MobileApp, shipped: CiShippedVersion, all: List<CiShippedVersion>, listing: StoreListing?): Int {
        val project = requireNotNull(app.ciProject) { "${app.name} has no GitLab project" }
        val platforms = shipped.platforms.keys.ifEmpty { Platform.entries.toSet() }
        val createdAt = shipped.firstPipeline.createdAt ?: System.currentTimeMillis()

        val builds = platforms.associateWith { platform ->
            val ship = shipped.platforms[platform]
            val resolved = listOfNotNull(ship?.buildJob, ship?.deployJob).firstNotNullOfOrNull { job ->
                runCatching { ci.resolvedBuildNumber(project, job.id) }.getOrNull()
            }
            resolved ?: shipped.pubspecBuild ?: shipped.firstPipeline.number.toString()
        }
        val histories = platforms.associateWith { platform ->
            history(platform, shipped, supersededBy(platform, shipped, all), listing?.version, listing?.releasedAt)
        }
        val first = shipped.firstPipeline
        val notes = buildString {
            append("Imported from GitLab: production pipeline ${first.label}")
            if (first.sha.isNotBlank()) append(" (").append(first.sha.take(8)).append(")")
            if (shipped.pipelines.size > 1) append(", ${shipped.pipelines.size} pipelines for this version")
        }
        return releases.importRelease(
            appId = app.id,
            version = shipped.version,
            builds = builds,
            notes = notes,
            createdAt = createdAt,
            histories = histories,
            checklistDone = shipped.deployedAnywhere,
        )
    }

    companion object {
        /** The ProsperPay branch whose pipelines build and deploy the store flavor. */
        const val PRODUCTION_REF = "production"

        /** Recorded as the actor of imported history lines. */
        const val IMPORT_ACTOR = "GitLab import"

        /** The next version deployed on `platform` after this one, if any. */
        fun supersededBy(platform: Platform, shipped: CiShippedVersion, all: List<CiShippedVersion>): CiShippedVersion? {
            val mine = shipped.platforms[platform]?.deployedAt ?: return null
            return all
                .filter { other ->
                    other.version != shipped.version &&
                        compareVersions(other.version, shipped.version) > 0 &&
                        (other.platforms[platform]?.deployedAt ?: Long.MIN_VALUE) > mine
                }
                .minByOrNull { it.platforms.getValue(platform).deployedAt ?: Long.MAX_VALUE }
        }

        /** The stage history of one platform, oldest first — see the class comment for what is fact and what is inferred. */
        fun history(
            platform: Platform,
            shipped: CiShippedVersion,
            supersededBy: CiShippedVersion?,
            storeVersion: String?,
            storeReleasedAt: Long?,
        ): List<StageEvent> {
            val ship = shipped.platforms[platform]
            val pipeline = ship?.pipeline ?: shipped.firstPipeline
            val createdAt = pipeline.createdAt ?: System.currentTimeMillis()
            val events = mutableListOf(StageEvent(ReleaseStage.Draft, createdAt, "production pipeline ${pipeline.label} created"))
            var last = createdAt
            fun add(stage: ReleaseStage, at: Long?, note: String) {
                last = maxOf(last, at ?: last)
                events += StageEvent(stage, last, note, actor = IMPORT_ACTOR)
            }
            if (ship == null) return events
            add(ReleaseStage.Building(pipeline.label), ship.buildJob?.startedAt ?: pipeline.createdAt, ship.buildJob?.name ?: "build job")
            val deployedAt = ship.deployedAt
            if (deployedAt == null) {
                val deploy = ship.deployJob
                val build = ship.buildJob
                when {
                    deploy != null && deploy.status.isRed ->
                        add(ReleaseStage.BuildFailed(pipeline.label, "${deploy.name} ${deploy.status.label}"), deploy.finishedAt, "deploy job went red")
                    build != null && build.status.isRed ->
                        add(ReleaseStage.BuildFailed(pipeline.label, "${build.name} ${build.status.label}"), build.finishedAt, "build job went red")
                }
                return events
            }
            add(ReleaseStage.Testing(platform.testingChannel), deployedAt, "${ship.deployJob?.name} succeeded")
            when {
                platform == Platform.IOS && storeVersion == shipped.version && storeReleasedAt != null ->
                    add(ReleaseStage.Live, storeReleasedAt, "App Store release date (iTunes)")
                supersededBy != null ->
                    add(ReleaseStage.Live, deployedAt, "inferred: superseded by ${supersededBy.version} on production — exact store date unknown")
            }
            return events
        }
    }
}
