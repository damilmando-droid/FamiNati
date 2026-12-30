package com.faminati.app.feature.retirement

import com.faminati.app.feature.loans.LoanForPayment
import com.faminati.app.feature.savings.SavingsMovement
import com.faminati.app.feature.savings.SavingsParticipant

/** Titular incluido en una liquidación familiar. El ID conserva la titularidad real. */
data class RetirementHolder(
    val id: String,
    val name: String,
    val type: String
)

/** Beneficios previamente calculados y autorizados por las reglas de la natillera. */
data class RecognizedRetirementBenefits(
    val interest: Long = 0L,
    val activityProfit: Long = 0L
)

/** Resultado congelable de una línea individual de liquidación. */
data class RetirementHolderSettlement(
    val holder: RetirementHolder,
    val savings: Long,
    val recognizedInterest: Long,
    val recognizedActivityProfit: Long,
    val outstandingDebt: Long,
    val appliedToDebt: Long,
    val netBalance: Long,
    val amountToDeliver: Long,
    val receivableBalance: Long
)

data class FamilyRetirementSettlement(
    val isEarlyRetirement: Boolean,
    val lines: List<RetirementHolderSettlement>,
    val totalSavings: Long,
    val totalRecognizedInterest: Long,
    val totalRecognizedActivityProfit: Long,
    val totalDebt: Long,
    val totalToDeliver: Long,
    val totalReceivable: Long
)

/**
 * Calcula una vista previa sin escribir en Firestore ni modificar Caja.
 * Los ahorros se agrupan por titularTipo + titularId; nunca por responsableUid.
 * En el esquema actual, los préstamos se identifican por responsableUid (adulto).
 */
object RetirementSettlementCalculator {

    fun calculate(
        responsible: RetirementHolder,
        minors: List<RetirementHolder>,
        savingsMovements: List<SavingsMovement>,
        loans: List<LoanForPayment>,
        isEarlyRetirement: Boolean,
        recognizedBenefits: Map<String, RecognizedRetirementBenefits> = emptyMap(),
        debtAllocationByHolder: Map<String, Long> = emptyMap()
    ): FamilyRetirementSettlement {
        require(responsible.id.isNotBlank()) { "El responsable no tiene un identificador válido." }
        require(responsible.type == SavingsParticipant.TYPE_ASSOCIATE) {
            "El titular principal debe ser un asociado."
        }
        require(minors.all { it.id.isNotBlank() && it.type == SavingsParticipant.TYPE_MINOR }) {
            "Cada menor debe tener un identificador y tipo válidos."
        }
        require(minors.map { it.id }.distinct().size == minors.size) {
            "Hay menores duplicados en la liquidación."
        }
        require(minors.none { it.id == responsible.id }) {
            "El responsable no puede aparecer también como menor."
        }
        require(savingsMovements.all { it.monto >= 0L }) {
            "Se encontró un movimiento de ahorro con monto negativo."
        }
        require(loans.all { it.saldoPendiente >= 0L }) {
            "Se encontró un préstamo con saldo pendiente inválido."
        }
        require(debtAllocationByHolder.values.all { it >= 0L }) {
            "La compensación aplicada a una deuda no puede ser negativa."
        }
        require(recognizedBenefits.values.all { it.interest >= 0L && it.activityProfit >= 0L }) {
            "Los beneficios reconocidos no pueden ser negativos."
        }

        val holders = listOf(responsible) + minors
        val holderIds = holders.map { it.id }.toSet()
        require(recognizedBenefits.keys.all { it in holderIds }) {
            "Hay beneficios asignados a un titular que no pertenece a esta liquidación."
        }
        require(debtAllocationByHolder.keys.all { it in holderIds }) {
            "Hay una compensación asignada a un titular que no pertenece a esta liquidación."
        }

        val savingsByHolder = savingsMovements
            .filter { it.titularId in holderIds }
            .groupBy { it.titularId to it.titularTipo }
            .mapValues { (_, movements) -> movements.fold(0L) { total, movement -> safeAdd(total, movement.monto) } }

        val debtByResponsible = loans
            .filter { it.saldoPendiente > 0L && it.responsableUid == responsible.id }
            .fold(0L) { total, loan -> safeAdd(total, loan.saldoPendiente) }

        val totalDebt = debtByResponsible
        val totalAllocated = debtAllocationByHolder.values.fold(0L, ::safeAdd)
        require(totalAllocated <= totalDebt) {
            "La compensación supera la deuda familiar identificada."
        }

        val lines = holders.map { holder ->
            val savings = savingsByHolder[holder.id to holder.type] ?: 0L
            val benefits = if (isEarlyRetirement) {
                RecognizedRetirementBenefits()
            } else {
                recognizedBenefits[holder.id] ?: RecognizedRetirementBenefits()
            }
            // Los préstamos del modelo actual pertenecen al responsable adulto.
            val debt = if (holder.id == responsible.id) debtByResponsible else 0L
            val gross = safeAdd(safeAdd(savings, benefits.interest), benefits.activityProfit)
            val applied = debtAllocationByHolder[holder.id] ?: 0L
            require(applied <= gross) {
                "La compensación de ${holder.name} supera sus ahorros y beneficios disponibles."
            }
            val remainingFamilyDebt = totalDebt - totalAllocated
            val net = gross - applied

            RetirementHolderSettlement(
                holder = holder,
                savings = savings,
                recognizedInterest = benefits.interest,
                recognizedActivityProfit = benefits.activityProfit,
                outstandingDebt = debt,
                appliedToDebt = applied,
                netBalance = net,
                amountToDeliver = net.coerceAtLeast(0L),
                receivableBalance = if (holder.id == responsible.id) remainingFamilyDebt else 0L
            )
        }

        return FamilyRetirementSettlement(
            isEarlyRetirement = isEarlyRetirement,
            lines = lines,
            totalSavings = sum(lines.map { it.savings }),
            totalRecognizedInterest = sum(lines.map { it.recognizedInterest }),
            totalRecognizedActivityProfit = sum(lines.map { it.recognizedActivityProfit }),
            totalDebt = totalDebt,
            totalToDeliver = sum(lines.map { it.amountToDeliver }),
            totalReceivable = totalDebt - totalAllocated
        )
    }

    private fun sum(values: List<Long>): Long = values.fold(0L, ::safeAdd)

    private fun safeAdd(first: Long, second: Long): Long =
        Math.addExact(first, second)
}
