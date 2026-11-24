package kz.kbtu.releaseflow.data.repository

import kz.kbtu.releaseflow.domain.model.CiJob
import kz.kbtu.releaseflow.domain.model.CiPipeline
import kz.kbtu.releaseflow.domain.model.CiStatus
import kz.kbtu.releaseflow.domain.model.MobileApp
import kz.kbtu.releaseflow.domain.model.Platform
import kz.kbtu.releaseflow.domain.model.PlatformTrack
import kz.kbtu.releaseflow.domain.model.Release
import kz.kbtu.releaseflow.domain.model.ReleaseStage
import kz.kbtu.releaseflow.domain.service.SimulatedStoreGateway
import kz.kbtu.releaseflow.domain.service.StoreGateway
import kz.kbtu.releaseflow.domain.service.Transition

/**
 * The production [StoreGateway]: apps linked to a GitLab project talk to the real pipeline,
 * everything else (and the store review, which has no public API) falls back to the
 * simulation. The ViewModel and the domain service never know which one answered.
 *
 * How a pipeline of the ProsperPay app maps onto the release stages (see its .gitlab-ci.yml):
 *
 *   tests red (test stages) / own job red     → BuildFailed(reason)
 *   build:mobile:<platform>:* failed            → BuildFailed(job name)
 *   build job is `manual` (waiting for ▶)       → Building, note "waiting for the manual build job"
 *   build job running / tests running          → Building, note "running: <job>"
 *   deploy:mobile:<platform>:* succeeded        → Testing(TestFlight | Internal testing)
 *   pipeline succeeded, no deploy job           → Testing (the build artifact is the deliverable)
 *   pipeline has no jobs for the platform       → Building, note explains the branch rules
 */
class CiStoreGateway(
    private val ci: CiRepository,
    private val simulated: StoreGateway = SimulatedStoreGateway(),
) : StoreGateway {

    override suspend fun startBuild(app: MobileApp, release: Release, track: PlatformTrack, ref: String?, trigger: Boolean): Transition {
        val project = app.ciProject
        if (project == null || !ci.isConfigured()) return simulated.startBuild(app, release, track, ref, trigger)

        val branch = ref?.takeIf { it.isNotBlank() }
            ?: ci.config().defaultRef.takeIf { it.isNotBlank() }
            ?: ci.project(project).defaultBranch
            ?: throw IllegalArgumentException("Choose a branch to build")

        val pipeline = if (trigger) {
            ci.startPipeline(project, branch)
        } else {
            ci.pipelines(project, branch).firstOrNull()
                ?: throw IllegalStateException("No pipeline on $branch yet — start one or push a commit")
        }
        val note = if (trigger) "pipeline started on $branch" else "attached to the latest pipeline on $branch (${pipeline.status.label})"
        return Transition(ReleaseStage.Building(pipeline.label), note)
    }

    override suspend fun checkCi(app: MobileApp, release: Release, track: PlatformTrack): Transition {
        val stage = track.stage as? ReleaseStage.Building ?: return Transition(track.stage)
        val project = app.ciProject
        val pipelineId = CiPipeline.idFromLabel(stage.pipeline)
        if (project == null || pipelineId == null || !ci.isConfigured()) return simulated.checkCi(app, release, track)

        val pipeline = ci.pipeline(project, pipelineId)
        val jobs = ci.jobs(project, pipelineId)
        return interpret(track.platform, stage, pipeline, jobs)
    }

    override suspend fun checkReview(release: Release, track: PlatformTrack): ReleaseStage = simulated.checkReview(release, track)

    companion object {
        /** Pure decision, kept separate so it can be unit-tested without the network. */
        fun interpret(platform: Platform, stage: ReleaseStage.Building, pipeline: CiPipeline, jobs: List<CiJob>): Transition {
            val mine = jobs.filter { it.platform == platform }
            // Jobs without a platform that gate the build: the test stages. A red report/pages/
            // notification job (stage "report") must not fail a mobile track.
            val shared = jobs.filter { it.platform == null && it.stage.contains("test", ignoreCase = true) }
            val build = mine.filter { it.isBuild }
            val deploy = mine.filter { it.isDeploy }

            // 1. A red job that concerns this track ends the build (the other platform's jobs do not).
            (mine + shared).firstOrNull { it.status.isRed && !it.allowFailure }?.let { job ->
                return Transition(ReleaseStage.BuildFailed(stage.pipeline, "${job.name} ${job.status.label}"), "see the job log")
            }

            // 2. A finished deploy job means the build reached the testers.
            deploy.firstOrNull { it.status == CiStatus.Success }?.let { job ->
                return Transition(ReleaseStage.Testing(platform.testingChannel), "${job.name} succeeded")
            }

            // 3. Still in progress: say what the pipeline is waiting for.
            if (mine.isEmpty()) {
                val reason = if (jobs.isEmpty()) "pipeline has no jobs yet" else "no ${platform.label} jobs on ${pipeline.ref} — builds run on feature/fix/hotfix and production branches"
                return Transition(stage, reason)
            }
            build.firstOrNull { it.status == CiStatus.Manual }?.let { job ->
                return Transition(stage, "waiting for the manual job ${job.name} — run it from the pipeline screen or GitLab")
            }
            (mine + shared).firstOrNull { it.status == CiStatus.Running }?.let { job ->
                return Transition(stage, "running: ${job.name}")
            }
            deploy.firstOrNull { it.status == CiStatus.Manual }?.let { job ->
                return Transition(stage, "build done, waiting for the manual job ${job.name}")
            }
            (mine + shared).firstOrNull { !it.status.isFinished && it.status != CiStatus.Unknown }?.let { job ->
                return Transition(stage, "queued: ${job.name} (${job.status.label})")
            }

            // 4. Nothing red, nothing running, nothing manual for this platform: the pipeline is over.
            return when {
                pipeline.status.isRed ->
                    Transition(ReleaseStage.BuildFailed(stage.pipeline, "pipeline ${pipeline.status.label}, ${platform.label} build did not run"))
                build.any { it.status == CiStatus.Success } ->
                    Transition(ReleaseStage.Testing(platform.testingChannel), "build succeeded, artifact ready (no deploy job)")
                pipeline.status.isFinished ->
                    Transition(stage, "pipeline ${pipeline.status.label}; ${platform.label} build did not run")
                else -> Transition(stage, "pipeline ${pipeline.status.label}")
            }
        }
    }
}
