package com.faminati.app.data.remote

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await

/** Ejecuta una prueba real de escritura y lectura contra Firebase. */
class FirebaseConnectionRepository(
    private val auth: FirebaseAuth = FirebaseAuth.getInstance(),
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {

    suspend fun verifyConnection(): String {
        // La autenticación anónima es SOLO para esta prueba de desarrollo.
        // La reemplazaremos por el inicio de sesión real en la siguiente etapa.
        val user = auth.currentUser ?: auth.signInAnonymously().await().user
            ?: error("Firebase Authentication no devolvió un usuario.")

        val uid = user.uid
        val diagnosticReference = firestore.collection(DIAGNOSTICS_COLLECTION).document(uid)
        val diagnosticMessage = "Fami Nati connection OK"

        diagnosticReference.set(
            mapOf(
                "uid" to uid,
                "message" to diagnosticMessage,
                "checkedAt" to FieldValue.serverTimestamp()
            )
        ).await()

        // Source.SERVER fuerza una lectura del servidor y evita aprobar solo con caché local.
        val snapshot = diagnosticReference.get(Source.SERVER).await()
        check(snapshot.exists()) { "Firestore no devolvió el documento de diagnóstico." }
        check(snapshot.getString("uid") == uid) { "El UID de diagnóstico no coincide." }
        check(snapshot.getString("message") == diagnosticMessage) {
            "El mensaje de diagnóstico no coincide."
        }

        return "Conexión correcta: Authentication y Cloud Firestore responden."
    }

    private companion object {
        const val DIAGNOSTICS_COLLECTION = "diagnostics"
    }
}
