package kz.kbtu.releaseflow.ui.screens

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kz.kbtu.releaseflow.data.auth.AuthException
import kz.kbtu.releaseflow.data.auth.AuthRepository

/** The sign-in / sign-up form: fields, validation, one request in flight at a time, the error to show. */
data class AuthUiState(
    val name: String = "",
    val email: String = "",
    val password: String = "",
    val confirm: String = "",
    val loading: Boolean = false,
    val error: String? = null,
    val info: String? = null,          // "Reset e-mail sent" and similar
    val done: Boolean = false,         // signed in: the screen navigates away
    val configured: Boolean = true,
) {
    val emailError: String?
        get() = if (email.isNotBlank() && !email.trim().matches(Regex("""[^@\s]+@[^@\s]+\.[^@\s]+"""))) "Enter a valid e-mail" else null

    val passwordError: String?
        get() = if (password.isNotEmpty() && password.length < 6) "At least 6 characters" else null

    val confirmError: String?
        get() = if (confirm.isNotEmpty() && confirm != password) "Passwords do not match" else null

    val nameError: String?
        get() = if (name.isNotEmpty() && name.trim().length < 2) "At least 2 characters" else null

    val canSignIn: Boolean
        get() = configured && !loading && email.isNotBlank() && password.isNotEmpty() && emailError == null

    val canSignUp: Boolean
        get() = canSignIn && confirm == password && passwordError == null && name.trim().length >= 2
}

/**
 * Sign-in and sign-up share one ViewModel class (each screen gets its own instance). The
 * form state lives here so a rotation mid-request keeps the fields and the spinner; auth
 * errors arrive as [AuthException] with a message that is shown as is.
 */
class AuthViewModel(private val auth: AuthRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(AuthUiState(configured = auth.isConfigured))
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    fun onNameChange(value: String) = _uiState.update { it.copy(name = value, error = null) }
    fun onEmailChange(value: String) = _uiState.update { it.copy(email = value, error = null, info = null) }
    fun onPasswordChange(value: String) = _uiState.update { it.copy(password = value, error = null) }
    fun onConfirmChange(value: String) = _uiState.update { it.copy(confirm = value, error = null) }

    fun signIn() = run("Signed in") { auth.signIn(_uiState.value.email, _uiState.value.password) }

    fun signUp() = run("Account created") {
        val state = _uiState.value
        auth.signUp(state.email, state.password, state.name)
    }

    /** Sends the provider's password-reset e-mail; stays on the screen. */
    fun resetPassword() {
        val email = _uiState.value.email
        viewModelScope.launch {
            try {
                auth.sendPasswordReset(email)
                _uiState.update { it.copy(info = "Password-reset e-mail sent to ${email.trim()}", error = null) }
            } catch (e: AuthException) {
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    private fun run(success: String, block: suspend () -> Unit) {
        if (_uiState.value.loading) return
        _uiState.update { it.copy(loading = true, error = null, info = null) }
        viewModelScope.launch {
            try {
                block()
                _uiState.update { it.copy(loading = false, done = true, info = success) }
            } catch (e: AuthException) {
                _uiState.update { it.copy(loading = false, error = e.message) }
            }
        }
    }
}
