package kz.kbtu.releaseflow.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kz.kbtu.releaseflow.domain.model.CiBranch
import kz.kbtu.releaseflow.domain.model.Platform
import kz.kbtu.releaseflow.domain.util.ageText
import kz.kbtu.releaseflow.ui.BranchListState
import kz.kbtu.releaseflow.ui.theme.MonoText
import kz.kbtu.releaseflow.ui.theme.ReleaseFlowTheme

/** House-styled AlertDialog: flat surface, radius 24, accent text buttons. */
@Composable
private fun AppDialog(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colors = ReleaseFlowTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary) },
        text = content,
        confirmButton = { LinkButton(text = confirmLabel, onClick = onConfirm, enabled = confirmEnabled) },
        dismissButton = { LinkButton(text = "Cancel", onClick = onDismiss) },
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = colors.surface,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
    )
}

/**
 * Dialog with one text field and validation. `validate` returns an error or `null`;
 * the typed text is `rememberSaveable`, so rotation keeps it.
 */
@Composable
fun TextInputDialog(
    title: String,
    label: String,
    confirmLabel: String,
    validate: (String) -> String?,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
    initialValue: String = "",
    supportingText: String? = null,
) {
    var text by rememberSaveable { mutableStateOf(initialValue) }
    val error = validate(text)
    val showError = error != null && text.isNotEmpty()

    AppDialog(title = title, onDismiss = onDismiss, confirmLabel = confirmLabel, onConfirm = { onConfirm(text) }, confirmEnabled = error == null) {
        AppTextField(
            value = text,
            onValueChange = { text = it },
            label = label,
            isError = showError,
            supportingText = if (showError) error else supportingText,
            containerColor = ReleaseFlowTheme.colors.surfaceSunken,
        )
    }
}

/** Yes/no question for a destructive action; the confirm button reads in the danger colour. */
@Composable
fun ConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = ReleaseFlowTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title, style = MaterialTheme.typography.titleMedium, color = colors.textPrimary) },
        text = { Text(text = text, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary) },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = colors.danger),
            ) { Text(text = confirmLabel, style = MaterialTheme.typography.labelMedium) }
        },
        dismissButton = { LinkButton(text = "Cancel", onClick = onDismiss) },
        shape = MaterialTheme.shapes.extraLarge,
        containerColor = colors.surface,
        titleContentColor = colors.textPrimary,
        textContentColor = colors.textSecondary,
    )
}

