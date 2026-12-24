package com.faminati.app.data.remote

/**
 * Reglas puras para autorizar un desembolso.
 *
 * Se mantiene independiente de Firebase para poder probar los controles
 * financieros sin modificar datos reales ni depender de una conexión.
 */
internal object LoanDisbursementValidator {

    /**
     * Verifica que el préstamo siga pendiente, que el monto aprobado no haya
     * cambiado y que no existan registros previos del desembolso.
     */
    fun validatePendingDisbursement(
        currentStatus: String?,
        pendingStatus: String,
        approvedAmount: Long?,
        expectedAmount: Long,
        hasDisbursementRecord: Boolean,
        hasCashMovement: Boolean
    ) {
        if (currentStatus != pendingStatus) {
            throw IllegalStateException(
                "Este préstamo ya fue procesado o no está pendiente de desembolso. " +
                    "Actualiza la pantalla."
            )
        }

        if (
            approvedAmount == null ||
            approvedAmount <= 0L ||
            approvedAmount != expectedAmount
        ) {
            throw IllegalStateException(
                "El monto aprobado cambió o no es válido. " +
                    "Actualiza la pantalla antes de continuar."
            )
        }

        if (hasDisbursementRecord) {
            throw IllegalStateException(
                "Ya existe un comprobante de desembolso para este préstamo. " +
                    "Revisa la conciliación antes de continuar."
            )
        }

        if (hasCashMovement) {
            throw IllegalStateException(
                "Ya existe un movimiento de caja para este préstamo. " +
                    "Revisa la conciliación antes de continuar."
            )
        }
    }

    /** Impide desembolsos con saldo negativo o fondos insuficientes. */
    fun validateAvailableFunds(
        availableBalance: Long,
        requestedAmount: Long
    ) {
        if (requestedAmount <= 0L) {
            throw IllegalArgumentException("El monto del desembolso debe ser mayor que cero.")
        }

        if (availableBalance < 0L) {
            throw IllegalStateException(
                "El saldo disponible de Caja es negativo ($availableBalance COP). " +
                    "Revisa la conciliación antes de desembolsar."
            )
        }

        if (availableBalance < requestedAmount) {
            throw IllegalStateException(
                "Fondos insuficientes para desembolsar este préstamo.\n\n" +
                    "Disponible en caja: $availableBalance COP\n" +
                    "Desembolso solicitado: $requestedAmount COP\n" +
                    "Faltante: ${requestedAmount - availableBalance} COP.\n\n" +
                    "El préstamo permanece pendiente de desembolso."
            )
        }
    }
}
