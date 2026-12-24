package com.faminati.app.data.remote

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Pruebas unitarias de la distribución de pagos, sin conexión a Firebase. */
class LoanPaymentCalculatorTest {

    @Test
    fun installmentAppliesInterestFirstAndRemainderToCapital() {
        val result = LoanPaymentCalculator.calculate(
            amount = 300L,
            paymentType = LoanPaymentCalculator.TYPE_INSTALLMENT,
            remainingCapital = 1_000L,
            remainingInterest = 100L,
            currentBalance = 1_100L
        )

        assertEquals(200L, result.capitalApplied)
        assertEquals(100L, result.interestApplied)
    }

    @Test
    fun installmentCanCoverOnlyPartOfInterest() {
        val result = LoanPaymentCalculator.calculate(
            amount = 60L,
            paymentType = LoanPaymentCalculator.TYPE_INSTALLMENT,
            remainingCapital = 1_000L,
            remainingInterest = 100L,
            currentBalance = 1_100L
        )

        assertEquals(0L, result.capitalApplied)
        assertEquals(60L, result.interestApplied)
    }

    @Test
    fun capitalPaymentDoesNotReduceInterest() {
        val result = LoanPaymentCalculator.calculate(
            amount = 250L,
            paymentType = LoanPaymentCalculator.TYPE_CAPITAL,
            remainingCapital = 1_000L,
            remainingInterest = 100L,
            currentBalance = 1_100L
        )

        assertEquals(250L, result.capitalApplied)
        assertEquals(0L, result.interestApplied)
    }

    @Test
    fun interestOnlyPaymentDoesNotReduceCapital() {
        val result = LoanPaymentCalculator.calculate(
            amount = 80L,
            paymentType = LoanPaymentCalculator.TYPE_INTEREST,
            remainingCapital = 1_000L,
            remainingInterest = 100L,
            currentBalance = 1_100L
        )

        assertEquals(0L, result.capitalApplied)
        assertEquals(80L, result.interestApplied)
    }

    @Test
    fun rejectsPaymentAboveCurrentBalance() {
        assertThrows(IllegalArgumentException::class.java) {
            LoanPaymentCalculator.calculate(
                amount = 1_101L,
                paymentType = LoanPaymentCalculator.TYPE_INSTALLMENT,
                remainingCapital = 1_000L,
                remainingInterest = 100L,
                currentBalance = 1_100L
            )
        }
    }

    @Test
    fun rejectsCapitalPaymentAboveRemainingCapital() {
        assertThrows(IllegalArgumentException::class.java) {
            LoanPaymentCalculator.calculate(
                amount = 1_001L,
                paymentType = LoanPaymentCalculator.TYPE_CAPITAL,
                remainingCapital = 1_000L,
                remainingInterest = 100L,
                currentBalance = 1_100L
            )
        }
    }

    @Test
    fun rejectsInterestPaymentAboveRemainingInterest() {
        assertThrows(IllegalArgumentException::class.java) {
            LoanPaymentCalculator.calculate(
                amount = 101L,
                paymentType = LoanPaymentCalculator.TYPE_INTEREST,
                remainingCapital = 1_000L,
                remainingInterest = 100L,
                currentBalance = 1_100L
            )
        }
    }

    @Test
    fun rejectsZeroAmount() {
        assertThrows(IllegalArgumentException::class.java) {
            LoanPaymentCalculator.calculate(
                amount = 0L,
                paymentType = LoanPaymentCalculator.TYPE_INSTALLMENT,
                remainingCapital = 1_000L,
                remainingInterest = 100L,
                currentBalance = 1_100L
            )
        }
    }
}
