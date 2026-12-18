package com.example.apkinspector.data

import android.content.Context
import com.example.apkinspector.model.AuthUser
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.tasks.await

interface AuthRepository {
    /** False until app/google-services.json has been added (see README). */
    val isConfigured: Boolean

    /** Emits the signed-in user, or null, every time the auth state changes. */
    fun observeUser(): Flow<AuthUser?>

    fun currentUser(): AuthUser?
    suspend fun signIn(email: String, password: String)
    suspend fun register(email: String, password: String)
    fun signOut()
}

class FirebaseAuthRepository(context: Context) : AuthRepository {

    override val isConfigured: Boolean =
        FirebaseApp.getApps(context).isNotEmpty()

    // FirebaseAuth.getInstance() throws if Firebase was never initialized.
    private val auth: FirebaseAuth? by lazy {
        if (isConfigured) FirebaseAuth.getInstance() else null
    }

    private fun requireAuth(): FirebaseAuth =
        auth ?: error("Firebase is not configured. Add app/google-services.json.")

    /**
     * Adapts Firebase's AuthStateListener callback into a Flow
     * ("Auth state can change; observe it rather than relying on one initial check").
     */
    override fun observeUser(): Flow<AuthUser?> {
        val firebaseAuth = auth ?: return flowOf(null)

        return callbackFlow {
            val listener = FirebaseAuth.AuthStateListener { current ->
                trySend(current.currentUser?.let { AuthUser(it.uid, it.email) })
            }
            firebaseAuth.addAuthStateListener(listener)
            awaitClose { firebaseAuth.removeAuthStateListener(listener) }
        }
    }

    override fun currentUser(): AuthUser? =
        auth?.currentUser?.let { AuthUser(it.uid, it.email) }

    // await() suspends until the Firebase Task finishes, instead of
    // nesting addOnSuccessListener / addOnFailureListener callbacks.
    override suspend fun signIn(email: String, password: String) {
        requireAuth().signInWithEmailAndPassword(email, password).await()
    }

    override suspend fun register(email: String, password: String) {
        requireAuth().createUserWithEmailAndPassword(email, password).await()
    }

    override fun signOut() {
        auth?.signOut()
    }
}
