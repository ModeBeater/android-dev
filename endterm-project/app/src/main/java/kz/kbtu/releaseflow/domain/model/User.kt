package kz.kbtu.releaseflow.domain.model

/** The account as the authentication provider reports it — what the Profile screen shows. */
data class UserProfile(
    val uid: String,
    val email: String,
    val displayName: String?,
    val photoUrl: String?,
    val emailVerified: Boolean,
    val createdAt: Long?,
    val lastSignInAt: Long?,
    val providers: List<String>,
) {
    /** What the history and the UI call this person: the name when set, the e-mail otherwise. */
    val label: String
        get() = displayName ?: email

    val monogram: String
        get() = label.split(" ", "@", ".").filter { it.isNotBlank() }.take(2).joinToString("") { it.first().uppercase() }
}

/**
 * The two roles of the app. A guest can read everything that is already on the device and use
 * the public APIs; managing releases, the CI integration and the background sync need an account.
 */
sealed interface AuthState {
    data object Loading : AuthState
    data object Guest : AuthState
    data class SignedIn(val user: UserProfile) : AuthState

    val isSignedIn: Boolean
        get() = this is SignedIn

    val profile: UserProfile?
        get() = (this as? SignedIn)?.user
}
