package kz.kbtu.releaseflow.data.work

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kz.kbtu.releaseflow.ReleaseFlowApplication
import kz.kbtu.releaseflow.data.repository.CiException
import kz.kbtu.releaseflow.data.repository.StoreRefresh
import kz.kbtu.releaseflow.domain.model.CiPipeline
import kz.kbtu.releaseflow.domain.model.ReleaseStage
import kz.kbtu.releaseflow.domain.model.TrackAction
import java.io.IOException

/**
 * Background job: asks the App Store about every tracked app, caches the answers and
 * notifies when a store version changed; then asks GitLab about every build that is running
 * on a real pipeline and moves the track on (Testing / Build failed) with a notification. Scheduled periodically by [SyncScheduler] (with
 * a network constraint) and started once on demand from the Settings screen.
 *
 * `CoroutineWorker` runs `doWork` on a background dispatcher, so the suspending repository
 * calls can be used directly. Returning `retry()` on a network failure lets WorkManager
 * re-run the job with exponential back-off once the constraint is met again.
 */
class StoreSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val container = (applicationContext as ReleaseFlowApplication).container
        val settings = container.settingsRepository.settings.first()
        val manual = inputData.getBoolean(KEY_MANUAL, false)

        var checked = 0
        var changed = 0
        var notFound = 0
        var failed = 0

        for (app in container.releaseRepository.apps()) {
            if (app.bundleId.isBlank()) continue
            try {
                when (val refresh = container.storeRepository.refreshListing(app, settings.storeCountry)) {
                    is StoreRefresh.NewVersion -> {
                        changed++
                        if (settings.notificationsEnabled) {
                            Notifications.newStoreVersion(applicationContext, app.id, app.name, refresh.listing.version, refresh.previousVersion)
                        }
                    }
                    is StoreRefresh.FirstSeen, is StoreRefresh.Unchanged -> Unit
                    StoreRefresh.NotFound -> notFound++
                }
                checked++
            } catch (e: IOException) {
                failed++          // no network / DNS / timeout: try the next app, retry the job later
            } catch (e: retrofit2.HttpException) {
                failed++          // the API answered with an error code
            }
        }

        // Second half of the job: every track that is building on a real GitLab pipeline gets
        // the pipeline's verdict applied — the same CheckCi step the user runs by hand.
        // CI work needs an account: the GitLab tokens are the user's, and the history records who acted.
        var builds = 0
        var imported = 0
        if (container.ciRepository.isConfigured() && container.authRepository.currentUser() != null) {
            val apps = container.releaseRepository.apps().filter { it.hasCi }.associateBy { it.id }
            // New versions on the production branch become tracked releases (real history).
            for (app in apps.values) {
                try {
                    imported += container.shippedVersionImporter.importAll(app).imported.size
                } catch (e: CiException) {
                    failed++
                }
            }
            // `data` opens once the seed has run (Application.onCreate); never wait for it forever.
            val releases = withTimeoutOrNull(10_000) { container.releaseRepository.data.first() }?.releases.orEmpty().filter { it.appId in apps }
            for (release in releases) {
                for (track in release.tracks) {
                    val stage = track.stage as? ReleaseStage.Building ?: continue
                    if (CiPipeline.idFromLabel(stage.pipeline) == null) continue
                    try {
                        val transition = container.releaseRepository.applyExternalAction(release.id, track.platform, TrackAction.CheckCi, actor = ACTOR)
                        if (transition.stage != stage) {
                            builds++
                            if (settings.notificationsEnabled) {
                                val app = apps.getValue(release.appId)
                                Notifications.buildFinished(
                                    applicationContext,
                                    release.id,
                                    "${app.name} ${release.version} · ${track.platform.label}: ${transition.stage.label}",
                                    transition.note ?: stage.pipeline,
                                )
                            }
                        }
                    } catch (e: CiException) {
                        failed++          // GitLab unreachable or the token stopped working
                    } catch (e: IllegalStateException) {
                        // The track moved on while we were asking (the user pressed the button); nothing to do.
                    }
                }
            }
        }

        val summary = buildString {
            append("$checked checked")
            if (builds > 0) append(", $builds build${if (builds > 1) "s" else ""} updated")
            if (imported > 0) append(", $imported version${if (imported > 1) "s" else ""} imported from GitLab")
            if (changed > 0) append(", $changed new version${if (changed > 1) "s" else ""}")
            if (notFound > 0) append(", $notFound not on the store")
            if (failed > 0) append(", $failed failed")
        }
        container.settingsRepository.recordSync(System.currentTimeMillis(), summary)
        if (manual && settings.notificationsEnabled) Notifications.syncSummary(applicationContext, summary)

        return when {
            checked == 0 && failed > 0 && runAttemptCount < 3 -> Result.retry()
            else -> Result.success(workDataOf(KEY_SUMMARY to summary, KEY_CHANGED to changed))
        }
    }

    companion object {
        /** Recorded as the actor of history lines the worker writes. */
        const val ACTOR = "sync worker"
        const val KEY_MANUAL = "manual"
        const val KEY_SUMMARY = "summary"
        const val KEY_CHANGED = "changed"
    }
}
