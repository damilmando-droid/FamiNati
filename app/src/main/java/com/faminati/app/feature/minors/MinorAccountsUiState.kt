package com.faminati.app.feature.minors

data class MinorAccountsUiState(
    val isLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val processingRequestId: String? = null,
    val minors: List<MinorAccount> = emptyList(),
    val requests: List<MinorRegistrationRequest> = emptyList(),
    val message: String? = null,
    val isError: Boolean = false
)