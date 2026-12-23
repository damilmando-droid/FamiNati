package com.faminati.app.data.remote

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.QuerySnapshot

/**
 * Genera un informe de conciliación de caja en SOLO LECTURA.
 *
 * Compara el libro de caja contra los documentos que originan aportes,
 * pagos de préstamos y desembolsos. Nunca crea, modifica ni elimina datos.
 */
class CashboxReconciliationRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {

    data class ReconciliationReport(
        val natilleraId: String,
        val totalMovimientos: Int,
        val totalIngresos: Long,
        val totalEgresos: Long,
        val saldoContable: Long,
        val movimientosSinClasificar: Int,
        val movimientosConMontoInvalido: Int,
        val observaciones: List<String>,
        val origenesVerificados: Int = 0,
        val movimientosSinOrigen: Int = 0,
        val origenesSinMovimientoCaja: Int = 0,
        val inconsistenciasDeOrigen: Int = 0
    )

    /**
     * Verifica el perfil del administrador y consulta las colecciones
     * que intervienen en la conciliación.
     */
    fun generateReport(
        natilleraId: String,
        onResult: (Result<ReconciliationReport>) -> Unit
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

                val authorized =
                    profile.exists() &&
                            profile.getBoolean("activo") == true &&
                            profile.getString("rol") == "ADMIN" &&
                            profile.getString("natilleraId") == natilleraId

                if (!authorized) {
                    onResult(
                        Result.failure(
                            IllegalStateException(
                                "Solo un administrador activo de esta natillera " +
                                        "puede consultar la conciliación."
                            )
                        )
                    )
                    return@addOnSuccessListener
                }

                val natilleraRef = firestore.collection("natilleras")
                    .document(natilleraId)

                val tasks: List<Task<QuerySnapshot>> = listOf(
                    natilleraRef.collection(COLLECTION_CASH)
                        .whereEqualTo("natilleraId", natilleraId)
                        .get(),

                    natilleraRef.collection(COLLECTION_SAVINGS)
                        .whereEqualTo("natilleraId", natilleraId)
                        .get(),

                    natilleraRef.collection(COLLECTION_LOANS)
                        .whereEqualTo("natilleraId", natilleraId)
                        .get(),

                    natilleraRef.collection(COLLECTION_ACTIVITIES)
                        .whereEqualTo("natilleraId", natilleraId)
                        .get(),

                    natilleraRef.collection(COLLECTION_ACTIVITY_RESULTS)
                        .whereEqualTo("natilleraId", natilleraId)
                        .get()
                )

                Tasks.whenAllSuccess<QuerySnapshot>(tasks)
                    .addOnSuccessListener { snapshots ->

                        val cashSnapshot = snapshots[0]
                        val savingsSnapshot = snapshots[1]
                        val loansSnapshot = snapshots[2]
                        val activitiesSnapshot = snapshots[3]
                        val activityResultsSnapshot = snapshots[4]
                        val loans = loansSnapshot.documents

                        // Lee los pagos de cada préstamo por separado.
                        val paymentTasks: List<Task<QuerySnapshot>> =
                            loans.map { loan ->
                                loan.reference
                                    .collection(COLLECTION_PAYMENTS)
                                    .whereEqualTo("natilleraId", natilleraId)
                                    .get()
                            }

                        // Lee los comprobantes de desembolso.
                        val disbursementTasks: List<Task<QuerySnapshot>> =
                            loans.map { loan ->
                                loan.reference
                                    .collection(COLLECTION_DISBURSEMENTS)
                                    .whereEqualTo("natilleraId", natilleraId)
                                    .get()
                            }

                        fun build(
                            paymentSnapshots: List<QuerySnapshot>,
                            auditSnapshots: List<QuerySnapshot>
                        ) {
                            try {
                                val payments =
                                    mutableListOf<Pair<String, DocumentSnapshot>>()

                                paymentSnapshots.forEachIndexed { index, snapshot ->
                                    val loanId = loans[index].id

                                    snapshot.documents.forEach { payment ->
                                        payments += loanId to payment
                                    }
                                }

                                val auditsByLoanId =
                                    mutableMapOf<String, DocumentSnapshot>()

                                auditSnapshots.forEachIndexed { index, snapshot ->
                                    val audit = snapshot.documents.firstOrNull {
                                        it.id == DISBURSEMENT_DOCUMENT_ID
                                    }

                                    if (audit != null) {
                                        auditsByLoanId[loans[index].id] = audit
                                    }
                                }

                                val report = createReport(
                                    natilleraId = natilleraId,
                                    cashDocs = cashSnapshot.documents,
                                    savingsDocs = savingsSnapshot.documents,
                                    loanDocs = loans,
                                    payments = payments,
                                    auditsByLoanId = auditsByLoanId,
                                    activityDocs = activitiesSnapshot.documents,
                                    activityResultDocs = activityResultsSnapshot.documents
                                )

                                onResult(Result.success(report))

                            } catch (exception: Exception) {
                                onResult(
                                    Result.failure(
                                        IllegalStateException(
                                            "No se pudo calcular el informe de conciliación: " +
                                                    (
                                                            exception.localizedMessage
                                                                ?: "error de cálculo"
                                                            ),
                                            exception
                                        )
                                    )
                                )
                            }
                        }

                        if (loans.isEmpty()) {
                            build(
                                paymentSnapshots = emptyList(),
                                auditSnapshots = emptyList()
                            )
                        } else {
                            Tasks.whenAllSuccess<QuerySnapshot>(paymentTasks)
                                .addOnSuccessListener { paymentSnapshots ->

                                    Tasks.whenAllSuccess<QuerySnapshot>(
                                        disbursementTasks
                                    )
                                        .addOnSuccessListener { auditSnapshots ->
                                            build(
                                                paymentSnapshots,
                                                auditSnapshots
                                            )
                                        }
                                        .addOnFailureListener { exception ->
                                            onResult(
                                                Result.failure(
                                                    friendlyError(exception)
                                                )
                                            )
                                        }
                                }
                                .addOnFailureListener { exception ->
                                    onResult(
                                        Result.failure(
                                            friendlyError(exception)
                                        )
                                    )
                                }
                        }
                    }
                    .addOnFailureListener { exception ->
                        onResult(
                            Result.failure(
                                friendlyError(exception)
                            )
                        )
                    }
            }
            .addOnFailureListener { exception ->
                onResult(
                    Result.failure(
                        friendlyError(exception)
                    )
                )
            }
    }

    /**
     * Calcula los totales y compara los documentos de origen.
     *
     * Los ingresos y egresos se suman solamente desde movimientosCaja.
     * Los documentos de origen sirven para verificar, no para sumar de nuevo.
     */
    private fun createReport(
        natilleraId: String,
        cashDocs: List<DocumentSnapshot>,
        savingsDocs: List<DocumentSnapshot>,
        loanDocs: List<DocumentSnapshot>,
        payments: List<Pair<String, DocumentSnapshot>>,
        auditsByLoanId: Map<String, DocumentSnapshot>,
        activityDocs: List<DocumentSnapshot>,
        activityResultDocs: List<DocumentSnapshot>
    ): ReconciliationReport {

        var totalIngresos = 0L
        var totalEgresos = 0L
        var movimientosSinClasificar = 0
        var movimientosConMontoInvalido = 0
        val observations = linkedSetOf<String>()

        // 1. Sumar exclusivamente los movimientos de caja.
        // Un saldo inicial manual heredado no forma parte del saldo válido actual.
        cashDocs.forEach { movement ->

            val amount = movement.getLong("monto")

            if (amount == null || amount <= 0L) {
                movimientosConMontoInvalido++
                return@forEach
            }

            if (
                movement.getString("fuente") == "MANUAL" &&
                movement.getString("categoria") == "SALDO_INICIAL"
            ) {
                observations.add(
                    "Caja ${movement.id}: saldo inicial manual heredado; " +
                        "se excluye del saldo contable porque la caja actual " +
                        "comienza en cero."
                )
                return@forEach
            }

            when (movement.getString("tipo")) {
                TYPE_INCOME -> {
                    totalIngresos = Math.addExact(
                        totalIngresos,
                        amount
                    )
                }

                TYPE_EXPENSE -> {
                    totalEgresos = Math.addExact(
                        totalEgresos,
                        amount
                    )
                }

                else -> {
                    movimientosSinClasificar++
                }
            }
        }

        var originsVerified = 0
        var movementsWithoutOrigin = 0
        var originsWithoutCash = 0

        fun issue(message: String) {
            observations.add(message)
        }

        val cashById = cashDocs.associateBy { it.id }
        val savingsById = savingsDocs.associateBy { it.id }
        val loansById = loanDocs.associateBy { it.id }

        val paymentByKey = payments.associate { (loanId, payment) ->
            (loanId to payment.id) to payment
        }

        // ---------------------------------------------------------
        // 2. APORTES DE AHORRO
        //
        // movimientosAhorro/{id}
        // movimientosCaja/ahorro-{id}
        // ---------------------------------------------------------
        savingsDocs.forEach { saving ->

            val savingId = saving.id
            val expectedCashId = "ahorro-$savingId"
            val linkedCashId = saving.getString("cajaMovimientoId")
            val cash = cashById[expectedCashId]

            var valid = true

            if (saving.getString("natilleraId") != natilleraId) {
                issue(
                    "Ahorro $savingId: el natilleraId no coincide."
                )
                valid = false
            }

            if (saving.getString("tipo") != SAVINGS_TYPE) {
                issue(
                    "Ahorro $savingId: el tipo no es $SAVINGS_TYPE."
                )
                valid = false
            }

            val savingAmount = saving.getLong("monto")

            if (savingAmount == null || savingAmount <= 0L) {
                issue(
                    "Ahorro $savingId: el monto está ausente " +
                            "o no es positivo."
                )
                valid = false
            }

            if (linkedCashId != expectedCashId) {
                issue(
                    "Ahorro $savingId: cajaMovimientoId no coincide " +
                            "con el identificador esperado $expectedCashId."
                )
                valid = false
            }

            if (cash == null) {
                issue(
                    "Ahorro $savingId: no existe el movimiento de caja " +
                            "esperado $expectedCashId."
                )

                originsWithoutCash++
                valid = false

            } else {

                if (cash.getLong("monto") != savingAmount) {
                    issue(
                        "Ahorro $savingId: el monto no coincide " +
                                "con caja $expectedCashId."
                    )
                    valid = false
                }

                if (cash.getString("ahorroMovimientoId") != savingId) {
                    issue(
                        "Ahorro $savingId: ahorroMovimientoId no coincide " +
                                "en caja $expectedCashId."
                    )
                    valid = false
                }

                if (cash.getString("tipo") != TYPE_INCOME) {
                    issue(
                        "Ahorro $savingId: el movimiento de caja " +
                                "no está clasificado como INGRESO."
                    )
                    valid = false
                }

                val ownerType = saving.getString("titularTipo")

                val expectedSource = when (ownerType) {
                    "ASOCIADO" -> SOURCE_ASSOCIATE_SAVINGS
                    "MENOR" -> SOURCE_MINOR_SAVINGS
                    else -> null
                }

                if (
                    expectedSource == null ||
                    cash.getString("fuente") != expectedSource
                ) {
                    issue(
                        "Ahorro $savingId: la fuente de caja no " +
                                "corresponde al tipo de titular."
                    )
                    valid = false
                }

                if (
                    cash.getString("titularTipo") != ownerType ||
                    cash.getString("titularId") !=
                    saving.getString("titularId")
                ) {
                    issue(
                        "Ahorro $savingId: el titular no coincide " +
                                "entre ahorro y caja."
                    )
                    valid = false
                }

                if (
                    cash.getString("medio") !=
                    saving.getString("medio")
                ) {
                    issue(
                        "Ahorro $savingId: el medio de pago no coincide " +
                                "entre ahorro y caja."
                    )
                    valid = false
                }

                if (
                    cash.getString("referencia") !=
                    saving.getString("referencia")
                ) {
                    issue(
                        "Ahorro $savingId: la referencia no coincide " +
                                "entre ahorro y caja."
                    )
                    valid = false
                }
            }

            if (valid) {
                originsVerified++
            }
        }

        // También revisar en sentido inverso: caja -> ahorro.
        cashDocs
            .filter {
                it.getString("fuente") in SAVINGS_SOURCES
            }
            .forEach { cash ->

                val savingId =
                    cash.getString("ahorroMovimientoId")

                if (savingId.isNullOrBlank()) {
                    issue(
                        "Caja ${cash.id}: movimiento de ahorro " +
                                "sin ahorroMovimientoId."
                    )

                    movementsWithoutOrigin++
                    return@forEach
                }

                val saving = savingsById[savingId]

                if (saving == null) {
                    issue(
                        "Caja ${cash.id}: no existe el aporte de ahorro " +
                                "$savingId."
                    )

                    movementsWithoutOrigin++

                } else if (cash.id != "ahorro-$savingId") {
                    issue(
                        "Caja ${cash.id}: el ID no corresponde al " +
                                "formato esperado ahorro-$savingId."
                    )
                }
            }

        cashDocs
            .filter {
                it.getString("fuente") in SAVINGS_SOURCES
            }
            .groupBy {
                it.getString("ahorroMovimientoId").orEmpty()
            }
            .filter {
                it.key.isNotBlank() && it.value.size > 1
            }
            .forEach { (savingId, docs) ->
                issue(
                    "Ahorro $savingId: ${docs.size} movimientos de caja " +
                            "apuntan al mismo aporte."
                )
            }

        // ---------------------------------------------------------
        // 3. PAGOS DE PRÉSTAMOS
        //
        // prestamos/{loanId}/pagos/{paymentId}
        // movimientosCaja/{paymentId}
        // ---------------------------------------------------------
        payments.forEach { (pathLoanId, payment) ->

            val paymentId = payment.id
            val cash = cashById[paymentId]

            var valid = true

            if (payment.getString("natilleraId") != natilleraId) {
                issue(
                    "Pago $pathLoanId/$paymentId: " +
                            "el natilleraId no coincide."
                )
                valid = false
            }

            if (payment.getString("loanId") != pathLoanId) {
                issue(
                    "Pago $pathLoanId/$paymentId: el loanId guardado " +
                            "no coincide con la ruta."
                )
                valid = false
            }

            val amount = payment.getLong("monto")

            if (amount == null || amount <= 0L) {
                issue(
                    "Pago $pathLoanId/$paymentId: el monto está " +
                            "ausente o no es positivo."
                )
                valid = false
            }

            val capital = payment.getLong("capitalAplicado")
            val interest = payment.getLong("interesAplicado")

            if (
                amount == null ||
                capital == null ||
                interest == null ||
                capital < 0L ||
                interest < 0L ||
                capital > amount ||
                interest != amount - capital
            ) {
                issue(
                    "Pago $pathLoanId/$paymentId: la distribución " +
                            "entre capital e intereses no suma el monto."
                )
                valid = false
            }

            val previousBalance = payment.getLong("saldoAnterior")
            val newBalance = payment.getLong("saldoNuevo")

            if (
                amount != null &&
                (
                        previousBalance == null ||
                                newBalance == null ||
                                previousBalance < amount ||
                                newBalance != previousBalance - amount
                        )
            ) {
                issue(
                    "Pago $pathLoanId/$paymentId: el saldo anterior " +
                            "y el saldo nuevo no concuerdan con el monto."
                )
                valid = false
            }

            if (cash == null) {
                issue(
                    "Pago $pathLoanId/$paymentId: no existe el " +
                            "movimiento de caja con ID $paymentId."
                )

                originsWithoutCash++
                valid = false

            } else {

                if (
                    cash.getString("tipo") != TYPE_INCOME ||
                    cash.getString("fuente") != SOURCE_LOAN_PAYMENT
                ) {
                    issue(
                        "Pago $pathLoanId/$paymentId: su movimiento " +
                                "de caja no está clasificado como ingreso " +
                                "de pago de préstamo."
                    )
                    valid = false
                }

                if (
                    cash.getString("loanId") != pathLoanId ||
                    cash.getString("paymentId") != paymentId
                ) {
                    issue(
                        "Pago $pathLoanId/$paymentId: las referencias " +
                                "loanId/paymentId de caja no coinciden."
                    )
                    valid = false
                }

                if (cash.getString("referencia") != paymentId) {
                    issue(
                        "Pago $pathLoanId/$paymentId: la referencia " +
                                "de caja no coincide con el ID del pago."
                    )
                    valid = false
                }

                if (cash.getLong("monto") != amount) {
                    issue(
                        "Pago $pathLoanId/$paymentId: el monto no " +
                                "coincide entre el pago y caja."
                    )
                    valid = false
                }

                if (
                    cash.getString("medio") !=
                    payment.getString("metodoPago")
                ) {
                    issue(
                        "Pago $pathLoanId/$paymentId: el medio de pago " +
                                "no coincide entre el pago y caja."
                    )
                    valid = false
                }

                if (
                    cash.getLong("capitalAplicado") != capital ||
                    cash.getLong("interesAplicado") != interest
                ) {
                    issue(
                        "Pago $pathLoanId/$paymentId: capitalAplicado/" +
                                "interesAplicado no coinciden con caja."
                    )
                    valid = false
                }

                if (
                    cash.getLong("saldoAnterior") != previousBalance ||
                    cash.getLong("saldoNuevo") != newBalance
                ) {
                    issue(
                        "Pago $pathLoanId/$paymentId: los saldos del " +
                                "movimiento de caja no coinciden con el pago."
                    )
                    valid = false
                }
            }

            if (valid) {
                originsVerified++
            }
        }

        // También revisar en sentido inverso: caja -> pago.
        cashDocs
            .filter {
                it.getString("fuente") == SOURCE_LOAN_PAYMENT
            }
            .forEach { cash ->

                val loanId = cash.getString("loanId")
                val paymentId = cash.getString("paymentId")

                if (
                    loanId.isNullOrBlank() ||
                    paymentId.isNullOrBlank()
                ) {
                    issue(
                        "Caja ${cash.id}: pago de préstamo sin " +
                                "loanId o paymentId."
                    )

                    movementsWithoutOrigin++
                    return@forEach
                }

                if (cash.id != paymentId) {
                    issue(
                        "Caja ${cash.id}: el ID del movimiento no " +
                                "coincide con paymentId $paymentId."
                    )
                }

                if (paymentByKey[loanId to paymentId] == null) {
                    issue(
                        "Caja ${cash.id}: no existe el pago " +
                                "$loanId/$paymentId."
                    )

                    movementsWithoutOrigin++
                }
            }

        cashDocs
            .filter {
                it.getString("fuente") == SOURCE_LOAN_PAYMENT
            }
            .groupBy {
                (
                        it.getString("loanId").orEmpty()
                        ) to (
                        it.getString("paymentId").orEmpty()
                        )
            }
            .filter {
                it.key.first.isNotBlank() &&
                        it.key.second.isNotBlank() &&
                        it.value.size > 1
            }
            .forEach { (key, docs) ->
                issue(
                    "Pago ${key.first}/${key.second}: ${docs.size} " +
                            "movimientos de caja apuntan al mismo pago."
                )
            }

        // ---------------------------------------------------------
        // 4. DESEMBOLSOS
        //
        // prestamos/{loanId}
        // prestamos/{loanId}/desembolsos/desembolso_inicial
        // movimientosCaja/{loanId}
        // ---------------------------------------------------------
        val disbursedStatuses = setOf(
            "DESEMBOLSADO",
            "PAGO_PARCIAL",
            "PAGADO"
        )

        loanDocs
            .filter {
                it.getString("estado") in disbursedStatuses
            }
            .forEach { loan ->

                val loanId = loan.id
                val amount = loan.getLong("montoAprobado")
                val audit = auditsByLoanId[loanId]
                val cash = cashById[loanId]

                var valid = true

                if (amount == null || amount <= 0L) {
                    issue(
                        "Préstamo $loanId: montoAprobado está " +
                                "ausente o no es positivo."
                    )
                    valid = false
                }

                if (audit == null) {
                    issue(
                        "Préstamo $loanId: está desembolsado pero falta " +
                                "el comprobante desembolsos/" +
                                "$DISBURSEMENT_DOCUMENT_ID."
                    )
                    valid = false

                } else {

                    if (
                        audit.getString("natilleraId") != natilleraId ||
                        audit.getString("loanId") != loanId
                    ) {
                        issue(
                            "Desembolso $loanId: natilleraId/loanId " +
                                    "no coinciden en el comprobante."
                        )
                        valid = false
                    }

                    if (audit.getLong("montoDesembolsado") != amount) {
                        issue(
                            "Desembolso $loanId: montoDesembolsado " +
                                    "no coincide con montoAprobado."
                        )
                        valid = false
                    }

                    if (
                        audit.getString("metodoDesembolso") !=
                        loan.getString("metodoDesembolso")
                    ) {
                        issue(
                            "Desembolso $loanId: el método no coincide " +
                                    "entre préstamo y comprobante."
                        )
                        valid = false
                    }

                    if (
                        audit.getString("referencia") !=
                        loan.getString("referenciaDesembolso")
                    ) {
                        issue(
                            "Desembolso $loanId: la referencia no " +
                                    "coincide entre préstamo y comprobante."
                        )
                        valid = false
                    }
                }

                if (cash == null) {
                    issue(
                        "Préstamo $loanId: está desembolsado pero falta " +
                                "el egreso de caja con ID $loanId."
                    )

                    originsWithoutCash++
                    valid = false

                } else {

                    if (
                        cash.getString("tipo") != TYPE_EXPENSE ||
                        cash.getString("fuente") != SOURCE_LOAN_DISBURSEMENT
                    ) {
                        issue(
                            "Desembolso $loanId: el movimiento relacionado " +
                                    "no está clasificado como EGRESO de desembolso."
                        )
                        valid = false
                    }

                    if (cash.getString("loanId") != loanId) {
                        issue(
                            "Desembolso $loanId: loanId no coincide en caja."
                        )
                        valid = false
                    }

                    if (cash.getLong("monto") != amount) {
                        issue(
                            "Desembolso $loanId: el monto no coincide " +
                                    "entre préstamo y caja."
                        )
                        valid = false
                    }

                    if (
                        cash.getString("medio") !=
                        loan.getString("metodoDesembolso")
                    ) {
                        issue(
                            "Desembolso $loanId: el medio de caja no " +
                                    "coincide con el método del préstamo."
                        )
                        valid = false
                    }

                    if (
                        cash.getString("referencia") !=
                        loan.getString("referenciaDesembolso")
                    ) {
                        issue(
                            "Desembolso $loanId: la referencia de caja " +
                                    "no coincide con el préstamo."
                        )
                        valid = false
                    }
                }

                if (valid) {
                    originsVerified++
                }
            }

        // Revisar también el sentido inverso: caja -> desembolso.
        cashDocs
            .filter {
                it.getString("fuente") == SOURCE_LOAN_DISBURSEMENT
            }
            .forEach { cash ->

                val loanId = cash.getString("loanId")

                if (loanId.isNullOrBlank()) {
                    issue(
                        "Caja ${cash.id}: desembolso sin loanId."
                    )

                    movementsWithoutOrigin++
                    return@forEach
                }

                val loan = loansById[loanId]
                val audit = auditsByLoanId[loanId]

                if (loan == null) {
                    issue(
                        "Caja ${cash.id}: no existe el préstamo $loanId."
                    )

                    movementsWithoutOrigin++

                } else if (
                    loan.getString("estado") !in disbursedStatuses
                ) {
                    issue(
                        "Caja ${cash.id}: existe un egreso de desembolso " +
                                "pero el préstamo $loanId no tiene estado " +
                                "desembolsado."
                    )
                }

                if (audit == null && loan != null) {
                    issue(
                        "Caja ${cash.id}: falta el comprobante de " +
                                "desembolso del préstamo $loanId."
                    )
                }

                if (cash.id != loanId) {
                    issue(
                        "Caja ${cash.id}: el ID no coincide con el " +
                                "ID del préstamo $loanId."
                    )
                }
            }

        cashDocs
            .filter {
                it.getString("fuente") == SOURCE_LOAN_DISBURSEMENT
            }
            .groupBy {
                it.getString("loanId").orEmpty()
            }
            .filter {
                it.key.isNotBlank() && it.value.size > 1
            }
            .forEach { (loanId, docs) ->
                issue(
                    "Desembolso $loanId: ${docs.size} movimientos de " +
                            "caja apuntan al mismo préstamo."
                )
            }

        // ---------------------------------------------------------
        // 5. ACTIVIDADES: comparar ficha pública, resultado privado y caja.
        // ---------------------------------------------------------
        val activitiesById = activityDocs.associateBy { it.id }
        val resultsGroupedByActivityId = activityResultDocs.groupBy {
            it.getString("actividadId") ?: it.id
        }
        // No se usa associateBy directamente: ocultaría silenciosamente resultados duplicados.
        resultsGroupedByActivityId
            .filterValues { it.size > 1 }
            .forEach { (activityId, duplicatedResults) ->
                issue(
                    "Actividad $activityId: existen ${duplicatedResults.size} " +
                        "documentos de resultados vinculados a la misma actividad."
                )
            }
        val resultsByActivityId = resultsGroupedByActivityId.mapValues { (_, docs) ->
            docs.first()
        }
        val activityCashMovements = cashDocs.filter {
            it.getString("fuente") == SOURCE_ACTIVITY
        }

        activityDocs.forEach { activity ->
            if (!resultsByActivityId.containsKey(activity.id)) {
                issue("Actividad ${activity.id}: falta el documento de resultados financieros.")
            }
        }

        activityResultDocs.forEach { activityResult ->
            val activityId = activityResult.getString("actividadId") ?: activityResult.id
            if (!activitiesById.containsKey(activityId)) {
                movementsWithoutOrigin++
                issue("Resultado de actividad $activityId: no existe su ficha de actividad.")
                return@forEach
            }

            val net = activityResult.getLong("resultadoNeto")
            val activityIncome = activityResult.getLong("ingresos")
            val activityExpenses = activityResult.getLong("gastos")
            if (net == null || activityIncome == null || activityExpenses == null) {
                issue("Actividad $activityId: ingresos, gastos o resultado neto ausentes o inválidos.")
                return@forEach
            }
            if (Math.subtractExact(activityIncome, activityExpenses) != net) {
                issue("Actividad $activityId: los ingresos menos los gastos no coinciden con el resultado neto.")
            }

            // Actividad de una venta de boletas: su efecto en caja son los recaudos de sus pagos y su
            // gasto de cierre (no existe un movimiento "actividad-{id}"). Se compara lo que consta en
            // caja con los ingresos y gastos que registra la actividad.
            val ticketSaleId = activityResult.getString("ventaBoletasId")
            if (!ticketSaleId.isNullOrBlank()) {
                val collectedInCash = cashDocs
                    .filter {
                        it.getString("fuente") == TicketSalesRepository.SOURCE_TICKET_PAYMENT &&
                            it.getString("ventaBoletasId") == ticketSaleId
                    }
                    .sumOf { it.getLong("monto") ?: 0L }
                val spentInCash = cashDocs
                    .filter {
                        it.getString("fuente") == TicketSalesRepository.SOURCE_TICKET_EXPENSE &&
                            it.getString("ventaBoletasId") == ticketSaleId
                    }
                    .sumOf { it.getLong("monto") ?: 0L }
                if (collectedInCash != activityIncome || spentInCash != activityExpenses) {
                    issue(
                        "Actividad $activityId (venta de boletas): en caja constan $collectedInCash de recaudo " +
                            "y $spentInCash de gastos, pero la actividad registra $activityIncome de ingresos " +
                            "y $activityExpenses de gastos."
                    )
                } else {
                    originsVerified++
                }
                return@forEach
            }

            val expectedMovementId = "actividad-$activityId"
            val cashMovement = cashById[expectedMovementId]
            if (net == 0L) {
                if (cashMovement != null) {
                    issue("Actividad $activityId: resultado neto cero, pero existe un movimiento de caja.")
                } else {
                    originsVerified++
                }
                return@forEach
            }

            if (cashMovement == null) {
                originsWithoutCash++
                issue("Actividad $activityId: no existe el movimiento neto esperado en caja.")
                return@forEach
            }

            val expectedType = if (net > 0L) TYPE_INCOME else TYPE_EXPENSE
            val expectedCategory = if (net > 0L) "GANANCIA_ACTIVIDAD" else "PERDIDA_ACTIVIDAD"
            val expectedAmount = kotlin.math.abs(net)
            if (cashMovement.getString("fuente") != SOURCE_ACTIVITY ||
                cashMovement.getString("actividadId") != activityId ||
                cashMovement.getString("tipo") != expectedType ||
                cashMovement.getString("categoria") != expectedCategory ||
                cashMovement.getLong("monto") != expectedAmount
            ) {
                issue("Actividad $activityId: el movimiento de caja no coincide con el resultado neto.")
            } else {
                originsVerified++
            }
        }

        activityCashMovements.forEach { cashMovement ->
            val activityId = cashMovement.getString("actividadId").orEmpty()
            // Actividad eliminada: su movimiento original queda en el libro inmutable y se compensa
            // con el movimiento "reverso-actividad-{id}". No es una inconsistencia siempre que el
            // reverso sea de la fuente correcta, de tipo opuesto y del mismo monto.
            val reversal = if (activityId.isNotBlank()) cashById["reverso-actividad-$activityId"] else null
            if (reversal != null) {
                val oppositeType = if (cashMovement.getString("tipo") == TYPE_INCOME) TYPE_EXPENSE else TYPE_INCOME
                if (reversal.getString("fuente") != ActivitiesRepository.SOURCE_ACTIVITY_REVERSAL ||
                    reversal.getString("tipo") != oppositeType ||
                    reversal.getLong("monto") != cashMovement.getLong("monto")
                ) {
                    issue("Movimiento ${cashMovement.id}: su reverso no coincide en tipo o monto con el movimiento original.")
                } else {
                    originsVerified++
                }
                return@forEach
            }
            if (activityId.isBlank() || !resultsByActivityId.containsKey(activityId) ||
                !activitiesById.containsKey(activityId)
            ) {
                movementsWithoutOrigin++
                issue("Movimiento ${cashMovement.id}: no se encontró la actividad o sus resultados.")
            }
        }

        // ---------------------------------------------------------
        // 6. VENTAS DE BOLETAS ELIMINADAS: comprobar recaudos, gastos y reverso.
        //
        // Al eliminar una venta, sus documentos de origen se borran, pero los
        // movimientos del libro de caja permanecen. El movimiento de devolución
        // compensa el efecto neto (recaudos - gastos) sin borrar el historial.
        // ---------------------------------------------------------
        val ticketPaymentSource = TicketSalesRepository.SOURCE_TICKET_PAYMENT
        val ticketExpenseSource = TicketSalesRepository.SOURCE_TICKET_EXPENSE
        val ticketRefundSource = TicketSalesRepository.SOURCE_TICKET_REFUND

        val ticketCashBySale = cashDocs
            .filter {
                it.getString("fuente") in setOf(
                    ticketPaymentSource,
                    ticketExpenseSource,
                    ticketRefundSource
                )
            }
            .groupBy { it.getString("ventaBoletasId").orEmpty() }

        ticketCashBySale.forEach { (saleId, movements) ->
            if (saleId.isBlank()) {
                movements.forEach { movement ->
                    issue(
                        "Caja ${movement.id}: movimiento de venta de boletas " +
                            "sin ventaBoletasId."
                    )
                    movementsWithoutOrigin++
                }
                return@forEach
            }

            val paymentsForSale = movements.filter {
                it.getString("fuente") == ticketPaymentSource
            }
            val expensesForSale = movements.filter {
                it.getString("fuente") == ticketExpenseSource
            }
            val refundsForSale = movements.filter {
                it.getString("fuente") == ticketRefundSource
            }

            // Si la actividad/resultados todavía existen, la venta cerrada se
            // verifica en el bloque de actividades. No debe tener reverso de borrado.
            val linkedResult = activityResultDocs.any {
                it.getString("ventaBoletasId") == saleId
            }

            if (linkedResult) {
                if (refundsForSale.isNotEmpty()) {
                    issue(
                        "Venta de boletas $saleId: tiene ${refundsForSale.size} " +
                            "movimientos de devolución, pero conserva su resultado de actividad."
                    )
                }
                return@forEach
            }

            val malformed = (paymentsForSale + expensesForSale + refundsForSale).filter { movement ->
                val amount = movement.getLong("monto")
                amount == null || amount <= 0L ||
                    movement.getString("natilleraId") != natilleraId
            }
            malformed.forEach { movement ->
                issue(
                    "Caja ${movement.id}: movimiento de venta $saleId con " +
                        "natilleraId incorrecto o monto ausente/no positivo."
                )
            }

            paymentsForSale.forEach { movement ->
                if (
                    movement.getString("tipo") != TYPE_INCOME ||
                    movement.getString("categoria") != TicketSalesRepository.CATEGORY_TICKET_PAYMENT
                ) {
                    issue(
                        "Caja ${movement.id}: el recaudo de boletas debe ser " +
                            "INGRESO y usar la categoría de recaudo."
                    )
                }
            }
            expensesForSale.forEach { movement ->
                if (
                    movement.getString("tipo") != TYPE_EXPENSE ||
                    movement.getString("categoria") != TicketSalesRepository.CATEGORY_TICKET_EXPENSE
                ) {
                    issue(
                        "Caja ${movement.id}: el gasto de boletas debe ser " +
                            "EGRESO y usar la categoría de gastos."
                    )
                }
            }

            val collected = paymentsForSale.fold(0L) { total, movement ->
                Math.addExact(total, movement.getLong("monto") ?: 0L)
            }
            val spent = expensesForSale.fold(0L) { total, movement ->
                Math.addExact(total, movement.getLong("monto") ?: 0L)
            }
            val netEffect = Math.subtractExact(collected, spent)

            if (refundsForSale.size > 1) {
                issue(
                    "Venta de boletas $saleId: existen ${refundsForSale.size} " +
                        "devoluciones; solo debe existir una compensación."
                )
            }

            val refund = refundsForSale.singleOrNull()
            if (netEffect == 0L) {
                if (refund != null) {
                    issue(
                        "Venta de boletas $saleId: el efecto neto es cero, " +
                            "pero existe un movimiento de devolución."
                    )
                }
            } else if (refund == null) {
                issue(
                    "Venta de boletas $saleId: falta el movimiento de devolución " +
                        "por ${kotlin.math.abs(netEffect)}."
                )
            } else {
                val expectedRefundType = if (netEffect > 0L) TYPE_EXPENSE else TYPE_INCOME
                val expectedRefundAmount = kotlin.math.abs(netEffect)
                if (
                    refund.getString("tipo") != expectedRefundType ||
                    refund.getString("categoria") != ticketRefundSource ||
                    refund.getLong("monto") != expectedRefundAmount ||
                    refund.getString("referencia") != saleId
                ) {
                    issue(
                        "Venta de boletas $saleId: la devolución no compensa " +
                            "correctamente el efecto neto de recaudos y gastos."
                    )
                } else {
                    originsVerified++
                }
            }
        }

        // Detectar devoluciones que no tienen recaudos ni gastos asociados.
        cashDocs.filter {
            it.getString("fuente") == ticketRefundSource &&
                it.getString("ventaBoletasId").isNullOrBlank()
        }.forEach { movement ->
            issue(
                "Caja ${movement.id}: devolución de venta de boletas " +
                    "sin ventaBoletasId."
            )
            movementsWithoutOrigin++
        }

        val saldoContable = Math.subtractExact(
            totalIngresos,
            totalEgresos
        )

        return ReconciliationReport(
            natilleraId = natilleraId,
            totalMovimientos = cashDocs.size,
            totalIngresos = totalIngresos,
            totalEgresos = totalEgresos,
            saldoContable = saldoContable,
            movimientosSinClasificar = movimientosSinClasificar,
            movimientosConMontoInvalido = movimientosConMontoInvalido,
            observaciones = observations.toList(),
            origenesVerificados = originsVerified,
            movimientosSinOrigen = movementsWithoutOrigin,
            origenesSinMovimientoCaja = originsWithoutCash,
            inconsistenciasDeOrigen = observations.size
        )
    }

    /**
     * Presenta mensajes comprensibles sin modificar los datos.
     */
    private fun friendlyError(exception: Exception): Exception {
        val code = (exception as? FirebaseFirestoreException)?.code

        val message = when (code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Firestore rechazó la consulta de conciliación. Verifica que " +
                        "tu cuenta sea administradora activa y que las reglas " +
                        "permitan leer los registros de esta natillera."

            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "Firebase no está disponible. Comprueba tu conexión a Internet."

            else ->
                exception.localizedMessage
                    ?: "No se pudo consultar la conciliación."
        }

        return IllegalStateException(message, exception)
    }

    companion object {
        private const val COLLECTION_CASH = "movimientosCaja"
        private const val COLLECTION_SAVINGS = "movimientosAhorro"
        private const val COLLECTION_LOANS = "prestamos"
        private const val COLLECTION_PAYMENTS = "pagos"
        private const val COLLECTION_DISBURSEMENTS = "desembolsos"
        private const val COLLECTION_ACTIVITIES = "actividades"
        private const val COLLECTION_ACTIVITY_RESULTS = "resultadosActividades"

        private const val DISBURSEMENT_DOCUMENT_ID = "desembolso_inicial"

        private const val TYPE_INCOME = "INGRESO"
        private const val TYPE_EXPENSE = "EGRESO"

        private const val SAVINGS_TYPE = "APORTE"

        private const val SOURCE_ASSOCIATE_SAVINGS = "AHORRO_ASOCIADO"
        private const val SOURCE_MINOR_SAVINGS = "AHORRO_MENOR"

        private const val SOURCE_LOAN_PAYMENT = "PAGO_PRESTAMO"
        private const val SOURCE_LOAN_DISBURSEMENT =
            "DESEMBOLSO_PRESTAMO"
        private const val SOURCE_ACTIVITY = "ACTIVIDAD"

        private val SAVINGS_SOURCES = setOf(
            SOURCE_ASSOCIATE_SAVINGS,
            SOURCE_MINOR_SAVINGS
        )
    }
}