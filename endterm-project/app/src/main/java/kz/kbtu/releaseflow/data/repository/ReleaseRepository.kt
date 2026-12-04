package kz.kbtu.releaseflow.data.repository

import kotlinx.coroutines.flow.Flow
import kz.kbtu.releaseflow.domain.model.MobileApp
import kz.kbtu.releaseflow.domain.model.Platform
import kz.kbtu.releaseflow.domain.model.Release
import kz.kbtu.releaseflow.domain.model.ReleaseStage
import kz.kbtu.releaseflow.domain.model.StageEvent
import kz.kbtu.releaseflow.domain.model.StoreListing
import kz.kbtu.releaseflow.domain.model.TrackAction
import kz.kbtu.releaseflow.domain.service.Transition

/** Immutable snapshot of everything the data layer holds. */
data class ReleaseData(
    val apps: List<MobileApp>,
    val releases: List<Release>,               // newest first
    val listings: Map<Int, StoreListing>,      // by app id
)

/**
 * The data layer's contract (Repository pattern). The ViewModels depend on this interface,
 * not on Room: [OfflineReleaseRepository] is the production implementation, a fake can
 * replace it in tests. Every write is `suspend` (database I/O) and is reflected back
 * through [data], which the UI collects.
 */
interface ReleaseRepository {

    /** Live view of the database; emits after every change. */
    val data: Flow<ReleaseData>

    // ---- read once ------------------------------------------------------------
    suspend fun apps(): List<MobileApp>
    suspend fun app(id: Int): MobileApp?
    suspend fun release(id: Int): Release?
    suspend fun listing(appId: Int): StoreListing?

    /** The versions already tracked for an app (one-shot, for imports). */
    suspend fun versionsOf(appId: Int): Set<String>

    // ---- apps (CRUD) ------------------------------------------------------------
    suspend fun addApp(name: String, bundleId: String, packageName: String, githubRepo: String?, ciProject: String? = null): Int
    suspend fun updateApp(appId: Int, name: String, bundleId: String, packageName: String, githubRepo: String?, ciProject: String?)
    suspend fun updateGithubRepo(appId: Int, repo: String?)
    suspend fun deleteApp(appId: Int)
    suspend fun saveListing(listing: StoreListing)

    // ---- releases (CRUD) ----------------------------------------------------------
    suspend fun createRelease(appId: Int, version: String, builds: Map<Platform, String>, plannedAt: Long?, notes: String): Int

    /**
     * Inserts a release whose history is already known (imported from CI): one event list per
     * platform, oldest first; a platform without a list starts in Draft.
     */
    suspend fun importRelease(
        appId: Int,
        version: String,
        builds: Map<Platform, String>,
        notes: String,
        createdAt: Long,
        histories: Map<Platform, List<StageEvent>>,
        checklistDone: Boolean,
    ): Int
    suspend fun updateRelease(releaseId: Int, version: String, plannedAt: Long?, notes: String)
    suspend fun deleteRelease(releaseId: Int)
    suspend fun toggleChecklistItem(releaseId: Int, itemId: Int)
    suspend fun addChecklistItem(releaseId: Int, title: String, platform: Platform?)

    // ---- workflow ----------------------------------------------------------------
    // `actor` is recorded in the history: the signed-in user's label, "sync worker", "GitLab import".

    /** Synchronous workflow step (submit, release, rollout…); returns the new stage. */
    suspend fun applyAction(releaseId: Int, platform: Platform, action: TrackAction, percent: Int? = null, actor: String? = null): ReleaseStage

    /** Starts a build: a real GitLab pipeline for apps with a CI project, the simulation otherwise. */
    suspend fun startBuild(releaseId: Int, platform: Platform, ref: String?, trigger: Boolean, actor: String? = null): Transition

    /** Step that asks CI or the store — suspends while the request is in flight. */
    suspend fun applyExternalAction(releaseId: Int, platform: Platform, action: TrackAction, actor: String? = null): Transition

    // ---- lifecycle ---------------------------------------------------------------
    /** Opens [data]; the database starts empty — there is no demo seed, everything comes from the user and the APIs. */
    suspend fun open()

    /** Deletes every app with its releases, history, checklists and cached listings. */
    suspend fun clearAll()
}
