package com.faminati.app.feature.loans

/** Préstamo aprobado que todavía no ha sido desembolsado. */
data class LoanForDisbursement(
    val id: String,
    val solicitudId: String,
    val responsableUid: String,
    val responsableNombre: String,
    val montoAprobado: Long,
    val totalAPagar: Long,
    val saldoPendiente: Long,
    val estado: String
)

data class LoanDisbursementRecord(
    val loanId: String,
    val amount: Long,
    val method: String,
    val reference: String
)
