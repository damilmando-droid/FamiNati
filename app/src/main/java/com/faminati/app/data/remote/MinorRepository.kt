package com.faminati.app.data.remote

import com.faminati.app.feature.minors.MinorAccount
import com.faminati.app.feature.minors.MinorRegistrationRequest
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/**
 * Gestiona solicitudes y perfiles de menores.
 *
 * No permite escribir movimientos monetarios en esta etapa.
 * Las reglas de Firestore verifican el rol y la relación familiar.
 */
class MinorRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {

    private fun currentUid(): String? = auth.currentUser?.uid

    private fun minorCollection(natilleraId: String) =
        firestore.collection("natilleras")
            .document(natilleraId)
            .collection("menores")

    private fun requestCollection(natilleraId: String) =
        firestore.collection("natilleras")
            .document(natilleraId)
            .collection("solicitudesMenores")

    /**
     * Crea una solicitud usando la identidad y natillera del perfil
     * autenticado, no los valores introducidos desde la interfaz.
     */
    fun requestMinor(
        nameInput: String,
        onResult: (Result<MinorRegistrationRequest>) -> Unit
    ) {
        val uid = currentUid()

        if (uid.isNullOrBlank()) {
            onResult(
                Result.failure(
                    IllegalStateException("Debes iniciar sesión para continuar.")
                )
            )
            return
        }

        val name = nameInput.trim()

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

        firestore.collection("users")
            .document(uid)
            .get()
            .addOnSuccessListener { profile ->

                val active = profile.getBoolean("activo") == true
                val role = profile.getString("rol")
                val natilleraId = profile.getString("natilleraId").orEmpty()
                val responsibleName = profile.getString("nombre").orEmpty()

                if (!profile.exists() ||
                    !active ||
                    role != "ASOCIADO" ||
                    natilleraId.isBlank() ||
                    responsibleName.isBlank()
                ) {
                    onResult(
                        Result.failure(
                            IllegalStateException(
                                "No se encontró un perfil activo de asociado."
                            )
                        )
                    )
                    return@addOnSuccessListener
                }

                val ref = requestCollection(natilleraId).document()

                val request = hashMapOf<String, Any>(
                    "nombre" to name,
                    "responsableUid" to uid,
                    "responsableNombre" to responsibleName,
                    "natilleraId" to natilleraId,
                    "estado" to "PENDIENTE",
                    "createdAt" to FieldValue.serverTimestamp()
                )

                ref.set(request)
                    .addOnSuccessListener {
                        onResult(
                            Result.success(
                                MinorRegistrationRequest(
                                    id = ref.id,
                                    nombre = name,
                                    responsableUid = uid,
                                    responsableNombre = responsibleName,
                                    estado = "PENDIENTE"
                                )
                            )
                        )
                    }
                    .addOnFailureListener { exception ->
                        onResult(Result.failure(friendlyError(exception)))
                    }
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    fun loadMyMinors(
        natilleraId: String,
        onResult: (Result<List<MinorAccount>>) -> Unit
    ) {
        val uid = currentUid()

        if (uid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("Sesión no disponible.")))
            return
        }

        minorCollection(natilleraId)
            .whereEqualTo("responsableUid", uid)
            .whereEqualTo("natilleraId", natilleraId)
            .get()
            .addOnSuccessListener { snapshot ->
                val minors = snapshot.documents.map { document ->
                    MinorAccount(
                        id = document.id,
                        nombre = document.getString("nombre") ?: "Menor",
                        responsableUid =
                            document.getString("responsableUid").orEmpty(),
                        responsableNombre =
                            document.getString("responsableNombre").orEmpty(),
                        activo = document.getBoolean("activo") == true
                    )
                }.sortedBy { it.nombre.lowercase() }

                onResult(Result.success(minors))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    fun loadMyRequests(
        natilleraId: String,
        onResult: (Result<List<MinorRegistrationRequest>>) -> Unit
    ) {
        val uid = currentUid()

        if (uid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("Sesión no disponible.")))
            return
        }

        requestCollection(natilleraId)
            .whereEqualTo("responsableUid", uid)
            .whereEqualTo("natilleraId", natilleraId)
            .get()
            .addOnSuccessListener { snapshot ->
                val requests = snapshot.documents.map { document ->
                    MinorRegistrationRequest(
                        id = document.id,
                        nombre = document.getString("nombre") ?: "Menor",
                        responsableUid =
                            document.getString("responsableUid").orEmpty(),
                        responsableNombre =
                            document.getString("responsableNombre").orEmpty(),
                        estado = document.getString("estado") ?: "PENDIENTE"
                    )
                }

                onResult(Result.success(requests))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    fun loadPendingRequests(
        natilleraId: String,
        onResult: (Result<List<MinorRegistrationRequest>>) -> Unit
    ) {
        requestCollection(natilleraId)
            .whereEqualTo("estado", "PENDIENTE")
            .get()
            .addOnSuccessListener { snapshot ->
                val requests = snapshot.documents.map { document ->
                    MinorRegistrationRequest(
                        id = document.id,
                        nombre = document.getString("nombre") ?: "Menor",
                        responsableUid =
                            document.getString("responsableUid").orEmpty(),
                        responsableNombre =
                            document.getString("responsableNombre").orEmpty(),
                        estado = document.getString("estado") ?: "PENDIENTE"
                    )
                }

                onResult(Result.success(requests))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    fun loadAllMinors(
        natilleraId: String,
        onResult: (Result<List<MinorAccount>>) -> Unit
    ) {
        minorCollection(natilleraId)
            .get()
            .addOnSuccessListener { snapshot ->
                val minors = snapshot.documents.map { document ->
                    MinorAccount(
                        id = document.id,
                        nombre = document.getString("nombre") ?: "Menor",
                        responsableUid =
                            document.getString("responsableUid").orEmpty(),
                        responsableNombre =
                            document.getString("responsableNombre").orEmpty(),
                        activo = document.getBoolean("activo") == true
                    )
                }.sortedBy { it.nombre.lowercase() }

                onResult(Result.success(minors))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    /**
     * Crea el perfil y aprueba la solicitud dentro del mismo batch.
     * Las reglas validan la relación entre ambos documentos.
     */
    fun approveRequest(
        natilleraId: String,
        request: MinorRegistrationRequest,
        onResult: (Result<MinorAccount>) -> Unit
    ) {
        val adminUid = currentUid()

        if (adminUid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("Sesión no disponible.")))
            return
        }

        if (request.estado != "PENDIENTE") {
            onResult(
                Result.failure(
                    IllegalStateException("La solicitud ya fue procesada.")
                )
            )
            return
        }

        val requestRef = requestCollection(natilleraId)
            .document(request.id)

        val minorRef = minorCollection(natilleraId).document()

        val minorData = hashMapOf<String, Any>(
            "nombre" to request.nombre,
            "responsableUid" to request.responsableUid,
            "responsableNombre" to request.responsableNombre,
            "natilleraId" to natilleraId,
            "activo" to true,
            "createdAt" to FieldValue.serverTimestamp(),
            "createdBy" to adminUid,
            "solicitudId" to request.id
        )

        val batch = firestore.batch()

        batch.set(minorRef, minorData)

        batch.update(
            requestRef,
            mapOf(
                "estado" to "APROBADA",
                "reviewedAt" to FieldValue.serverTimestamp(),
                "reviewedBy" to adminUid,
                "menorId" to minorRef.id
            )
        )

        batch.commit()
            .addOnSuccessListener {
                onResult(
                    Result.success(
                        MinorAccount(
                            id = minorRef.id,
                            nombre = request.nombre,
                            responsableUid = request.responsableUid,
                            responsableNombre = request.responsableNombre,
                            activo = true
                        )
                    )
                )
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    fun rejectRequest(
        natilleraId: String,
        request: MinorRegistrationRequest,
        onResult: (Result<Unit>) -> Unit
    ) {
        val adminUid = currentUid()

        if (adminUid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("Sesión no disponible.")))
            return
        }

        if (request.estado != "PENDIENTE") {
            onResult(
                Result.failure(
                    IllegalStateException("La solicitud ya fue procesada.")
                )
            )
            return
        }

        requestCollection(natilleraId)
            .document(request.id)
            .update(
                mapOf(
                    "estado" to "RECHAZADA",
                    "reviewedAt" to FieldValue.serverTimestamp(),
                    "reviewedBy" to adminUid
                )
            )
            .addOnSuccessListener {
                onResult(Result.success(Unit))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    private fun friendlyError(exception: Exception): Exception {
        val firestoreException = exception as? FirebaseFirestoreException

        val message = when (firestoreException?.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Firestore denegó la operación. Revisa que tu cuenta esté activa y que las reglas estén publicadas."
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "Firebase no está disponible en este momento. Revisa tu conexión."
            else ->
                exception.localizedMessage
                    ?: "No se pudo completar la operación."
        }

        return IllegalStateException(message, exception)
    }
}