package com.faminati.app.feature.retirement

import org.junit.Assert.assertThrows
import org.junit.Test

class RetirementApprovalSnapshotTest {
    private fun valid() = RetirementApprovalSnapshot(
        natilleraId = "nat-1", responsibleUid = "adult-1", responsibleName = "Asociado",
        minorIds = listOf("minor-1", "minor-2"), earlyRetirement = true,
        savingsByHolder = mapOf("adult-1" to 100_000L, "minor-1" to 30_000L, "minor-2" to 20_000L),
        debtByHolder = mapOf("adult-1" to 80_000L),
        allocationByHolder = mapOf("adult-1" to 50_000L),
        amountToDeliverByHolder = mapOf("adult-1" to 50_000L, "minor-1" to 30_000L, "minor-2" to 20_000L),
        receivableByHolder = mapOf("adult-1" to 30_000L),
        totalToDeliver = 100_000L, totalReceivable = 30_000L
    )

    @Test fun acceptsSeparateFamilyHolders() = valid().validate()

    @Test fun rejectsDuplicateMinorIds() {
        assertThrows(IllegalArgumentException::class.java) {
            valid().copy(minorIds = listOf("minor-1", "minor-1")).validate()
        }
    }

    @Test fun rejectsAllocationGreaterThanHolderSavings() {
        assertThrows(IllegalArgumentException::class.java) {
            valid().copy(allocationByHolder = mapOf("minor-1" to 40_000L)).validate()
        }
    }

    @Test fun rejectsTotalsThatDoNotMatchHolderBreakdown() {
        assertThrows(IllegalArgumentException::class.java) {
            valid().copy(totalToDeliver = 1L).validate()
        }
    }
}
