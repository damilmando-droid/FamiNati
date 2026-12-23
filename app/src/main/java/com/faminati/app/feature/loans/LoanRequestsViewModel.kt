package com.faminati.app.feature.loans

import androidx.lifecycle.ViewModel
import com.faminati.app.data.remote.LoanRequestRepository
import com.google.firebase.firestore.ListenerRegistration
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Gestiona solicitudes, respaldo familiar y avisos de resultado para el asociado. */
class LoanRequestsViewModel(
    private val repository: LoanRequestRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(LoanRequestsUiState())
    val uiState: StateFlow<LoanRequestsUiState> = _uiState.asStateFlow()

    private var notificationsListener: ListenerRegistration? = null

    fun loadMemberRequests(natilleraId: String) = loadRequests(natilleraId, isAdmin = false)

    fun loadAdminRequests(natilleraId: String) = loadRequests(natilleraId, isAdmin = true)

    private fun loadRequests(natilleraId: String, isAdmin: Boolean) {
        if (natilleraId.isBlank()) {
            showLoadError("No se encontró una natillera asignada.")
            return
        }

        _uiState.value = _uiState.value.copy(
            isLoading = true,
            message = null,
            isError = false
        )

        val callback: (Result<List<LoanRequest>>) -> Unit = { result ->
            result.fold(
                onSuccess = { requests ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        requests = requests,
                        isError = false
                    )
                },
                onFailure = { exception ->
                    showLoadError(exception.message ?: "No se pudieron cargar las solicitudes.")
                }
            )
        }

        if (isAdmin) repository.loadRequestsForAdmin(natilleraId, callback)
        else repository.loadMyRequests(natilleraId, callback)
    }

    /** Consulta el ahorro propio y el de los menores a cargo antes de enviar. */
    fun loadFamilySavingsSupport(natilleraId: String) {
        if (_uiState.value.isFamilySavingsLoading) return

        _uiState.value = _uiState.value.copy(
            isFamilySavingsLoading = true,
            familySavingsChecked = false,
            familySavingsError = null
        )

        repository.loadFamilySavingsSupport(natilleraId) { result ->
            result.fold(
                onSuccess = { support ->
                    _uiState.value = _uiState.value.copy(
                        isFamilySavingsLoading = false,
                        familySavingsChecked = true,
                        familySavingsSupport = support,
                        familySavingsError = null
                    )
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        isFamilySavingsLoading = false,
                        familySavingsChecked = true,
                        familySavingsSupport = null,
                        familySavingsError = error.message
                            ?: "No fue posible consultar el ahorro familiar."
                    )
                }
            )
        }
    }

    /** Mantiene una bandeja in-app mientras el asociado consulta sus solicitudes. */
    fun startObservingMyNotifications() {
        if (notificationsListener != null) return
        notificationsListener = repository.observeMyDecisionNotifications { result ->
            result.fold(
                onSuccess = { notifications ->
                    _uiState.value = _uiState.value.copy(
                        notifications = notifications,
                        notificationsError = null
                    )
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        notificationsError = error.message
                            ?: "No se pudieron cargar las notificaciones."
                    )
                }
            )
        }
    }

    fun stopObservingMyNotifications() {
        notificationsListener?.remove()
        notificationsListener = null
    }

    fun markNotificationRead(notificationId: String) {
        repository.markNotificationRead(notificationId) { result ->
            result.onSuccess {
                _uiState.value = _uiState.value.copy(
                    notifications = _uiState.value.notifications.map { notification ->
                        if (notification.id == notificationId) notification.copy(leida = true)
                        else notification
                    }
                )
            }.onFailure { error ->
                _uiState.value = _uiState.value.copy(
                    notificationsError = error.message ?: "No se pudo marcar como leída."
                )
            }
        }
    }

    fun createRequest(amount: Long, natilleraId: String) {
        val current = _uiState.value
        if (current.isLoading || current.isSubmitting || current.processingId != null) return
        if (natilleraId.isBlank()) {
            _uiState.value = current.copy(message = "No se encontró una natillera asignada.", isError = true)
            return
        }

        _uiState.value = current.copy(isSubmitting = true, message = null, isError = false)
        repository.createRequest(amount, natilleraId) { result ->
            result.fold(
                onSuccess = { request ->
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        requests = listOf(request) + _uiState.value.requests,
                        message = "Solicitud enviada correctamente. El administrador revisará el monto y el respaldo familiar.",
                        isError = false
                    )
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        message = error.message ?: "No se pudo enviar la solicitud.",
                        isError = true
                    )
                }
            )
        }
    }

    fun approveLoan(
        natilleraId: String,
        request: LoanRequest,
        approvedAmount: Long,
        interestRateBps: Int,
        termMonths: Int,
        adminNote: String
    ) {
        val current = _uiState.value
        if (current.isLoading || current.isSubmitting || current.processingId != null) return

        _uiState.value = current.copy(processingId = request.id, message = null, isError = false)
        repository.approveLoan(
            natilleraId = natilleraId,
            request = request,
            approvedAmount = approvedAmount,
            interestRateBps = interestRateBps,
            termMonths = termMonths,
            adminNote = adminNote
        ) { result ->
            result.fold(
                onSuccess = { approval ->
                    val updated = _uiState.value.requests.map { item ->
                        if (item.id == request.id) item.copy(
                            estado = "APROBADA",
                            loanId = approval.loanId,
                            notaAdministrador = adminNote.trim()
                        ) else item
                    }
                    _uiState.value = _uiState.value.copy(
                        processingId = null,
                        requests = updated,
                        message = "Préstamo aprobado. Interés: ${approval.interesTotal} COP. Total previsto: ${approval.totalAPagar} COP. Pendiente de desembolso.",
                        isError = false
                    )
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        processingId = null,
                        message = error.message ?: "No se pudo aprobar el préstamo.",
                        isError = true
                    )
                }
            )
        }
    }

    fun review(
        natilleraId: String,
        request: LoanRequest,
        newStatus: String,
        adminNote: String = ""
    ) {
        val current = _uiState.value
        if (current.isLoading || current.isSubmitting || current.processingId != null) return

        _uiState.value = current.copy(processingId = request.id, message = null, isError = false)
        repository.reviewRequest(natilleraId, request, newStatus, adminNote) { result ->
            result.fold(
                onSuccess = {
                    val updated = _uiState.value.requests.map { item ->
                        if (item.id == request.id) item.copy(
                            estado = newStatus,
                            notaAdministrador = adminNote.trim().takeIf { it.isNotBlank() }
                        ) else item
                    }
                    _uiState.value = _uiState.value.copy(
                        processingId = null,
                        requests = updated,
                        message = when (newStatus) {
                            "EN_REVISION" -> "Solicitud marcada en revisión."
                            "RECHAZADA" -> "Solicitud rechazada y notificación enviada al asociado."
                            else -> "Estado actualizado."
                        },
                        isError = false
                    )
                },
                onFailure = { error ->
                    _uiState.value = _uiState.value.copy(
                        processingId = null,
                        message = error.message ?: "No se pudo actualizar la solicitud.",
                        isError = true
                    )
                }
            )
        }
    }

    private fun showLoadError(message: String) {
        _uiState.value = _uiState.value.copy(
            isLoading = false,
            message = message,
            isError = true
        )
    }

    override fun onCleared() {
        stopObservingMyNotifications()
        super.onCleared()
    }
}
