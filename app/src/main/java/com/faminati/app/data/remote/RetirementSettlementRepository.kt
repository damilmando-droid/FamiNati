package com.faminati.app.data.remote

import com.faminati.app.feature.retirement.RetirementApprovalSnapshot
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import java.util.UUID

/**
 * Persiste una copia histórica aprobada. Esta primera entrega NO desactiva perfiles,
 * NO crea movimientos de Caja y NO modifica préstamos ni ahorros.
 */
class RetirementSettlementRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {
    fun saveApprovedSnapshot(
        snapshot: RetirementApprovalSnapshot,
        onResult: (Result<String>) -> Unit
    ) {
        val adminUid = auth.currentUser?.uid
        if (adminUid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("La sesión administrativa no está disponible.")))
            return
        }
        try {
            snapshot.validate()
        } catch (error: Exception) {
            onResult(Result.failure(error))
            return
        }

        val natillera = firestore.collection("natilleras").document(snapshot.natilleraId)
        val associateRef = firestore.collection("users").document(snapshot.responsibleUid)
        val minorRefs = snapshot.minorIds.map { natillera.collection("menores").document(it) }
        val liquidations = natillera.collection("liquidacionesRetiro")
        val liquidationId = UUID.randomUUID().toString()
        val liquidationRef = liquidations.document(liquidationId)

        firestore.runTransaction { transaction ->
            val associate = transaction.get(associateRef)
            check(associate.exists()) { "No existe el perfil del asociado responsable." }
            check(associate.getString("natilleraId") == snapshot.natilleraId) {
                "El asociado no pertenece a esta natillera."
            }
            check(associate.getString("rol") == "ASOCIADO" && associate.getBoolean("activo") == true) {
                "El asociado ya no está activo o no es un asociado válido."
            }
            val minors = minorRefs.map { transaction.get(it) }
            minors.forEachIndexed { index, document ->
                check(document.exists()) { "No se encontró uno de los menores vinculados." }
                check(document.getString("natilleraId") == snapshot.natilleraId &&
                    document.getString("responsableUid") == snapshot.responsibleUid &&
                    document.getBoolean("activo") == true) {
                    "Un menor no pertenece al responsable o ya no está activo."
                }
            }
            check(!transaction.get(liquidationRef).exists()) { "La liquidación ya existe." }

            val payload = hashMapOf<String, Any>(
                "liquidacionId" to liquidationId,
                "natilleraId" to snapshot.natilleraId,
                "responsableUid" to snapshot.responsibleUid,
                "responsableNombre" to snapshot.responsibleName,
                "menoresIds" to snapshot.minorIds,
                "retiroAnticipado" to snapshot.earlyRetirement,
                "ahorrosPorTitular" to snapshot.savingsByHolder,
                "deudasPorTitular" to snapshot.debtByHolder,
                "compensacionesPorTitular" to snapshot.allocationByHolder,
                "entregaPorTitular" to snapshot.amountToDeliverByHolder,
                "cuentasPorCobrarPorTitular" to snapshot.receivableByHolder,
                "totalEntregar" to snapshot.totalToDeliver,
                "totalCuentaPorCobrar" to snapshot.totalReceivable,
                "estado" to "APROBADA",
                "aprobadaPor" to adminUid,
                "creadaAt" to com.google.firebase.firestore.FieldValue.serverTimestamp()
            )
            transaction.set(liquidationRef, payload, SetOptions.merge())
            liquidationId
        }.addOnSuccessListener { onResult(Result.success(it)) }
            .addOnFailureListener { onResult(Result.failure(it)) }
    }
}
