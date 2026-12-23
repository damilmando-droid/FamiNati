package com.faminati.app.feature.associates

data class AssociatePermissionsUiState(
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val permissions: Map<String, Boolean> = emptyMap(),
    val message: String? = null,
    val isError: Boolean = false
)