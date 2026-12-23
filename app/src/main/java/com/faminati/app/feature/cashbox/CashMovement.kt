package com.faminati.app.feature.cashbox

/** Movimiento inmutable del libro de caja de una natillera. */
data class CashMovement(
    val id: String,
    val natilleraId: String,
    val tipo: String,
    val fuente: String,
    val categoria: String,
    val concepto: String,
    val monto: Long,
    val medio: String,
    val referencia: String,
    val nota: String,
    val responsableUid: String,
    val responsableNombre: String,
    val loanId: String,
    val paymentId: String,
    val registradoPor: String,
    val fechaMovimientoMillis: Long
) {
    val isIncome: Boolean get() = tipo == TYPE_INCOME

    companion object {
        const val TYPE_INCOME = "INGRESO"
        const val TYPE_EXPENSE = "EGRESO"

        const val SOURCE_MANUAL = "MANUAL"
        const val SOURCE_LOAN_DISBURSEMENT = "DESEMBOLSO_PRESTAMO"
        const val SOURCE_LOAN_PAYMENT = "PAGO_PRESTAMO"
        const val SOURCE_ASSOCIATE_SAVINGS = "AHORRO_ASOCIADO"
        const val SOURCE_MINOR_SAVINGS = "AHORRO_MENOR"
        const val SOURCE_ACTIVITY = "ACTIVIDAD"

        const val CATEGORY_OPENING_BALANCE = "SALDO_INICIAL"
        const val CATEGORY_OTHER_INCOME = "OTRO_INGRESO"
        const val CATEGORY_ADMIN_EXPENSE = "GASTO_ADMINISTRATIVO"
        const val CATEGORY_OTHER_EXPENSE = "OTRO_EGRESO"
        const val CATEGORY_LOAN_DISBURSEMENT = "DESEMBOLSO_PRESTAMO"
        const val CATEGORY_LOAN_PAYMENT = "PAGO_PRESTAMO"
        const val CATEGORY_SAVINGS_CONTRIBUTION = "APORTE_AHORRO"
        const val CATEGORY_ACTIVITY_PROFIT = "GANANCIA_ACTIVIDAD"
        const val CATEGORY_ACTIVITY_LOSS = "PERDIDA_ACTIVIDAD"

        const val METHOD_CASH = "EFECTIVO"
        const val METHOD_TRANSFER = "TRANSFERENCIA"
        const val METHOD_DEPOSIT = "CONSIGNACION"
        const val METHOD_OTHER = "OTRO"
        const val METHOD_NOT_SPECIFIED = "NO_ESPECIFICADO"

        val allowedMethods = setOf(METHOD_CASH, METHOD_TRANSFER, METHOD_DEPOSIT, METHOD_OTHER)
        // El saldo inicial manual queda deshabilitado. La caja comienza en cero y
        // se alimenta con recaudos reales, actividades y pagos recibidos.
        val incomeCategories = listOf(CATEGORY_OTHER_INCOME)
        val expenseCategories = listOf(CATEGORY_ADMIN_EXPENSE, CATEGORY_OTHER_EXPENSE)
    }
}