/** Slider from the current percentage up to 100; 100 % means "go fully live". */
@Composable
fun RolloutDialog(
    currentPercent: Int,
    onConfirm: (Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = ReleaseFlowTheme.colors
    var value by rememberSaveable { mutableStateOf(minOf(currentPercent + 10, 100).toFloat()) }
    val target = value.toInt()

    AppDialog(
        title = "Staged rollout",
        onDismiss = onDismiss,
        confirmLabel = if (target == 100) "Go live" else "Apply",
        onConfirm = { onConfirm(target) },
    ) {
        Column {
            Text(
                text = "Currently $currentPercent % of users. Move to $target %" +
                    (if (target == 100) " — this makes the release live for everyone." else "."),
                style = MaterialTheme.typography.bodyMedium,
                color = colors.textSecondary,
            )
            Spacer(modifier = Modifier.height(8.dp))
            Slider(
                value = value,
                onValueChange = { value = it },
                valueRange = (currentPercent + 1).toFloat()..100f,
                modifier = Modifier.fillMaxWidth(),
                colors = SliderDefaults.colors(
                    thumbColor = colors.accent,
                    activeTrackColor = colors.accent,
                    inactiveTrackColor = colors.surfaceSunken,
                ),
            )
        }
    }
}

/**
 * "Start build" for an app linked to a GitLab project: pick one of the recently changed
 * branches (newest commit first, loaded from GitLab) or type any ref, and choose whether to
 * start a new pipeline (trigger token / `api` scope) or attach the track to the branch's latest one.
 */
@Composable
fun StartBuildDialog(
    platform: Platform,
    project: String,
    defaultRef: String,
    canTrigger: Boolean,
    branches: BranchListState,
    onRetryBranches: () -> Unit,
    onConfirm: (ref: String, trigger: Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val colors = ReleaseFlowTheme.colors
    var ref by rememberSaveable { mutableStateOf(defaultRef) }
    var trigger by rememberSaveable { mutableStateOf(canTrigger) }
    var preselected by rememberSaveable { mutableStateOf(defaultRef.isNotBlank()) }

    val loaded = (branches as? BranchListState.Loaded)?.takeIf { it.project == project }?.branches.orEmpty()
    // No default branch configured: propose the newest branch on which the pipeline actually builds.
    LaunchedEffect(loaded) {
        if (!preselected && loaded.isNotEmpty()) {
            ref = (loaded.firstOrNull { it.buildsRun } ?: loaded.first()).name
            preselected = true
        }
    }
    val query = ref.trim()
    val shown = loaded
        .filter { query.isEmpty() || it.name == query || it.name.contains(query, ignoreCase = true) }
        .take(10)

    AppDialog(
        title = "Build ${platform.label} on GitLab",
        onDismiss = onDismiss,
        confirmLabel = if (trigger) "Run pipeline" else "Attach",
        onConfirm = { onConfirm(query, trigger) },
        confirmEnabled = query.isNotEmpty(),
    ) {
        Column {
            Text(text = project, style = MonoText.small, color = colors.textSecondary)
            Spacer(modifier = Modifier.height(10.dp))
            AppTextField(
                value = ref,
                onValueChange = { ref = it },
                label = "Branch or tag",
                placeholder = "type to search",
                textStyle = MonoText.medium,
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(text = "Recent branches", style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
            Spacer(modifier = Modifier.height(4.dp))
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 220.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                when (branches) {
                    is BranchListState.Loading, BranchListState.Idle -> Row(
                        modifier = Modifier.padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = colors.accent)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(text = "Loading branches…", style = MaterialTheme.typography.bodySmall, color = colors.textTertiary)
                    }
                    is BranchListState.Error -> Column(modifier = Modifier.padding(vertical = 4.dp)) {
                        Text(text = branches.message, style = MaterialTheme.typography.bodySmall, color = colors.danger)
                        LinkButton(text = "Retry", onClick = onRetryBranches)
                    }
                    is BranchListState.Loaded -> {
                        if (shown.isEmpty()) {
                            Text(
                                text = if (loaded.isEmpty()) "No branches found" else "No branch matches — the typed name is used as is",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textTertiary,
                                modifier = Modifier.padding(vertical = 8.dp),
                            )
                        }
                        shown.forEach { branch -> BranchRow(branch = branch, selected = branch.name == query, onClick = { ref = branch.name }) }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            SegmentedPills(
                options = listOf(true, false),
                selected = trigger,
                label = { if (it) "New pipeline" else "Latest pipeline" },
                onSelect = { trigger = it },
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (trigger) {
                    if (canTrigger) "Starts a pipeline with the trigger token; the build job is manual — run it from the pipeline screen."
                    else "No trigger token: the personal token must have the api scope."
                } else {
                    "Links this track to the newest pipeline on the branch and follows its jobs."
                },
                style = MaterialTheme.typography.bodySmall,
                color = colors.textTertiary,
            )
        }
    }
}

/** One branch: name, age of its last commit and the commit title; dimmed when the pipeline has no build jobs there. */
@Composable
private fun BranchRow(branch: CiBranch, selected: Boolean, onClick: () -> Unit) {
    val colors = ReleaseFlowTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.small)
            .background(if (selected) colors.tint(colors.accent) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = branch.name,
                style = MonoText.medium,
                color = if (branch.buildsRun) colors.textPrimary else colors.textTertiary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (branch.isDefault) {
                Spacer(modifier = Modifier.width(6.dp))
                AppPill(label = "default", color = colors.textSecondary, dense = true)
            }
        }
        Text(
            text = listOfNotNull(
                branch.lastCommitAt?.let { "${it.ageText()} ago" },
                branch.lastCommitTitle,
                if (!branch.buildsRun) "no build jobs on this branch" else null,
            ).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Choose which platform a new checklist item applies to. */
@Composable
fun PlatformPicker(
    selected: Platform?,
    onSelect: (Platform?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val options: List<Platform?> = listOf(null, Platform.IOS, Platform.ANDROID)
    SegmentedPills(
        options = options,
        selected = selected,
        label = { it?.label ?: "Both" },
        onSelect = onSelect,
        modifier = modifier,
    )
}
