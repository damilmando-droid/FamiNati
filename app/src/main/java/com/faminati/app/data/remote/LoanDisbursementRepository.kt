package com.faminati.app.data.remote

import android.util.Log
import com.faminati.app.feature.loans.LoanForDisbursement
import com.faminati.app.feature.cashbox.CashMovement
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/**
 * Consulta préstamos aprobados pendientes de desembolso y registra
 * el cambio de estado junto con un comprobante de auditoría en una transacción.
 */
class LoanDisbursementRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {

    companion object {
        const val STATUS_PENDING = "APROBADO_PENDIENTE_DESEMBOLSO"
        const val STATUS_DISBURSED = "DESEMBOLSADO"
        const val DISBURSEMENT_DOCUMENT_ID = "desembolso_inicial"

        const val METHOD_TRANSFER = "TRANSFERENCIA"
        const val METHOD_CASH = "EFECTIVO"
        const val METHOD_DEPOSIT = "CONSIGNACION"
        const val METHOD_OTHER = "OTRO"

        val allowedMethods = setOf(
            METHOD_TRANSFER,
            METHOD_CASH,
            METHOD_DEPOSIT,
            METHOD_OTHER
        )
    }

    /** Carga solo préstamos pendientes de la natillera del administrador autenticado. */
    fun loadPendingLoans(
        natilleraId: String,
        onResult: (Result<List<LoanForDisbursement>>) -> Unit
    ) {
        validateActiveAdmin(natilleraId, "validacion_admin_carga") { adminResult ->
            adminResult.fold(
                onSuccess = { _ ->
                    firestore.collection("natilleras")
                        .document(natilleraId)
                        .collection("prestamos")
                        .whereEqualTo("natilleraId", natilleraId)
                        .whereEqualTo("estado", STATUS_PENDING)
                        .get()
                        .addOnSuccessListener { snapshot ->
                            val loans = snapshot.documents.mapNotNull { doc ->
                                val solicitudId = doc.getString("solicitudId") ?: return@mapNotNull null
                                val uid = doc.getString("responsableUid") ?: return@mapNotNull null
                                val name = doc.getString("responsableNombre") ?: return@mapNotNull null
                                val approved = doc.getLong("montoAprobado") ?: return@mapNotNull null
                                val total = doc.getLong("totalAPagar") ?: return@mapNotNull null
                                val balance = doc.getLong("saldoPendiente") ?: return@mapNotNull null
                                val status = doc.getString("estado") ?: return@mapNotNull null

                                LoanForDisbursement(
                                    id = doc.id,
                                    solicitudId = solicitudId,
                                    responsableUid = uid,
                                    responsableNombre = name,
                                    montoAprobado = approved,
                                    totalAPagar = total,
                                    saldoPendiente = balance,
                                    estado = status
                                )
                            }.sortedBy { it.responsableNombre.lowercase() }

                            onResult(Result.success(loans))
                        }
                        .addOnFailureListener { onResult(Result.failure(friendlyError(it, "carga_prestamos_pendientes"))) }
                },
                onFailure = { onResult(Result.failure(it)) }
            )
        }
    }

