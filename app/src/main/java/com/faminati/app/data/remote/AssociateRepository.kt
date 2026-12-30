package com.faminati.app.data.remote

import android.content.Context
import com.faminati.app.feature.associates.AssociatePermissionCatalog
import com.faminati.app.feature.associates.AssociateProfile
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseAuthUserCollisionException
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import java.util.Locale
import java.util.UUID

data class AssociateCreationResult(
    val uid: String,
    val nombre: String,
    val email: String,
    val resetEmailSent: Boolean
)

/**
 * Operaciones remotas de los asociados.
 * Firestore Rules valida las operaciones administrativas.
 */
class AssociateRepository(
    private val appContext: Context,
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val primaryAuth: FirebaseAuth = FirebaseAuth.getInstance()
) {

    fun loadAssociates(
        natilleraId: String,
        onResult: (Result<List<AssociateProfile>>) -> Unit
    ) {
        firestore.collection("users")
            .whereEqualTo("natilleraId", natilleraId)
            .get()
            .addOnSuccessListener { snapshot ->
                val associates = snapshot.documents.mapNotNull { document ->
                    val role = document.getString("rol")
                        ?.trim()
                        ?.uppercase()

                    if (role != "ASOCIADO") {
                        return@mapNotNull null
                    }

                    AssociateProfile(
                        uid = document.id,
                        nombre = document.getString("nombre")
                            ?.trim()
                            .takeUnless { it.isNullOrBlank() }
                            ?: "Asociado",
                        activo = document.getBoolean("activo") == true
                    )
                }.sortedBy { it.nombre.lowercase() }

                onResult(Result.success(associates))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(exception))
            }
    }

    /**
     * Devuelve los permisos del asociado, completando los que falten
     * con los valores predeterminados del catálogo.
     */
    fun loadPermissions(
        uid: String,
        onResult: (Result<Map<String, Boolean>>) -> Unit
    ) {
        firestore.collection("users")
            .document(uid)
            .get()
            .addOnSuccessListener { document ->
                if (!document.exists() ||
                    document.getString("rol") != "ASOCIADO"
                ) {
                    onResult(
                        Result.failure(
                            IllegalStateException(
                                "No se encontró un perfil de asociado válido."
                            )
                        )
                    )
                    return@addOnSuccessListener
                }

                val raw = document.get("permisos") as? Map<*, *>
                val values = raw?.entries
                    ?.mapNotNull { entry ->
                        val key = entry.key as? String
                        if (key != null) key to entry.value else null
                    }
                    ?.toMap()

                onResult(
                    Result.success(
                        AssociatePermissionCatalog.normalize(values)
                    )
                )
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(exception))
            }
    }

    /**
     * Guarda únicamente el mapa de permisos del asociado.
     * Las reglas de Firestore exigen un administrador activo
     * y validan las diez claves y sus valores booleanos.
     */
    fun updatePermissions(
        uid: String,
        permissions: Map<String, Boolean>,
        onResult: (Result<Unit>) -> Unit
    ) {
        val normalized = AssociatePermissionCatalog.normalize(permissions)

        firestore.collection("users")
            .document(uid)
            .update("permisos", normalized)
            .addOnSuccessListener {
                onResult(Result.success(Unit))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(exception))
            }
    }

    /**
     * Crea una cuenta secundaria para evitar cerrar la sesión
     * administrativa y registra su perfil en la natillera.
     */
    fun createAssociate(
        nameInput: String,
        emailInput: String,
        natilleraId: String,
        onResult: (Result<AssociateCreationResult>) -> Unit
    ) {
        val name = nameInput.trim()
        val email = emailInput.trim().lowercase(Locale.ROOT)
        val adminUid = primaryAuth.currentUser?.uid

        if (adminUid.isNullOrBlank()) {
            onResult(
                Result.failure(
                    IllegalStateException(
                        "Debes iniciar sesión como administrador."
                    )
                )
            )
            return
        }

        if (name.length !in 2..100) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "El nombre debe tener entre 2 y 100 caracteres."
                    )
                )
            )
            return
        }

        if (natilleraId.isBlank()) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "No hay una natillera asignada."
                    )
                )
            )
            return
        }

        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "Escribe un correo electrónico válido."
                    )
                )
            )
            return
        }

        val secondaryAuth = try {
            getSecondaryAuth()
        } catch (_: Exception) {
            onResult(
                Result.failure(
                    IllegalStateException(
                        "No se pudo preparar el registro de asociados."
                    )
                )
            )
            return
        }

        // La contraseña temporal no se muestra ni se almacena en Firestore.
        val temporaryPassword = "Fn!${UUID.randomUUID()}Aa9"

        secondaryAuth.createUserWithEmailAndPassword(
            email,
            temporaryPassword
        ).addOnSuccessListener { authResult ->

            val newUser = authResult.user

            if (newUser == null) {
                secondaryAuth.signOut()
                onResult(
                    Result.failure(
                        IllegalStateException(
                            "Firebase no devolvió la cuenta creada."
                        )
                    )
                )
                return@addOnSuccessListener
            }

            val profile = hashMapOf<String, Any>(
                "uid" to newUser.uid,
                "nombre" to name,
                "email" to email,
                "natilleraId" to natilleraId,
                "rol" to "ASOCIADO",
                "activo" to true,
                "createdAt" to FieldValue.serverTimestamp(),
                "createdBy" to adminUid,
                "permisos" to AssociatePermissionCatalog.defaults(),
                // Índice familiar; se completa al aprobar menores a cargo.
                "menoresIds" to emptyList<String>()
            )

            // Se usa Firestore con la sesión principal del administrador.
            firestore.collection("users")
                .document(newUser.uid)
                .set(profile)
                .addOnSuccessListener {

                    secondaryAuth.sendPasswordResetEmail(email)
                        .addOnCompleteListener { resetTask ->
                            secondaryAuth.signOut()

                            onResult(
                                Result.success(
                                    AssociateCreationResult(
                                        uid = newUser.uid,
                                        nombre = name,
                                        email = email,
                                        resetEmailSent = resetTask.isSuccessful
                                    )
                                )
                            )
                        }
                }
                .addOnFailureListener { exception ->

                    // Intentar evitar una cuenta Auth huérfana.
                    newUser.delete().addOnCompleteListener {
                        secondaryAuth.signOut()

                        val message = if (
                            (exception as? FirebaseFirestoreException)?.code ==
                            FirebaseFirestoreException.Code.PERMISSION_DENIED
                        ) {
                            "Firestore rechazó el perfil. Revisa las reglas y que seas administrador activo."
                        } else {
                            "No se pudo guardar el perfil del asociado."
                        }

                        onResult(
                            Result.failure(IllegalStateException(message))
                        )
                    }
                }
        }.addOnFailureListener { exception ->
            secondaryAuth.signOut()

            val message = when (exception) {
                is FirebaseAuthUserCollisionException ->
                    "Ya existe una cuenta con ese correo electrónico."

                else ->
                    "Firebase no pudo crear la cuenta. Comprueba el correo e inténtalo nuevamente."
            }

            onResult(Result.failure(IllegalStateException(message)))
        }
    }

    /**
     * Crea u obtiene la instancia secundaria de Firebase Authentication.
     */
    private fun getSecondaryAuth(): FirebaseAuth {
        val appName = "FamiNatiAssociateCreation"

        val secondaryApp = try {
            FirebaseApp.getInstance(appName)
        } catch (_: IllegalStateException) {
            FirebaseApp.initializeApp(
                appContext,
                FirebaseApp.getInstance().options,
                appName
            ) ?: throw IllegalStateException(
                "No se pudo inicializar Firebase Authentication."
            )
        }

        return FirebaseAuth.getInstance(secondaryApp)
    }

    /**
     * Actualiza exclusivamente el estado activo del asociado.
     */
    fun updateActive(
        uid: String,
        active: Boolean,
        onResult: (Result<Unit>) -> Unit
    ) {
        firestore.collection("users")
            .document(uid)
            .update("activo", active)
            .addOnSuccessListener {
                onResult(Result.success(Unit))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(exception))
            }
    }
}