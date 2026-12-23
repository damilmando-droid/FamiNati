package com.faminati.app.data.remote

import android.util.Log
import com.faminati.app.feature.loans.LoanForPayment
import com.faminati.app.feature.loans.LoanPaymentRecord
import com.faminati.app.feature.loans.LoanPaymentResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/** Registro de pagos con actualización atómica del préstamo y su auditoría. */
class LoanPaymentsRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {

    companion object {
        const val TYPE_INSTALLMENT = "CUOTA"
        const val TYPE_CAPITAL = "ABONO_CAPITAL"
        const val TYPE_INTEREST = "SOLO_INTERESES"

        const val STATUS_PENDING_DISBURSEMENT = "APROBADO_PENDIENTE_DESEMBOLSO"
        const val STATUS_DISBURSED = "DESEMBOLSADO"
        const val STATUS_PARTIAL = "PAGO_PARCIAL"
        const val STATUS_PAID = "PAGADO"

        const val METHOD_CASH = "EFECTIVO"
        const val METHOD_TRANSFER = "TRANSFERENCIA"
        const val METHOD_DEPOSIT = "CONSIGNACION"
        const val METHOD_OTHER = "OTRO"

        val allowedPaymentMethods = setOf(
            METHOD_CASH,
            METHOD_TRANSFER,
            METHOD_DEPOSIT,
            METHOD_OTHER
        )

        val allowedTypes = setOf(TYPE_INSTALLMENT, TYPE_CAPITAL, TYPE_INTEREST)
        private const val TAG = "FamiNatiLoanPayments"

        private val payableStatuses = setOf(
            STATUS_DISBURSED,
            STATUS_PARTIAL,
            STATUS_PAID
        )

        private val memberVisibleStatuses = setOf(
            STATUS_PENDING_DISBURSEMENT,
            STATUS_DISBURSED,
            STATUS_PARTIAL,
            STATUS_PAID
        )
    }

    /**
     * Carga préstamos según el perfil real autenticado.
     * El administrador ve los préstamos de la natillera; el asociado solo ve
     * los suyos y puede consultar el estado, importes e historial.
     */
    fun loadLoans(
        natilleraId: String,
        onResult: (Result<List<LoanForPayment>>) -> Unit
    ) {
        validateActiveViewer(natilleraId) { accessResult ->
            accessResult.fold(
                onSuccess = { access ->
                    val base = firestore.collection("natilleras")
                        .document(natilleraId)
                        .collection("prestamos")

                    val query = if (access.role == "ADMIN") {
                        base.whereEqualTo("natilleraId", natilleraId)
                    } else {
                        base.whereEqualTo("natilleraId", natilleraId)
                            .whereEqualTo("responsableUid", access.uid)
                    }

                    query.get()
                        .addOnSuccessListener { snapshot ->
                            val allowedStatuses = if (access.role == "ADMIN") {
                                payableStatuses
                            } else {
                                memberVisibleStatuses
                            }

                            val loans = snapshot.documents.mapNotNull { doc ->
                                val state = doc.getString("estado")
                                    ?: return@mapNotNull null
                                if (state !in allowedStatuses) return@mapNotNull null

                                val uid = doc.getString("responsableUid")
                                    ?: return@mapNotNull null
                                val name = doc.getString("responsableNombre")
                                    ?: return@mapNotNull null
                                val principal = doc.getLong("montoAprobado")
                                    ?: return@mapNotNull null
                                val interest = doc.getLong("interesTotal")
                                    ?: return@mapNotNull null
                                val total = doc.getLong("totalAPagar")
                                    ?: return@mapNotNull null
                                val balance = doc.getLong("saldoPendiente")
                                    ?: return@mapNotNull null

                                LoanForPayment(
                                    id = doc.id,
                                    responsableUid = uid,
                                    responsableNombre = name,
                                    montoAprobado = principal,
                                    interesTotal = interest,
                                    totalAPagar = total,
                                    totalAbonado = doc.getLong("totalAbonado") ?: 0L,
                                    saldoPendiente = balance,
                                    capitalAbonado = doc.getLong("capitalAbonado") ?: 0L,
                                    interesAbonado = doc.getLong("interesAbonado") ?: 0L,
                                    cuotaBase = doc.getLong("cuotaBase") ?: 0L,
                                    estado = state
                                )
                            }.sortedWith(
                                compareBy<LoanForPayment> {
                                    if (it.saldoPendiente == 0L) 1 else 0
                                }.thenBy { it.responsableNombre.lowercase() }
                            )

                            onResult(Result.success(loans))
                        }
                        .addOnFailureListener { exception ->
                            onResult(Result.failure(friendlyError(exception)))
                        }
                },
                onFailure = { error -> onResult(Result.failure(error)) }
            )
        }
    }

