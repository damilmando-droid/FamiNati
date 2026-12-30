package com.faminati.app.data.remote

import com.faminati.app.feature.cashbox.CashMovement

/** Calcula el saldo del libro de caja y rechaza movimientos inconsistentes. */
internal object CashboxBalanceCalculator {

    data class Movement(
        val id: String,
        val amount: Long?,
        val type: String?,
        val source: String?,
        val category: String?
    )

    fun calculate(movements: List<Movement>): Long {
        var income = 0L
        var expense = 0L

        movements.forEach { movement ->
            val amount = movement.amount
                ?: throw IllegalStateException("El movimiento ${movement.id} no tiene un monto entero válido.")
            if (amount <= 0L) {
                throw IllegalStateException("El movimiento ${movement.id} tiene un monto no positivo.")
            }

            val source = movement.source
            val type = movement.type
            val validSource = source in setOf(
                CashMovement.SOURCE_MANUAL,
                CashMovement.SOURCE_ASSOCIATE_SAVINGS,
                CashMovement.SOURCE_MINOR_SAVINGS,
                CashMovement.SOURCE_LOAN_PAYMENT,
                CashMovement.SOURCE_LOAN_DISBURSEMENT,
                CashMovement.SOURCE_ACTIVITY,
                ActivitiesRepository.SOURCE_ACTIVITY_REVERSAL,
                TicketSalesRepository.SOURCE_TICKET_PAYMENT,
                TicketSalesRepository.SOURCE_TICKET_EXPENSE,
                TicketSalesRepository.SOURCE_TICKET_REFUND
            )
            if (!validSource) {
                throw IllegalStateException("El movimiento ${movement.id} tiene una fuente ausente o desconocida.")
            }

            val validType = when (source) {
                CashMovement.SOURCE_MANUAL -> type == "INGRESO" || type == "EGRESO"
                CashMovement.SOURCE_ASSOCIATE_SAVINGS,
                CashMovement.SOURCE_MINOR_SAVINGS,
                CashMovement.SOURCE_LOAN_PAYMENT,
                TicketSalesRepository.SOURCE_TICKET_PAYMENT -> type == "INGRESO"
                CashMovement.SOURCE_LOAN_DISBURSEMENT,
                TicketSalesRepository.SOURCE_TICKET_EXPENSE -> type == "EGRESO"
                CashMovement.SOURCE_ACTIVITY,
                ActivitiesRepository.SOURCE_ACTIVITY_REVERSAL,
                TicketSalesRepository.SOURCE_TICKET_REFUND -> type == "INGRESO" || type == "EGRESO"
                else -> false
            }
            if (!validType) {
                throw IllegalStateException("El movimiento ${movement.id} tiene una fuente y un tipo incompatibles.")
            }

            when (type) {
                "INGRESO" -> income = Math.addExact(income, amount)
                "EGRESO" -> expense = Math.addExact(expense, amount)
                else -> throw IllegalStateException("El movimiento ${movement.id} no tiene tipo INGRESO o EGRESO.")
            }

            if (source == CashMovement.SOURCE_MANUAL &&
                movement.category == CashMovement.CATEGORY_OPENING_BALANCE
            ) {
                throw IllegalStateException(
                    "Se encontró un saldo inicial manual heredado (${movement.id}). " +
                        "Revisa la conciliación antes de aprobar préstamos."
                )
            }
        }

        return Math.subtractExact(income, expense)
    }
}
