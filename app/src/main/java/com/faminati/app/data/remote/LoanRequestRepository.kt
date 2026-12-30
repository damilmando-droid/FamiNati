package com.faminati.app.data.remote

import com.faminati.app.feature.loans.LoanApprovalResult
import com.faminati.app.feature.loans.LoanRequest
import com.faminati.app.feature.loans.FamilySavingsSupport
import com.faminati.app.feature.loans.LoanDecisionNotification
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/**
 * Gestiona solicitudes y aprobación inicial de préstamos.
 *
 * Interés inicial: tasa simple mensual aplicada al capital aprobado
 * durante el plazo completo, sin capitalización.
 */
class LoanRequestRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {

    /** Crea una solicitud sin pedir ni almacenar un motivo. */
    fun createRequest(
        amount: Long,
        expectedNatilleraId: String,
        onResult: (Result<LoanRequest>) -> Unit
    ) {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("Debes iniciar sesión para solicitar un préstamo.")))
            return
        }
        if (amount !in 1L..1_000_000_000L) {
            onResult(Result.failure(IllegalArgumentException("El monto solicitado no es válido.")))
            return
        }
        if (expectedNatilleraId.isBlank()) {
            onResult(Result.failure(IllegalArgumentException("No se identificó la natillera.")))
            return
        }

        firestore.collection("users").document(uid).get()
            .addOnSuccessListener { profile ->
                val active = profile.getBoolean("activo") == true
                val role = profile.getString("rol")
                val natilleraId = profile.getString("natilleraId").orEmpty()
                val name = profile.getString("nombre").orEmpty()

                if (!profile.exists() || !active || role != "ASOCIADO" ||
                    natilleraId.isBlank() || natilleraId != expectedNatilleraId || name.isBlank()
                ) {
                    onResult(Result.failure(IllegalStateException(
                        "Necesitas un perfil activo de asociado asignado a esta natillera para solicitar un préstamo."
                    )))
                    return@addOnSuccessListener
                }

                val ref = firestore.collection("natilleras")
                    .document(natilleraId)
                    .collection("solicitudesPrestamos")
                    .document()

                val data = hashMapOf<String, Any>(
                    "montoSolicitado" to amount,
                    "responsableUid" to uid,
                    "responsableNombre" to name,
                    "natilleraId" to natilleraId,
                    "estado" to "PENDIENTE",
                    "createdAt" to FieldValue.serverTimestamp()
                )

                ref.set(data)
                    .addOnSuccessListener {
                        onResult(Result.success(LoanRequest(
                            id = ref.id,
                            montoSolicitado = amount,
                            motivo = null,
                            responsableUid = uid,
                            responsableNombre = name,
                            estado = "PENDIENTE"
                        )))
                    }
                    .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
            }
            .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
    }

    /**
     * Calcula el respaldo propio y de menores a cargo del asociado.
     * Cada consulta está limitada por UID, titular y natillera para respetar
     * las reglas de lectura actuales. Si falta permiso o conexión, se devuelve
     * error y la pantalla permite enviar la solicitud con revisión del admin.
     */
    fun loadFamilySavingsSupport(
        natilleraId: String,
        onResult: (Result<FamilySavingsSupport>) -> Unit
    ) {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || natilleraId.isBlank()) {
            onResult(Result.failure(IllegalStateException("No se pudo identificar tu cuenta o natillera.")))
            return
        }

        val movements = firestore.collection("natilleras")
            .document(natilleraId)
            .collection("movimientosAhorro")

        val ownQuery = movements
            .whereEqualTo("natilleraId", natilleraId)
            .whereEqualTo("tipo", "APORTE")
            .whereEqualTo("titularTipo", "ASOCIADO")
            .whereEqualTo("titularId", uid)
            .get()

        val minorsQuery = movements
            .whereEqualTo("natilleraId", natilleraId)
            .whereEqualTo("tipo", "APORTE")
            .whereEqualTo("titularTipo", "MENOR")
            .whereEqualTo("responsableUid", uid)
            .get()

        ownQuery.addOnSuccessListener { ownSnapshot ->
            minorsQuery.addOnSuccessListener { minorsSnapshot ->
                val ownTotal = sumPositiveContributions(ownSnapshot.documents)
                val minorsTotal = sumPositiveContributions(minorsSnapshot.documents)
                onResult(Result.success(FamilySavingsSupport(ownTotal, minorsTotal)))
            }.addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
        }.addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
    }

    /** Observa notificaciones de decisiones de préstamo del usuario autenticado. */
    fun observeMyDecisionNotifications(
        onResult: (Result<List<LoanDecisionNotification>>) -> Unit
    ): ListenerRegistration? {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("La sesión no está disponible.")))
            return null
        }

        return firestore.collection("users")
            .document(uid)
            .collection("notificaciones")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .limit(20)
            .addSnapshotListener { snapshot, exception ->
                if (exception != null) {
                    onResult(Result.failure(friendlyError(exception)))
                    return@addSnapshotListener
                }

                val notifications = snapshot?.documents.orEmpty()
                    .filter { it.getString("tipo") == "RESULTADO_SOLICITUD_PRESTAMO" }
                    .mapNotNull { document ->
                        val requestId = document.getString("solicitudId") ?: return@mapNotNull null
                        val title = document.getString("titulo") ?: return@mapNotNull null
                        val message = document.getString("mensaje") ?: return@mapNotNull null
                        val status = document.getString("estadoSolicitud") ?: return@mapNotNull null
                        val amount = document.getLong("montoSolicitado") ?: return@mapNotNull null
                        LoanDecisionNotification(
                            id = document.id,
                            solicitudId = requestId,
                            titulo = title,
                            mensaje = message,
                            estadoSolicitud = status,
                            montoSolicitado = amount,
                            nota = document.getString("nota").orEmpty(),
                            leida = document.getBoolean("leida") == true,
                            createdAt = document.getTimestamp("createdAt")
                        )
                    }
                onResult(Result.success(notifications))
            }
    }

    /** Marca una notificación como leída sin cambiar su contenido. */
    fun markNotificationRead(
        notificationId: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || notificationId.isBlank()) {
            onResult(Result.failure(IllegalStateException("No se pudo identificar la notificación.")))
            return
        }
        firestore.collection("users").document(uid)
            .collection("notificaciones").document(notificationId)
            .update(
                mapOf(
                    "leida" to true,
                    "leidaAt" to FieldValue.serverTimestamp()
                )
            )
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
    }

    private fun sumPositiveContributions(
        documents: List<com.google.firebase.firestore.DocumentSnapshot>
    ): Long {
        var total = 0L
        documents.forEach { document ->
            if (document.getString("tipo") != "APORTE") return@forEach
            val amount = document.getLong("monto") ?: return@forEach
            if (amount <= 0L) return@forEach
            total = safeAdd(total, amount)
        }
        return total
    }

    fun loadMyRequests(
        natilleraId: String,
        onResult: (Result<List<LoanRequest>>) -> Unit
    ) {
        val uid = auth.currentUser?.uid

        if (uid.isNullOrBlank()) {
            onResult(Result.failure(
                IllegalStateException("La sesión no está disponible.")
            ))
            return
        }

        firestore.collection("natilleras")
            .document(natilleraId)
            .collection("solicitudesPrestamos")
            .whereEqualTo("responsableUid", uid)
            .whereEqualTo("natilleraId", natilleraId)
            .get()
            .addOnSuccessListener { snapshot ->
                val requests = snapshot.documents
                    .mapNotNull { it.toLoanRequest() }
                    .sortedByDescending { it.id }

                // Mantiene en esta pantalla las solicitudes hasta que el préstamo
                // realmente haya sido desembolsado. Después vive en Mis préstamos.
                filterRequestsAfterDisbursement(
                    natilleraId = natilleraId,
                    requests = requests,
                    associateUid = uid,
                    onResult = onResult
                )
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    fun loadRequestsForAdmin(
        natilleraId: String,
        onResult: (Result<List<LoanRequest>>) -> Unit
    ) {
        firestore.collection("natilleras")
            .document(natilleraId)
            .collection("solicitudesPrestamos")
            .get()
            .addOnSuccessListener { snapshot ->
                val requests = snapshot.documents
                    .mapNotNull { it.toLoanRequest() }
                    .sortedWith(
                        compareBy<LoanRequest> {
                            when (it.estado) {
                                "PENDIENTE" -> 0
                                "EN_REVISION" -> 1
                                "APROBADA" -> 2
                                else -> 3
                            }
                        }.thenBy { it.responsableNombre.lowercase() }
                    )

                filterRequestsAfterDisbursement(
                    natilleraId = natilleraId,
                    requests = requests,
                    associateUid = null,
                    onResult = { filteredResult ->
                        filteredResult.fold(
                            onSuccess = { visibleRequests ->
                                loadSavingsSupportForAdmin(
                                    natilleraId = natilleraId,
                                    requests = visibleRequests,
                                    onResult = onResult
                                )
                            },
                            onFailure = { error ->
                                onResult(Result.failure(error))
                            }
                        )
                    }
                )
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    /**
     * Oculta de las solicitudes las que ya llegaron a desembolso.
     * Las solicitudes aprobadas pero todavía pendientes de desembolso permanecen
     * aquí para que el administrador pueda seguir su gestión.
     *
     * associateUid == null indica consulta administrativa. Si contiene un UID,
     * la consulta de préstamos se limita al propio asociado.
     */
    private fun filterRequestsAfterDisbursement(
        natilleraId: String,
        requests: List<LoanRequest>,
        associateUid: String?,
        onResult: (Result<List<LoanRequest>>) -> Unit
    ) {
        val approvedLoanIds = requests
            .filter { it.estado == "APROBADA" }
            .mapNotNull { request -> request.loanId?.takeIf { loanId -> loanId.isNotBlank() } }
            .toSet()

        if (approvedLoanIds.isEmpty()) {
            onResult(Result.success(requests))
            return
        }

        val loanCollection = firestore.collection("natilleras")
            .document(natilleraId)
            .collection("prestamos")

        var query = loanCollection.whereEqualTo("natilleraId", natilleraId)
        if (associateUid != null) {
            query = query.whereEqualTo("responsableUid", associateUid)
        }

        query.get()
            .addOnSuccessListener { snapshot ->
                val disbursedLoanIds = snapshot.documents
                    .filter { document ->
                        document.id in approvedLoanIds &&
                                document.getString("estado") in setOf(
                            "DESEMBOLSADO",
                            "PAGO_PARCIAL",
                            "PAGADO"
                        )
                    }
                    .map { it.id }
                    .toSet()

                val visibleRequests = requests.filterNot { request ->
                    request.estado == "APROBADA" && request.loanId?.let { it in disbursedLoanIds } == true
                }
                onResult(Result.success(visibleRequests))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }


    /**
     * Enriquece las solicitudes administrativas con los aportes registrados
     * del asociado y de sus menores a cargo. Solo lee movimientos APORTE;
     * no modifica ahorros, caja ni préstamos.
     *
     * El administrador activo puede consultar movimientos de su natillera
     * según las reglas Firestore existentes.
     */
    private fun loadSavingsSupportForAdmin(
        natilleraId: String,
        requests: List<LoanRequest>,
        onResult: (Result<List<LoanRequest>>) -> Unit
    ) {
        if (requests.isEmpty()) {
            onResult(Result.success(emptyList()))
            return
        }

        firestore.collection("natilleras")
            .document(natilleraId)
            .collection("movimientosAhorro")
            .whereEqualTo("natilleraId", natilleraId)
            .get()
            .addOnSuccessListener { snapshot ->
                data class SavingsTotals(
                    var own: Long = 0L,
                    var minors: Long = 0L
                )

                val totalsByAssociate = mutableMapOf<String, SavingsTotals>()

                snapshot.documents.forEach { movement ->
                    if (movement.getString("tipo") != "APORTE") return@forEach

                    val amount = movement.getLong("monto") ?: return@forEach
                    if (amount <= 0L) return@forEach

                    val responsibleUid =
                        movement.getString("responsableUid").orEmpty()
                    if (responsibleUid.isBlank()) return@forEach

                    val totals = totalsByAssociate.getOrPut(responsibleUid) {
                        SavingsTotals()
                    }

                    when (movement.getString("titularTipo")) {
                        "ASOCIADO" -> {
                            // En los aportes propios, titularId y responsableUid
                            // deben identificar al mismo asociado.
                            val titularId =
                                movement.getString("titularId").orEmpty()
                            if (titularId == responsibleUid) {
                                totals.own = safeAdd(totals.own, amount)
                            }
                        }

                        "MENOR" -> {
                            // El aporte del menor se atribuye a su responsable.
                            totals.minors = safeAdd(totals.minors, amount)
                        }
                    }
                }

                val enrichedRequests = requests.map { request ->
                    val totals = totalsByAssociate[request.responsableUid]
                    request.copy(
                        ownSavingsAmount = totals?.own ?: 0L,
                        minorSavingsAmount = totals?.minors ?: 0L
                    )
                }

                onResult(Result.success(enrichedRequests))
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    /** Suma importes positivos sin permitir desbordamiento de Long. */
    private fun safeAdd(current: Long, amount: Long): Long =
        if (Long.MAX_VALUE - current < amount) Long.MAX_VALUE
        else current + amount

    /**
     * Aprueba la solicitud, crea el préstamo y enlaza ambos documentos
     * en una operación atómica.
     *
     * @param interestRateBps Tasa mensual en puntos básicos:
     * 250 equivale al 2,50 % mensual.
     */
    fun approveLoan(
        natilleraId: String,
        request: LoanRequest,
        approvedAmount: Long,
        interestRateBps: Int,
        termMonths: Int,
        adminNote: String = "",
        onResult: (Result<LoanApprovalResult>) -> Unit
    ) {
        val adminUid = auth.currentUser?.uid

        if (adminUid.isNullOrBlank()) {
            onResult(Result.failure(
                IllegalStateException("La sesión del administrador no está disponible.")
            ))
            return
        }

        if (request.estado != "PENDIENTE" &&
            request.estado != "EN_REVISION"
        ) {
            onResult(Result.failure(
                IllegalStateException("Esta solicitud ya fue procesada.")
            ))
            return
        }

        if (approvedAmount !in 1L..request.montoSolicitado) {
            onResult(Result.failure(
                IllegalArgumentException(
                    "El monto aprobado debe ser mayor que cero y no superar lo solicitado."
                )
            ))
            return
        }

        if (interestRateBps !in 0..1000) {
            onResult(Result.failure(
                IllegalArgumentException(
                    "La tasa debe estar entre 0 % y 10 % mensual."
                )
            ))
            return
        }

        if (termMonths !in 1..60) {
            onResult(Result.failure(
                IllegalArgumentException(
                    "El plazo debe estar entre 1 y 60 meses."
                )
            ))
            return
        }

        val normalizedNote = adminNote.trim()
        if (normalizedNote.length > 500) {
            onResult(Result.failure(IllegalArgumentException("La observación no puede superar 500 caracteres.")))
            return
        }

        // Cálculo de interés simple sobre el capital original.
        // Redondeo al peso colombiano más cercano.
        val interestNumerator =
            approvedAmount * interestRateBps.toLong() * termMonths.toLong()

        val totalInterest = (interestNumerator + 5_000L) / 10_000L
        val totalToPay = approvedAmount + totalInterest

        // Distribuir el residuo de redondeo en la última cuota.
        val baseInstallment = totalToPay / termMonths
        val lastInstallment =
            totalToPay - baseInstallment * (termMonths - 1L)

        val requestRef = firestore.collection("natilleras")
            .document(natilleraId)
            .collection("solicitudesPrestamos")
            .document(request.id)

        val loanRef = firestore.collection("natilleras")
            .document(natilleraId)
            .collection("prestamos")
            .document()

        val loanData = hashMapOf<String, Any>(
            "solicitudId" to request.id,
            "natilleraId" to natilleraId,
            "responsableUid" to request.responsableUid,
            "responsableNombre" to request.responsableNombre,
            "montoSolicitado" to request.montoSolicitado,
            "montoAprobado" to approvedAmount,
            "tasaInteresMensualBps" to interestRateBps,
            "plazoMeses" to termMonths,
            "interesTotal" to totalInterest,
            "totalAPagar" to totalToPay,
            "cuotaBase" to baseInstallment,
            "ultimaCuota" to lastInstallment,
            "totalAbonado" to 0L,
            "saldoPendiente" to totalToPay,
            "estado" to "APROBADO_PENDIENTE_DESEMBOLSO",
            "createdAt" to FieldValue.serverTimestamp(),
            "approvedAt" to FieldValue.serverTimestamp(),
            "approvedBy" to adminUid
        )

        val notificationRef = firestore.collection("users")
            .document(request.responsableUid)
            .collection("notificaciones")
            .document()

        val notificationMessage = buildString {
            append("El administrador aprobó tu préstamo por ")
            append(formatCopForNotification(approvedAmount))
            append(" de capital. El préstamo quedó pendiente de desembolso.")
            if (normalizedNote.isNotBlank()) {
                append(" Observación: ")
                append(normalizedNote)
            }
        }

        // Captura una revisión de caja antes de leer el libro. Todas las operaciones
        // financieras incrementan controlCaja/control; la transacción rechazará
        // esta aprobación si la caja cambia mientras se calcula el disponible.
        val controlRef = CashboxConcurrency.document(firestore, natilleraId)
        controlRef.get()
            .addOnSuccessListener { controlBefore ->
                val expectedRevision = controlBefore.getLong("revision") ?: 0L
                val cashCollection = firestore.collection("natilleras")
                    .document(natilleraId)
                    .collection("movimientosCaja")

                cashCollection.whereEqualTo("natilleraId", natilleraId)
                    .get()
                    .addOnSuccessListener { cashSnapshot ->
                        val availableBalance = try {
                            CashboxBalanceCalculator.calculate(
                                cashSnapshot.documents.map { movement ->
                                    CashboxBalanceCalculator.Movement(
                                        id = movement.id,
                                        amount = movement.getLong("monto"),
                                        type = movement.getString("tipo"),
                                        source = movement.getString("fuente"),
                                        category = movement.getString("categoria")
                                    )
                                }
                            )
                        } catch (exception: Exception) {
                            onResult(Result.failure(friendlyError(exception)))
                            return@addOnSuccessListener
                        }

                        if (availableBalance < approvedAmount) {
                            onResult(Result.failure(IllegalStateException(
                                "Fondos insuficientes para aprobar este préstamo.\n\n" +
                                    "Disponible en caja: $availableBalance COP\n" +
                                    "Capital que deseas aprobar: $approvedAmount COP\n" +
                                    "Faltante: ${approvedAmount - availableBalance} COP.\n\n" +
                                    "La solicitud permanece pendiente. Registra ingresos o reduce el capital aprobado."
                            )))
                            return@addOnSuccessListener
                        }

                        firestore.runTransaction { transaction ->
                            val currentControl = transaction.get(controlRef)
                            val currentRevision = currentControl.getLong("revision") ?: 0L
                            if (currentRevision != expectedRevision) {
                                throw IllegalStateException(
                                    "La caja cambió mientras se verificaban los fondos. " +
                                        "Actualiza la información e intenta aprobar nuevamente."
                                )
                            }

                            val currentRequest = transaction.get(requestRef)
                            val currentStatus = currentRequest.getString("estado")
                            if (currentStatus != "PENDIENTE" && currentStatus != "EN_REVISION") {
                                throw IllegalStateException("Esta solicitud ya fue procesada.")
                            }

                            CashboxConcurrency.increment(
                                transaction = transaction,
                                controlRef = controlRef,
                                snapshot = currentControl,
                                natilleraId = natilleraId,
                                adminUid = adminUid
                            )
                            transaction.set(loanRef, loanData)
                            transaction.update(
                                requestRef,
                                mapOf(
                                    "estado" to "APROBADA",
                                    "reviewedAt" to FieldValue.serverTimestamp(),
                                    "reviewedBy" to adminUid,
                                    "loanId" to loanRef.id,
                                    "notaAdministrador" to normalizedNote
                                )
                            )
                            transaction.set(
                                notificationRef,
                                notificationData(
                                    natilleraId = natilleraId,
                                    request = request,
                                    status = "APROBADA",
                                    note = normalizedNote,
                                    title = "Solicitud de préstamo aprobada",
                                    message = notificationMessage
                                )
                            )
                            LoanApprovalResult(
                                loanId = loanRef.id,
                                interesTotal = totalInterest,
                                totalAPagar = totalToPay,
                                cuotaBase = baseInstallment,
                                ultimaCuota = lastInstallment
                            )
                        }
                            .addOnSuccessListener { approval -> onResult(Result.success(approval)) }
                            .addOnFailureListener { exception -> onResult(Result.failure(friendlyError(exception))) }
                    }
                    .addOnFailureListener { exception -> onResult(Result.failure(friendlyError(exception))) }
            }
            .addOnFailureListener { exception -> onResult(Result.failure(friendlyError(exception))) }
    }

    /**
     * Permite marcar en revisión o rechazar una solicitud.
     * La aprobación utiliza approveLoan().
     */
    fun reviewRequest(
        natilleraId: String,
        request: LoanRequest,
        newStatus: String,
        adminNote: String = "",
        onResult: (Result<Unit>) -> Unit
    ) {
        val adminUid = auth.currentUser?.uid

        if (adminUid.isNullOrBlank()) {
            onResult(Result.failure(
                IllegalStateException("La sesión no está disponible.")
            ))
            return
        }

        if (newStatus !in setOf("EN_REVISION", "RECHAZADA")) {
            onResult(Result.failure(
                IllegalArgumentException("El estado no está permitido.")
            ))
            return
        }

        if (request.estado != "PENDIENTE" &&
            request.estado != "EN_REVISION"
        ) {
            onResult(Result.failure(
                IllegalStateException("La solicitud ya fue procesada.")
            ))
            return
        }

        val normalizedNote = adminNote.trim()
        if (newStatus == "RECHAZADA" && normalizedNote.length !in 10..500) {
            onResult(Result.failure(IllegalArgumentException(
                "Escribe una justificación de rechazo entre 10 y 500 caracteres."
            )))
            return
        }

        val ref = firestore.collection("natilleras")
            .document(natilleraId)
            .collection("solicitudesPrestamos")
            .document(request.id)

        val updateData = hashMapOf<String, Any>(
            "estado" to newStatus,
            "reviewedAt" to FieldValue.serverTimestamp(),
            "reviewedBy" to adminUid
        )
        if (newStatus == "RECHAZADA") {
            updateData["notaAdministrador"] = normalizedNote
        }

        val batch = firestore.batch()
        batch.update(ref, updateData)

        if (newStatus == "RECHAZADA") {
            val notificationRef = firestore.collection("users")
                .document(request.responsableUid)
                .collection("notificaciones")
                .document()
            val message = "El administrador rechazó tu solicitud por ${formatCopForNotification(request.montoSolicitado)}. Revisa la justificación para conocer el motivo."
            batch.set(
                notificationRef,
                notificationData(
                    natilleraId = natilleraId,
                    request = request,
                    status = "RECHAZADA",
                    note = normalizedNote,
                    title = "Solicitud de préstamo rechazada",
                    message = message
                )
            )
        }

        batch.commit()
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
    }

    private fun notificationData(
        natilleraId: String,
        request: LoanRequest,
        status: String,
        note: String,
        title: String,
        message: String
    ): HashMap<String, Any> = hashMapOf(
        "tipo" to "RESULTADO_SOLICITUD_PRESTAMO",
        "titulo" to title,
        "mensaje" to message,
        "natilleraId" to natilleraId,
        "solicitudId" to request.id,
        "destinatarioUid" to request.responsableUid,
        "estadoSolicitud" to status,
        "montoSolicitado" to request.montoSolicitado,
        "nota" to note,
        "createdAt" to FieldValue.serverTimestamp(),
        "leida" to false
    )

    private fun formatCopForNotification(amount: Long): String =
        java.text.NumberFormat.getCurrencyInstance(java.util.Locale("es", "CO")).format(amount)

    private fun com.google.firebase.firestore.DocumentSnapshot.toLoanRequest():
            LoanRequest? {
        val amount = getLong("montoSolicitado") ?: return null
        // motivo es opcional: los documentos antiguos pueden tenerlo,
        // las solicitudes nuevas ya no lo escriben.
        val reason = getString("motivo")
        val uid = getString("responsableUid") ?: return null
        val name = getString("responsableNombre") ?: return null
        val status = getString("estado") ?: return null

        return LoanRequest(
            id = id,
            montoSolicitado = amount,
            motivo = reason,
            responsableUid = uid,
            responsableNombre = name,
            estado = status,
            loanId = getString("loanId"),
            notaAdministrador = getString("notaAdministrador")
        )
    }

    private fun friendlyError(exception: Exception): Exception {
        val code = (exception as? FirebaseFirestoreException)?.code

        val message = when (code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Firestore rechazó la operación. Comprueba las reglas y que tu cuenta sea un administrador activo."
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "Firebase no está disponible. Comprueba tu conexión."
            else ->
                exception.localizedMessage
                    ?: "No se pudo completar la operación."
        }

        return IllegalStateException(message, exception)
    }
}