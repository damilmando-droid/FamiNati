package com.faminati.app.feature.cashbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faminati.app.data.remote.CashboxRepository
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class CashboxViewModel(
    private val repository: CashboxRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(CashboxUiState())
    val uiState: StateFlow<CashboxUiState> = _uiState.asStateFlow()

    fun loadMovements(natilleraId: String, silent: Boolean = false) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = !silent,
                message = if (silent) _uiState.value.message else null,
                isError = false
            )
            repository.loadMovements(natilleraId) { result ->
                result.fold(
                    onSuccess = { movements ->
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            movements = movements,
                            isError = false,
                            message = _uiState.value.message
                        )
                    },
                    onFailure = { error ->
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            isError = true,
                            message = error.message ?: "No se pudieron cargar los movimientos de caja."
                        )
                    }
                )
            }
        }
    }

    fun createManualMovement(
        natilleraId: String,
        tipo: String,
        categoria: String,
        concepto: String,
        monto: Long,
        medio: String,
        referencia: String,
        nota: String
    ) {
        _uiState.value = _uiState.value.copy(
            isSubmitting = true,
            message = null,
            isError = false
        )
        repository.createManualMovement(
            natilleraId = natilleraId,
            tipo = tipo,
            categoria = categoria,
            conceptoInput = concepto,
            monto = monto,
            medio = medio,
            referenciaInput = referencia,
            notaInput = nota
        ) { result ->
            result.fold(
                onSuccess = {
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        message = "Movimiento de caja registrado correctamente.",
                        isError = false
                    )
                    loadMovements(natilleraId, silent = true)
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        message = error.message ?: "No se pudo registrar el movimiento.",
                        isError = true
                    )
                }
            )
        }
    }
}