    /**
     * Registra un pago con una transacción atómica: actualiza el préstamo,
     * crea el historial inmutable del pago y crea su ingreso en caja.
     *
     * CUOTA aplica primero a intereses pendientes y después a capital.
     * ABONO_CAPITAL reduce solo capital. SOLO_INTERESES reduce solo intereses.
     */
    fun registerPayment(
        natilleraId: String,
        loan: LoanForPayment,
        amount: Long,
        paymentType: String,
        paymentMethod: String,
        noteInput: String,
        onResult: (Result<LoanPaymentResult>) -> Unit
    ) {
        val note = noteInput.trim()

        if (paymentType !in allowedTypes) {
            onResult(
                Result.failure(
                    IllegalArgumentException("Selecciona un tipo de pago válido.")
                )
            )
            return
        }

        if (paymentMethod !in allowedPaymentMethods) {
            onResult(
                Result.failure(
                    IllegalArgumentException("Selecciona un medio de pago válido.")
                )
            )
            return
        }

        if (amount <= 0L || amount > 1_000_000_000L) {
            onResult(
                Result.failure(
                    IllegalArgumentException(
                        "El valor del pago debe ser mayor que cero y no superar $1.000.000.000 COP."
                    )
                )
            )
            return
        }

        if (note.length > 200) {
            onResult(
                Result.failure(
                    IllegalArgumentException("La nota no puede superar 200 caracteres.")
                )
            )
            return
        }

        validateActiveAdmin(natilleraId) { adminResult ->
            adminResult.fold(
                onSuccess = { adminUid ->
                    val loanRef = firestore.collection("natilleras")
                        .document(natilleraId)
                        .collection("prestamos")
                        .document(loan.id)

                    // Generar los IDs fuera de la transacción evita que cambien
                    // si Firestore vuelve a ejecutar el bloque por un reintento.
                    val paymentRef = loanRef.collection("pagos").document()

                    // IMPORTANTE: las reglas requieren que el ID del movimiento
                    // de caja sea exactamente igual al ID del documento del pago.
                    val cashMovementRef = firestore.collection("natilleras")
                        .document(natilleraId)
                        .collection("movimientosCaja")
                        .document(paymentRef.id)
                    val controlRef = CashboxConcurrency.document(firestore, natilleraId)

                    firestore.runTransaction { transaction ->
                        val current = transaction.get(loanRef)
                        val controlCurrent = transaction.get(controlRef)

                        if (
                            !current.exists() ||
                            current.getString("natilleraId") != natilleraId
                        ) {
                            throw IllegalStateException(
                                "El préstamo no existe en esta natillera."
                            )
                        }

                        val state = current.getString("estado").orEmpty()
                        if (state !in setOf(STATUS_DISBURSED, STATUS_PARTIAL)) {
                            throw IllegalStateException(
                                if (state == STATUS_PAID) {
                                    "Este préstamo ya está pagado por completo."
                                } else {
                                    "El préstamo todavía no está desembolsado o ya fue procesado. Actualiza la lista."
                                }
                            )
                        }

                        val principal = current.getLong("montoAprobado")
                            ?: throw IllegalStateException(
                                "El préstamo no contiene un capital válido."
                            )
                        val interest = current.getLong("interesTotal")
                            ?: throw IllegalStateException(
                                "El préstamo no contiene los intereses pactados."
                            )
                        val totalDue = current.getLong("totalAPagar")
                            ?: throw IllegalStateException(
                                "El préstamo no contiene el total pactado."
                            )
                        val paid = current.getLong("totalAbonado") ?: 0L
                        val balance = current.getLong("saldoPendiente")
                            ?: throw IllegalStateException(
                                "El préstamo no contiene un saldo válido."
                            )
                        val capitalPaid = current.getLong("capitalAbonado") ?: 0L
                        val interestPaid = current.getLong("interesAbonado") ?: 0L
                        val paymentCount = current.getLong("numeroPagos") ?: 0L
                        val currentName = current.getString("responsableNombre")
                            ?: loan.responsableNombre
                        val currentResponsibleUid = current.getString("responsableUid")
                            ?: loan.responsableUid

                        if (
                            principal <= 0L ||
                            interest < 0L ||
                            totalDue != principal + interest
                        ) {
                            throw IllegalStateException(
                                "Los valores del préstamo no son consistentes. No se registró el pago."
                            )
                        }

                        if (
                            capitalPaid !in 0L..principal ||
                            interestPaid !in 0L..interest ||
                            paid != capitalPaid + interestPaid ||
                            balance != (principal - capitalPaid) + (interest - interestPaid) ||
                            paid + balance != totalDue
                        ) {
                            throw IllegalStateException(
                                "El saldo acumulado no coincide con los movimientos registrados. " +
                                        "No se registró el pago; revisa el historial del préstamo."
                            )
                        }

                        if (amount > balance) {
                            throw IllegalArgumentException(
                                "El pago no puede superar el saldo pendiente de ${balance} COP."
                            )
                        }

                        val remainingInterest = interest - interestPaid
                        val remainingCapital = principal - capitalPaid
                        val interestApplied: Long
                        val capitalApplied: Long

                        when (paymentType) {
                            TYPE_INSTALLMENT -> {
                                interestApplied = minOf(amount, remainingInterest)
                                capitalApplied = amount - interestApplied
                            }

                            TYPE_CAPITAL -> {
                                if (amount > remainingCapital) {
                                    throw IllegalArgumentException(
                                        "El abono supera el capital que falta por pagar: ${remainingCapital} COP."
                                    )
                                }
                                interestApplied = 0L
                                capitalApplied = amount
                            }

                            TYPE_INTEREST -> {
                                if (amount > remainingInterest) {
                                    throw IllegalArgumentException(
                                        "El pago supera los intereses pendientes: ${remainingInterest} COP."
                                    )
                                }
                                interestApplied = amount
                                capitalApplied = 0L
                            }

                            else -> throw IllegalArgumentException("Tipo de pago no válido.")
                        }

                        val newCapitalPaid = capitalPaid + capitalApplied
                        val newInterestPaid = interestPaid + interestApplied
                        val newTotalPaid = paid + amount
                        val newBalance = balance - amount
                        val newPaymentCount = paymentCount + 1L
                        val newState = if (newBalance == 0L) STATUS_PAID else STATUS_PARTIAL

                        if (
                            newCapitalPaid > principal ||
                            newInterestPaid > interest ||
                            newCapitalPaid + newInterestPaid != newTotalPaid ||
                            (principal - newCapitalPaid) +
                            (interest - newInterestPaid) != newBalance
                        ) {
                            throw IllegalStateException(
                                "El cálculo del pago no cuadra con el saldo. No se registró la operación."
                            )
                        }

                        val paymentData = hashMapOf<String, Any>(
                            "natilleraId" to natilleraId,
                            "loanId" to loan.id,
                            "responsableUid" to currentResponsibleUid,
                            "responsableNombre" to currentName,
                            "monto" to amount,
                            "tipoPago" to paymentType,
                            "metodoPago" to paymentMethod,
                            "capitalAplicado" to capitalApplied,
                            "interesAplicado" to interestApplied,
                            "saldoAnterior" to balance,
                            "saldoNuevo" to newBalance,
                            "totalAbonadoAnterior" to paid,
                            "totalAbonadoNuevo" to newTotalPaid,
                            "nota" to note,
                            "fechaPago" to FieldValue.serverTimestamp(),
                            "registradoPor" to adminUid,
                            "numeroPago" to newPaymentCount
                        )

                        CashboxConcurrency.increment(
                            transaction = transaction,
                            controlRef = controlRef,
                            snapshot = controlCurrent,
                            natilleraId = natilleraId,
                            adminUid = adminUid
                        )

                        transaction.update(
                            loanRef,
                            mapOf(
                                "estado" to newState,
                                "totalAbonado" to newTotalPaid,
                                "saldoPendiente" to newBalance,
                                "capitalAbonado" to newCapitalPaid,
                                "interesAbonado" to newInterestPaid,
                                "numeroPagos" to newPaymentCount,
                                "ultimoPagoAt" to FieldValue.serverTimestamp(),
                                "ultimoPagoBy" to adminUid,
                                "ultimoPagoId" to paymentRef.id
                            )
                        )

                        val cashMovementData = hashMapOf<String, Any>(
                            "natilleraId" to natilleraId,
                            "tipo" to "INGRESO",
                            "fuente" to "PAGO_PRESTAMO",
                            "categoria" to "PAGO_PRESTAMO",
                            "concepto" to "Pago de préstamo · $currentName",
                            "monto" to amount,
                            "medio" to paymentMethod,
                            "referencia" to paymentRef.id,
                            "nota" to note,
                            "fechaMovimiento" to FieldValue.serverTimestamp(),
                            "creadoAt" to FieldValue.serverTimestamp(),
                            "registradoPor" to adminUid,
                            "loanId" to loan.id,
                            "paymentId" to paymentRef.id,
                            "responsableUid" to currentResponsibleUid,
                            "responsableNombre" to currentName,
                            "tipoPago" to paymentType,
                            "capitalAplicado" to capitalApplied,
                            "interesAplicado" to interestApplied,
                            "saldoAnterior" to balance,
                            "saldoNuevo" to newBalance
                        )

                        transaction.set(paymentRef, paymentData)
                        transaction.set(cashMovementRef, cashMovementData)

                        LoanPaymentResult(
                            paymentId = paymentRef.id,
                            monto = amount,
                            tipoPago = paymentType,
                            capitalAplicado = capitalApplied,
                            interesAplicado = interestApplied,
                            saldoAnterior = balance,
                            saldoNuevo = newBalance,
                            numeroPago = newPaymentCount,
                            estadoNuevo = newState
                        )
                    }
                        .addOnSuccessListener { result ->
                            onResult(Result.success(result))
                        }
                        .addOnFailureListener { exception ->
                            Log.e(
                                TAG,
                                "Falló la transacción de pago. natilleraId=$natilleraId, " +
                                        "loanId=${loan.id}, paymentId=${paymentRef.id}, " +
                                        "cashMovementId=${cashMovementRef.id}",
                                exception
                            )
                            onResult(Result.failure(friendlyError(exception)))
                        }
                },
                onFailure = { error -> onResult(Result.failure(error)) }
            )
        }
    }

