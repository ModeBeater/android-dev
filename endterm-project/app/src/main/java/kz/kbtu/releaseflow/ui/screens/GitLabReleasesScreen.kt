package kz.kbtu.releaseflow.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.delay
import kz.kbtu.releaseflow.domain.model.CiShippedVersion
import kz.kbtu.releaseflow.domain.model.Platform
import kz.kbtu.releaseflow.domain.util.dayText
import kz.kbtu.releaseflow.ui.AppViewModelProvider
import kz.kbtu.releaseflow.ui.ReleaseUiState
import kz.kbtu.releaseflow.ui.components.AppPill
import kz.kbtu.releaseflow.ui.components.EmptyState
import kz.kbtu.releaseflow.ui.components.FlatCard
import kz.kbtu.releaseflow.ui.components.LinkButton
import kz.kbtu.releaseflow.ui.components.PageListPadding
import kz.kbtu.releaseflow.ui.components.PlatformDot
import kz.kbtu.releaseflow.ui.components.PrimaryButton
import kz.kbtu.releaseflow.ui.components.SecondaryButton
import kz.kbtu.releaseflow.ui.components.SectionHeader
import kz.kbtu.releaseflow.ui.theme.MonoText
import kz.kbtu.releaseflow.ui.theme.ReleaseFlowTheme

/**
 * Versions that went through the production pipeline of the app's GitLab project — found by
 * reading `pubspec.yaml` at each pipeline's commit. Loading / error / empty / list with
 * pull-to-refresh; "Track" imports a version with its real CI history.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitLabReleasesScreen(
    state: ReleaseUiState,
    onOpenRelease: (Int) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: GitLabReleasesViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val colors = ReleaseFlowTheme.colors
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    val app = state.app(viewModel.appId)

    LaunchedEffect(ui.message?.id) {
        val message = ui.message ?: return@LaunchedEffect
        delay(3_000)
        viewModel.onMessageShown(message.id)
    }

    PullToRefreshBox(
        isRefreshing = ui.isRefreshing,
        onRefresh = viewModel::refresh,
        modifier = modifier.fillMaxSize(),
    ) {
        when (val list = ui.list) {
            GitLabListState.Loading -> Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(modifier = Modifier.size(28.dp), strokeWidth = 2.dp, color = colors.accent)
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(text = "Reading production pipelines…", style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    Text(text = "pipelines → pubspec.yaml per commit → jobs", style = MonoText.small, color = colors.textTertiary)
                }
            }

            is GitLabListState.Error -> EmptyState(
                icon = Icons.Default.Warning,
                title = "Could not read GitLab",
                subtitle = list.message,
                action = { PrimaryButton(text = "Retry", onClick = viewModel::load) },
            )

            GitLabListState.NoProject -> EmptyState(
                icon = Icons.Default.Build,
                title = "No GitLab project linked",
                subtitle = "Set the GitLab project on the app's edit screen to see what it shipped.",
            )

            is GitLabListState.Success -> if (list.versions.isEmpty()) {
                EmptyState(
                    icon = Icons.Default.Build,
                    title = "No versions on ${list.ref}",
                    subtitle = "${ui.project} has no finished pipelines on the ${list.ref} branch (or no pubspec.yaml there).",
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PageListPadding,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        val missing = list.versions.count { it.version !in ui.trackedVersions }
                        SectionHeader(
                            title = "${ui.project} · ${list.ref}",
                            count = list.versions.size,
                            actionLabel = if (missing > 0 && ui.tracking.isEmpty()) "Track all ($missing)" else null,
                            onAction = viewModel::trackAll,
                        )
                        ui.message?.let { AppPill(label = it.text, color = colors.success, modifier = Modifier.padding(bottom = 4.dp)) }
                    }
                    items(list.versions, key = { it.version }) { shipped ->
                        val trackedId = app?.releases?.firstOrNull { it.version == shipped.version }?.id
                        ShippedVersionCard(
                            shipped = shipped,
                            trackedId = trackedId,
                            importing = shipped.version in ui.tracking,
                            onTrack = { viewModel.track(shipped) },
                            onOpenTracked = { trackedId?.let(onOpenRelease) },
                        )
                    }
                    item {
                        Text(
                            text = "Data: GitLab API — pipelines of ${list.ref}, version from pubspec.yaml at each commit, " +
                                "deploy jobs per platform; build numbers from the build job logs · pull down to refresh",
                            style = MaterialTheme.typography.bodySmall,
                            color = colors.textTertiary,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }
        }
    }
}

/** One version on production: pipeline id and date, per-platform build/deploy facts, and the action. */
@Composable
private fun ShippedVersionCard(
    shipped: CiShippedVersion,
    trackedId: Int?,
    importing: Boolean,
    onTrack: () -> Unit,
    onOpenTracked: () -> Unit,
) {
    val colors = ReleaseFlowTheme.colors
    val first = shipped.firstPipeline
    FlatCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(text = shipped.version, style = MonoText.large, color = colors.textPrimary)
                    shipped.pubspecBuild?.let { AppPill(label = "+$it", color = colors.textSecondary, dense = true, mono = true) }
                    if (shipped.deployedAnywhere) AppPill(label = "deployed", color = colors.success, dense = true)
                }
                Text(
                    text = "pipeline ${first.label}" + (if (shipped.pipelines.size > 1) " +${shipped.pipelines.size - 1} more" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = first.createdAt?.dayText() ?: "",
                style = MonoText.small,
                color = colors.textTertiary,
            )
        }

        Spacer(modifier = Modifier.height(10.dp))
        Platform.entries.forEach { platform ->
            val ship = shipped.platforms[platform]
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 2.dp)) {
                PlatformDot(platform = platform, size = 7)
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = platform.label, style = MaterialTheme.typography.bodySmall, color = colors.textPrimary, modifier = Modifier.width(60.dp))
                Text(
                    text = when {
                        ship == null -> "no build on production"
                        ship.deployedAt != null -> "${ship.deployJob?.name} · ${ship.deployedAt?.dayText()} → ${platform.testingChannel}"
                        ship.deployJob != null -> "${ship.deployJob?.name} ${ship.deployJob?.status?.label}"
                        ship.built -> "built (${ship.buildJob?.name}), not deployed"
                        else -> "${ship.buildJob?.name ?: "build"} ${ship.buildJob?.status?.label ?: ""}"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = when {
                        ship?.deployedAt != null -> colors.success
                        ship?.deployJob?.status?.isRed == true || ship?.buildJob?.status?.isRed == true -> colors.danger
                        else -> colors.textTertiary
                    },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = first.ref + (first.sha.takeIf { it.isNotBlank() }?.let { " · ${it.take(8)}" } ?: ""),
                style = MonoText.small,
                color = colors.textTertiary,
                modifier = Modifier.weight(1f),
            )
            when {
                trackedId != null -> LinkButton(text = "Tracked · open", onClick = onOpenTracked)
                importing -> SecondaryButton(text = "Reading logs…", onClick = {}, enabled = false)
                else -> PrimaryButton(text = "Track ${shipped.version}", onClick = onTrack)
            }
        }
    }
}
