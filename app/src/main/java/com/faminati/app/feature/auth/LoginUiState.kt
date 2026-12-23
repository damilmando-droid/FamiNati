package com.faminati.app.feature.auth

import com.faminati.app.data.remote.AuthenticatedProfile

data class LoginUiState(
    val isLoading: Boolean = false,
    val message: String? = null,
    val isError: Boolean = false,
    val profile: AuthenticatedProfile? = null
) {
    val isSuccess: Boolean
        get() = profile != null && !isLoading && !isError
}
