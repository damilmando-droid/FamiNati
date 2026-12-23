package com.faminati.app.data.remote

import android.util.Log
import com.faminati.app.feature.mysavings.MySavingsSnapshot
import com.faminati.app.feature.savings.SavingsMovement
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.QuerySnapshot

/**
 * Consulta únicamente los ahorros propios del asociado y los de los menores
 * que están bajo su responsabilidad. No registra ni modifica movimientos.
 */
class MySavingsRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance(),
    private val auth: FirebaseAuth = FirebaseAuth.getInstance()
) {

    fun loadMySavings(
        natilleraId: String,
        onResult: (Result<MySavingsSnapshot>) -> Unit
    ) {
        val uid = auth.currentUser?.uid
        if (uid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("La sesión no está disponible. Inicia sesión otra vez.")))
            return
        }

        if (natilleraId.isBlank()) {
            onResult(Result.failure(IllegalArgumentException("No se encontró una natillera asignada.")))
            return
        }

        firestore.collection("users")
            .document(uid)
            .get()
            .addOnSuccessListener { profile ->
                val validProfile = profile.exists() &&
                    profile.getBoolean("activo") == true &&
                    profile.getString("rol") == "ASOCIADO" &&
                    profile.getString("natilleraId") == natilleraId

                if (!validProfile) {
                    onResult(
                        Result.failure(
                            IllegalStateException("Tu perfil no está activo o no pertenece a esta natillera.")
                        )
                    )
                    return@addOnSuccessListener
                }

                // El comportamiento predeterminado coincide con las reglas
                // actuales: perfiles antiguos y permisos no definidos se permiten.
                // Si el campo permisos existe pero no es un mapa válido, se deniega.
                val hasPermissionsField = profile.contains("permisos")
                val permissions = profile.get("permisos") as? Map<*, *>
                val permissionMapValid = !hasPermissionsField || permissions != null

                fun permissionEnabled(key: String): Boolean {
                    if (!permissionMapValid) return false
                    if (permissions == null || !permissions.containsKey(key)) return true
                    return permissions[key] == true
                }

                val canViewOwn = permissionEnabled("miAhorroAcumulado")
                val canViewMinors = permissionEnabled("ahorrosMenoresACargo")

                if (!canViewOwn && !canViewMinors) {
                    onResult(
                        Result.failure(
                            IllegalStateException("Tu administrador no ha habilitado la consulta de ahorros para tu cuenta.")
                        )
                    )
                    return@addOnSuccessListener
                }

                val savingsCollection = firestore.collection("natilleras")
                    .document(natilleraId)
                    .collection(SavingsRepository.COLLECTION_SAVINGS_MOVEMENTS)

                val tasks = mutableListOf<Pair<Boolean, Task<QuerySnapshot>>>()

                if (canViewOwn) {
                    tasks += true to savingsCollection
                        .whereEqualTo("natilleraId", natilleraId)
                        .whereEqualTo("titularTipo", "ASOCIADO")
                        .whereEqualTo("titularId", uid)
                        .get()
                }

                if (canViewMinors) {
                    tasks += false to savingsCollection
                        .whereEqualTo("natilleraId", natilleraId)
                        .whereEqualTo("titularTipo", "MENOR")
                        .whereEqualTo("responsableUid", uid)
                        .get()
                }

                var pending = tasks.size
                var completedWithError = false
                val ownMovements = mutableListOf<SavingsMovement>()
                val minorMovements = mutableListOf<SavingsMovement>()

                tasks.forEach { (isOwnSavings, task) ->
                    task.addOnSuccessListener { snapshot ->
                        if (!completedWithError) {
                            val parsed = snapshot.documents.mapNotNull {
                                it.toSavingsMovement(natilleraId)
                            }
                            if (isOwnSavings) ownMovements.addAll(parsed)
                            else minorMovements.addAll(parsed)

                            pending -= 1
                            if (pending == 0) {
                                onResult(
                                    Result.success(
                                        MySavingsSnapshot(
                                            ownMovements = ownMovements.sortedByDescending { it.fechaMovimientoMillis },
                                            minorMovements = minorMovements.sortedByDescending { it.fechaMovimientoMillis },
                                            canViewOwnSavings = canViewOwn,
                                            canViewMinorSavings = canViewMinors
                                        )
                                    )
                                )
                            }
                        }
                    }.addOnFailureListener { exception ->
                        if (!completedWithError) {
                            completedWithError = true
                            onResult(Result.failure(friendlyError(exception)))
                        }
                    }
                }
            }
            .addOnFailureListener { exception ->
                onResult(Result.failure(friendlyError(exception)))
            }
    }

    private fun DocumentSnapshot.toSavingsMovement(
        fallbackNatilleraId: String
    ): SavingsMovement? {
        val titularTipo = getString("titularTipo") ?: return null
        val titularId = getString("titularId") ?: return null
        val titularNombre = getString("titularNombre") ?: return null
        val amount = getLong("monto") ?: return null
        if (amount <= 0L) return null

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
                ?.time ?: getTimestamp("creadoAt")?.toDate()?.time ?: 0L
        )
    }

    private fun friendlyError(exception: Exception): Exception {
        val firestoreException = exception as? FirebaseFirestoreException
        val code = firestoreException?.code?.name ?: exception.javaClass.simpleName
        val detail = firestoreException?.message
            ?: exception.localizedMessage
            ?: "Firebase no proporcionó detalles adicionales."

        Log.e("MySavingsRepository", "Error consultando los ahorros. Código=$code. Detalle=$detail", exception)
        return IllegalStateException("No se pudieron consultar tus ahorros [$code]: $detail", exception)
    }
}
