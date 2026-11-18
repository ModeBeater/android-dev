package kz.kbtu.releaseflow.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kz.kbtu.releaseflow.domain.model.CiJob
import kz.kbtu.releaseflow.domain.model.CiStatus
import kz.kbtu.releaseflow.domain.util.ageText
import kz.kbtu.releaseflow.domain.util.timeText
import kz.kbtu.releaseflow.ui.AppViewModelProvider
import kz.kbtu.releaseflow.ui.components.AppPill
import kz.kbtu.releaseflow.ui.components.EmptyState
import kz.kbtu.releaseflow.ui.components.FlatCard
import kz.kbtu.releaseflow.ui.components.Hairline
import kz.kbtu.releaseflow.ui.components.LinkButton
import kz.kbtu.releaseflow.ui.components.PageListPadding
import kz.kbtu.releaseflow.ui.components.PlatformDot
import kz.kbtu.releaseflow.ui.components.PrimaryButton
import kz.kbtu.releaseflow.ui.components.SecondaryButton
import kz.kbtu.releaseflow.ui.components.SectionHeader
import kz.kbtu.releaseflow.ui.theme.MonoText
import kz.kbtu.releaseflow.ui.theme.ReleaseFlowTheme

/**
 * A real GitLab pipeline for one platform track: header with status and ref, the jobs
 * (this platform's first; manual ones can be run from here), and the log of the selected
 * job. "Update release stage" asks the gateway to map the pipeline onto the workflow.
 */
@Composable
fun PipelineScreen(
    processing: Boolean,
    onCheckCi: () -> Unit,
    onShowMessage: suspend (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: PipelineViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val colors = ReleaseFlowTheme.colors
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val uriHandler = LocalUriHandler.current

    LaunchedEffect(ui.message?.id) {
        val message = ui.message ?: return@LaunchedEffect
        try {
            onShowMessage(message.text)
        } finally {
            viewModel.onMessageShown(message.id)
        }
    }

    val pipeline = ui.pipeline
    val error = ui.error
    if (pipeline == null && error != null) {
        EmptyState(icon = Icons.Default.Warning, title = "Pipeline unavailable", subtitle = error, modifier = modifier)
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PageListPadding,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            FlatCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = ui.title, style = MaterialTheme.typography.titleSmall, color = colors.textPrimary)
                        Text(text = "${ui.project} · ${ui.pipelineLabel}", style = MonoText.small, color = colors.textSecondary)
                    }
                    if (pipeline != null) StatusPill(status = pipeline.status)
                    else CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp, color = colors.accent)
                }
                if (pipeline != null) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = listOfNotNull(
                            "ref ${pipeline.ref}",
                            pipeline.sha.take(8).takeIf { it.isNotBlank() },
                            pipeline.durationSec?.let { "${it / 60} min ${it % 60} s" },
                            pipeline.createdAt?.let { "started ${it.ageText()} ago" },
                        ).joinToString(" · "),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
                if (error != null) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = error, style = MaterialTheme.typography.bodySmall, color = colors.danger)
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PrimaryButton(
                        text = if (processing) "Asking CI…" else "Update release stage",
                        onClick = onCheckCi,
                        enabled = !processing && pipeline != null,
                        modifier = Modifier.weight(1f),
                    )
                    SecondaryButton(text = "Refresh", onClick = viewModel::refreshNow, modifier = Modifier.weight(1f))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = ui.lastRefreshAt?.let { "polled ${it.timeText()} · every ${if (ui.isLive) 4 else 20} s" } ?: "loading…",
                        style = MonoText.small,
                        color = colors.textTertiary,
                        modifier = Modifier.weight(1f),
                    )
                    if (pipeline != null && pipeline.webUrl.isNotBlank()) {
                        LinkButton(text = "Open in GitLab", onClick = { uriHandler.openUri(pipeline.webUrl) })
                    }
                }
            }
        }

        item { SectionHeader(title = "Jobs", count = ui.jobs.size.takeIf { it > 0 }) }

        val jobs = ui.jobsFor(viewModel.platform)
        if (jobs.isEmpty()) {
            item {
                FlatCard {
                    Text(
                        text = if (ui.loading) "Loading jobs…" else "No jobs yet — the pipeline is being created.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.textSecondary,
                    )
                }
            }
        } else {
            item {
                FlatCard(padding = PaddingValues(0.dp)) {
                    jobs.forEachIndexed { index, job ->
                        if (index > 0) Hairline()
                        JobRow(
                            job = job,
                            selected = job.id == ui.selectedJobId,
                            playing = job.id in ui.playing,
                            onClick = { viewModel.selectJob(job.id) },
                            onPlay = { viewModel.playJob(job.id) },
                        )
                    }
                }
            }
        }

        val selected = ui.selectedJob
        if (selected != null) {
            item { SectionHeader(title = "Log · ${selected.name}") }
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (colors.isDark) colors.surface else colors.textPrimary, MaterialTheme.shapes.large)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (ui.trace.isEmpty()) {
                        Text(
                            text = if (selected.status == CiStatus.Manual) "job has not been started" else "loading log…",
                            style = MonoText.small,
                            color = colors.textTertiary,
                        )
                    }
                    ui.trace.takeLast(120).forEach { line ->
                        Text(
                            text = line,
                            style = MonoText.small,
                            color = when {
                                line.startsWith("ERROR") || line.contains("✗") || line.contains("FAIL") -> colors.danger
                                line.startsWith("$ ") -> colors.accent
                                line.contains("✔") || line.contains("✓") || line.contains("succeeded") -> colors.success
                                else -> if (colors.isDark) colors.textPrimary else colors.surface
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusPill(status: CiStatus) {
    val colors = ReleaseFlowTheme.colors
    val color = ciStatusColor(status)
    AppPill(
        label = status.label,
        color = color,
        filled = status == CiStatus.Success,
        leading = {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(if (status == CiStatus.Success) colors.onAccent else color, CircleShape),
            )
        },
    )
}

@Composable
private fun ciStatusColor(status: CiStatus): Color {
    val colors = ReleaseFlowTheme.colors
    return when (status) {
        CiStatus.Success -> colors.success
        CiStatus.Failed, CiStatus.Canceled -> colors.danger
        CiStatus.Running, CiStatus.Pending, CiStatus.Preparing, CiStatus.WaitingForResource, CiStatus.Created, CiStatus.Scheduled -> colors.info
        CiStatus.Manual -> colors.warning
        CiStatus.Skipped, CiStatus.Unknown -> colors.textSecondary
    }
}

/** One job: stage and name, status pill, duration; manual jobs get a "Run" button. */
@Composable
private fun JobRow(job: CiJob, selected: Boolean, playing: Boolean, onClick: () -> Unit, onPlay: () -> Unit) {
    val colors = ReleaseFlowTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (selected) colors.surfaceSunken else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(16.dp), contentAlignment = Alignment.Center) {
            val platform = job.platform
            if (platform != null) {
                PlatformDot(platform = platform, size = 8)
            } else {
                Box(modifier = Modifier.size(6.dp).background(colors.border, CircleShape))
            }
        }
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = job.name, style = MonoText.medium, color = colors.textPrimary)
            Text(
                text = listOfNotNull(job.stage, job.durationSec?.let { "${it / 60} min ${it % 60} s" }, if (job.allowFailure) "may fail" else null).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        if (job.status == CiStatus.Manual) {
            LinkButton(text = if (playing) "Starting…" else "Run", onClick = onPlay, enabled = !playing)
        } else {
            StatusPill(status = job.status)
        }
    }
}
