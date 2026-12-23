package com.faminati.app.feature.auth

import androidx.lifecycle.ViewModel
import com.faminati.app.data.remote.AuthRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Gestiona las validaciones y el estado visual del inicio de sesión.
 */
class LoginViewModel(
    private val authRepository: AuthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoginUiState())
    val uiState: StateFlow<LoginUiState> = _uiState.asStateFlow()

    /**
     * Valida los campos antes de solicitar la autenticación a Firebase.
     */
    fun login(emailInput: String, password: String) {
        val email = emailInput.trim()

        if (email.isBlank()) {
            _uiState.value = LoginUiState(
                message = "Escribe tu correo electrónico.",
                isError = true
            )
            return
        }

        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            _uiState.value = LoginUiState(
                message = "Escribe un correo electrónico válido.",
                isError = true
            )
            return
        }

        if (password.isBlank()) {
            _uiState.value = LoginUiState(
                message = "Escribe tu contraseña.",
                isError = true
            )
            return
        }

        _uiState.value = LoginUiState(isLoading = true)

        authRepository.login(email, password) { result ->
            result.fold(
                onSuccess = { profile ->
                    _uiState.value = LoginUiState(profile = profile)
                },
                onFailure = { exception ->
                    _uiState.value = LoginUiState(
                        message = exception.message
                            ?: "No se pudo iniciar sesión.",
                        isError = true
                    )
                }
            )
        }
    }
}