    /** Historial de pagos. El asociado solo consulta el historial de su préstamo. */
    fun loadPaymentHistory(
        natilleraId: String,
        loan: LoanForPayment,
        onResult: (Result<List<LoanPaymentRecord>>) -> Unit
    ) {
        validateActiveViewer(natilleraId) { accessResult ->
            accessResult.fold(
                onSuccess = { access ->
                    val base = firestore.collection("natilleras")
                        .document(natilleraId)
                        .collection("prestamos")
                        .document(loan.id)
                        .collection("pagos")

                    var query = base.whereEqualTo("natilleraId", natilleraId)
                    if (access.role == "ASOCIADO") {
                        query = query.whereEqualTo("responsableUid", access.uid)
                    }

                    query.get()
                        .addOnSuccessListener { snapshot ->
                            val records = snapshot.documents.mapNotNull { doc ->
                                val amount = doc.getLong("monto")
                                    ?: return@mapNotNull null
                                val type = doc.getString("tipoPago")
                                    ?: return@mapNotNull null
                                val capital = doc.getLong("capitalAplicado")
                                    ?: return@mapNotNull null
                                val interest = doc.getLong("interesAplicado")
                                    ?: return@mapNotNull null
                                val previousBalance = doc.getLong("saldoAnterior")
                                    ?: return@mapNotNull null
                                val newBalance = doc.getLong("saldoNuevo")
                                    ?: return@mapNotNull null

                                LoanPaymentRecord(
                                    id = doc.id,
                                    loanId = loan.id,
                                    responsableNombre = doc.getString("responsableNombre")
                                        ?: loan.responsableNombre,
                                    monto = amount,
                                    tipoPago = type,
                                    metodoPago = doc.getString("metodoPago")
                                        ?: "NO_ESPECIFICADO",
                                    capitalAplicado = capital,
                                    interesAplicado = interest,
                                    saldoAnterior = previousBalance,
                                    saldoNuevo = newBalance,
                                    nota = doc.getString("nota").orEmpty(),
                                    registradoPor = doc.getString("registradoPor").orEmpty(),
                                    fechaPagoMillis = doc.getTimestamp("fechaPago")
                                        ?.toDate()?.time ?: 0L,
                                    numeroPago = doc.getLong("numeroPago") ?: 0L
                                )
                            }.sortedByDescending { it.fechaPagoMillis }

                            onResult(Result.success(records))
                        }
                        .addOnFailureListener { exception ->
                            onResult(Result.failure(friendlyError(exception)))
                        }
                },
                onFailure = { error -> onResult(Result.failure(error)) }
            )
        }
    }

