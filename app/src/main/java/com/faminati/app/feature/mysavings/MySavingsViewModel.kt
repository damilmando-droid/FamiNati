package com.faminati.app.feature.mysavings

import androidx.lifecycle.ViewModel
import com.faminati.app.data.remote.MySavingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Coordina la consulta de solo lectura del ahorro personal y familiar. */
class MySavingsViewModel(
    private val repository: MySavingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(MySavingsUiState())
    val uiState: StateFlow<MySavingsUiState> = _uiState.asStateFlow()

    fun load(natilleraId: String) {
        if (natilleraId.isBlank()) {
            _uiState.value = MySavingsUiState(
                message = "No se encontró una natillera asignada.",
                isError = true
            )
            return
        }

        _uiState.value = _uiState.value.copy(
            isLoading = true,
            message = null,
            isError = false
        )

        repository.loadMySavings(natilleraId) { result ->
            result.fold(
                onSuccess = { snapshot ->
                    _uiState.value = MySavingsUiState(snapshot = snapshot)
                },
                onFailure = { error ->
                    _uiState.value = MySavingsUiState(
                        message = error.message ?: "No se pudieron consultar tus ahorros.",
                        isError = true
                    )
                }
            )
        }
    }
}
