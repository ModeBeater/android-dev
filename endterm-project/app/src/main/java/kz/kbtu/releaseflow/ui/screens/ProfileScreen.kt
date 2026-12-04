package kz.kbtu.releaseflow.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kz.kbtu.releaseflow.domain.util.dateTimeText
import kz.kbtu.releaseflow.domain.util.timeText
import kz.kbtu.releaseflow.ui.AppViewModelProvider
import kz.kbtu.releaseflow.ui.components.AppMonogram
import kz.kbtu.releaseflow.ui.components.AppPill
import kz.kbtu.releaseflow.ui.components.AppTextField
import kz.kbtu.releaseflow.ui.components.ConfirmDialog
import kz.kbtu.releaseflow.ui.components.DangerButton
import kz.kbtu.releaseflow.ui.components.EmptyState
import kz.kbtu.releaseflow.ui.components.FlatCard
import kz.kbtu.releaseflow.ui.components.Hairline
import kz.kbtu.releaseflow.ui.components.KeyValueRow
import kz.kbtu.releaseflow.ui.components.LinkButton
import kz.kbtu.releaseflow.ui.components.PageListPadding
import kz.kbtu.releaseflow.ui.components.PrimaryButton
import kz.kbtu.releaseflow.ui.components.SecondaryButton
import kz.kbtu.releaseflow.ui.components.SectionHeader
import kz.kbtu.releaseflow.ui.theme.MonoText
import kz.kbtu.releaseflow.ui.theme.ReleaseFlowTheme

/**
 * The account, as the authentication server reports it: name (editable), e-mail and its
 * verification state, provider, user id, when the account was created and last signed in.
 * "Refresh" asks the server again; "Sign out" ends the session (the app stays usable as a guest).
 */
@Composable
fun ProfileScreen(
    onSignedOut: () -> Unit,
    onShowMessage: suspend (String) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ProfileViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val colors = ReleaseFlowTheme.colors
    val ui by viewModel.uiState.collectAsStateWithLifecycle()
    var showSignOut by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(ui.signedOut) { if (ui.signedOut) onSignedOut() }
    LaunchedEffect(ui.message?.id) {
        val message = ui.message ?: return@LaunchedEffect
        try {
            onShowMessage(message.text)
        } finally {
            viewModel.onMessageShown(message.id)
        }
    }

    val user = ui.user
    if (user == null) {
        EmptyState(icon = Icons.Default.Person, title = "Not signed in", subtitle = "Sign in from the Settings tab to see your account.", modifier = modifier)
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
                    AppMonogram(monogram = user.monogram, large = true)
                    Spacer(modifier = Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = user.displayName ?: "No name yet", style = MaterialTheme.typography.titleLarge, color = colors.textPrimary)
                        Text(text = user.email, style = MonoText.medium, color = colors.textSecondary)
                    }
                    if (ui.refreshing) InlineSpinner()
                }
                Spacer(modifier = Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppPill(
                        label = if (user.emailVerified) "e-mail verified" else "e-mail not verified",
                        color = if (user.emailVerified) colors.success else colors.warning,
                        filled = user.emailVerified,
                    )
                    AppPill(label = "signed in", color = colors.accent)
                }
                if (!user.emailVerified) {
                    LinkButton(text = "Send verification e-mail", onClick = viewModel::sendVerification, modifier = Modifier.padding(top = 4.dp))
                }
                ui.error?.let {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(text = it, style = MaterialTheme.typography.bodySmall, color = colors.danger)
                }
            }
        }

        item {
            SectionHeader(title = "Display name")
            FlatCard {
                if (ui.editingName) {
                    AppTextField(
                        value = ui.nameDraft,
                        onValueChange = viewModel::onNameDraftChange,
                        label = "Name",
                        enabled = !ui.saving,
                        supportingText = "Shown in the release history next to your actions",
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PrimaryButton(
                            text = if (ui.saving) "Saving…" else "Save",
                            onClick = viewModel::saveName,
                            enabled = !ui.saving && ui.nameDraft.trim().length >= 2,
                            modifier = Modifier.weight(1f),
                        )
                        SecondaryButton(text = "Cancel", onClick = viewModel::cancelEditingName, enabled = !ui.saving, modifier = Modifier.weight(1f))
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = user.displayName ?: "Add a name so teammates see who moved a release",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (user.displayName != null) colors.textPrimary else colors.textSecondary,
                            modifier = Modifier.weight(1f),
                        )
                        LinkButton(text = "Edit", onClick = viewModel::startEditingName)
                    }
                }
            }
        }

        item {
            SectionHeader(title = "Account")
            FlatCard(padding = PaddingValues(0.dp)) {
                KeyValueRow(label = "Provider", caption = "how you sign in", value = user.providers.joinToString().ifBlank { "password" }, mono = true, valueColor = colors.textSecondary)
                Hairline()
                KeyValueRow(label = "User id", caption = "assigned by the server", value = user.uid.take(12) + "…", mono = true, valueColor = colors.textSecondary)
                Hairline()
                KeyValueRow(label = "Created", value = user.createdAt?.dateTimeText() ?: "—", mono = true, valueColor = colors.textSecondary)
                Hairline()
                KeyValueRow(label = "Last sign-in", value = user.lastSignInAt?.dateTimeText() ?: "—", mono = true, valueColor = colors.textSecondary)
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = ui.lastRefreshAt?.let { "loaded from the server at ${it.timeText()}" } ?: "loading from the server…",
                    style = MonoText.small,
                    color = colors.textTertiary,
                    modifier = Modifier.weight(1f),
                )
                LinkButton(text = "Refresh", onClick = viewModel::refresh, enabled = !ui.refreshing)
            }
        }

        item {
            SectionHeader(title = "Session")
            FlatCard {
                Text(
                    text = "The session is kept by the authentication provider and survives restarts. Signing out keeps the local data; you continue as a guest.",
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textSecondary,
                )
                Spacer(modifier = Modifier.height(12.dp))
                DangerButton(text = "Sign out", onClick = { showSignOut = true }, modifier = Modifier.fillMaxWidth())
            }
        }
    }

    if (showSignOut) {
        ConfirmDialog(
            title = "Sign out?",
            text = "You will continue as a guest: browsing stays available, managing releases and the CI integration need an account.",
            confirmLabel = "Sign out",
            onConfirm = {
                showSignOut = false
                viewModel.signOut()
            },
            onDismiss = { showSignOut = false },
        )
    }
}
