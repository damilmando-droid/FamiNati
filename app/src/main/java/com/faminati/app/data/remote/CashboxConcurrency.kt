package com.faminati.app.data.remote

import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.Transaction

/**
 * Control de concurrencia para operaciones financieras de caja.
 *
 * Cada operación financiera debe leer e incrementar este documento dentro
 * de su misma transacción. Así, operaciones simultáneas sobre caja entran
 * en conflicto y Firestore reintenta una de ellas.
 *
 * Este documento NO representa el saldo; el libro movimientosCaja sigue
 * siendo la fuente contable oficial.
 */
internal object CashboxConcurrency {

    const val COLLECTION = "controlCaja"
    const val DOCUMENT_ID = "control"

    fun document(firestore: com.google.firebase.firestore.FirebaseFirestore, natilleraId: String): DocumentReference =
        firestore.collection("natilleras")
            .document(natilleraId)
            .collection(COLLECTION)
            .document(DOCUMENT_ID)

    /**
     * Incrementa el contador de control. Debe invocarse después de todas las
     * lecturas necesarias y antes de las demás escrituras de la transacción.
     */
    fun increment(
        transaction: Transaction,
        controlRef: DocumentReference,
        snapshot: DocumentSnapshot,
        natilleraId: String,
        adminUid: String
    ) {
        val revision = snapshot.getLong("revision") ?: 0L
        if (snapshot.exists() && (
                snapshot.getString("natilleraId") != natilleraId ||
                revision < 1L
            )
        ) {
            throw IllegalStateException(
                "El documento de control de caja está inconsistente. " +
                    "Revisa la conciliación antes de continuar."
            )
        }

        val data = hashMapOf<String, Any>(
            "natilleraId" to natilleraId,
            "revision" to Math.addExact(revision, 1L),
            "updatedAt" to FieldValue.serverTimestamp(),
            "updatedBy" to adminUid
        )
        transaction.set(controlRef, data)
    }
}
