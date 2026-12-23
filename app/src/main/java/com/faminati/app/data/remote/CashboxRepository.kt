package com.faminati.app.data.remote

import com.faminati.app.feature.cashbox.CashMovement
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/** Consulta el libro de caja y registra movimientos manuales inmutables. */
class CashboxRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    fun loadMovements(
        natilleraId: String,
        onResult: (Result<List<CashMovement>>) -> Unit
    ) {
        validateActiveViewer(natilleraId) { accessResult ->
            accessResult.fold(
                onSuccess = { _ ->
                    firestore.collection("natilleras")
                        .document(natilleraId)
                        .collection(COLLECTION_CASH_MOVEMENTS)
                        .whereEqualTo("natilleraId", natilleraId)
                        .get()
                        .addOnSuccessListener { snapshot ->
                            val records = snapshot.documents.mapNotNull { doc ->
                                val amount = doc.getLong("monto") ?: return@mapNotNull null
                                val type = doc.getString("tipo") ?: return@mapNotNull null
                                val concept = doc.getString("concepto") ?: return@mapNotNull null
                                CashMovement(
                                    id = doc.id,
                                    natilleraId = doc.getString("natilleraId") ?: natilleraId,
                                    tipo = type,
                                    fuente = doc.getString("fuente").orEmpty(),
                                    categoria = doc.getString("categoria").orEmpty(),
                                    concepto = concept,
                                    monto = amount,
                                    medio = doc.getString("medio").orEmpty(),
                                    referencia = doc.getString("referencia").orEmpty(),
                                    nota = doc.getString("nota").orEmpty(),
                                    responsableUid = doc.getString("responsableUid").orEmpty(),
                                    responsableNombre = doc.getString("responsableNombre").orEmpty(),
                                    loanId = doc.getString("loanId").orEmpty(),
                                    paymentId = doc.getString("paymentId").orEmpty(),
                                    registradoPor = doc.getString("registradoPor").orEmpty(),
                                    fechaMovimientoMillis = doc.getTimestamp("fechaMovimiento")?.toDate()?.time ?: 0L
                                )
                            }.sortedByDescending { it.fechaMovimientoMillis }
                            onResult(Result.success(records))
                        }
                        .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
                },
                onFailure = { onResult(Result.failure(it)) }
            )
        }
    }

    /**
     * Solo permite movimientos manuales de un administrador activo.
     * Los movimientos de desembolso y pago se escriben dentro de sus respectivas
     * transacciones financieras, nunca desde este formulario.
     */
    fun createManualMovement(
        natilleraId: String,
        tipo: String,
        categoria: String,
        conceptoInput: String,
        monto: Long,
        medio: String,
        referenciaInput: String,
        notaInput: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        val concepto = conceptoInput.trim()
        val referencia = referenciaInput.trim()
        val nota = notaInput.trim()

        if (tipo !in setOf(CashMovement.TYPE_INCOME, CashMovement.TYPE_EXPENSE)) {
            onResult(Result.failure(IllegalArgumentException("Selecciona si el movimiento es ingreso o egreso.")))
            return
        }
        val categories = if (tipo == CashMovement.TYPE_INCOME) {
            CashMovement.incomeCategories
        } else {
            CashMovement.expenseCategories
        }
        if (categoria !in categories) {
            onResult(Result.failure(IllegalArgumentException("La categoría no corresponde al tipo de movimiento.")))
            return
        }
        if (monto !in 1L..1_000_000_000L) {
            onResult(Result.failure(IllegalArgumentException("El monto debe estar entre $1 y $1.000.000.000 COP.")))
            return
        }
        if (concepto.length !in 3..120) {
            onResult(Result.failure(IllegalArgumentException("El concepto debe tener entre 3 y 120 caracteres.")))
            return
        }
        if (medio !in CashMovement.allowedMethods) {
            onResult(Result.failure(IllegalArgumentException("Selecciona un medio válido.")))
            return
        }
        if (referencia.length > 100 || nota.length > 300) {
            onResult(Result.failure(IllegalArgumentException("La referencia admite hasta 100 caracteres y la nota hasta 300.")))
            return
        }

        validateActiveAdmin(natilleraId) { adminResult ->
            adminResult.fold(
                onSuccess = { adminUid ->
                    val collection = firestore.collection("natilleras")
                        .document(natilleraId)
                        .collection(COLLECTION_CASH_MOVEMENTS)
                    val movementRef = collection.document()
                    val data = hashMapOf<String, Any>(
                        "natilleraId" to natilleraId,
                        "tipo" to tipo,
                        "fuente" to CashMovement.SOURCE_MANUAL,
                        "categoria" to categoria,
                        "concepto" to concepto,
                        "monto" to monto,
                        "medio" to medio,
                        "referencia" to referencia,
                        "nota" to nota,
                        "fechaMovimiento" to FieldValue.serverTimestamp(),
                        "creadoAt" to FieldValue.serverTimestamp(),
                        "registradoPor" to adminUid
                    )
                    val controlRef = CashboxConcurrency.document(firestore, natilleraId)
                    controlRef.get()
                        .addOnSuccessListener { controlBefore ->
                            val expectedRevision = controlBefore.getLong("revision") ?: 0L
                            // Firestore Rules no filtra resultados: la consulta debe
                            // incluir natilleraId para satisfacer allow list.
                            collection.whereEqualTo("natilleraId", natilleraId)
                                .get()
                                .addOnSuccessListener { cashSnapshot ->
                                    firestore.runTransaction { transaction ->
                                        val controlCurrent = transaction.get(controlRef)
                                        val currentRevision =
                                            controlCurrent.getLong("revision") ?: 0L

                                        if (currentRevision != expectedRevision) {
                                            throw IllegalStateException(
                                                "La caja cambió durante la operación. " +
                                                    "Actualiza e intenta nuevamente."
                                            )
                                        }

                                        if (tipo == CashMovement.TYPE_EXPENSE) {
                                            var totalIncome = 0L
                                            var totalExpense = 0L
                                            cashSnapshot.documents.forEach { doc ->
                                                val amount = doc.getLong("monto")
                                                    ?: throw IllegalStateException(
                                                        "Hay un movimiento de caja con monto inválido."
                                                    )
                                                if (amount <= 0L) {
                                                    throw IllegalStateException(
                                                        "Hay un movimiento de caja con monto no positivo."
                                                    )
                                                }
                                                when (doc.getString("tipo")) {
                                                    CashMovement.TYPE_INCOME ->
                                                        totalIncome = Math.addExact(totalIncome, amount)
                                                    CashMovement.TYPE_EXPENSE ->
                                                        totalExpense = Math.addExact(totalExpense, amount)
                                                    else -> throw IllegalStateException(
                                                        "Hay un movimiento de caja con tipo inválido."
                                                    )
                                                }
                                            }
                                            val available = Math.subtractExact(totalIncome, totalExpense)
                                            if (available < monto) {
                                                throw IllegalStateException(
                                                    "Fondos insuficientes para registrar el egreso. " +
                                                        "Disponible: $available COP; egreso: $monto COP."
                                                )
                                            }
                                        }

                                        CashboxConcurrency.increment(
                                            transaction = transaction,
                                            controlRef = controlRef,
                                            snapshot = controlCurrent,
                                            natilleraId = natilleraId,
                                            adminUid = adminUid
                                        )
                                        transaction.set(movementRef, data)
                                        Unit
                                    }
                                        .addOnSuccessListener {
                                            onResult(Result.success(Unit))
                                        }
                                        .addOnFailureListener {
                                            onResult(Result.failure(friendlyError(it)))
                                        }
                                }
                                .addOnFailureListener {
                                    onResult(Result.failure(friendlyError(it)))
                                }
                        }
                        .addOnFailureListener {
                            onResult(Result.failure(friendlyError(it)))
                        }
                },
                onFailure = { onResult(Result.failure(it)) }
            )
        }
    }

    private data class Viewer(val uid: String, val role: String)

    private fun validateActiveViewer(
        natilleraId: String,
        onResult: (Result<Viewer>) -> Unit
    ) {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("La sesión no está disponible. Inicia sesión otra vez.")))
            return
        }
        if (natilleraId.isBlank()) {
            onResult(Result.failure(IllegalArgumentException("No se recibió el identificador de la natillera.")))
            return
        }
        firestore.collection("users").document(uid).get()
            .addOnSuccessListener { profile ->
                val role = profile.getString("rol").orEmpty()
                val active = profile.exists() &&
                    profile.getBoolean("activo") == true &&
                    profile.getString("natilleraId") == natilleraId
                if (!active || role !in setOf("ADMIN", "ASOCIADO")) {
                    onResult(Result.failure(IllegalStateException("Tu perfil no está activo o no pertenece a esta natillera.")))
                    return@addOnSuccessListener
                }
                if (role == "ASOCIADO") {
                    val permissions = profile.get("permisos") as? Map<*, *>
                    if (permissions?.get("movimientosGeneralesCaja") != true) {
                        onResult(Result.failure(IllegalStateException("Tu cuenta no tiene habilitada la consulta de movimientos generales de caja.")))
                        return@addOnSuccessListener
                    }
                }
                onResult(Result.success(Viewer(uid, role)))
            }
            .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
    }

    private fun validateActiveAdmin(
        natilleraId: String,
        onResult: (Result<String>) -> Unit
    ) {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("La sesión no está disponible. Inicia sesión otra vez.")))
            return
        }
        if (natilleraId.isBlank()) {
            onResult(Result.failure(IllegalArgumentException("No se recibió el identificador de la natillera.")))
            return
        }
        firestore.collection("users").document(uid).get()
            .addOnSuccessListener { profile ->
                val valid = profile.exists() &&
                    profile.getBoolean("activo") == true &&
                    profile.getString("rol") == "ADMIN" &&
                    profile.getString("natilleraId") == natilleraId
                if (valid) onResult(Result.success(uid))
                else onResult(Result.failure(IllegalStateException("Solo el administrador activo de esta natillera puede registrar movimientos manuales.")))
            }
            .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
    }

    private fun friendlyError(exception: Exception): Exception {
        val code = (exception as? FirebaseFirestoreException)?.code
        val message = when (code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Firestore denegó la operación. Publica las reglas específicas del módulo de caja y confirma los permisos del perfil."
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "Firebase no está disponible. Comprueba tu conexión a Internet."
            FirebaseFirestoreException.Code.ALREADY_EXISTS ->
                "Ya se registró un saldo inicial de caja. No lo vuelvas a cargar."
            else -> exception.localizedMessage ?: "No se pudo completar la operación."
        }
        return IllegalStateException(message, exception)
    }

    companion object {
        const val COLLECTION_CASH_MOVEMENTS = "movimientosCaja"
    }
}
