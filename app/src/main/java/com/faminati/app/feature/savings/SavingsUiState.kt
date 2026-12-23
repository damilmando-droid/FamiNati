package com.faminati.app.feature.savings

data class SavingsUiState(
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val participants: List<SavingsParticipant> = emptyList(),
    val movements: List<SavingsMovement> = emptyList(),
    val message: String? = null,
    val isError: Boolean = false
)
