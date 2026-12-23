package com.faminati.app.data.remote

import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException

/** Registro e consulta de actividades económicas de una natillera. */
class ActivitiesRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    data class ActivityRecord(
        val id: String,
        val natilleraId: String,
        val nombre: String,
        val descripcion: String,
        val ingresos: Long?,
        val gastos: Long?,
        val resultadoNeto: Long?,
        val medio: String,
        val fechaMillis: Long,
        val registradoPor: String,
        /** Id de la venta de boletas que originó la actividad (null si es manual). */
        val ventaBoletasId: String? = null
    )

    /** Carga la lista pública y, si el perfil tiene permiso, los resultados financieros privados. */
    fun loadActivities(
        natilleraId: String,
        onResult: (Result<List<ActivityRecord>>) -> Unit
    ) {
        validateViewer(natilleraId) { access ->
            access.fold(
                onSuccess = { canViewResults ->
                    val natilleraRef = firestore.collection("natilleras").document(natilleraId)
                    natilleraRef.collection(COLLECTION_ACTIVITIES)
                        .whereEqualTo("natilleraId", natilleraId)
                        .get()
                        .addOnSuccessListener { activitySnapshot ->
                            val publicDocs = activitySnapshot.documents
                            if (!canViewResults) {
                                val publicRecords = publicDocs.map { document ->
                                    ActivityRecord(
                                        id = document.id,
                                        natilleraId = document.getString("natilleraId") ?: natilleraId,
                                        nombre = document.getString("nombre").orEmpty(),
                                        descripcion = document.getString("descripcion").orEmpty(),
                                        ingresos = null,
                                        gastos = null,
                                        resultadoNeto = null,
                                        medio = "",
                                        fechaMillis = document.getTimestamp("fechaActividad")?.toDate()?.time ?: 0L,
                                        registradoPor = document.getString("registradoPor").orEmpty(),
                                        ventaBoletasId = document.getString("ventaBoletasId")
                                    )
                                }.sortedByDescending { it.fechaMillis }
                                onResult(Result.success(publicRecords))
                                return@addOnSuccessListener
                            }

                            natilleraRef.collection(COLLECTION_ACTIVITY_RESULTS)
                                .whereEqualTo("natilleraId", natilleraId)
                                .get()
                                .addOnSuccessListener { resultSnapshot ->
                                    val resultsByActivityId = resultSnapshot.documents.associateBy {
                                        it.getString("actividadId") ?: it.id
                                    }
                                    val records = publicDocs.map { document ->
                                        val result = resultsByActivityId[document.id]
                                        ActivityRecord(
                                            id = document.id,
                                            natilleraId = document.getString("natilleraId") ?: natilleraId,
                                            nombre = document.getString("nombre").orEmpty(),
                                            descripcion = document.getString("descripcion").orEmpty(),
                                            ingresos = result?.getLong("ingresos"),
                                            gastos = result?.getLong("gastos"),
                                            resultadoNeto = result?.getLong("resultadoNeto"),
                                            medio = result?.getString("medio").orEmpty(),
                                            fechaMillis = document.getTimestamp("fechaActividad")?.toDate()?.time ?: 0L,
                                            registradoPor = document.getString("registradoPor").orEmpty(),
                                            ventaBoletasId = document.getString("ventaBoletasId")
                                        )
                                    }.sortedByDescending { it.fechaMillis }
                                    onResult(Result.success(records))
                                }
                                .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
                        }
                        .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
                },
                onFailure = { onResult(Result.failure(it)) }
            )
        }
    }

    /**
     * Elimina una actividad manual.
     *
     * Si la actividad dejó un resultado neto en caja, primero se consulta ese movimiento y,
     * en la MISMA transacción, se registra un movimiento de reverso opuesto (una ganancia se
     * resta con un egreso; una pérdida se repone con un ingreso). El movimiento original no
     * se borra porque el libro de caja es inmutable. Las actividades de venta de boletas se
     * eliminan desde la venta de boletas, no desde aquí.
     */
    fun deleteActivity(
        natilleraId: String,
        activityId: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || natilleraId.isBlank() || activityId.isBlank()) {
            onResult(Result.failure(IllegalStateException("Sesión o actividad inválida.")))
            return
        }
        val profileRef = firestore.collection("users").document(uid)
        val natilleraRef = firestore.collection("natilleras").document(natilleraId)
        val activityRef = natilleraRef.collection(COLLECTION_ACTIVITIES).document(activityId)
        val resultRef = natilleraRef.collection(COLLECTION_ACTIVITY_RESULTS).document(activityId)
        val cashCollection = natilleraRef.collection(COLLECTION_CASH_MOVEMENTS)
        val cashRef = cashCollection.document("actividad-$activityId")
        val reversalRef = cashCollection.document("reverso-actividad-$activityId")
        val controlRef = CashboxConcurrency.document(firestore, natilleraId)

        // Cualquier fallo de permisos indica el paso donde ocurrió y si las reglas r5 están publicadas.
        fun fail(step: String, error: Exception) {
            val friendly = friendlyError(error)
            if (error is FirebaseFirestoreException && error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                checkRulesVersion(natilleraId) { note ->
                    onResult(Result.failure(IllegalStateException("${friendly.message} [paso: $step] $note", error)))
                }
            } else {
                onResult(Result.failure(friendly))
            }
        }

        // Lee la revisión de control y el saldo de caja antes de la transacción.
        controlRef.get().addOnSuccessListener { controlBefore ->
            val expectedRevision = controlBefore.getLong("revision") ?: 0L
            cashCollection.whereEqualTo("natilleraId", natilleraId).get().addOnSuccessListener { cashSnapshot ->
                val cashBalance = try {
                    calculateCashBalance(cashSnapshot.documents)
                } catch (error: Exception) {
                    onResult(Result.failure(error))
                    return@addOnSuccessListener
                }

                firestore.runTransaction { transaction ->
                    val profile = transaction.get(profileRef)
                    val activity = transaction.get(activityRef)
                    val result = transaction.get(resultRef)
                    val cash = transaction.get(cashRef)
                    val control = transaction.get(controlRef)
                    if (profile.getBoolean("activo") != true ||
                        profile.getString("rol") != "ADMIN" ||
                        profile.getString("natilleraId") != natilleraId
                    ) {
                        throw FirebaseFirestoreException("Solo un administrador activo puede eliminar actividades.", FirebaseFirestoreException.Code.PERMISSION_DENIED)
                    }
                    if (!activity.exists() || !result.exists()) throw IllegalStateException("La actividad o su resultado ya no existen.")
                    if (activity.getString("tipoActividad") == "VENTA_BOLETAS" || activity.contains("ventaBoletasId")) {
                        throw IllegalStateException("Las actividades de venta de boletas no se pueden eliminar desde aquí.")
                    }
                    val net = result.getLong("resultadoNeto") ?: 0L

                    if (net == 0L) {
                        // Sin efecto en caja: se borra directamente.
                        if (cash.exists()) throw IllegalStateException("Resultado neto cero, pero existe un movimiento de caja. Revisa la conciliación.")
                    } else {
                        // Con efecto en caja: se valida el movimiento original y se registra su reverso.
                        if (!cash.exists()) throw IllegalStateException("No existe el movimiento de caja de esta actividad. Revisa la conciliación antes de eliminarla.")
                        val originalType = cash.getString("tipo")
                        val originalAmount = cash.getLong("monto") ?: 0L
                        val expectedType = if (net > 0L) "INGRESO" else "EGRESO"
                        if (cash.getString("fuente") != SOURCE_ACTIVITY || originalType != expectedType ||
                            originalAmount != kotlin.math.abs(net)
                        ) {
                            throw IllegalStateException("El movimiento de caja no coincide con el resultado de la actividad. Revisa la conciliación.")
                        }
                        if ((control.getLong("revision") ?: 0L) != expectedRevision) {
                            throw IllegalStateException("La caja cambió mientras eliminabas la actividad. Actualiza e intenta nuevamente.")
                        }
                        val reversalType = if (originalType == "INGRESO") "EGRESO" else "INGRESO"
                        if (reversalType == "EGRESO" && cashBalance < originalAmount) {
                            throw IllegalStateException("Caja insuficiente para restar el resultado de la actividad. Disponible: $cashBalance COP; requerido: $originalAmount COP.")
                        }
                        val method = result.getString("medio")?.takeIf { it in ALLOWED_METHODS } ?: "EFECTIVO"
                        val name = activity.getString("nombre").orEmpty()
                        transaction.set(reversalRef, hashMapOf<String, Any>(
                            "natilleraId" to natilleraId,
                            "tipo" to reversalType,
                            "fuente" to SOURCE_ACTIVITY_REVERSAL,
                            "categoria" to SOURCE_ACTIVITY_REVERSAL,
                            "concepto" to "Reverso de actividad: $name".take(120),
                            "monto" to originalAmount,
                            "medio" to method,
                            "referencia" to activityId,
                            "nota" to "Actividad eliminada; se revierte su resultado neto en caja.",
                            "fechaMovimiento" to FieldValue.serverTimestamp(),
                            "creadoAt" to FieldValue.serverTimestamp(),
                            "registradoPor" to uid,
                            "actividadId" to activityId
                        ))
                        CashboxConcurrency.increment(transaction, controlRef, control, natilleraId, uid)
                    }
                    transaction.delete(activityRef)
                    transaction.delete(resultRef)
                    Unit
                }.addOnSuccessListener { onResult(Result.success(Unit)) }
                    .addOnFailureListener { fail("transacción de eliminación", it) }
            }.addOnFailureListener { fail("consulta de caja", it) }
        }.addOnFailureListener { fail("lectura del control de caja", it) }
    }

    /**
     * Registra una actividad y su resultado neto en caja en una sola transacción.
     * Los valores brutos se conservan en el documento de actividad; caja recibe
     * únicamente el resultado neto, evitando duplicar ingresos y gastos.
     */
    fun createActivity(
        natilleraId: String,
        nombreInput: String,
        descripcionInput: String,
        ingresos: Long,
        gastos: Long,
        medio: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        val nombre = nombreInput.trim()
        val descripcion = descripcionInput.trim()
        val neto = try {
            Math.subtractExact(ingresos, gastos)
        } catch (_: ArithmeticException) {
            onResult(Result.failure(IllegalArgumentException("El resultado de la actividad excede el límite permitido.")))
            return
        }

        if (nombre.length !in 3..100) {
            onResult(Result.failure(IllegalArgumentException("El nombre debe tener entre 3 y 100 caracteres.")))
            return
        }
        if (descripcion.length > 300) {
            onResult(Result.failure(IllegalArgumentException("La descripción admite hasta 300 caracteres.")))
            return
        }
        if (ingresos !in 0L..1_000_000_000L || gastos !in 0L..1_000_000_000L) {
            onResult(Result.failure(IllegalArgumentException("Los ingresos y gastos deben estar entre $0 y $1.000.000.000 COP.")))
            return
        }
        if (ingresos == 0L && gastos == 0L) {
            onResult(Result.failure(IllegalArgumentException("Registra al menos un ingreso o un gasto.")))
            return
        }
        if (medio !in ALLOWED_METHODS) {
            onResult(Result.failure(IllegalArgumentException("Selecciona un medio de pago válido.")))
            return
        }

        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || natilleraId.isBlank()) {
            onResult(Result.failure(IllegalStateException("La sesión o la natillera no son válidas.")))
            return
        }

        val profileRef = firestore.collection("users").document(uid)
        val controlRef = CashboxConcurrency.document(firestore, natilleraId)
        val cashCollection = firestore.collection("natilleras")
            .document(natilleraId)
            .collection(COLLECTION_CASH_MOVEMENTS)

        // Leer primero la revisión y luego el libro: si una operación financiera
        // concurrente cambia caja, la revisión dentro de la transacción lo detectará.
        controlRef.get()
            .addOnSuccessListener { controlBefore ->
                val expectedRevision = controlBefore.getLong("revision") ?: 0L
                cashCollection.whereEqualTo("natilleraId", natilleraId)
                    .get()
                    .addOnSuccessListener { cashSnapshot ->
                        val cashBalance = try {
                            calculateCashBalance(cashSnapshot.documents)
                        } catch (error: Exception) {
                            onResult(Result.failure(error))
                            return@addOnSuccessListener
                        }

                        val activityRef = firestore.collection("natilleras")
                            .document(natilleraId)
                            .collection(COLLECTION_ACTIVITIES)
                            .document()
                        val cashMovementRef = cashCollection.document("actividad-${activityRef.id}")
                        val activityResultsRef = firestore.collection("natilleras")
                            .document(natilleraId)
                            .collection(COLLECTION_ACTIVITY_RESULTS)
                            .document(activityRef.id)

                        firestore.runTransaction { transaction ->
                            val profile = transaction.get(profileRef)
                            val controlCurrent = transaction.get(controlRef)
                            val currentRevision = controlCurrent.getLong("revision") ?: 0L

                            if (profile.getBoolean("activo") != true ||
                                profile.getString("rol") != "ADMIN" ||
                                profile.getString("natilleraId") != natilleraId
                            ) {
                                throw FirebaseFirestoreException(
                                    "Solo un administrador activo puede registrar actividades.",
                                    FirebaseFirestoreException.Code.PERMISSION_DENIED
                                )
                            }
                            if (currentRevision != expectedRevision) {
                                throw IllegalStateException(
                                    "La caja cambió durante el registro. Actualiza e intenta nuevamente."
                                )
                            }
                            if (neto < 0L && cashBalance < -neto) {
                                throw IllegalStateException(
                                    "Fondos insuficientes para cubrir la pérdida de la actividad. " +
                                        "Disponible: $cashBalance COP; requerido: ${-neto} COP."
                                )
                            }

                            // La colección de actividades contiene solo datos visibles
                            // con el permiso actividadesRealizadas. Los valores financieros
                            // se guardan por separado y requieren resultadosActividades.
                            val activityData = hashMapOf<String, Any>(
                                "natilleraId" to natilleraId,
                                "nombre" to nombre,
                                "descripcion" to descripcion,
                                "fechaActividad" to FieldValue.serverTimestamp(),
                                "creadoAt" to FieldValue.serverTimestamp(),
                                "registradoPor" to uid
                            )
                            val activityResultsData = hashMapOf<String, Any>(
                                "natilleraId" to natilleraId,
                                "actividadId" to activityRef.id,
                                "ingresos" to ingresos,
                                "gastos" to gastos,
                                "resultadoNeto" to neto,
                                "medio" to medio,
                                "creadoAt" to FieldValue.serverTimestamp(),
                                "registradoPor" to uid
                            )
                            transaction.set(activityRef, activityData)
                            transaction.set(activityResultsRef, activityResultsData)

                            if (neto != 0L) {
                                val isProfit = neto > 0L
                                val cashMovementData = hashMapOf<String, Any>(
                                    "natilleraId" to natilleraId,
                                    "tipo" to if (isProfit) "INGRESO" else "EGRESO",
                                    "fuente" to SOURCE_ACTIVITY,
                                    "categoria" to if (isProfit) CATEGORY_ACTIVITY_PROFIT else CATEGORY_ACTIVITY_LOSS,
                                    "concepto" to if (isProfit) "Resultado neto: $nombre" else "Pérdida neta: $nombre",
                                    "monto" to kotlin.math.abs(neto),
                                    "medio" to medio,
                                    "referencia" to activityRef.id,
                                    "nota" to descripcion,
                                    "fechaMovimiento" to FieldValue.serverTimestamp(),
                                    "creadoAt" to FieldValue.serverTimestamp(),
                                    "registradoPor" to uid,
                                    "actividadId" to activityRef.id
                                )
                                transaction.set(cashMovementRef, cashMovementData)
                            }

                            CashboxConcurrency.increment(
                                transaction = transaction,
                                controlRef = controlRef,
                                snapshot = controlCurrent,
                                natilleraId = natilleraId,
                                adminUid = uid
                            )
                            Unit
                        }
                            .addOnSuccessListener { onResult(Result.success(Unit)) }
                            .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
                    }
                    .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
            }
            .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
    }

    private fun validateViewer(natilleraId: String, onResult: (Result<Boolean>) -> Unit) {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank() || natilleraId.isBlank()) {
            onResult(Result.failure(IllegalStateException("La sesión o la natillera no son válidas.")))
            return
        }
        firestore.collection("users").document(uid).get()
            .addOnSuccessListener { profile ->
                val validRole = profile.getString("rol") in setOf("ADMIN", "ASOCIADO")
                if (profile.getBoolean("activo") == true && validRole &&
                    profile.getString("natilleraId") == natilleraId
                ) {
                    val canViewResults = profile.getString("rol") == "ADMIN" ||
                        ((profile.get("permisos") as? Map<*, *>)?.get("resultadosActividades") as? Boolean ?: true)
                    onResult(Result.success(canViewResults))
                } else {
                    onResult(Result.failure(IllegalStateException("Tu perfil no tiene acceso a las actividades de esta natillera.")))
                }
            }
            .addOnFailureListener { onResult(Result.failure(friendlyError(it))) }
    }

    /** Calcula saldo neto a partir del libro inmutable de caja. */
    private fun calculateCashBalance(documents: List<com.google.firebase.firestore.DocumentSnapshot>): Long {
        var income = 0L
        var expense = 0L
        documents.forEach { document ->
            val amount = document.getLong("monto")
                ?: throw IllegalStateException("Hay un movimiento de caja con monto inválido.")
            if (amount <= 0L) throw IllegalStateException("Hay un movimiento de caja con monto no positivo.")
            when (document.getString("tipo")) {
                "INGRESO" -> income = Math.addExact(income, amount)
                "EGRESO" -> expense = Math.addExact(expense, amount)
                else -> throw IllegalStateException("Hay un movimiento de caja con tipo inválido.")
            }
        }
        return Math.subtractExact(income, expense)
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

    private fun friendlyError(error: Exception): Exception {
        if (error is FirebaseFirestoreException &&
            error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED
        ) {
            // "(v2)" permite saber que corre la versión nueva del código de actividades.
            return IllegalStateException(
                "Firestore denegó la operación (v2). Publica las reglas más recientes del módulo de actividades " +
                    "y verifica el perfil administrador. Detalle Firebase: ${error.localizedMessage ?: "sin detalle"}",
                error
            )
        }
        return error
    }

    companion object {
        /** Versión de reglas que esta app espera (comentario inicial de firestore.rules). */
        const val RULES_VERSION = "r6"
        const val COLLECTION_ACTIVITIES = "actividades"
        const val COLLECTION_ACTIVITY_RESULTS = "resultadosActividades"
        const val COLLECTION_CASH_MOVEMENTS = "movimientosCaja"
        const val SOURCE_ACTIVITY = "ACTIVIDAD"
        const val SOURCE_ACTIVITY_REVERSAL = "REVERSO_ACTIVIDAD"
        const val CATEGORY_ACTIVITY_PROFIT = "GANANCIA_ACTIVIDAD"
        const val CATEGORY_ACTIVITY_LOSS = "PERDIDA_ACTIVIDAD"
        val ALLOWED_METHODS = setOf("EFECTIVO", "TRANSFERENCIA", "CONSIGNACION", "OTRO")
    }
}
