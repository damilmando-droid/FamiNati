package com.faminati.app.data.remote

import com.faminati.app.feature.cashbox.CashMovement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CashboxBalanceCalculatorTest {
    @Test
    fun calculatesAvailableBalanceFromIncomeAndExpense() {
        val balance = CashboxBalanceCalculator.calculate(
            listOf(
                CashboxBalanceCalculator.Movement("saving", 250_000L, "INGRESO", CashMovement.SOURCE_ASSOCIATE_SAVINGS, null),
                CashboxBalanceCalculator.Movement("payment", 3_425_334L, "INGRESO", CashMovement.SOURCE_LOAN_PAYMENT, null),
                CashboxBalanceCalculator.Movement("expense", 3_600_000L, "EGRESO", CashMovement.SOURCE_MANUAL, null)
            )
        )
        assertEquals(75_334L, balance)
    }

    @Test
    fun rejectsUnknownSource() {
        assertThrows(IllegalStateException::class.java) {
            CashboxBalanceCalculator.calculate(
                listOf(CashboxBalanceCalculator.Movement("bad", 100L, "INGRESO", "DESCONOCIDA", null))
            )
        }
    }

    @Test
    fun rejectsNonPositiveAmount() {
        assertThrows(IllegalStateException::class.java) {
            CashboxBalanceCalculator.calculate(
                listOf(CashboxBalanceCalculator.Movement("bad", 0L, "INGRESO", CashMovement.SOURCE_ASSOCIATE_SAVINGS, null))
            )
        }
    }
}
