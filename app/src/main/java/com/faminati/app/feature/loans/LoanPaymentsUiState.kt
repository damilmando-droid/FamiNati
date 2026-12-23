package com.faminati.app.feature.loans

data class LoanPaymentsUiState(
    val isLoading: Boolean = false,
    val processingId: String? = null,
    val loans: List<LoanForPayment> = emptyList(),
    val message: String? = null,
    val isError: Boolean = false,
    val lastPaymentResult: LoanPaymentResult? = null
)
