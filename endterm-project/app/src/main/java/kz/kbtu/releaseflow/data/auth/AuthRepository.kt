package kz.kbtu.releaseflow.data.auth

import android.content.Context
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.auth.FirebaseAuthWeakPasswordException
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.userProfileChangeRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kz.kbtu.releaseflow.domain.model.AuthState
import kz.kbtu.releaseflow.domain.model.UserProfile

/** Thrown by [AuthRepository] with a message the screen can show as is. */
class AuthException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * Who is using the app. The interface hides Firebase from the rest of the code: ViewModels see
 * [AuthState] and a handful of suspend calls, and a fake can replace it in tests. Sessions are
 * persisted by the provider, so [state] is `SignedIn` again after a restart without any work here.
 */
interface AuthRepository {
    /** Sign-in is only possible when the provider is configured (`google-services.json` present). */
    val isConfigured: Boolean

    /** Current session; emits on every sign-in / sign-out and on profile reloads. */
    val state: Flow<AuthState>

    /** The signed-in user right now, or null for a guest (one-shot, for the data layer). */
    fun currentUser(): UserProfile?

    suspend fun signUp(email: String, password: String, displayName: String): UserProfile
    suspend fun signIn(email: String, password: String): UserProfile
    suspend fun signOut()

    /** Fetches the account from the server again (display name, verification, timestamps). */
    suspend fun reload(): UserProfile

    suspend fun updateDisplayName(name: String): UserProfile
    suspend fun sendEmailVerification()
    suspend fun sendPasswordReset(email: String)
}

/**
 * Firebase Authentication (email + password). All calls are `Task`s turned into suspend
 * functions with `await()`; every Firebase exception becomes an [AuthException] with a
 * readable reason (wrong password, unknown e-mail, e-mail already used, weak password, no
 * network, too many attempts).
 */
class FirebaseAuthRepository(context: Context) : AuthRepository {

    private val auth: FirebaseAuth? = if (FirebaseApp.getApps(context.applicationContext).isEmpty()) null else FirebaseAuth.getInstance()

    override val isConfigured: Boolean
        get() = auth != null

    /** Profile reloads do not fire the auth-state listener, so they are pushed through here. */
    private val reloaded = MutableStateFlow(0)

    override val state: Flow<AuthState> = callbackFlow {
        val firebase = auth
        if (firebase == null) {
            trySend(AuthState.Guest)
            awaitClose { }
            return@callbackFlow
        }
        val listener = FirebaseAuth.AuthStateListener { trySend(it.currentUser.toState()) }
        firebase.addAuthStateListener(listener)
        val job = launch(Dispatchers.Unconfined) {
            reloaded.collect { if (it > 0) trySend(firebase.currentUser.toState()) }
        }
        awaitClose {
            job.cancel()
            firebase.removeAuthStateListener(listener)
        }
    }

    override fun currentUser(): UserProfile? = auth?.currentUser?.toProfile()

    override suspend fun signUp(email: String, password: String, displayName: String): UserProfile = call {
        val firebase = requireAuth()
        val result = firebase.createUserWithEmailAndPassword(email.trim(), password).await()
        val user = requireNotNull(result.user) { "Sign-up did not return a user" }
        if (displayName.isNotBlank()) {
            user.updateProfile(userProfileChangeRequest { this.displayName = displayName.trim() }).await()
        }
        runCatching { user.sendEmailVerification().await() }      // nice to have; never blocks sign-up
        user.reload().await()
        reloaded.value++
        user.toProfile()
    }

    override suspend fun signIn(email: String, password: String): UserProfile = call {
        val result = requireAuth().signInWithEmailAndPassword(email.trim(), password).await()
        requireNotNull(result.user) { "Sign-in did not return a user" }.toProfile()
    }

    override suspend fun signOut() {
        auth?.signOut()
    }

    override suspend fun reload(): UserProfile = call {
        val user = requireSignedIn()
        user.reload().await()
        reloaded.value++
        requireSignedIn().toProfile()
    }

    override suspend fun updateDisplayName(name: String): UserProfile = call {
        require(name.trim().length >= 2) { "Name must have at least 2 characters" }
        val user = requireSignedIn()
        user.updateProfile(userProfileChangeRequest { displayName = name.trim() }).await()
        user.reload().await()
        reloaded.value++
        user.toProfile()
    }

    override suspend fun sendEmailVerification() = call { requireSignedIn().sendEmailVerification().await(); Unit }

    override suspend fun sendPasswordReset(email: String) = call {
        require(email.isNotBlank()) { "Enter your e-mail first" }
        requireAuth().sendPasswordResetEmail(email.trim()).await()
        Unit
    }

    private fun requireAuth(): FirebaseAuth = auth ?: throw AuthException("Sign-in is not configured: add google-services.json to the app module")

    private fun requireSignedIn(): FirebaseUser = requireAuth().currentUser ?: throw AuthException("You are signed out")

    /** Firebase's exception zoo → one readable message. */
    private inline fun <T> call(block: () -> T): T = try {
        block()
    } catch (e: AuthException) {
        throw e
    } catch (e: IllegalArgumentException) {
        throw AuthException(e.message ?: "Invalid input", e)
    } catch (e: FirebaseAuthWeakPasswordException) {
        throw AuthException("Password is too weak — use at least 6 characters", e)
    } catch (e: FirebaseAuthUserCollisionException) {
        throw AuthException("An account with this e-mail already exists — sign in instead", e)
    } catch (e: FirebaseAuthInvalidUserException) {
        throw AuthException("No account with this e-mail (or it was disabled)", e)
    } catch (e: FirebaseAuthInvalidCredentialsException) {
        throw AuthException("Wrong e-mail or password", e)
    } catch (e: FirebaseNetworkException) {
        throw AuthException("No connection to the authentication server — check the network", e)
    } catch (e: FirebaseTooManyRequestsException) {
        throw AuthException("Too many attempts — try again later", e)
    } catch (e: FirebaseAuthException) {
        throw AuthException("Authentication failed (${e.errorCode})", e)
    }
}

private fun FirebaseUser?.toState(): AuthState = this?.let { AuthState.SignedIn(it.toProfile()) } ?: AuthState.Guest

private fun FirebaseUser.toProfile() = UserProfile(
    uid = uid,
    email = email ?: "",
    displayName = displayName?.takeIf { it.isNotBlank() },
    photoUrl = photoUrl?.toString(),
    emailVerified = isEmailVerified,
    createdAt = metadata?.creationTimestamp,
    lastSignInAt = metadata?.lastSignInTimestamp,
    providers = providerData.map { it.providerId }.filter { it != "firebase" },
)
