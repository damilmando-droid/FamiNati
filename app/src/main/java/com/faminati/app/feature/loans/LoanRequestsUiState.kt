package com.faminati.app.feature.loans

data class LoanRequestsUiState(
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val processingId: String? = null,
    val requests: List<LoanRequest> = emptyList(),
    val message: String? = null,
    val isError: Boolean = false,
    val isFamilySavingsLoading: Boolean = false,
    val familySavingsChecked: Boolean = false,
    val familySavingsSupport: FamilySavingsSupport? = null,
    val familySavingsError: String? = null,
    val notifications: List<LoanDecisionNotification> = emptyList(),
    val notificationsError: String? = null
)
