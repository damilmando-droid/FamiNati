package com.faminati.app.data.remote

import android.util.Log
import com.faminati.app.feature.cashbox.CashMovement
import com.faminati.app.feature.savings.SavingsMovement
import com.faminati.app.feature.savings.SavingsParticipant
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/**
 * Registra aportes de asociados y menores a cargo.
 *
 * Cada aporte y su ingreso de caja se guardan en un único batch atómico.
 * Los registros se validan mediante las reglas de seguridad de Firestore.
 */
class SavingsRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {

    private fun savingsCollection(natilleraId: String) =
        firestore.collection("natilleras")
            .document(natilleraId)
            .collection(COLLECTION_SAVINGS_MOVEMENTS)

    private fun minorsCollection(natilleraId: String) =
        firestore.collection("natilleras")
            .document(natilleraId)
            .collection("menores")

    private fun cashCollection(natilleraId: String) =
        firestore.collection("natilleras")
            .document(natilleraId)
            .collection(CashboxRepository.COLLECTION_CASH_MOVEMENTS)

    /**
     * Carga los asociados activos y los menores activos de la natillera.
     * Solo puede hacerlo el administrador activo.
     */
    fun loadParticipants(
        natilleraId: String,
        onResult: (Result<List<SavingsParticipant>>) -> Unit
    ) {
        validateActiveAdmin(natilleraId) { adminResult ->
            adminResult.fold(
                onSuccess = {
                    firestore.collection("users")
                        .whereEqualTo("natilleraId", natilleraId)
                        .whereEqualTo("rol", "ASOCIADO")
                        .whereEqualTo("activo", true)
                        .get()
                        .addOnSuccessListener { associatesSnapshot ->

                            val associates =
                                associatesSnapshot.documents.mapNotNull { document ->
                                    val name = document.getString("nombre")
                                        ?.trim()
                                        .orEmpty()

                                    if (name.isBlank()) {
                                        return@mapNotNull null
                                    }

                                    SavingsParticipant(
                                        id = document.id,
                                        tipo = SavingsParticipant.TYPE_ASSOCIATE,
                                        nombre = name,
                                        responsableUid = document.id,
                                        responsableNombre = name
                                    )
                                }

                            minorsCollection(natilleraId)
                                .whereEqualTo("natilleraId", natilleraId)
                                .whereEqualTo("activo", true)
                                .get()
                                .addOnSuccessListener { minorsSnapshot ->

                                    val minors =
                                        minorsSnapshot.documents.mapNotNull { document ->
                                            val name = document.getString("nombre")
                                                ?.trim()
                                                .orEmpty()

                                            val responsibleUid =
                                                document.getString("responsableUid")
                                                    .orEmpty()

                                            val responsibleName =
                                                document.getString("responsableNombre")
                                                    ?.trim()
                                                    .orEmpty()

                                            if (
                                                name.isBlank() ||
                                                responsibleUid.isBlank() ||
                                                responsibleName.isBlank()
                                            ) {
                                                return@mapNotNull null
                                            }

                                            SavingsParticipant(
                                                id = document.id,
                                                tipo = SavingsParticipant.TYPE_MINOR,
                                                nombre = name,
                                                responsableUid = responsibleUid,
                                                responsableNombre = responsibleName
                                            )
                                        }

                                    val all = (associates + minors)
                                        .sortedWith(
                                            compareBy<SavingsParticipant> { it.tipo }
                                                .thenBy { it.nombre.lowercase() }
                                        )

                                    onResult(Result.success(all))
                                }
                                .addOnFailureListener { exception ->
                                    onResult(
                                        Result.failure(friendlyError(exception))
                                    )
                                }
                        }
                        .addOnFailureListener { exception ->
                            onResult(
                                Result.failure(friendlyError(exception))
                            )
                        }
                },
                onFailure = { error ->
                    onResult(Result.failure(error))
                }
            )
        }
    }

