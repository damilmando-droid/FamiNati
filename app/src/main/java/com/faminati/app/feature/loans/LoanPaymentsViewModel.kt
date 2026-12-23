package com.faminati.app.feature.loans

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faminati.app.data.remote.LoanPaymentsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class LoanPaymentsViewModel(
    private val repository: LoanPaymentsRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoanPaymentsUiState())
    val uiState: StateFlow<LoanPaymentsUiState> = _uiState.asStateFlow()

    fun loadLoans(natilleraId: String, silent: Boolean = false) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = !silent,
                message = if (silent) _uiState.value.message else null,
                isError = false
            )
            repository.loadLoans(natilleraId) { result ->
                result.fold(
                    onSuccess = { loans ->
                        _uiState.value = _uiState.value.copy(
                            isLoading = false,
                            loans = loans,
                            message = _uiState.value.message,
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
    }

    fun registerPayment(
        natilleraId: String,
        loan: LoanForPayment,
        amount: Long,
        paymentType: String,
        paymentMethod: String,
        note: String
    ) {
        _uiState.value = _uiState.value.copy(
            processingId = loan.id,
            message = null,
            isError = false,
            lastPaymentResult = null
        )
        repository.registerPayment(natilleraId, loan, amount, paymentType, paymentMethod, note) { result ->
            result.fold(
                onSuccess = { paymentResult ->
                    val successMessage = "Pago registrado correctamente."
                    _uiState.value = _uiState.value.copy(
                        processingId = null,
                        message = successMessage,
                        isError = false,
                        lastPaymentResult = paymentResult
                    )
                    // Actualiza la lista con el saldo devuelto por Firestore.
                    repository.loadLoans(natilleraId) { loadResult ->
                        loadResult.fold(
                            onSuccess = { loans ->
                                _uiState.value = _uiState.value.copy(loans = loans)
                            },
                            onFailure = { error ->
                                // No ocultar el éxito del pago si solo falla la recarga de la lista.
                                _uiState.value = _uiState.value.copy(
                                    message = "$successMessage La lista no pudo actualizarse; vuelve a cargarla.",
                                    isError = false
                                )
                            }
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        processingId = null,
                        message = error.message ?: "No se pudo registrar el pago.",
                        isError = true,
                        lastPaymentResult = null
                    )
                }
            )
        }
    }

    fun loadHistory(
        natilleraId: String,
        loan: LoanForPayment,
        onResult: (Result<List<LoanPaymentRecord>>) -> Unit
    ) {
        repository.loadPaymentHistory(natilleraId, loan, onResult)
    }
}
