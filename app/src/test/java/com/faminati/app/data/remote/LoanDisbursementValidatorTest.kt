package com.faminati.app.data.remote

import org.junit.Assert.assertThrows
import org.junit.Test

/** Pruebas unitarias de las barreras financieras previas al desembolso. */
class LoanDisbursementValidatorTest {

    private val pendingStatus = "APROBADO_PENDIENTE_DESEMBOLSO"

    @Test
    fun allowsPendingLoanWithoutPreviousRecords() {
        LoanDisbursementValidator.validatePendingDisbursement(
            currentStatus = pendingStatus,
            pendingStatus = pendingStatus,
            approvedAmount = 500_000L,
            expectedAmount = 500_000L,
            hasDisbursementRecord = false,
            hasCashMovement = false
        )
    }

    @Test
    fun rejectsLoanThatIsNoLongerPending() {
        assertThrows(IllegalStateException::class.java) {
            LoanDisbursementValidator.validatePendingDisbursement(
                currentStatus = "DESEMBOLSADO",
                pendingStatus = pendingStatus,
                approvedAmount = 500_000L,
                expectedAmount = 500_000L,
                hasDisbursementRecord = false,
                hasCashMovement = false
            )
        }
    }

    @Test
    fun rejectsChangedOrInvalidApprovedAmount() {
        assertThrows(IllegalStateException::class.java) {
            LoanDisbursementValidator.validatePendingDisbursement(
                currentStatus = pendingStatus,
                pendingStatus = pendingStatus,
                approvedAmount = 600_000L,
                expectedAmount = 500_000L,
                hasDisbursementRecord = false,
                hasCashMovement = false
            )
        }
    }

    @Test
    fun rejectsExistingDisbursementReceiptEvenWhenCashMovementIsMissing() {
        assertThrows(IllegalStateException::class.java) {
            LoanDisbursementValidator.validatePendingDisbursement(
                currentStatus = pendingStatus,
                pendingStatus = pendingStatus,
                approvedAmount = 500_000L,
                expectedAmount = 500_000L,
                hasDisbursementRecord = true,
                hasCashMovement = false
            )
        }
    }

    @Test
    fun rejectsExistingCashMovement() {
        assertThrows(IllegalStateException::class.java) {
            LoanDisbursementValidator.validatePendingDisbursement(
                currentStatus = pendingStatus,
                pendingStatus = pendingStatus,
                approvedAmount = 500_000L,
                expectedAmount = 500_000L,
                hasDisbursementRecord = false,
                hasCashMovement = true
            )
        }
    }

    @Test
    fun allowsDisbursementWhenAvailableBalanceCoversAmount() {
        LoanDisbursementValidator.validateAvailableFunds(
            availableBalance = 700_000L,
            requestedAmount = 500_000L
        )
    }

    @Test
    fun rejectsInsufficientAvailableBalance() {
        assertThrows(IllegalStateException::class.java) {
            LoanDisbursementValidator.validateAvailableFunds(
                availableBalance = 499_999L,
                requestedAmount = 500_000L
            )
        }
    }

    @Test
    fun rejectsNegativeAvailableBalance() {
        assertThrows(IllegalStateException::class.java) {
            LoanDisbursementValidator.validateAvailableFunds(
                availableBalance = -1L,
                requestedAmount = 1L
            )
        }
    }

    @Test
    fun rejectsNonPositiveRequestedAmount() {
        assertThrows(IllegalArgumentException::class.java) {
            LoanDisbursementValidator.validateAvailableFunds(
                availableBalance = 100L,
                requestedAmount = 0L
            )
        }
    }
}
