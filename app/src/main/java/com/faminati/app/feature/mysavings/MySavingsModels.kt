package com.faminati.app.feature.mysavings

import com.faminati.app.feature.savings.SavingsMovement

/** Datos de ahorro que el asociado tiene autorización para consultar. */
data class MySavingsSnapshot(
    val ownMovements: List<SavingsMovement>,
    val minorMovements: List<SavingsMovement>,
    val canViewOwnSavings: Boolean,
    val canViewMinorSavings: Boolean
) {
    val ownTotal: Long
        get() = ownMovements.sumOf { it.monto }

    val minorTotal: Long
        get() = minorMovements.sumOf { it.monto }

    val visibleTotal: Long
        get() = ownTotal + minorTotal
}
