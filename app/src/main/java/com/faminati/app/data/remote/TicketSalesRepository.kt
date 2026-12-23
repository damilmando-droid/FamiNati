package com.faminati.app.data.remote

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import java.util.Locale

/** Repositorio de venta de boletas numeradas y recaudos de natillera. */
class TicketSalesRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    data class Sale(
        val id: String,
        val nombre: String,
        val descripcion: String,
        val precioBoleta: Long,
        val totalBoletas: Int,
        val boletasAsignadas: Int,
        val boletasPagadas: Int,
        val totalRecaudado: Long,
        val estado: String,
        val resultadoNeto: Long? = null
    )

    data class Associate(val uid: String, val nombre: String)

    data class Ticket(
        val id: String,
        val numero: String,
        val estado: String,
        val asociadoUid: String = "",
        val asociadoNombre: String = "",
        val paymentId: String = ""
    )

    /** Boleta asignada a un asociado, vista desde su propia cuenta. */
    data class MyTicket(
        val numero: String,
        val estado: String,
        /** Fecha y hora en que se registró el pago de la boleta (null si no está pagada). */
        val paidAtMillis: Long? = null
    )

    /** Un pago registrado: cuándo se hizo, qué boletas cubrió y cuánto dinero fue. */
    data class MyPaymentLine(val paidAtMillis: Long, val numbers: List<String>, val amount: Long)

    /** Boletas de un asociado agrupadas por venta, con los datos de la venta para mostrarlas. */
    data class MyTicketGroup(
        val saleId: String,
        val saleName: String,
        val pricePerTicket: Long,
        val saleState: String,
        val tickets: List<MyTicket>
    ) {
        val paidCount: Int get() = tickets.count { it.estado == TICKET_PAID }
        val pendingCount: Int get() = tickets.size - paidCount
        val pendingAmount: Long get() = pricePerTicket * pendingCount
        val paidAmount: Long get() = pricePerTicket * paidCount

        /**
         * Historial de pagos de las boletas de esta venta. Las boletas pagadas en la misma operación
         * del administrador (mismo minuto) se agrupan en un solo pago; el más reciente va primero.
         */
        val paymentLines: List<MyPaymentLine>
            get() = tickets
                .filter { it.estado == TICKET_PAID && it.paidAtMillis != null }
                .groupBy { (it.paidAtMillis ?: 0L) / 60_000L }
                .map { (_, paid) ->
                    MyPaymentLine(
                        paidAtMillis = paid.maxOf { it.paidAtMillis ?: 0L },
                        numbers = paid.map { it.numero }.sortedBy { it.toIntOrNull() ?: Int.MAX_VALUE },
                        amount = pricePerTicket * paid.size
                    )
                }
                .sortedByDescending { it.paidAtMillis }
    }

    /**
     * Carga las boletas que el administrador asignó al asociado que inició sesión, agrupadas por
     * venta. Consulta por el vínculo de cada boleta con su asociado (campo asociadoUid) y luego lee
     * cada venta para obtener su nombre y el valor por boleta.
     */
    fun loadMyTickets(
        natilleraId: String,
        fromCacheOnly: Boolean = false,
        callback: (Result<List<MyTicketGroup>>) -> Unit
    ) {
        val uid = auth.currentUser?.uid ?: return callback(Result.failure(IllegalStateException("La sesión expiró.")))
        val cacheKey = "$uid|$natilleraId"
        // Lectura rápida: usa solo lo que el teléfono ya tiene guardado, sin esperar a la red.
        val source = if (fromCacheOnly) com.google.firebase.firestore.Source.CACHE else com.google.firebase.firestore.Source.DEFAULT
        // Entrega el resultado y, si viene del servidor, lo guarda para abrir la pantalla al instante.
        fun deliver(groups: List<MyTicketGroup>) {
            if (!fromCacheOnly) myTicketsCache[cacheKey] = groups
            callback(Result.success(groups))
        }
        firestore.collectionGroup(COLLECTION_TICKETS)
            .whereEqualTo("asociadoUid", uid)
            .get(source)
            .addOnSuccessListener { snapshot ->
                // Solo las boletas de esta natillera, agrupadas por la venta a la que pertenecen.
                val ticketsBySale = snapshot.documents
                    .filter { it.getString("natilleraId") == natilleraId }
                    .groupBy { it.getString("ventaBoletasId").orEmpty() }
                    .filterKeys { it.isNotBlank() }
                if (ticketsBySale.isEmpty()) {
                    deliver(emptyList())
                    return@addOnSuccessListener
                }
                val saleIds = ticketsBySale.keys.toList()
                val saleTasks = saleIds.map { saleRef(natilleraId, it).get(source) }
                com.google.android.gms.tasks.Tasks.whenAllComplete(saleTasks).addOnCompleteListener {
                    // Si ninguna venta se pudo leer, casi seguro faltan las reglas nuevas publicadas.
                    if (saleTasks.none { task -> task.isSuccessful }) {
                        val cause = saleTasks.firstNotNullOfOrNull { task -> task.exception }
                        callback(Result.failure(friendlyMyTicketsError(cause ?: IllegalStateException("No se pudo leer la venta."))))
                        return@addOnCompleteListener
                    }
                    val groups = saleIds.mapIndexedNotNull { index, saleId ->
                        val task = saleTasks[index]
                        val sale = if (task.isSuccessful) task.result else null
                        // Boletas huérfanas de una venta que ya no existe: no se muestran.
                        if (sale == null || !sale.exists()) return@mapIndexedNotNull null
                        MyTicketGroup(
                            saleId = saleId,
                            saleName = sale.getString("nombre").orEmpty().ifBlank { "Venta de boletas" },
                            pricePerTicket = sale.getLong("precioBoleta") ?: 0L,
                            saleState = sale.getString("estado").orEmpty(),
                            tickets = ticketsBySale.getValue(saleId)
                                .map {
                                    MyTicket(
                                        numero = it.getString("numeroBoleta").orEmpty(),
                                        estado = it.getString("estado").orEmpty(),
                                        paidAtMillis = it.getTimestamp("pagadaAt")?.toDate()?.time
                                    )
                                }
                                .sortedBy { it.numero.toIntOrNull() ?: Int.MAX_VALUE }
                        )
                    }.sortedBy { it.saleName.lowercase() }
                    deliver(groups)
                }
            }
            .addOnFailureListener { callback(Result.failure(friendlyMyTicketsError(it))) }
    }

    /**
     * Última lista de boletas del asociado obtenida del servidor (null si aún no hay). Permite
     * abrir "Mis boletas" al instante mientras se actualiza en segundo plano.
     */
    fun cachedMyTickets(natilleraId: String): List<MyTicketGroup>? {
        val uid = auth.currentUser?.uid ?: return null
        return myTicketsCache["$uid|$natilleraId"]
    }

    /** El índice de Firebase para consultar las boletas todavía se está construyendo o no existe. */
    class IndexNotReadyException(message: String, cause: Throwable?) : IllegalStateException(message, cause)

    /** Mensajes claros para los fallos más comunes al consultar "Mis boletas". */
    private fun friendlyMyTicketsError(error: Exception): Exception {
        if (error is FirebaseFirestoreException) {
            when (error.code) {
                FirebaseFirestoreException.Code.FAILED_PRECONDITION -> return IndexNotReadyException(
                    "Falta crear un índice en Firebase para consultar tus boletas (colección boletas, " +
                        "campo asociadoUid, ámbito de grupo de colecciones). Detalle: ${error.localizedMessage}",
                    error
                )
                FirebaseFirestoreException.Code.PERMISSION_DENIED -> return IllegalStateException(
                    "Firestore no permitió leer tus boletas. Publica la última versión de firestore.rules " +
                        "y verifica que tu usuario sea un asociado activo. Detalle: ${error.localizedMessage}",
                    error
                )
                else -> {}
            }
        }
        return error
    }

    /** Carga ventas de boletas de la natillera. */
    fun loadSales(natilleraId: String, callback: (Result<List<Sale>>) -> Unit) {
        natilleraRef(natilleraId).collection(COLLECTION_SALES)
            .whereEqualTo("natilleraId", natilleraId)
            .get()
            .addOnSuccessListener { snapshot ->
                val sales = snapshot.documents.mapNotNull(::saleFromDocument)
                    .sortedByDescending { it.id }
                callback(Result.success(sales))
            }
            .addOnFailureListener { callback(Result.failure(friendlyError(it))) }
    }

    /** Carga asociados activos para asignarles boletas. */
    fun loadAssociates(natilleraId: String, callback: (Result<List<Associate>>) -> Unit) {
        // Consultar por natillera y filtrar en cliente evita que perfiles antiguos
        // con diferencias en rol/activo queden excluidos de la lista del administrador.
        firestore.collection("users")
            .whereEqualTo("natilleraId", natilleraId)
            .get()
            .addOnSuccessListener { snapshot ->
                val associates = snapshot.documents
                    .filter { doc ->
                        doc.getString("rol") == "ASOCIADO" &&
                            doc.getBoolean("activo") == true
                    }
                    .map { doc ->
                        val displayName = sequenceOf(
                            doc.getString("nombre"),
                            doc.getString("nombreCompleto"),
                            doc.getString("displayName")
                        ).filterNotNull().map { it.trim() }.firstOrNull { it.isNotBlank() }
                            ?: "Asociado"
                        Associate(doc.id, displayName)
                    }
                    .sortedBy { it.nombre.lowercase(Locale.ROOT) }
                callback(Result.success(associates))
            }
            .addOnFailureListener { callback(Result.failure(friendlyError(it))) }
    }

    /**
     * Crea una venta y genera sus boletas numeradas desde 00 hasta la cantidad menos uno
     * (100 boletas: 00 a 99). El número se rellena con ceros: mínimo 2 cifras, y las que
     * hagan falta para el último número (300 boletas: 000 a 299).
     */
    fun createSale(
        natilleraId: String,
        nameInput: String,
        descriptionInput: String,
        ticketPrice: Long,
        ticketCount: Int,
        callback: (Result<String>) -> Unit
    ) {
        val name = nameInput.trim()
        val description = descriptionInput.trim()
        if (name.length !in 3..100) return callback(Result.failure(IllegalArgumentException("El nombre debe tener entre 3 y 100 caracteres.")))
        if (description.length > 300) return callback(Result.failure(IllegalArgumentException("La descripción admite máximo 300 caracteres.")))
        if (ticketPrice !in 1L..1_000_000_000L) return callback(Result.failure(IllegalArgumentException("El valor por boleta debe ser mayor que cero.")))
        if (ticketCount !in 1..300) return callback(Result.failure(IllegalArgumentException("La cantidad debe estar entre 1 y 300 boletas.")))
        val maximumGross = try { Math.multiplyExact(ticketPrice, ticketCount.toLong()) } catch (_: ArithmeticException) { Long.MAX_VALUE }
        if (maximumGross > 1_000_000_000L) return callback(Result.failure(IllegalArgumentException("El valor total potencial de la venta no puede superar $1.000.000.000 COP.")))
        val uid = auth.currentUser?.uid ?: return callback(Result.failure(IllegalStateException("La sesión expiró.")))
        if (natilleraId.isBlank()) return callback(Result.failure(IllegalArgumentException("Natillera no válida.")))

        val saleRef = natilleraRef(natilleraId).collection(COLLECTION_SALES).document()
        val profileRef = firestore.collection("users").document(uid)
        firestore.runTransaction { transaction ->
            val profile = transaction.get(profileRef)
            if (profile.getBoolean("activo") != true || profile.getString("rol") != "ADMIN" ||
                profile.getString("natilleraId") != natilleraId
            ) throw permissionError("Solo un administrador activo puede crear una venta de boletas.")

            transaction.set(saleRef, hashMapOf<String, Any>(
                "natilleraId" to natilleraId,
                "nombre" to name,
                "descripcion" to description,
                "precioBoleta" to ticketPrice,
                "totalBoletas" to ticketCount,
                "boletasAsignadas" to 0,
                "boletasPagadas" to 0,
                "totalRecaudado" to 0L,
                "estado" to SALE_OPEN,
                "fechaCreacion" to FieldValue.serverTimestamp(),
                "creadoAt" to FieldValue.serverTimestamp(),
                "registradoPor" to uid
            ))
            val ticketsRef = saleRef.collection(COLLECTION_TICKETS)
            // Ancho del número: mínimo 2 cifras y las necesarias para el último número.
            val ticketNumberWidth = maxOf(2, (ticketCount - 1).toString().length)
            for (number in 0 until ticketCount) {
                val ticketId = number.toString().padStart(ticketNumberWidth, '0')
                transaction.set(ticketsRef.document(ticketId), mapOf<String, Any>(
                    "natilleraId" to natilleraId,
                    "ventaBoletasId" to saleRef.id,
                    "numeroBoleta" to ticketId,
                    "estado" to TICKET_AVAILABLE,
                    "creadoAt" to FieldValue.serverTimestamp()
                ))
            }
            saleRef.id
        }.addOnSuccessListener { callback(Result.success(it)) }
            .addOnFailureListener { callback(Result.failure(friendlyError(it))) }
    }

    /** Carga todas las boletas y su asociado/estado. */
    fun loadTickets(natilleraId: String, saleId: String, callback: (Result<List<Ticket>>) -> Unit) {
        saleRef(natilleraId, saleId).collection(COLLECTION_TICKETS)
            .whereEqualTo("natilleraId", natilleraId)
            .get()
            .addOnSuccessListener { snapshot ->
                val tickets = snapshot.documents.mapNotNull(::ticketFromDocument)
                    .sortedBy { it.numero.toIntOrNull() ?: Int.MAX_VALUE }
                callback(Result.success(tickets))
            }
            .addOnFailureListener { callback(Result.failure(friendlyError(it))) }
    }

    /** Asigna automáticamente los primeros números disponibles a un asociado. */
    fun assignTickets(
        natilleraId: String,
        saleId: String,
        associate: Associate,
        selectedTicketIds: List<String>,
        callback: (Result<List<String>>) -> Unit
    ) {
        if (selectedTicketIds.isEmpty()) return callback(Result.failure(IllegalArgumentException("Selecciona al menos una boleta.")))
        if (selectedTicketIds.size > 300) return callback(Result.failure(IllegalArgumentException("Puedes asignar máximo 300 boletas por operación.")))
        if (selectedTicketIds.distinct().size != selectedTicketIds.size) return callback(Result.failure(IllegalArgumentException("Hay números de boleta duplicados.")))
        val uid = auth.currentUser?.uid ?: return callback(Result.failure(IllegalStateException("La sesión expiró.")))
        val saleDocument = saleRef(natilleraId, saleId)
        val ticketsCollection = saleDocument.collection(COLLECTION_TICKETS)
        val refs = selectedTicketIds.map { ticketsCollection.document(it) }
        val profileRef = firestore.collection("users").document(uid)

        firestore.runTransaction { transaction ->
            val profile = transaction.get(profileRef)
            val sale = transaction.get(saleDocument)
            val currentTickets = refs.map { ref -> transaction.get(ref) }
            if (!isAdminProfile(profile, natilleraId)) throw permissionError("Solo un administrador puede asignar boletas.")
            if (sale.getString("estado") != SALE_OPEN) throw IllegalStateException("La venta ya está cerrada.")
            if (currentTickets.any { !it.exists() || it.getString("natilleraId") != natilleraId ||
                    it.getString("ventaBoletasId") != saleId || it.getString("estado") != TICKET_AVAILABLE }) {
                throw IllegalStateException("Una o más boletas seleccionadas ya no están disponibles. Actualiza la pantalla.")
            }
            val assignedCount = sale.getLong("boletasAsignadas") ?: 0L
            val totalCount = sale.getLong("totalBoletas") ?: 0L
            if (assignedCount + selectedTicketIds.size > totalCount) throw IllegalStateException("No hay suficientes boletas disponibles.")
            refs.forEach { ticketRef ->
                transaction.update(ticketRef, mapOf<String, Any>(
                    "estado" to TICKET_ASSIGNED,
                    "asociadoUid" to associate.uid,
                    "asociadoNombre" to associate.nombre,
                    "asignadaAt" to FieldValue.serverTimestamp(),
                    "asignadaPor" to uid
                ))
            }
            transaction.update(saleDocument, "boletasAsignadas", assignedCount + selectedTicketIds.size.toLong())
            selectedTicketIds
        }.addOnSuccessListener { callback(Result.success(it)) }
            .addOnFailureListener { callback(Result.failure(friendlyError(it))) }
    }

    /**
     * Registra el pago de las boletas seleccionadas.
     *
     * Firestore limita a 20 los accesos a documentos que las reglas pueden hacer en una
     * misma transacción, y las reglas de cada boleta consumen accesos. Por eso las boletas
     * se pagan en lotes de [MAX_TICKETS_PER_PAYMENT]: cada lote es una transacción atómica
     * con su propio pago y su propio ingreso de caja. Los lotes se procesan en orden y se
     * detienen en el primer error, indicando cuántos pagos ya quedaron registrados.
     */
    fun registerPayment(
        natilleraId: String,
        saleId: String,
        ticketIds: List<String>,
        method: String,
        callback: (Result<Long>) -> Unit
    ) {
        if (ticketIds.isEmpty()) return callback(Result.failure(IllegalArgumentException("Selecciona al menos una boleta.")))
        if (ticketIds.size > 300) return callback(Result.failure(IllegalArgumentException("Puedes pagar máximo 300 boletas por operación.")))
        if (method !in ALLOWED_METHODS) return callback(Result.failure(IllegalArgumentException("Medio de pago no válido.")))
        if (ticketIds.distinct().size != ticketIds.size) return callback(Result.failure(IllegalArgumentException("Hay boletas duplicadas en la selección.")))

        val batches = ticketIds.chunked(MAX_TICKETS_PER_PAYMENT)
        var totalReceived = 0L
        var paidTickets = 0

        // Procesa el lote [index] y, si resulta bien, continúa con el siguiente.
        fun processBatch(index: Int) {
            if (index >= batches.size) {
                callback(Result.success(totalReceived))
                return
            }
            registerPaymentBatch(natilleraId, saleId, batches[index], method) { result ->
                result.fold(
                    onSuccess = { amount ->
                        totalReceived += amount
                        paidTickets += batches[index].size
                        processBatch(index + 1)
                    },
                    onFailure = { error ->
                        if (paidTickets == 0) {
                            callback(Result.failure(error))
                        } else {
                            callback(Result.failure(IllegalStateException(
                                "Se registraron $paidTickets de ${ticketIds.size} boletas (\$$totalReceived COP) " +
                                    "y el siguiente lote falló. Las boletas restantes siguen pendientes. ${error.message.orEmpty()}",
                                error
                            )))
                        }
                    }
                )
            }
        }
        processBatch(0)
    }

    /** Registra el pago de un lote de boletas y crea su ingreso de caja en una transacción atómica. */
    private fun registerPaymentBatch(
        natilleraId: String,
        saleId: String,
        ticketIds: List<String>,
        method: String,
        callback: (Result<Long>) -> Unit
    ) {
        val uid = auth.currentUser?.uid ?: return callback(Result.failure(IllegalStateException("La sesión expiró.")))
        val saleDocument = saleRef(natilleraId, saleId)
        val controlRef = CashboxConcurrency.document(firestore, natilleraId)
        val profileRef = firestore.collection("users").document(uid)
        val paymentRef = saleDocument.collection(COLLECTION_PAYMENTS).document()
        val cashMovementRef = natilleraRef(natilleraId).collection(CashboxRepository.COLLECTION_CASH_MOVEMENTS)
            .document("boletas-${paymentRef.id}")
        val ticketRefs = ticketIds.map { saleDocument.collection(COLLECTION_TICKETS).document(it) }

        firestore.runTransaction { transaction ->
            val profile = transaction.get(profileRef)
            val sale = transaction.get(saleDocument)
            val control = transaction.get(controlRef)
            val tickets = ticketRefs.map { ref -> transaction.get(ref) }
            if (!isAdminProfile(profile, natilleraId)) throw permissionError("Solo un administrador puede registrar pagos.")
            if (sale.getString("estado") != SALE_OPEN) throw IllegalStateException("La venta está cerrada.")
            if (tickets.any { it.getString("estado") != TICKET_ASSIGNED }) {
                throw IllegalStateException("Selecciona únicamente boletas asignadas y pendientes de pago.")
            }
            val price = sale.getLong("precioBoleta") ?: throw IllegalStateException("Precio de boleta inválido.")
            val amount = Math.multiplyExact(price, ticketRefs.size.toLong())
            if (amount > 1_000_000_000L) throw IllegalArgumentException("El pago no puede superar $1.000.000.000 COP. Divide el pago en varias operaciones.")
            val totalCollected = sale.getLong("totalRecaudado") ?: 0L
            val paidCount = sale.getLong("boletasPagadas") ?: 0L
            val paymentData = mapOf<String, Any>(
                "natilleraId" to natilleraId,
                "ventaBoletasId" to saleId,
                "paymentId" to paymentRef.id,
                "boletas" to ticketIds,
                "cantidad" to ticketIds.size,
                "monto" to amount,
                "medio" to method,
                "fechaPago" to FieldValue.serverTimestamp(),
                "registradoPor" to uid
            )
            transaction.set(paymentRef, paymentData)
            ticketRefs.forEach { ticketRef ->
                transaction.update(ticketRef, mapOf<String, Any>(
                    "estado" to TICKET_PAID,
                    "paymentId" to paymentRef.id,
                    "pagadaAt" to FieldValue.serverTimestamp(),
                    "pagadaPor" to uid
                ))
            }
            transaction.update(saleDocument, mapOf<String, Any>(
                "boletasPagadas" to paidCount + ticketIds.size.toLong(),
                "totalRecaudado" to Math.addExact(totalCollected, amount),
                "ultimoPagoId" to paymentRef.id
            ))
            transaction.set(cashMovementRef, mapOf<String, Any>(
                "natilleraId" to natilleraId,
                "tipo" to "INGRESO",
                "fuente" to SOURCE_TICKET_PAYMENT,
                "categoria" to CATEGORY_TICKET_PAYMENT,
                // Las reglas exigen concepto de máximo 120 caracteres.
                "concepto" to "Recaudo venta de boletas: ${sale.getString("nombre").orEmpty()}".take(120),
                "monto" to amount,
                "medio" to method,
                "referencia" to paymentRef.id,
                // Las reglas exigen nota de máximo 300 caracteres.
                "nota" to "Boletas: ${ticketIds.joinToString(", ")}".take(300),
                "fechaMovimiento" to FieldValue.serverTimestamp(),
                "creadoAt" to FieldValue.serverTimestamp(),
                "registradoPor" to uid,
                "ventaBoletasId" to saleId,
                "paymentId" to paymentRef.id
            ))
            CashboxConcurrency.increment(transaction, controlRef, control, natilleraId, uid)
            amount
        }.addOnSuccessListener { callback(Result.success(it)) }
            .addOnFailureListener { callback(Result.failure(friendlyError(it))) }
    }

    /**
     * Elimina por completo una venta (abierta o cerrada): la venta, todas sus boletas y todos
     * sus pagos y, si la venta ya estaba cerrada, también su actividad y su resultado.
     *
     * Se consulta el efecto neto de la venta en caja (lo recaudado, validado contra la suma de
     * sus pagos, menos los gastos de cierre) y, en la MISMA transacción, se registra en caja el
     * movimiento contrario: un egreso si dejó ganancia o un ingreso si dejó pérdida. Los ingresos originales no se borran: el libro de caja
     * es inmutable, así que el saldo queda corregido con el movimiento de devolución.
     * Devuelve el efecto neto firmado (positivo = dinero restado de caja).
     * No permite restar más dinero del que hay en caja.
     */
    fun deleteSale(
        natilleraId: String,
        saleId: String,
        refundMethod: String,
        callback: (Result<Long>) -> Unit
    ) {
        if (natilleraId.isBlank() || saleId.isBlank()) return callback(Result.failure(IllegalArgumentException("Venta no válida.")))
        if (refundMethod !in ALLOWED_METHODS) return callback(Result.failure(IllegalArgumentException("Medio de devolución no válido.")))
        val uid = auth.currentUser?.uid ?: return callback(Result.failure(IllegalStateException("La sesión expiró.")))
        val saleDocument = saleRef(natilleraId, saleId)
        val controlRef = CashboxConcurrency.document(firestore, natilleraId)
        val cashCollection = natilleraRef(natilleraId).collection(CashboxRepository.COLLECTION_CASH_MOVEMENTS)
        val refundRef = cashCollection.document("boletas-devolucion-$saleId")
        val profileRef = firestore.collection("users").document(uid)

        // Cualquier fallo de permisos indica el paso donde ocurrió y si las reglas r5 están publicadas.
        fun fail(step: String, error: Exception) {
            val friendly = friendlyDeleteError(error)
            if (error is FirebaseFirestoreException && error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                checkRulesVersion(natilleraId) { note ->
                    callback(Result.failure(IllegalStateException("${friendly.message} [paso: $step] $note", error)))
                }
            } else {
                callback(Result.failure(friendly))
            }
        }

        // 1) Revisión de control y saldo de caja antes de la transacción.
        controlRef.get().addOnSuccessListener { controlBefore ->
            val expectedRevision = controlBefore.getLong("revision") ?: 0L
            cashCollection.whereEqualTo("natilleraId", natilleraId).get().addOnSuccessListener { cashSnapshot ->
                val cashBalance = try { calculateCashBalance(cashSnapshot.documents) }
                catch (error: Exception) { callback(Result.failure(error)); return@addOnSuccessListener }

                // 2) Boletas y pagos de la venta (para borrarlos y comprobar cuánto recaudó).
                saleDocument.collection(COLLECTION_TICKETS).whereEqualTo("natilleraId", natilleraId).get()
                    .addOnSuccessListener { ticketSnapshot ->
                        saleDocument.collection(COLLECTION_PAYMENTS).whereEqualTo("natilleraId", natilleraId).get()
                            .addOnSuccessListener { paymentSnapshot ->
                                val paymentsTotal = paymentSnapshot.documents.sumOf { it.getLong("monto") ?: 0L }
                                val paymentsTickets = paymentSnapshot.documents.sumOf { it.getLong("cantidad") ?: 0L }
                                // 3) Transacción atómica: devolución en caja + borrado de todo.
                                firestore.runTransaction { transaction ->
                                    val profile = transaction.get(profileRef)
                                    val sale = transaction.get(saleDocument)
                                    val control = transaction.get(controlRef)
                                    if (!isAdminProfile(profile, natilleraId)) throw permissionError("Solo un administrador puede eliminar ventas.")
                                    if (!sale.exists()) throw IllegalStateException("La venta ya no existe.")
                                    // Venta abierta, o cerrada con su actividad vinculada.
                                    val linkedActivityId = sale.getString("actividadId")
                                    val isOpenSale = sale.getString("estado") == SALE_OPEN && linkedActivityId == null
                                    val isClosedSale = sale.getString("estado") == "CERRADA" && !linkedActivityId.isNullOrBlank()
                                    if (!isOpenSale && !isClosedSale) {
                                        throw IllegalStateException("La venta no está en un estado válido para eliminarla.")
                                    }
                                    if ((control.getLong("revision") ?: 0L) != expectedRevision) {
                                        throw IllegalStateException("La caja cambió mientras eliminabas la venta. Actualiza e intenta nuevamente.")
                                    }
                                    val collected = sale.getLong("totalRecaudado") ?: 0L
                                    val paidCount = sale.getLong("boletasPagadas") ?: 0L
                                    if (collected != paymentsTotal || paidCount != paymentsTickets) {
                                        throw IllegalStateException("Los pagos de la venta no coinciden con su recaudo. Actualiza e intenta nuevamente.")
                                    }
                                    // Efecto neto de la venta en caja: recaudado menos gastos de cierre ya pagados.
                                    val expenses = if (isClosedSale) sale.getLong("gastosCierre") ?: 0L else 0L
                                    val cashEffect = Math.subtractExact(collected, expenses)
                                    // Una ganancia se resta con un egreso: la caja debe tener ese dinero.
                                    if (cashEffect > cashBalance) {
                                        throw IllegalStateException("Caja insuficiente para restar el resultado de la venta. Disponible: $cashBalance COP; requerido: $cashEffect COP.")
                                    }
                                    val saleName = sale.getString("nombre").orEmpty()

                                    // La venta (y su actividad) se borran primero; sus boletas y pagos
                                    // se borran después en lotes pequeños (ver deleteDocumentsInBatches).
                                    transaction.delete(saleDocument)
                                    // Venta cerrada: también se elimina su actividad y su resultado.
                                    if (isClosedSale && linkedActivityId != null) {
                                        val natilleraDocument = natilleraRef(natilleraId)
                                        transaction.delete(natilleraDocument.collection("actividades").document(linkedActivityId))
                                        transaction.delete(natilleraDocument.collection("resultadosActividades").document(linkedActivityId))
                                    }
                                    if (cashEffect != 0L) {
                                        transaction.set(refundRef, mapOf<String, Any>(
                                            "natilleraId" to natilleraId,
                                            "tipo" to (if (cashEffect > 0L) "EGRESO" else "INGRESO"),
                                            "fuente" to SOURCE_TICKET_REFUND,
                                            "categoria" to CATEGORY_TICKET_REFUND,
                                            "concepto" to "Reverso venta de boletas: $saleName".take(120),
                                            "monto" to Math.abs(cashEffect),
                                            "medio" to refundMethod,
                                            "referencia" to saleId,
                                            "nota" to "Venta eliminada; se revierte su resultado neto en caja.",
                                            "fechaMovimiento" to FieldValue.serverTimestamp(),
                                            "creadoAt" to FieldValue.serverTimestamp(),
                                            "registradoPor" to uid,
                                            "ventaBoletasId" to saleId
                                        ))
                                        CashboxConcurrency.increment(transaction, controlRef, control, natilleraId, uid)
                                    }
                                    cashEffect
                                }.addOnSuccessListener { cashEffect ->
                                    // La venta ya no existe y la caja ya está corregida: se limpian boletas y pagos.
                                    // El resultado solo será exitoso si TODOS los lotes se eliminan.
                                    val leftovers = ticketSnapshot.documents.map { it.reference } +
                                        paymentSnapshot.documents.map { it.reference }
                                    deleteDocumentsInBatches(leftovers) { cleanupResult ->
                                        cleanupResult.fold(
                                            onSuccess = { callback(Result.success(cashEffect)) },
                                            onFailure = { callback(Result.failure(it)) }
                                        )
                                    }
                                }.addOnFailureListener { fail("transacción de eliminación", it) }
                            }
                            .addOnFailureListener { fail("consulta de pagos", it) }
                    }
                    .addOnFailureListener { fail("consulta de boletas", it) }
            }.addOnFailureListener { fail("consulta de caja", it) }
        }.addOnFailureListener { fail("lectura del control de caja", it) }
    }

    /** Cierra la venta, registra el resultado neto y descuenta los gastos reales de caja. */
    fun closeSale(
        natilleraId: String,
        saleId: String,
        expenses: Long,
        method: String,
        callback: (Result<Long>) -> Unit
    ) {
        if (expenses !in 0L..1_000_000_000L) return callback(Result.failure(IllegalArgumentException("Los gastos deben estar entre $0 y $1.000.000.000 COP.")))
        if (method !in ALLOWED_METHODS) return callback(Result.failure(IllegalArgumentException("Medio de pago no válido.")))
        val uid = auth.currentUser?.uid ?: return callback(Result.failure(IllegalStateException("La sesión expiró.")))
        val saleDocument = saleRef(natilleraId, saleId)
        val controlRef = CashboxConcurrency.document(firestore, natilleraId)
        val cashCollection = natilleraRef(natilleraId).collection(CashboxRepository.COLLECTION_CASH_MOVEMENTS)
        val profileRef = firestore.collection("users").document(uid)

        controlRef.get().addOnSuccessListener { controlBefore ->
            val expectedRevision = controlBefore.getLong("revision") ?: 0L
            cashCollection.whereEqualTo("natilleraId", natilleraId).get()
                .addOnSuccessListener { cashSnapshot ->
                    val cashBalance = try { calculateCashBalance(cashSnapshot.documents) }
                    catch (error: Exception) { callback(Result.failure(error)); return@addOnSuccessListener }
                    val activityRef = natilleraRef(natilleraId).collection(ActivitiesRepository.COLLECTION_ACTIVITIES).document()
                    val resultRef = natilleraRef(natilleraId).collection(ActivitiesRepository.COLLECTION_ACTIVITY_RESULTS).document(activityRef.id)
                    val expenseMovementRef = cashCollection.document("boletas-gasto-$saleId")

                    firestore.runTransaction { transaction ->
                        val profile = transaction.get(profileRef)
                        val sale = transaction.get(saleDocument)
                        val control = transaction.get(controlRef)
                        val currentRevision = control.getLong("revision") ?: 0L
                        if (!isAdminProfile(profile, natilleraId)) throw permissionError("Solo un administrador puede cerrar la venta.")
                        if (sale.getString("estado") != SALE_OPEN) throw IllegalStateException("Esta venta ya fue cerrada.")
                        if (currentRevision != expectedRevision) throw IllegalStateException("La caja cambió mientras cerrabas la venta. Actualiza e intenta nuevamente.")
                        if (expenses > cashBalance) throw IllegalStateException("Caja insuficiente para registrar los gastos de cierre. Disponible: $cashBalance COP.")
                        val income = sale.getLong("totalRecaudado") ?: 0L
                        val net = Math.subtractExact(income, expenses)
                        val saleName = sale.getString("nombre").orEmpty()
                        val saleDescription = sale.getString("descripcion").orEmpty()

                        transaction.update(saleDocument, mapOf<String, Any>(
                            "estado" to SALE_CLOSED,
                            "gastosCierre" to expenses,
                            "resultadoNeto" to net,
                            "actividadId" to activityRef.id,
                            "fechaCierre" to FieldValue.serverTimestamp(),
                            "cerradoPor" to uid
                        ))
                        transaction.set(activityRef, mapOf<String, Any>(
                            "natilleraId" to natilleraId,
                            "nombre" to "Venta de boletas: $saleName",
                            "descripcion" to saleDescription,
                            "fechaActividad" to FieldValue.serverTimestamp(),
                            "creadoAt" to FieldValue.serverTimestamp(),
                            "registradoPor" to uid,
                            "tipoActividad" to "VENTA_BOLETAS",
                            "ventaBoletasId" to saleId
                        ))
                        transaction.set(resultRef, mapOf<String, Any>(
                            "natilleraId" to natilleraId,
                            "actividadId" to activityRef.id,
                            "ingresos" to income,
                            "gastos" to expenses,
                            "resultadoNeto" to net,
                            "medio" to method,
                            "creadoAt" to FieldValue.serverTimestamp(),
                            "registradoPor" to uid,
                            "tipoRegistro" to "CIERRE_BOLETAS",
                            "ventaBoletasId" to saleId
                        ))
                        if (expenses > 0L) {
                            transaction.set(expenseMovementRef, mapOf<String, Any>(
                                "natilleraId" to natilleraId,
                                "tipo" to "EGRESO",
                                "fuente" to SOURCE_TICKET_EXPENSE,
                                "categoria" to CATEGORY_TICKET_EXPENSE,
                                "concepto" to "Gastos de cierre: $saleName",
                                "monto" to expenses,
                                "medio" to method,
                                "referencia" to saleId,
                                "nota" to "Gastos registrados al finalizar la venta de boletas.",
                                "fechaMovimiento" to FieldValue.serverTimestamp(),
                                "creadoAt" to FieldValue.serverTimestamp(),
                                "registradoPor" to uid,
                                "ventaBoletasId" to saleId
                            ))
                        }
                        CashboxConcurrency.increment(transaction, controlRef, control, natilleraId, uid)
                        net
                    }.addOnSuccessListener { callback(Result.success(it)) }
                        .addOnFailureListener { callback(Result.failure(friendlyError(it))) }
                }
                .addOnFailureListener { callback(Result.failure(friendlyError(it))) }
        }.addOnFailureListener { callback(Result.failure(friendlyError(it))) }
    }

    private fun saleFromDocument(doc: DocumentSnapshot): Sale? {
        val price = doc.getLong("precioBoleta") ?: return null
        val total = doc.getLong("totalBoletas")?.toInt() ?: return null
        return Sale(
            id = doc.id,
            nombre = doc.getString("nombre").orEmpty(),
            descripcion = doc.getString("descripcion").orEmpty(),
            precioBoleta = price,
            totalBoletas = total,
            boletasAsignadas = (doc.getLong("boletasAsignadas") ?: 0L).toInt(),
            boletasPagadas = (doc.getLong("boletasPagadas") ?: 0L).toInt(),
            totalRecaudado = doc.getLong("totalRecaudado") ?: 0L,
            estado = doc.getString("estado").orEmpty(),
            resultadoNeto = doc.getLong("resultadoNeto")
        )
    }

    private fun ticketFromDocument(doc: DocumentSnapshot): Ticket? {
        val number = doc.getString("numeroBoleta") ?: return null
        return Ticket(
            id = doc.id,
            numero = number,
            estado = doc.getString("estado").orEmpty(),
            asociadoUid = doc.getString("asociadoUid").orEmpty(),
            asociadoNombre = doc.getString("asociadoNombre").orEmpty(),
            paymentId = doc.getString("paymentId").orEmpty()
        )
    }

    private fun isAdminProfile(profile: DocumentSnapshot, natilleraId: String): Boolean =
        profile.getBoolean("activo") == true && profile.getString("rol") == "ADMIN" &&
            profile.getString("natilleraId") == natilleraId

    private fun calculateCashBalance(documents: List<DocumentSnapshot>): Long {
        var balance = 0L
        documents.forEach { doc ->
            val amount = doc.getLong("monto") ?: throw IllegalStateException("Movimiento de caja con monto inválido.")
            balance = when (doc.getString("tipo")) {
                "INGRESO" -> Math.addExact(balance, amount)
                "EGRESO" -> Math.subtractExact(balance, amount)
                else -> throw IllegalStateException("Movimiento de caja con tipo inválido.")
            }
        }
        return balance
    }

    private fun natilleraRef(natilleraId: String) = firestore.collection("natilleras").document(natilleraId)
    private fun saleRef(natilleraId: String, saleId: String) = natilleraRef(natilleraId).collection(COLLECTION_SALES).document(saleId)

    private fun permissionError(message: String) = FirebaseFirestoreException(message, FirebaseFirestoreException.Code.PERMISSION_DENIED)

    /**
     * Borra documentos en lotes pequeños y secuenciales. Se detiene en el primer lote fallido
     * y devuelve un error explícito: la transacción previa ya eliminó la venta y revirtió caja,
     * pero pueden quedar documentos secundarios pendientes de limpieza. Nunca informa éxito
     * mientras exista un lote que no haya confirmado su eliminación.
     */
    private fun deleteDocumentsInBatches(
        references: List<com.google.firebase.firestore.DocumentReference>,
        onDone: (Result<Unit>) -> Unit
    ) {
        val batches = references.chunked(LEFTOVER_DELETE_BATCH_SIZE)
        if (batches.isEmpty()) {
            onDone(Result.success(Unit))
            return
        }

        fun next(index: Int, deletedDocuments: Int) {
            if (index >= batches.size) {
                onDone(Result.success(Unit))
                return
            }

            val currentBatch = batches[index]
            val writeBatch = firestore.batch()
            currentBatch.forEach { writeBatch.delete(it) }
            writeBatch.commit()
                .addOnSuccessListener {
                    next(index + 1, deletedDocuments + currentBatch.size)
                }
                .addOnFailureListener { error ->
                    val remainingDocuments = references.size - deletedDocuments
                    val message = buildString {
                        append("La venta y el ajuste de caja ya se procesaron, pero falló la limpieza de boletas/pagos. ")
                        append("Se eliminaron $deletedDocuments de ${references.size} documentos secundarios. ")
                        append("Falló el lote ${index + 1} de ${batches.size}; quedan hasta $remainingDocuments documentos por limpiar. ")
                        append("No vuelvas a registrar la devolución en caja. Revisa los permisos de boletas y pagos y solicita la limpieza pendiente. ")
                        append("Detalle: ${error.localizedMessage ?: error.message ?: "error sin detalle"}")
                    }
                    onDone(Result.failure(IllegalStateException(message, error)))
                }
        }

        next(index = 0, deletedDocuments = 0)
    }

    /**
     * Comprueba si las reglas con la versión [RULES_VERSION] están publicadas: lee un documento
     * de diagnóstico que solo esas reglas permiten consultar.
     */
    private fun checkRulesVersion(natilleraId: String, onResult: (String) -> Unit) {
        firestore.collection("natilleras").document(natilleraId)
            .collection("diagnosticoReglas").document(RULES_VERSION).get()
            .addOnSuccessListener { onResult("Diagnóstico: las reglas $RULES_VERSION SÍ están publicadas; el rechazo viene de otra regla.") }
            .addOnFailureListener { onResult("Diagnóstico: las reglas $RULES_VERSION NO están publicadas en Firebase. Publica firestore.rules.") }
    }

    /** Error de eliminación de ventas: indica qué reglas publicar y conserva el detalle de Firebase. */
    private fun friendlyDeleteError(error: Exception): Exception {
        if (error is FirebaseFirestoreException && error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            return IllegalStateException(
                "Firestore rechazó la eliminación de la venta (PERMISSION_DENIED). " +
                    "Publica la última versión de firestore.rules y verifica el perfil administrador. " +
                    "Detalle Firebase: ${error.localizedMessage ?: "sin detalle adicional"}",
                error
            )
        }
        return error
    }

    private fun friendlyError(error: Exception): Exception {
        if (error is FirebaseFirestoreException && error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
            return IllegalStateException(
                "Firestore rechazó una escritura del pago de boletas (${error.code}). " +
                    "Verifica reglas de pagos, boletas, movimientosCaja y controlCaja. " +
                    "Detalle Firebase: ${error.localizedMessage ?: "sin detalle adicional"}",
                error
            )
        }
        return error
    }

    companion object {
        /** Boletas del asociado por "uid|natillera", compartidas entre pantallas mientras la app está abierta. */
        private val myTicketsCache = java.util.concurrent.ConcurrentHashMap<String, List<MyTicketGroup>>()
        /** Boletas por transacción de pago (límite de 20 accesos de reglas por transacción). */
        const val MAX_TICKETS_PER_PAYMENT = 5
        /** Versión de reglas que esta app espera (comentario inicial de firestore.rules). */
        const val RULES_VERSION = "r6"
        /** Documentos por lote al borrar boletas y pagos de una venta eliminada. */
        const val LEFTOVER_DELETE_BATCH_SIZE = 10
        const val COLLECTION_SALES = "ventasBoletas"
        const val COLLECTION_TICKETS = "boletas"
        const val COLLECTION_PAYMENTS = "pagos"
        const val SALE_OPEN = "ABIERTA"
        const val SALE_CLOSED = "CERRADA"
        const val TICKET_AVAILABLE = "DISPONIBLE"
        const val TICKET_ASSIGNED = "ASIGNADA"
        const val TICKET_PAID = "PAGADA"
        const val SOURCE_TICKET_PAYMENT = "RECAUDO_BOLETAS"
        const val CATEGORY_TICKET_PAYMENT = "RECAUDO_BOLETAS"
        const val SOURCE_TICKET_REFUND = "DEVOLUCION_VENTA_BOLETAS"
        const val CATEGORY_TICKET_REFUND = "DEVOLUCION_VENTA_BOLETAS"
        const val SOURCE_TICKET_EXPENSE = "GASTO_VENTA_BOLETAS"
        const val CATEGORY_TICKET_EXPENSE = "GASTO_VENTA_BOLETAS"
        val ALLOWED_METHODS = setOf("EFECTIVO", "TRANSFERENCIA", "CONSIGNACION", "OTRO")
    }
}
