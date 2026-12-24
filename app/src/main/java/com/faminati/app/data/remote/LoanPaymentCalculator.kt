package com.faminati.app.data.remote

/**
 * Cálculo puro de distribución de pagos de préstamos.
 * No depende de Android ni de Firebase, por lo que puede probarse localmente.
 */
internal object LoanPaymentCalculator {

    const val TYPE_INSTALLMENT = "CUOTA"
    const val TYPE_CAPITAL = "ABONO_CAPITAL"
    const val TYPE_INTEREST = "SOLO_INTERESES"

    data class Allocation(
        val capitalApplied: Long,
        val interestApplied: Long
    )

    /** Distribuye el pago respetando el saldo y el tipo seleccionado. */
    fun calculate(
        amount: Long,
        paymentType: String,
        remainingCapital: Long,
        remainingInterest: Long,
        currentBalance: Long
    ): Allocation {
        require(amount > 0L) { "El valor del pago debe ser mayor que cero." }
        require(remainingCapital >= 0L && remainingInterest >= 0L && currentBalance >= 0L) {
            "Los saldos pendientes no pueden ser negativos."
        }
        require(amount <= currentBalance) {
            "El pago no puede superar el saldo pendiente de ${currentBalance} COP."
        }

        val allocation = when (paymentType) {
            TYPE_INSTALLMENT -> {
                val interest = minOf(amount, remainingInterest)
                Allocation(
                    capitalApplied = amount - interest,
                    interestApplied = interest
                )
            }
            TYPE_CAPITAL -> {
                require(amount <= remainingCapital) {
                    "El abono supera el capital que falta por pagar: ${remainingCapital} COP."
                }
                Allocation(capitalApplied = amount, interestApplied = 0L)
            }
            TYPE_INTEREST -> {
                require(amount <= remainingInterest) {
                    "El pago supera los intereses pendientes: ${remainingInterest} COP."
                }
                Allocation(capitalApplied = 0L, interestApplied = amount)
            }
            else -> throw IllegalArgumentException("Tipo de pago no válido.")
        }

        require(
            Math.addExact(allocation.capitalApplied, allocation.interestApplied) == amount &&
                allocation.capitalApplied <= remainingCapital &&
                allocation.interestApplied <= remainingInterest
        ) { "La distribución del pago no es consistente." }

        return allocation
    }
}
