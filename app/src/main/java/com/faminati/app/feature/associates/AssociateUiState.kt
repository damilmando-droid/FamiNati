package com.faminati.app.feature.associates

data class AssociateUiState(
    val isLoading: Boolean = false,
    val isCreating: Boolean = false,
    val associates: List<AssociateProfile> = emptyList(),
    val message: String? = null,
    val isError: Boolean = false,
    val updatingUid: String? = null
)