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
import kz.kbtu.releaseflow.domain.model.AuthState
import kz.kbtu.releaseflow.domain.model.UserProfile
import kz.kbtu.releaseflow.ui.UiMessage

data class ProfileUiState(
    val user: UserProfile? = null,          // null while loading or after sign-out
    val signedOut: Boolean = false,
    val refreshing: Boolean = false,
    val nameDraft: String = "",
    val editingName: Boolean = false,
    val saving: Boolean = false,
    val error: String? = null,
    val message: UiMessage? = null,
    val lastRefreshAt: Long? = null,
)

/**
 * The account screen. The profile shown is whatever the provider reports; "Refresh" reloads it
 * from the server (so a verification done in the mailbox, or a name changed on another device,
 * shows up), the name can be edited, a verification e-mail re-sent, and the session ended.
 */
class ProfileViewModel(private val auth: AuthRepository) : ViewModel() {

    private val _uiState = MutableStateFlow(ProfileUiState())
    val uiState: StateFlow<ProfileUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            auth.state.collect { state ->
                _uiState.update {
                    when (state) {
                        is AuthState.SignedIn -> it.copy(user = state.user, nameDraft = if (it.editingName) it.nameDraft else state.user.displayName.orEmpty())
                        AuthState.Guest -> it.copy(user = null, signedOut = true)
                        AuthState.Loading -> it
                    }
                }
            }
        }
        refresh()
    }

    /** Asks the server for the current account data. */
    fun refresh() {
        if (_uiState.value.refreshing) return
        _uiState.update { it.copy(refreshing = true, error = null) }
        viewModelScope.launch {
            try {
                val user = auth.reload()
                _uiState.update { it.copy(user = user, refreshing = false, lastRefreshAt = System.currentTimeMillis()) }
            } catch (e: AuthException) {
                _uiState.update { it.copy(refreshing = false, error = e.message) }
            }
        }
    }

    fun startEditingName() = _uiState.update { it.copy(editingName = true, nameDraft = it.user?.displayName.orEmpty()) }
    fun cancelEditingName() = _uiState.update { it.copy(editingName = false) }
    fun onNameDraftChange(value: String) = _uiState.update { it.copy(nameDraft = value, error = null) }

    fun saveName() {
        val name = _uiState.value.nameDraft
        _uiState.update { it.copy(saving = true, error = null) }
        viewModelScope.launch {
            try {
                val user = auth.updateDisplayName(name)
                _uiState.update { it.copy(user = user, saving = false, editingName = false, message = UiMessage(System.nanoTime(), "Name saved")) }
            } catch (e: AuthException) {
                _uiState.update { it.copy(saving = false, error = e.message) }
            }
        }
    }

    fun sendVerification() = viewModelScope.launch {
        try {
            auth.sendEmailVerification()
            _uiState.update { it.copy(message = UiMessage(System.nanoTime(), "Verification e-mail sent — check the mailbox, then Refresh")) }
        } catch (e: AuthException) {
            _uiState.update { it.copy(error = e.message) }
        }
    }

    fun signOut() = viewModelScope.launch {
        auth.signOut()
        _uiState.update { it.copy(signedOut = true, user = null) }
    }

    fun onMessageShown(id: Long) = _uiState.update { if (it.message?.id == id) it.copy(message = null) else it }
}
