package com.faminati.app.feature.savings

import androidx.lifecycle.ViewModel
import com.faminati.app.data.remote.SavingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Coordina participantes, historial y registro de aportes de ahorro. */
class SavingsViewModel(
    private val repository: SavingsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SavingsUiState())
    val uiState: StateFlow<SavingsUiState> = _uiState.asStateFlow()

    private var pendingLoads = 0
    private var loadGeneration = 0

    fun loadData(natilleraId: String) {
        if (natilleraId.isBlank()) {
            _uiState.value = SavingsUiState(
                message = "No se encontró una natillera asignada.",
                isError = true
            )
            return
        }

        val generation = ++loadGeneration
        pendingLoads = 2
        _uiState.value = _uiState.value.copy(
            isLoading = true,
            message = null,
            isError = false,
            participants = emptyList(),
            movements = emptyList()
        )

        repository.loadParticipants(natilleraId) { result ->
            if (generation != loadGeneration) return@loadParticipants
            result.fold(
                onSuccess = { participants ->
                    _uiState.value = _uiState.value.copy(participants = participants)
                },
                onFailure = { error -> setError(error.message ?: "No se pudieron cargar los participantes.") }
            )
            finishLoad(generation)
        }

        repository.loadMovements(natilleraId) { result ->
            if (generation != loadGeneration) return@loadMovements
            result.fold(
                onSuccess = { movements ->
                    _uiState.value = _uiState.value.copy(movements = movements)
                },
                onFailure = { error -> setError(error.message ?: "No se pudo cargar el historial de ahorros.") }
            )
            finishLoad(generation)
        }
    }

    fun registerDeposit(
        natilleraId: String,
        participant: SavingsParticipant,
        amount: Long,
        method: String,
        reference: String,
        note: String
    ) {
        val current = _uiState.value
        if (current.isLoading || current.isSubmitting) return

        _uiState.value = current.copy(
            isSubmitting = true,
            message = null,
            isError = false
        )

        repository.registerDeposit(
            natilleraId = natilleraId,
            participant = participant,
            amount = amount,
            method = method,
            referenceInput = reference,
            noteInput = note
        ) { result ->
            result.fold(
                onSuccess = {
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        message = "Aporte registrado y caja actualizada correctamente.",
                        isError = false
                    )
                    refreshMovements(natilleraId)
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        message = error.message ?: "No se pudo registrar el aporte.",
                        isError = true
                    )
                }
            )
        }
    }

    private fun refreshMovements(natilleraId: String) {
        repository.loadMovements(natilleraId) { result ->
            result.fold(
                onSuccess = { movements ->
                    _uiState.value = _uiState.value.copy(movements = movements)
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        message = error.message ?: "El aporte se guardó, pero no se pudo refrescar el historial.",
                        isError = true
                    )
                }
            )
        }
    }

    private fun finishLoad(generation: Int) {
        if (generation != loadGeneration) return
        pendingLoads -= 1
        if (pendingLoads <= 0) {
            _uiState.value = _uiState.value.copy(isLoading = false)
        }
    }

    private fun setError(message: String) {
        _uiState.value = _uiState.value.copy(message = message, isError = true)
    }
}
