package com.faminati.app.data.remote

import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

/**
 * Observa las solicitudes que requieren atención del administrador.
 * Cada categoría mantiene su propio contador.
 */
class AdminNotificationRepository(
    private val firestore: FirebaseFirestore = FirebaseFirestore.getInstance()
) {

    fun observePendingMinorRequests(
        natilleraId: String,
        onCountChanged: (Int) -> Unit,
        onError: (Exception) -> Unit
    ): ListenerRegistration {
        return firestore.collection("natilleras")
            .document(natilleraId)
            .collection("solicitudesMenores")
            .whereEqualTo("estado", "PENDIENTE")
            .addSnapshotListener { snapshot, exception ->

                if (exception != null) {
                    onError(exception)
                    return@addSnapshotListener
                }

                onCountChanged(snapshot?.size() ?: 0)
            }
    }

    fun observePendingLoanRequests(
        natilleraId: String,
        onCountChanged: (Int) -> Unit,
        onError: (Exception) -> Unit
    ): ListenerRegistration {
        return firestore.collection("natilleras")
            .document(natilleraId)
            .collection("solicitudesPrestamos")
            .whereEqualTo("estado", "PENDIENTE")
            .addSnapshotListener { snapshot, exception ->

                if (exception != null) {
                    onError(exception)
                    return@addSnapshotListener
                }

                onCountChanged(snapshot?.size() ?: 0)
            }
    }
}