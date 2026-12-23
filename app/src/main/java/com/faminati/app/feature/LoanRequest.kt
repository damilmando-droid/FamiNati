package com.faminati.app.feature.loans

import com.google.firebase.Timestamp

/** Solicitud de préstamo. El campo motivo solo se conserva para leer registros históricos. */
data class LoanRequest(
    val id: String,
    val montoSolicitado: Long,
    val motivo: String? = null,
    val responsableUid: String,
    val responsableNombre: String,
    val estado: String,
    val loanId: String? = null,
    val notaAdministrador: String? = null,
    val ownSavingsAmount: Long = 0L,
    val minorSavingsAmount: Long = 0L
) {
    val totalSavingsSupport: Long
        get() = if (Long.MAX_VALUE - ownSavingsAmount < minorSavingsAmount) {
            Long.MAX_VALUE
        } else {
            ownSavingsAmount + minorSavingsAmount
        }
}

data class LoanApprovalResult(
    val loanId: String,
    val interesTotal: Long,
    val totalAPagar: Long,
    val cuotaBase: Long,
    val ultimaCuota: Long
)

/** Respaldo familiar consultado por el asociado antes de solicitar el préstamo. */
data class FamilySavingsSupport(
    val ownSavingsAmount: Long,
    val minorSavingsAmount: Long
) {
    val total: Long
        get() = if (Long.MAX_VALUE - ownSavingsAmount < minorSavingsAmount) {
            Long.MAX_VALUE
        } else {
            ownSavingsAmount + minorSavingsAmount
        }
}

/** Notificación in-app generada al aprobar o rechazar una solicitud. */
data class LoanDecisionNotification(
    val id: String,
    val solicitudId: String,
    val titulo: String,
    val mensaje: String,
    val estadoSolicitud: String,
    val montoSolicitado: Long,
    val nota: String,
    val leida: Boolean,
    val createdAt: Timestamp?
)
