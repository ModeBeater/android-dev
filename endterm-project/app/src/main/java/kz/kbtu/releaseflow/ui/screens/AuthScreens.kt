package kz.kbtu.releaseflow.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import kz.kbtu.releaseflow.ui.AppViewModelProvider
import kz.kbtu.releaseflow.ui.components.AppTextField
import kz.kbtu.releaseflow.ui.components.FlatCard
import kz.kbtu.releaseflow.ui.components.LinkButton
import kz.kbtu.releaseflow.ui.components.PagePadding
import kz.kbtu.releaseflow.ui.components.PrimaryButton
import kz.kbtu.releaseflow.ui.components.SecondaryButton
import kz.kbtu.releaseflow.ui.theme.ReleaseFlowTheme

/**
 * Sign in with e-mail and password. Validation as you type, one request at a time (spinner,
 * disabled button), the provider's error as a readable line, password reset, and a way to
 * stay a guest — the whole read-only app works without an account.
 */
@Composable
fun SignInScreen(
    onSignedIn: () -> Unit,
    onCreateAccount: () -> Unit,
    onContinueAsGuest: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AuthViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val colors = ReleaseFlowTheme.colors
    val ui by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(ui.done) { if (ui.done) onSignedIn() }

    AuthScaffold(
        modifier = modifier,
        title = "Welcome back",
        subtitle = "Sign in to manage releases, start builds on CI and keep the background sync running.",
    ) {
        if (!ui.configured) NotConfiguredNote()
        AppTextField(
            value = ui.email,
            onValueChange = viewModel::onEmailChange,
            label = "E-mail",
            isError = ui.emailError != null,
            supportingText = ui.emailError,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            enabled = !ui.loading,
        )
        Spacer(modifier = Modifier.height(4.dp))
        PasswordField(value = ui.password, onValueChange = viewModel::onPasswordChange, label = "Password", enabled = !ui.loading)
        AuthFeedback(error = ui.error, info = ui.info)
        Spacer(modifier = Modifier.height(8.dp))
        PrimaryButton(
            text = if (ui.loading) "Signing in…" else "Sign in",
            onClick = viewModel::signIn,
            enabled = ui.canSignIn,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            LinkButton(text = "Forgot password?", onClick = viewModel::resetPassword, enabled = ui.email.isNotBlank() && ui.configured)
            LinkButton(text = "Create account", onClick = onCreateAccount)
        }
        Spacer(modifier = Modifier.height(16.dp))
        SecondaryButton(text = "Continue as guest", onClick = onContinueAsGuest, modifier = Modifier.fillMaxWidth())
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = "Guests can browse apps, releases, history and statistics and use the public App Store and GitHub lookups.",
            style = MaterialTheme.typography.bodySmall,
            color = colors.textTertiary,
        )
    }
}

/** Create an account: name, e-mail, password twice. Signs the user in right away. */
@Composable
fun SignUpScreen(
    onSignedUp: () -> Unit,
    onHaveAccount: () -> Unit,
    modifier: Modifier = Modifier,
    viewModel: AuthViewModel = viewModel(factory = AppViewModelProvider.Factory),
) {
    val ui by viewModel.uiState.collectAsStateWithLifecycle()

    LaunchedEffect(ui.done) { if (ui.done) onSignedUp() }

    AuthScaffold(
        modifier = modifier,
        title = "Create account",
        subtitle = "Your name is shown in the release history next to what you did.",
    ) {
        if (!ui.configured) NotConfiguredNote()
        AppTextField(
            value = ui.name,
            onValueChange = viewModel::onNameChange,
            label = "Name",
            isError = ui.nameError != null,
            supportingText = ui.nameError,
            enabled = !ui.loading,
        )
        Spacer(modifier = Modifier.height(4.dp))
        AppTextField(
            value = ui.email,
            onValueChange = viewModel::onEmailChange,
            label = "E-mail",
            isError = ui.emailError != null,
            supportingText = ui.emailError,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            enabled = !ui.loading,
        )
        Spacer(modifier = Modifier.height(4.dp))
        PasswordField(
            value = ui.password,
            onValueChange = viewModel::onPasswordChange,
            label = "Password",
            error = ui.passwordError,
            supportingText = "At least 6 characters",
            enabled = !ui.loading,
        )
        Spacer(modifier = Modifier.height(4.dp))
        PasswordField(
            value = ui.confirm,
            onValueChange = viewModel::onConfirmChange,
            label = "Repeat password",
            error = ui.confirmError,
            enabled = !ui.loading,
        )
        AuthFeedback(error = ui.error, info = ui.info)
        Spacer(modifier = Modifier.height(8.dp))
        PrimaryButton(
            text = if (ui.loading) "Creating…" else "Create account",
            onClick = viewModel::signUp,
            enabled = ui.canSignUp,
            modifier = Modifier.fillMaxWidth(),
        )
        LinkButton(text = "I already have an account", onClick = onHaveAccount)
    }
}

// ---- pieces shared by both forms ---------------------------------------------------------

@Composable
private fun AuthScaffold(modifier: Modifier, title: String, subtitle: String, content: @Composable () -> Unit) {
    val colors = ReleaseFlowTheme.colors
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = PagePadding)
            .imePadding(),
    ) {
        Spacer(modifier = Modifier.height(24.dp))
        Text(text = title, style = MaterialTheme.typography.headlineSmall, color = colors.textPrimary)
        Spacer(modifier = Modifier.height(6.dp))
        Text(text = subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
        Spacer(modifier = Modifier.height(20.dp))
        FlatCard { content() }
        Spacer(modifier = Modifier.height(24.dp))
    }
}

@Composable
private fun PasswordField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    enabled: Boolean,
    error: String? = null,
    supportingText: String? = null,
) {
    var visible by rememberSaveable { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppTextField(
            value = value,
            onValueChange = onValueChange,
            label = label,
            isError = error != null,
            supportingText = error ?: supportingText,
            enabled = enabled,
            visualTransformation = if (visible) VisualTransformation.None else PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(4.dp))
        LinkButton(text = if (visible) "Hide" else "Show", onClick = { visible = !visible })
    }
}

/** The provider's answer: an error in red, a confirmation in green. */
@Composable
private fun AuthFeedback(error: String?, info: String?) {
    val colors = ReleaseFlowTheme.colors
    val text = error ?: info ?: return
    Spacer(modifier = Modifier.height(6.dp))
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = if (error != null) colors.danger else colors.success)
}

@Composable
private fun NotConfiguredNote() {
    val colors = ReleaseFlowTheme.colors
    Text(
        text = "Sign-in is not configured in this build: app/google-services.json is missing (see README). The app works as a guest.",
        style = MaterialTheme.typography.bodySmall,
        color = colors.warning,
    )
    Spacer(modifier = Modifier.height(10.dp))
}

/** Small inline spinner used by the profile screen while the account is reloaded. */
@Composable
internal fun InlineSpinner() {
    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = ReleaseFlowTheme.colors.accent)
}
