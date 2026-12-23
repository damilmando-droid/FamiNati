package com.faminati.app.feature.cashbox

data class CashboxUiState(
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val movements: List<CashMovement> = emptyList(),
    val message: String? = null,
    val isError: Boolean = false
)
