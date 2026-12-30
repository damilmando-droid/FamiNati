package com.faminati.app.feature.retirement

/** Snapshot inmutable de una liquidación familiar aprobada por el administrador. */
data class RetirementApprovalSnapshot(
    val natilleraId: String,
    val responsibleUid: String,
    val responsibleName: String,
    val minorIds: List<String>,
    val earlyRetirement: Boolean,
    val savingsByHolder: Map<String, Long>,
    val debtByHolder: Map<String, Long>,
    val allocationByHolder: Map<String, Long>,
    val amountToDeliverByHolder: Map<String, Long>,
    val receivableByHolder: Map<String, Long>,
    val totalToDeliver: Long,
    val totalReceivable: Long
) {
    fun validate() {
        require(natilleraId.isNotBlank() && responsibleUid.isNotBlank())
        require(responsibleName.isNotBlank())
        require(minorIds.distinct().size == minorIds.size && responsibleUid !in minorIds)
        val maps = listOf(savingsByHolder, debtByHolder, allocationByHolder,
            amountToDeliverByHolder, receivableByHolder)
        require(maps.all { map -> map.values.all { it >= 0L } })
        require(totalToDeliver >= 0L && totalReceivable >= 0L)
        require(amountToDeliverByHolder.values.sum() == totalToDeliver)
        require(receivableByHolder.values.sum() == totalReceivable)
        require(allocationByHolder.values.sum() <= debtByHolder.values.sum())
        require(allocationByHolder.all { (holder, amount) ->
            amount <= (savingsByHolder[holder] ?: 0L)
        })
    }
}