    private data class UserAccess(
        val uid: String,
        val role: String
    )

    /** Valida el perfil real; el rol recibido por Intent no autoriza accesos. */
    private fun validateActiveViewer(
        natilleraId: String,
        onResult: (Result<UserAccess>) -> Unit
    ) {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            onResult(
                Result.failure(
                    IllegalStateException("La sesión no está disponible. Inicia sesión otra vez.")
                )
            )
            return
        }

        if (natilleraId.isBlank()) {
            onResult(
                Result.failure(
                    IllegalArgumentException("No se recibió el identificador de la natillera.")
                )
            )
            return
        }

        firestore.collection("users")
            .document(uid)
            .get()
            .addOnSuccessListener { profile ->
                val role = profile.getString("rol").orEmpty()
                val valid = profile.exists() &&
                        profile.getBoolean("activo") == true &&
                        role in setOf("ADMIN", "ASOCIADO") &&
                        profile.getString("natilleraId") == natilleraId

                if (valid) {
                    onResult(Result.success(UserAccess(uid, role)))
                } else {
                    onResult(
                        Result.failure(
                            IllegalStateException(
                                "Tu perfil no está activo o no pertenece a esta natillera."
                            )
                        )
                    )
                }
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    /** Solo el administrador activo de la natillera puede registrar pagos. */
    private fun validateActiveAdmin(
        natilleraId: String,
        onResult: (Result<String>) -> Unit
    ) {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            onResult(
                Result.failure(
                    IllegalStateException("La sesión no está disponible. Inicia sesión otra vez.")
                )
            )
            return
        }

        if (natilleraId.isBlank()) {
            onResult(
                Result.failure(
                    IllegalArgumentException("No se recibió el identificador de la natillera.")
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
                                "Solo un administrador activo de esta natillera puede registrar pagos."
                            )
                        )
                    )
                }
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    /** Conserva en Logcat el detalle original de Firebase para depuración. */
    private fun friendlyError(exception: Exception): Exception {
        val firestoreException = exception as? FirebaseFirestoreException
        val code = firestoreException?.code?.name ?: exception.javaClass.simpleName
        val detail = firestoreException?.message
            ?: exception.localizedMessage
            ?: exception.message
            ?: "Firebase no proporcionó detalles adicionales."

        Log.e(TAG, "Error en LoanPaymentsRepository. Código=$code. Detalle=$detail", exception)

        val userMessage = when (firestoreException?.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Firestore denegó el registro del pago (PERMISSION_DENIED). Detalle: $detail"
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "Firebase no está disponible. Comprueba la conexión e inténtalo de nuevo."
            else -> detail
        }

        return IllegalStateException(userMessage, exception)
    }

}
