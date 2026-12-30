package com.faminati.app.feature.retirement

import com.faminati.app.feature.loans.LoanForPayment
import com.faminati.app.feature.savings.SavingsMovement
import com.faminati.app.feature.savings.SavingsParticipant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class RetirementSettlementCalculatorTest {

    private val adult = RetirementHolder("adult-1", "Responsable", SavingsParticipant.TYPE_ASSOCIATE)
    private val minor = RetirementHolder("minor-1", "Menor 1", SavingsParticipant.TYPE_MINOR)

    @Test
    fun earlyRetirementExcludesInterestAndActivityProfitForEveryHolder() {
        val result = RetirementSettlementCalculator.calculate(
            responsible = adult,
            minors = listOf(minor),
            savingsMovements = listOf(saving("adult-1", "ASOCIADO", 500), saving("minor-1", "MENOR", 200)),
            loans = emptyList(),
            isEarlyRetirement = true,
            recognizedBenefits = mapOf(
                adult.id to RecognizedRetirementBenefits(interest = 50, activityProfit = 30),
                minor.id to RecognizedRetirementBenefits(interest = 20, activityProfit = 10)
            )
        )

        assertEquals(0L, result.totalRecognizedInterest)
        assertEquals(0L, result.totalRecognizedActivityProfit)
        assertEquals(500L, result.lines[0].amountToDeliver)
        assertEquals(200L, result.lines[1].amountToDeliver)
        assertEquals(700L, result.totalToDeliver)
    }

    @Test
    fun savingsRemainSeparatedByHolderAndNonEarlyBenefitsAreIncluded() {
        val result = RetirementSettlementCalculator.calculate(
            responsible = adult,
            minors = listOf(minor),
            savingsMovements = listOf(
                saving("adult-1", "ASOCIADO", 300),
                saving("adult-1", "ASOCIADO", 200),
                saving("minor-1", "MENOR", 150)
            ),
            loans = emptyList(),
            isEarlyRetirement = false,
            recognizedBenefits = mapOf(
                adult.id to RecognizedRetirementBenefits(interest = 25, activityProfit = 10),
                minor.id to RecognizedRetirementBenefits(interest = 12, activityProfit = 5)
            )
        )

        assertEquals(500L, result.lines[0].savings)
        assertEquals(150L, result.lines[1].savings)
        assertEquals(535L, result.lines[0].amountToDeliver)
        assertEquals(167L, result.lines[1].amountToDeliver)
        assertEquals(702L, result.totalToDeliver)
    }

    @Test
    fun outstandingLoansAreAssignedToResponsibleOnly() {
        val result = RetirementSettlementCalculator.calculate(
            responsible = adult,
            minors = listOf(minor),
            savingsMovements = listOf(saving("adult-1", "ASOCIADO", 100), saving("minor-1", "MENOR", 80)),
            loans = listOf(loan("loan-1", "adult-1", 60)),
            isEarlyRetirement = true
        )

        assertEquals(60L, result.lines[0].outstandingDebt)
        assertEquals(0L, result.lines[1].outstandingDebt)
        assertEquals(100L, result.lines[0].amountToDeliver)
        assertEquals(80L, result.lines[1].amountToDeliver)
        assertEquals(60L, result.totalReceivable)
    }

    @Test
    fun debtAboveFamilyAdultSavingsRemainsReceivable() {
        val result = RetirementSettlementCalculator.calculate(
            responsible = adult,
            minors = emptyList(),
            savingsMovements = listOf(saving("adult-1", "ASOCIADO", 40)),
            loans = listOf(loan("loan-1", "adult-1", 100)),
            isEarlyRetirement = true
        )

        assertEquals(40L, result.totalToDeliver)
        assertEquals(100L, result.totalReceivable)
        assertEquals(0L, result.lines.single().appliedToDebt)
    }

    @Test
    fun administratorAllocationIsExplicitAndKeepsEachHolderSeparate() {
        val result = RetirementSettlementCalculator.calculate(
            responsible = adult,
            minors = listOf(minor),
            savingsMovements = listOf(saving("adult-1", "ASOCIADO", 300), saving("minor-1", "MENOR", 200)),
            loans = listOf(loan("loan-1", "adult-1", 250)),
            isEarlyRetirement = true,
            debtAllocationByHolder = mapOf("adult-1" to 100L, "minor-1" to 50L)
        )

        assertEquals(200L, result.lines[0].amountToDeliver)
        assertEquals(150L, result.lines[1].amountToDeliver)
        assertEquals(100L, result.lines[0].appliedToDebt)
        assertEquals(50L, result.lines[1].appliedToDebt)
        assertEquals(100L, result.totalReceivable)
        assertEquals(350L, result.totalToDeliver)
    }

    @Test
    fun rejectsAllocationGreaterThanDebtOrHolderAvailableBalance() {
        assertThrows(IllegalArgumentException::class.java) {
            RetirementSettlementCalculator.calculate(
                responsible = adult,
                minors = listOf(minor),
                savingsMovements = listOf(saving("adult-1", "ASOCIADO", 100), saving("minor-1", "MENOR", 50)),
                loans = listOf(loan("loan-1", "adult-1", 80)),
                isEarlyRetirement = true,
                debtAllocationByHolder = mapOf("adult-1" to 70L, "minor-1" to 20L)
            )
        }
        assertThrows(IllegalArgumentException::class.java) {
            RetirementSettlementCalculator.calculate(
                responsible = adult,
                minors = emptyList(),
                savingsMovements = listOf(saving("adult-1", "ASOCIADO", 40)),
                loans = listOf(loan("loan-1", "adult-1", 100)),
                isEarlyRetirement = true,
                debtAllocationByHolder = mapOf("adult-1" to 50L)
            )
        }
    }

    @Test
    fun rejectsNegativeSavingsMovement() {
        assertThrows(IllegalArgumentException::class.java) {
            RetirementSettlementCalculator.calculate(
                responsible = adult,
                minors = emptyList(),
                savingsMovements = listOf(saving("adult-1", "ASOCIADO", -1)),
                loans = emptyList(),
                isEarlyRetirement = true
            )
        }
    }

    private fun saving(holderId: String, holderType: String, amount: Long) = SavingsMovement(
        id = "saving-$holderId-$amount",
        natilleraId = "natillera-1",
        titularTipo = holderType,
        titularId = holderId,
        titularNombre = if (holderType == "MENOR") "Menor 1" else "Responsable",
        responsableUid = "adult-1",
        responsableNombre = "Responsable",
        monto = amount,
        medio = "EFECTIVO",
        referencia = "",
        nota = "",
        registradoPor = "admin-1",
        fechaMovimientoMillis = 1L
    )

    private fun loan(id: String, owner: String, balance: Long) = LoanForPayment(
        id = id,
        responsableUid = owner,
        responsableNombre = "Responsable",
        montoAprobado = balance,
        interesTotal = 0,
        totalAPagar = balance,
        totalAbonado = 0,
        saldoPendiente = balance,
        capitalAbonado = 0,
        interesAbonado = 0,
        cuotaBase = 0,
        estado = "DESEMBOLSADO"
    )
}
