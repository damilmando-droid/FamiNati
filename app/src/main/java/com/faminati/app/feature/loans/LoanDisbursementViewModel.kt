package com.faminati.app.feature.loans

import androidx.lifecycle.ViewModel
import com.faminati.app.data.remote.LoanDisbursementRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Mantiene el estado de pantalla separado de la Activity. */
class LoanDisbursementViewModel(
    private val repository: LoanDisbursementRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoanDisbursementUiState())
    val uiState: StateFlow<LoanDisbursementUiState> = _uiState

    fun loadPendingLoans(natilleraId: String) {
        _uiState.value = _uiState.value.copy(
            isLoading = true,
            message = null,
            isError = false
        )

        repository.loadPendingLoans(natilleraId) { result ->
            result.fold(
                onSuccess = { loans ->
                    _uiState.value = _uiState.value.copy(
                        loans = loans,
                        isLoading = false,
                        processingId = null,
                        message = if (loans.isEmpty()) {
                            "No hay préstamos pendientes de desembolso."
                        } else {
                            null
                        },
                        isError = false
                    )
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        message = error.message ?: "No se pudieron cargar los préstamos.",
                        isError = true
                    )
                }
            )
        }
    }

    fun registerDisbursement(
        natilleraId: String,
        loan: LoanForDisbursement,
        method: String,
        reference: String
    ) {
        if (_uiState.value.processingId != null) return

        _uiState.value = _uiState.value.copy(
            processingId = loan.id,
            message = null,
            isError = false
        )

        repository.registerDisbursement(natilleraId, loan, method, reference) { result ->
            result.fold(
                onSuccess = {
                    _uiState.value = _uiState.value.copy(
                        loans = _uiState.value.loans.filterNot { it.id == loan.id },
                        processingId = null,
                        message = "Desembolso registrado para ${loan.responsableNombre}.",
                        isError = false
                    )
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        processingId = null,
                        message = error.message ?: "No se pudo registrar el desembolso.",
                        isError = true
                    )
                }
            )
        }
    }
}
