package com.faminati.app.data.remote

import com.google.firebase.FirebaseNetworkException
import com.google.firebase.FirebaseTooManyRequestsException
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthInvalidCredentialsException
import com.google.firebase.auth.FirebaseAuthInvalidUserException
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/**
 * Perfil validado para acceder a Fami Nati.
 */
data class AuthenticatedProfile(
    val uid: String,
    val nombre: String,
    val rol: String,
    val natilleraId: String
)

/**
 * Centraliza el inicio de sesión y la validación del perfil.
 */
class AuthRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {

    fun login(
        email: String,
        password: String,
        onResult: (Result<AuthenticatedProfile>) -> Unit
    ) {
        auth.signInWithEmailAndPassword(email, password)
            .addOnCompleteListener { authTask ->

                if (!authTask.isSuccessful) {
                    val exception = authTask.exception
                    onResult(
                        Result.failure(
                            IllegalStateException(
                                friendlyAuthError(exception)
                            )
                        )
                    )
                    return@addOnCompleteListener
                }

                val firebaseUser = auth.currentUser

                if (firebaseUser == null) {
                    onResult(
                        Result.failure(
                            IllegalStateException(
                                "No se pudo identificar la sesión."
                            )
                        )
                    )
                    return@addOnCompleteListener
                }

                val uid = firebaseUser.uid

                firestore.collection("users")
                    .document(uid)
                    .get()
                    .addOnSuccessListener { document ->

                        // Rechazar cuentas que no tengan perfil en Firestore.
                        if (!document.exists()) {
                            rejectLogin(
                                "La cuenta no tiene un perfil registrado.",
                                onResult
                            )
                            return@addOnSuccessListener
                        }

                        val profileUid = document.getString("uid")
                        val role = document.getString("rol")
                            ?.trim()
                            ?.uppercase()
                            .orEmpty()
                        val active = document.getBoolean("activo") == true
                        val natilleraId = document.getString("natilleraId")
                            ?.trim()
                            .orEmpty()

                        if (profileUid != uid) {
                            rejectLogin(
                                "El perfil no coincide con la cuenta autenticada.",
                                onResult
                            )
                            return@addOnSuccessListener
                        }

                        if (!active) {
                            rejectLogin(
                                "Tu cuenta está inactiva. Contacta al administrador.",
                                onResult
                            )
                            return@addOnSuccessListener
                        }

                        if (role != "ADMIN" && role != "ASOCIADO") {
                            rejectLogin(
                                "Tu cuenta no tiene un rol válido.",
                                onResult
                            )
                            return@addOnSuccessListener
                        }

                        if (natilleraId.isBlank()) {
                            rejectLogin(
                                "El perfil no tiene una natillera asignada.",
                                onResult
                            )
                            return@addOnSuccessListener
                        }

                        val name = document.getString("nombre")
                            ?.trim()
                            .takeUnless { it.isNullOrBlank() }
                            ?: firebaseUser.email
                            ?: "Usuario"

                        onResult(
                            Result.success(
                                AuthenticatedProfile(
                                    uid = uid,
                                    nombre = name,
                                    rol = role,
                                    natilleraId = natilleraId
                                )
                            )
                        )
                    }
                    .addOnFailureListener { exception ->
                        auth.signOut()

                        val message = when (
                            (exception as? FirebaseFirestoreException)?.code
                        ) {
                            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                                "Firebase no permite consultar el perfil. Revisa las reglas de Firestore."
                            else ->
                                "No se pudo consultar el perfil. Comprueba tu conexión e inténtalo de nuevo."
                        }

                        onResult(Result.failure(IllegalStateException(message)))
                    }
            }
    }

    /**
     * Cierra la sesión actual.
     */
    fun signOut() {
        auth.signOut()
    }

    private fun rejectLogin(
        message: String,
        onResult: (Result<AuthenticatedProfile>) -> Unit
    ) {
        // Una cuenta sin perfil válido no debe conservar la sesión.
        auth.signOut()
        onResult(Result.failure(IllegalStateException(message)))
    }

    private fun friendlyAuthError(exception: Exception?): String {
        return when (exception) {
            is FirebaseAuthInvalidUserException,
            is FirebaseAuthInvalidCredentialsException ->
                "Correo electrónico o contraseña incorrectos."

            is FirebaseTooManyRequestsException ->
                "Hay demasiados intentos. Espera un momento y vuelve a intentarlo."

            is FirebaseNetworkException ->
                "No hay conexión. Comprueba tu internet e inténtalo de nuevo."

            else ->
                "No se pudo iniciar sesión. Comprueba tus datos e inténtalo de nuevo."
        }
    }
}
