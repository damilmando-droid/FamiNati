package com.faminati.app.feature.loans

data class LoanDisbursementUiState(
    val loans: List<LoanForDisbursement> = emptyList(),
    val isLoading: Boolean = false,
    val processingId: String? = null,
    val message: String? = null,
    val isError: Boolean = false
)
