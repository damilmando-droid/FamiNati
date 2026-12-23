package com.faminati.app.feature.mysavings

data class MySavingsUiState(
    val isLoading: Boolean = false,
    val snapshot: MySavingsSnapshot? = null,
    val message: String? = null,
    val isError: Boolean = false
)
