package com.faminati.app.feature.loans

/** Préstamo desembolsado cuyo saldo puede recibir pagos. */
data class LoanForPayment(
    val id: String,
    val responsableUid: String,
    val responsableNombre: String,
    val montoAprobado: Long,
    val interesTotal: Long,
    val totalAPagar: Long,
    val totalAbonado: Long,
    val saldoPendiente: Long,
    val capitalAbonado: Long,
    val interesAbonado: Long,
    val cuotaBase: Long,
    val estado: String
)

data class LoanPaymentRecord(
    val id: String,
    val loanId: String,
    val responsableNombre: String,
    val monto: Long,
    val tipoPago: String,
    val capitalAplicado: Long,
    val interesAplicado: Long,
    val saldoAnterior: Long,
    val saldoNuevo: Long,
    val nota: String,
    val registradoPor: String,
    val fechaPagoMillis: Long,
    val numeroPago: Long,
    val metodoPago: String = "NO_ESPECIFICADO"
)

data class LoanPaymentResult(
    val paymentId: String,
    val monto: Long,
    val tipoPago: String,
    val capitalAplicado: Long,
    val interesAplicado: Long,
    val saldoAnterior: Long,
    val saldoNuevo: Long,
    val numeroPago: Long,
    val estadoNuevo: String
)