    /**
     * Carga todos los movimientos de ahorro de la natillera,
     * ordenados del más reciente al más antiguo.
     */
    fun loadMovements(
        natilleraId: String,
        onResult: (Result<List<SavingsMovement>>) -> Unit
    ) {
        validateActiveAdmin(natilleraId) { adminResult ->
            adminResult.fold(
                onSuccess = {
                    savingsCollection(natilleraId)
                        .whereEqualTo("natilleraId", natilleraId)
                        .get()
                        .addOnSuccessListener { snapshot ->

                            val records = snapshot.documents
                                .mapNotNull { document ->
                                    document.toSavingsMovement(natilleraId)
                                }
                                .sortedByDescending {
                                    it.fechaMovimientoMillis
                                }

                            onResult(Result.success(records))
                        }
                        .addOnFailureListener { exception ->
                            onResult(
                                Result.failure(friendlyError(exception))
                            )
                        }
                },
                onFailure = { error ->
                    onResult(Result.failure(error))
                }
            )
        }
    }

    /**
     * Valida los datos recibidos y coordina las tres etapas:
     *
     * ETAPA 1: validar al administrador activo.
     * ETAPA 2: verificar al asociado o al menor y su responsable.
     * ETAPA 3: escribir el movimiento de ahorro y el movimiento de caja.
     */
    fun registerDeposit(
        natilleraId: String,
        participant: SavingsParticipant,
        amount: Long,
        method: String,
        referenceInput: String,
        noteInput: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        val reference = referenceInput.trim()
        val note = noteInput.trim()

        if (amount !in 1L..1_000_000_000L) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "El ahorro debe ser un monto entero entre " +
                                "$1 y $1.000.000.000 COP."
                    )
                )
            )
            return
        }

        if (method !in CashMovement.allowedMethods) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "Selecciona un medio de pago válido."
                    )
                )
            )
            return
        }

        if (reference.length > 100) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "La referencia admite hasta 100 caracteres."
                    )
                )
            )
            return
        }

        if (note.length > 300) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "La nota admite hasta 300 caracteres."
                    )
                )
            )
            return
        }

        if (
            (
                    method == CashMovement.METHOD_TRANSFER ||
                            method == CashMovement.METHOD_DEPOSIT
                    ) &&
            reference.length < 3
        ) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "Para transferencia o consignación, escribe " +
                                "una referencia de al menos 3 caracteres."
                    )
                )
            )
            return
        }

        if (
            participant.tipo !in setOf(
                SavingsParticipant.TYPE_ASSOCIATE,
                SavingsParticipant.TYPE_MINOR
            )
        ) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "Selecciona un titular de ahorro válido."
                    )
                )
            )
            return
        }

        if (participant.id.isBlank() || natilleraId.isBlank()) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "Falta el titular o la natillera del aporte."
                    )
                )
            )
            return
        }

        // ETAPA 1: validar el administrador.
        validateActiveAdmin(natilleraId) { adminResult ->
            adminResult.fold(
                onSuccess = { adminUid ->

                    // ETAPA 2: verificar el participante.
                    verifyParticipant(
                        natilleraId = natilleraId,
                        participant = participant
                    ) { participantResult ->

                        participantResult.fold(
                            onSuccess = { verifiedParticipant ->

                                // ETAPA 3: guardar el ahorro y el ingreso de caja.
                                commitDeposit(
                                    natilleraId = natilleraId,
                                    adminUid = adminUid,
                                    participant = verifiedParticipant,
                                    amount = amount,
                                    method = method,
                                    reference = reference,
                                    note = note,
                                    onResult = { depositResult ->

                                        depositResult.fold(
                                            onSuccess = {
                                                onResult(
                                                    Result.success(Unit)
                                                )
                                            },
                                            onFailure = { error ->
                                                onResult(
                                                    Result.failure(
                                                        IllegalStateException(
                                                            "ETAPA 3 - Escritura " +
                                                                    "del ahorro y caja: " +
                                                                    "${error.message}",
                                                            error
                                                        )
                                                    )
                                                )
                                            }
                                        )
                                    }
                                )
                            },
                            onFailure = { error ->
                                onResult(
                                    Result.failure(
                                        IllegalStateException(
                                            "ETAPA 2 - Verificación del asociado: " +
                                                    "${error.message}",
                                            error
                                        )
                                    )
                                )
                            }
                        )
                    }
                },
                onFailure = { error ->
                    onResult(
                        Result.failure(
                            IllegalStateException(
                                "ETAPA 1 - Validación del administrador: " +
                                        "${error.message}",
                                error
                            )
                        )
                    )
                }
            )
        }
    }

    /**
     * Revalida en Firestore que el participante siga activo
     * y pertenezca a la natillera indicada.
     */
    private fun verifyParticipant(
        natilleraId: String,
        participant: SavingsParticipant,
        onResult: (Result<SavingsParticipant>) -> Unit
    ) {
        when (participant.tipo) {

            SavingsParticipant.TYPE_ASSOCIATE -> {
                firestore.collection("users")
                    .document(participant.id)
                    .get()
                    .addOnSuccessListener associateListener@{ document ->

                        // Conservamos el nombre original para que coincida
                        // exactamente con el valor guardado en Firestore.
                        val name = document.getString("nombre").orEmpty()

                        val valid = document.exists() &&
                                document.getString("natilleraId") == natilleraId &&
                                document.getString("rol") == "ASOCIADO" &&
                                document.getBoolean("activo") == true

                        if (!valid || name.isBlank()) {
                            onResult(
                                Result.failure(
                                    IllegalStateException(
                                        "El asociado ya no está activo " +
                                                "o no pertenece a esta natillera."
                                    )
                                )
                            )
                            return@associateListener
                        }

                        onResult(
                            Result.success(
                                SavingsParticipant(
                                    id = document.id,
                                    tipo = SavingsParticipant.TYPE_ASSOCIATE,
                                    nombre = name,
                                    responsableUid = document.id,
                                    responsableNombre = name
                                )
                            )
                        )
                    }
                    .addOnFailureListener { exception ->
                        onResult(
                            Result.failure(friendlyError(exception))
                        )
                    }
            }

            SavingsParticipant.TYPE_MINOR -> {
                minorsCollection(natilleraId)
                    .document(participant.id)
                    .get()
                    .addOnSuccessListener minorListener@{ minor ->

                        // Se conserva exactamente el contenido de Firestore.
                        val name = minor.getString("nombre").orEmpty()
                        val responsibleUid =
                            minor.getString("responsableUid").orEmpty()
                        val responsibleName =
                            minor.getString("responsableNombre").orEmpty()

                        val valid = minor.exists() &&
                                minor.getString("natilleraId") == natilleraId &&
                                minor.getBoolean("activo") == true

                        if (
                            !valid ||
                            name.isBlank() ||
                            responsibleUid.isBlank() ||
                            responsibleName.isBlank()
                        ) {
                            onResult(
                                Result.failure(
                                    IllegalStateException(
                                        "El menor ya no está activo " +
                                                "o su responsable no está definido."
                                    )
                                )
                            )
                            return@minorListener
                        }

                        firestore.collection("users")
                            .document(responsibleUid)
                            .get()
                            .addOnSuccessListener responsibleListener@{ responsible ->

                                val responsibleValid =
                                    responsible.exists() &&
                                            responsible.getString("natilleraId") ==
                                            natilleraId &&
                                            responsible.getString("rol") == "ASOCIADO" &&
                                            responsible.getBoolean("activo") == true &&
                                            responsible.getString("nombre") ==
                                            responsibleName

                                if (!responsibleValid) {
                                    onResult(
                                        Result.failure(
                                            IllegalStateException(
                                                "El responsable del menor no coincide " +
                                                        "exactamente con su perfil, " +
                                                        "no está activo o no pertenece " +
                                                        "a esta natillera."
                                            )
                                        )
                                    )
                                    return@responsibleListener
                                }

                                onResult(
                                    Result.success(
                                        SavingsParticipant(
                                            id = minor.id,
                                            tipo = SavingsParticipant.TYPE_MINOR,
                                            nombre = name,
                                            responsableUid = responsibleUid,
                                            responsableNombre = responsibleName
                                        )
                                    )
                                )
                            }
                            .addOnFailureListener { exception ->
                                onResult(
                                    Result.failure(friendlyError(exception))
                                )
                            }
                    }
                    .addOnFailureListener { exception ->
                        onResult(
                            Result.failure(friendlyError(exception))
                        )
                    }
            }

            else -> {
                onResult(
                    Result.failure(
                        IllegalArgumentException(
                            "El tipo de participante no es válido."
                        )
                    )
                )
            }
        }
    }

    /**
     * Guarda el aporte y su ingreso en caja dentro de un único batch.
     * Si una de las escrituras es rechazada, ninguna se confirma.
     */
    private fun commitDeposit(
        natilleraId: String,
        adminUid: String,
        participant: SavingsParticipant,
        amount: Long,
        method: String,
        reference: String,
        note: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        val savingsRef = savingsCollection(natilleraId).document()

        val cashMovementRef = cashCollection(natilleraId)
            .document("ahorro-${savingsRef.id}")

        val source =
            if (participant.tipo == SavingsParticipant.TYPE_ASSOCIATE) {
                SOURCE_ASSOCIATE_SAVINGS
            } else {
                SOURCE_MINOR_SAVINGS
            }

        val savingsData = hashMapOf<String, Any>(
            "natilleraId" to natilleraId,
            "titularTipo" to participant.tipo,
            "titularId" to participant.id,
            "titularNombre" to participant.nombre,
            "responsableUid" to participant.responsableUid,
            "responsableNombre" to participant.responsableNombre,
            "tipo" to SAVINGS_ENTRY_TYPE,
            "monto" to amount,
            "medio" to method,
            "referencia" to reference,
            "nota" to note,
            "fechaMovimiento" to FieldValue.serverTimestamp(),
            "creadoAt" to FieldValue.serverTimestamp(),
            "registradoPor" to adminUid,
            "cajaMovimientoId" to cashMovementRef.id
        )

        val cashData = hashMapOf<String, Any>(
            "natilleraId" to natilleraId,
            "tipo" to CashMovement.TYPE_INCOME,
            "fuente" to source,
            "categoria" to CATEGORY_SAVINGS_CONTRIBUTION,
            "concepto" to "Ahorro recibido · ${participant.nombre.trim()}",
            "monto" to amount,
            "medio" to method,
            "referencia" to reference,
            "nota" to note,
            "fechaMovimiento" to FieldValue.serverTimestamp(),
            "creadoAt" to FieldValue.serverTimestamp(),
            "registradoPor" to adminUid,
            "ahorroMovimientoId" to savingsRef.id,
            "titularTipo" to participant.tipo,
            "titularId" to participant.id,
            "titularNombre" to participant.nombre,
            "responsableUid" to participant.responsableUid,
            "responsableNombre" to participant.responsableNombre
        )

        val controlRef = CashboxConcurrency.document(firestore, natilleraId)

        firestore.runTransaction { transaction ->
            // La lectura del control serializa los aportes con las demás
            // operaciones financieras de caja.
            val controlSnapshot = transaction.get(controlRef)

            CashboxConcurrency.increment(
                transaction = transaction,
                controlRef = controlRef,
                snapshot = controlSnapshot,
                natilleraId = natilleraId,
                adminUid = adminUid
            )

            transaction.set(savingsRef, savingsData)
            transaction.set(cashMovementRef, cashData)
            Unit
        }
            .addOnSuccessListener {
                Log.i(
                    "FamiNatiSavings",
                    "Aporte registrado correctamente. ID: ${savingsRef.id}"
                )

                onResult(Result.success(Unit))
            }
            .addOnFailureListener { exception ->
                Log.e(
                    "FamiNatiSavings",
                    "Error real al guardar el aporte y el movimiento de caja. " +
                            "Natillera: $natilleraId, " +
                            "ahorro: ${savingsRef.id}, " +
                            "caja: ${cashMovementRef.id}",
                    exception
                )

                onResult(Result.failure(friendlyError(exception)))
            }
    }

    /**
     * Verifica que exista una sesión y que el usuario sea el
     * administrador activo de la natillera.
     */
    private fun validateActiveAdmin(
        natilleraId: String,
        onResult: (Result<String>) -> Unit
    ) {
        val uid = auth.currentUser?.uid

        if (uid.isNullOrBlank()) {
            onResult(
                Result.failure(
                    IllegalStateException(
                        "La sesión no está disponible. Inicia sesión otra vez."
                    )
                )
            )
            return
        }

        if (natilleraId.isBlank()) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "No se recibió el identificador de la natillera."
                    )
                )
            )
            return
        }

        firestore.collection("users")
            .document(uid)
            .get()
            .addOnSuccessListener { profile ->

                val valid = profile.exists() &&
                        profile.getBoolean("activo") == true &&
                        profile.getString("rol") == "ADMIN" &&
                        profile.getString("natilleraId") == natilleraId

                if (valid) {
                    onResult(Result.success(uid))
                } else {
                    onResult(
                        Result.failure(
                            IllegalStateException(
                                "Solo el administrador activo de esta natillera " +
                                        "puede recibir y registrar ahorros."
                            )
                        )
                    )
                }
            }
            .addOnFailureListener { exception ->
                onResult(
                    Result.failure(friendlyError(exception))
                )
            }
    }

    /**
     * Convierte un documento de Firestore al modelo de movimiento de ahorro.
     */
    private fun DocumentSnapshot.toSavingsMovement(
        fallbackNatilleraId: String
    ): SavingsMovement? {
        val titularTipo = getString("titularTipo") ?: return null
        val titularId = getString("titularId") ?: return null
        val titularNombre = getString("titularNombre") ?: return null
        val amount = getLong("monto") ?: return null

        if (amount <= 0L) {
            return null
        }

        return SavingsMovement(
            id = id,
            natilleraId = getString("natilleraId") ?: fallbackNatilleraId,
            titularTipo = titularTipo,
            titularId = titularId,
            titularNombre = titularNombre,
            responsableUid = getString("responsableUid").orEmpty(),
            responsableNombre = getString("responsableNombre").orEmpty(),
            monto = amount,
            medio = getString("medio").orEmpty(),
            referencia = getString("referencia").orEmpty(),
            nota = getString("nota").orEmpty(),
            registradoPor = getString("registradoPor").orEmpty(),
            fechaMovimientoMillis = getTimestamp("fechaMovimiento")
                ?.toDate()
                ?.time ?: 0L
        )
    }

    /**
     * Conserva el código y el detalle del error original para diagnóstico.
     */
    private fun friendlyError(exception: Exception): Exception {
        val firestoreException =
            exception as? FirebaseFirestoreException

        val code = firestoreException?.code?.name
            ?: exception.javaClass.simpleName

        val detail = firestoreException?.message
            ?: exception.localizedMessage
            ?: exception.message
            ?: "Firebase no proporcionó detalles adicionales."

        Log.e(
            "SavingsRepository",
            "Error al procesar ahorros. Código=$code. Detalle=$detail",
            exception
        )

        return IllegalStateException(
            "Diagnóstico de ahorros [$code]: $detail",
            exception
        )
    }

    companion object {
        const val COLLECTION_SAVINGS_MOVEMENTS = "movimientosAhorro"

        const val SAVINGS_ENTRY_TYPE = "APORTE"

        const val CATEGORY_SAVINGS_CONTRIBUTION = "APORTE_AHORRO"

        const val SOURCE_ASSOCIATE_SAVINGS = "AHORRO_ASOCIADO"

        const val SOURCE_MINOR_SAVINGS = "AHORRO_MENOR"
    }
}