    /**
     * Registra el desembolso de manera atómica. El documento del préstamo
     * cambia de estado y se crea un único documento de auditoría. La consulta
     * del saldo y las tres escrituras forman parte de la misma transacción.
     */
    fun registerDisbursement(
        natilleraId: String,
        loan: LoanForDisbursement,
        method: String,
        referenceInput: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        val reference = referenceInput.trim()

        if (method !in allowedMethods) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "Selecciona un método de desembolso válido."
                    )
                )
            )
            return
        }

        if (reference.length > 100) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "La referencia no puede superar 100 caracteres."
                    )
                )
            )
            return
        }

        if (
            (method == METHOD_TRANSFER || method == METHOD_DEPOSIT) &&
            reference.length !in 3..100
        ) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "Para transferencia o consignación, escribe una " +
                            "referencia de al menos 3 caracteres."
                    )
                )
            )
            return
        }

        validateActiveAdmin(natilleraId, "validacion_admin_desembolso") { adminResult ->
            adminResult.fold(
                onSuccess = { adminUid ->
                    val natilleraRef = firestore.collection("natilleras")
                        .document(natilleraId)

                    val loanRef = natilleraRef.collection("prestamos")
                        .document(loan.id)

                    val cashCollection = natilleraRef.collection("movimientosCaja")
                    val cashQuery = cashCollection
                        .whereEqualTo("natilleraId", natilleraId)

                    val disbursementRef = loanRef.collection("desembolsos")
                        .document(DISBURSEMENT_DOCUMENT_ID)

                    val cashMovementRef = cashCollection.document(loan.id)

                    /*
                     * Se consulta el libro fuera de la transacción (Firestore no
                     * permite transaction.get(Query) en el SDK Android). La
                     * revisión de control se lee antes de esa consulta y se vuelve
                     * a validar dentro de la transacción. Todos los flujos
                     * financieros deben incrementar el control de caja.
                     */
                    val controlRef = CashboxConcurrency.document(firestore, natilleraId)
                    controlRef.get()
                        .addOnSuccessListener { controlBefore ->
                            val expectedRevision = controlBefore.getLong("revision") ?: 0L
                    cashQuery.get()
                        .addOnSuccessListener { cashSnapshot ->
                            firestore.runTransaction { transaction ->
                                // Todas las lecturas transaccionales van antes de escribir.
                                val current = transaction.get(loanRef)
                                val existingCashMovement = transaction.get(cashMovementRef)
                                val controlCurrent = transaction.get(controlRef)
                                val currentRevision = controlCurrent.getLong("revision") ?: 0L

                                if (currentRevision != expectedRevision) {
                                    throw IllegalStateException(
                                        "La caja cambió mientras se verificaba el saldo. " +
                                            "Actualiza la pantalla e intenta nuevamente."
                                    )
                                }

                                if (
                                    !current.exists() ||
                                    current.getString("natilleraId") != natilleraId ||
                                    current.getString("estado") != STATUS_PENDING
                                ) {
                                    throw IllegalStateException(
                                        "Este préstamo ya fue procesado o no pertenece " +
                                            "a esta natillera. Actualiza la pantalla."
                                    )
                                }

                                val currentAmount = current.getLong("montoAprobado")
                                if (
                                    currentAmount == null ||
                                    currentAmount <= 0L ||
                                    currentAmount != loan.montoAprobado
                                ) {
                                    throw IllegalStateException(
                                        "El monto aprobado cambió o no es válido. " +
                                            "Actualiza la pantalla antes de continuar."
                                    )
                                }

                                if (existingCashMovement.exists() ||
                                    cashSnapshot.documents.any { it.id == loan.id }
                                ) {
                                    throw IllegalStateException(
                                        "Ya existe un movimiento de caja para este préstamo. " +
                                            "Revisa la conciliación antes de continuar."
                                    )
                                }

                                val responsibleUid =
                                    current.getString("responsableUid")
                                        ?.takeIf { it.isNotBlank() }
                                        ?: throw IllegalStateException(
                                            "El préstamo no tiene un asociado responsable válido."
                                        )

                                val responsibleName =
                                    current.getString("responsableNombre")
                                        ?.takeIf { it.isNotBlank() }
                                        ?: throw IllegalStateException(
                                            "El préstamo no contiene el nombre del asociado."
                                        )

                                // Recalcula el disponible desde la lectura del libro de caja.
                                var totalIngresos = 0L
                                var totalEgresos = 0L

                                cashSnapshot.documents.forEach { movement ->
                                    val movementAmount = movement.getLong("monto")
                                        ?: throw IllegalStateException(
                                            "No se puede verificar la caja: el movimiento " +
                                                "${movement.id} no tiene un monto entero válido."
                                        )

                                    if (movementAmount <= 0L) {
                                        throw IllegalStateException(
                                            "No se puede verificar la caja: el movimiento " +
                                                "${movement.id} tiene un monto no positivo."
                                        )
                                    }

                                    val movementType = movement.getString("tipo")
                                    val source = movement.getString("fuente")

                                    // Fuentes que mueven la caja: ahorros, préstamos, actividades y ventas de
                                    // boletas (incluidos los reversos al eliminar actividades o ventas).
                                    val validSource = source in setOf(
                                        CashMovement.SOURCE_MANUAL,
                                        CashMovement.SOURCE_ASSOCIATE_SAVINGS,
                                        CashMovement.SOURCE_MINOR_SAVINGS,
                                        CashMovement.SOURCE_LOAN_PAYMENT,
                                        CashMovement.SOURCE_LOAN_DISBURSEMENT,
                                        CashMovement.SOURCE_ACTIVITY,
                                        ActivitiesRepository.SOURCE_ACTIVITY_REVERSAL,
                                        TicketSalesRepository.SOURCE_TICKET_PAYMENT,
                                        TicketSalesRepository.SOURCE_TICKET_EXPENSE,
                                        TicketSalesRepository.SOURCE_TICKET_REFUND
                                    )

                                    if (!validSource) {
                                        throw IllegalStateException(
                                            "No se puede verificar la caja: el movimiento " +
                                                "${movement.id} tiene una fuente ausente o desconocida."
                                        )
                                    }

                                    val expectedTypeIsValid = when (source) {
                                        CashMovement.SOURCE_MANUAL ->
                                            movementType in setOf("INGRESO", "EGRESO")

                                        CashMovement.SOURCE_ASSOCIATE_SAVINGS,
                                        CashMovement.SOURCE_MINOR_SAVINGS,
                                        CashMovement.SOURCE_LOAN_PAYMENT ->
                                            movementType == "INGRESO"

                                        CashMovement.SOURCE_LOAN_DISBURSEMENT ->
                                            movementType == "EGRESO"

                                        // Recaudo de boletas: siempre entra dinero.
                                        TicketSalesRepository.SOURCE_TICKET_PAYMENT ->
                                            movementType == "INGRESO"

                                        // Gasto de cierre de una venta de boletas: siempre sale dinero.
                                        TicketSalesRepository.SOURCE_TICKET_EXPENSE ->
                                            movementType == "EGRESO"

                                        // Resultado de una actividad (ganancia o pérdida) y sus reversos:
                                        // pueden entrar o salir según el caso.
                                        CashMovement.SOURCE_ACTIVITY,
                                        ActivitiesRepository.SOURCE_ACTIVITY_REVERSAL,
                                        TicketSalesRepository.SOURCE_TICKET_REFUND ->
                                            movementType in setOf("INGRESO", "EGRESO")

                                        else -> false
                                    }

                                    if (!expectedTypeIsValid) {
                                        throw IllegalStateException(
                                            "No se puede verificar la caja: el movimiento " +
                                                "${movement.id} tiene una fuente y un tipo incompatibles."
                                        )
                                    }

                                    when (movementType) {
                                        "INGRESO" -> {
                                            totalIngresos = Math.addExact(
                                                totalIngresos,
                                                movementAmount
                                            )
                                        }

                                        "EGRESO" -> {
                                            totalEgresos = Math.addExact(
                                                totalEgresos,
                                                movementAmount
                                            )
                                        }

                                        else -> throw IllegalStateException(
                                            "No se puede verificar la caja: el movimiento " +
                                                "${movement.id} no tiene tipo INGRESO o EGRESO."
                                        )
                                    }

                                    // No se acepta saldo inicial manual heredado.
                                    if (
                                        source == CashMovement.SOURCE_MANUAL &&
                                        movement.getString("categoria") ==
                                        CashMovement.CATEGORY_OPENING_BALANCE
                                    ) {
                                        throw IllegalStateException(
                                            "Se encontró un saldo inicial manual heredado " +
                                                "(${movement.id}). Revisa la conciliación antes " +
                                                "de autorizar desembolsos."
                                        )
                                    }
                                }

                                val availableBalance = Math.subtractExact(
                                    totalIngresos,
                                    totalEgresos
                                )

                                if (availableBalance < currentAmount) {
                                    throw IllegalStateException(
                                        "Fondos insuficientes para desembolsar este préstamo.\n\n" +
                                            "Disponible en caja: $availableBalance COP\n" +
                                            "Desembolso solicitado: $currentAmount COP\n" +
                                            "Faltante: ${currentAmount - availableBalance} COP.\n\n" +
                                            "El préstamo permanece pendiente de desembolso."
                                    )
                                }

                                val updateLoan = mapOf<String, Any>(
                                    "estado" to STATUS_DISBURSED,
                                    "desembolsoAt" to FieldValue.serverTimestamp(),
                                    "desembolsadoBy" to adminUid,
                                    "metodoDesembolso" to method,
                                    "referenciaDesembolso" to reference
                                )

                                val auditRecord = hashMapOf<String, Any>(
                                    "natilleraId" to natilleraId,
                                    "loanId" to loan.id,
                                    "montoDesembolsado" to currentAmount,
                                    "metodoDesembolso" to method,
                                    "referencia" to reference,
                                    "fechaDesembolso" to FieldValue.serverTimestamp(),
                                    "registradoPor" to adminUid
                                )

                                val cashMovement = hashMapOf<String, Any>(
                                    "natilleraId" to natilleraId,
                                    "tipo" to CashMovement.TYPE_EXPENSE,
                                    "fuente" to CashMovement.SOURCE_LOAN_DISBURSEMENT,
                                    "categoria" to CashMovement.CATEGORY_LOAN_DISBURSEMENT,
                                    "concepto" to "Desembolso de préstamo · $responsibleName",
                                    "monto" to currentAmount,
                                    "medio" to method,
                                    "referencia" to reference,
                                    "nota" to "",
                                    "fechaMovimiento" to FieldValue.serverTimestamp(),
                                    "creadoAt" to FieldValue.serverTimestamp(),
                                    "registradoPor" to adminUid,
                                    "loanId" to loan.id,
                                    "responsableUid" to responsibleUid,
                                    "responsableNombre" to responsibleName
                                )

                                CashboxConcurrency.increment(
                                    transaction = transaction,
                                    controlRef = controlRef,
                                    snapshot = controlCurrent,
                                    natilleraId = natilleraId,
                                    adminUid = adminUid
                                )
                                transaction.update(loanRef, updateLoan)
                                transaction.set(disbursementRef, auditRecord)
                                transaction.set(cashMovementRef, cashMovement)

                                Unit
                            }
                                .addOnSuccessListener {
                                    onResult(Result.success(Unit))
                                }
                                .addOnFailureListener { exception ->
                                    onResult(Result.failure(friendlyError(exception, "transaccion_desembolso")))
                                }
                        }
                        .addOnFailureListener { exception ->
                            onResult(Result.failure(friendlyError(exception, "consulta_movimientos_caja")))
                        }
                        }
                        .addOnFailureListener { exception ->
                            onResult(Result.failure(friendlyError(exception, "lectura_control_caja")))
                        }
                },
                onFailure = { error ->
                    onResult(Result.failure(error))
                }
            )
        }
    }

    /** Verifica también los datos de autorización; el extra de la Activity no basta. */
    private fun validateActiveAdmin(
        natilleraId: String,
        stage: String,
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

                if (valid) {
                    onResult(Result.success(uid))
                } else {
                    onResult(Result.failure(IllegalStateException(
                        "Solo un administrador activo de esta natillera puede registrar desembolsos."
                    )))
                }
            }
            .addOnFailureListener { onResult(Result.failure(friendlyError(it, stage))) }
    }

    /** Registra la excepción original para identificar la etapa y el código real de Firebase. */
    private fun friendlyError(exception: Exception, stage: String): Exception {
        val firestoreException = exception as? FirebaseFirestoreException
        val code = firestoreException?.code

        // El stack trace conserva la causa original que la interfaz normalmente oculta.
        Log.e(
            "FamiNatiDisbursement",
            "Fallo en etapa=$stage; firestoreCode=${code ?: "NO_FIRESTORE_CODE"}; " +
                "message=${exception.message}",
            exception
        )

        val message = when (code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Firestore denegó el desembolso. Verifica que hayas publicado las reglas específicas de desembolso."
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "Firebase no está disponible. Comprueba la conexión a Internet."
            FirebaseFirestoreException.Code.ABORTED ->
                "La operación entró en conflicto con otro cambio. Actualiza la lista e inténtalo de nuevo."
            else -> exception.localizedMessage ?: "No se pudo registrar el desembolso."
        }
        return IllegalStateException(message, exception)
    }
}
