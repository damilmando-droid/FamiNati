package com.faminati.app.feature.minors

import androidx.lifecycle.ViewModel
import com.faminati.app.data.remote.MinorRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordina consultas, solicitudes y aprobaciones de menores.
 */
class MinorAccountsViewModel(
    private val repository: MinorRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(MinorAccountsUiState())
    val uiState: StateFlow<MinorAccountsUiState> = _uiState.asStateFlow()

    private var pendingLoads = 0

    fun loadMemberData(natilleraId: String) {
        if (natilleraId.isBlank()) {
            _uiState.value = MinorAccountsUiState(
                message = "No se encontró una natillera asignada.",
                isError = true
            )
            return
        }

        pendingLoads = 2

        _uiState.value = _uiState.value.copy(
            isLoading = true,
            message = null,
            isError = false,
            minors = emptyList(),
            requests = emptyList()
        )

        repository.loadMyMinors(natilleraId) { result ->
            result.fold(
                onSuccess = { minors ->
                    _uiState.value = _uiState.value.copy(minors = minors)
                },
                onFailure = { exception ->
                    setLoadError(
                        exception.message
                            ?: "No se pudieron consultar los menores."
                    )
                }
            )
            finishOneLoad()
        }

        repository.loadMyRequests(natilleraId) { result ->
            result.fold(
                onSuccess = { requests ->
                    _uiState.value = _uiState.value.copy(requests = requests)
                },
                onFailure = { exception ->
                    setLoadError(
                        exception.message
                            ?: "No se pudieron consultar las solicitudes."
                    )
                }
            )
            finishOneLoad()
        }
    }

    fun loadAdminData(natilleraId: String) {
        if (natilleraId.isBlank()) {
            _uiState.value = MinorAccountsUiState(
                message = "No se encontró una natillera asignada.",
                isError = true
            )
            return
        }

        pendingLoads = 2

        _uiState.value = _uiState.value.copy(
            isLoading = true,
            message = null,
            isError = false,
            minors = emptyList(),
            requests = emptyList()
        )

        repository.loadAllMinors(natilleraId) { result ->
            result.fold(
                onSuccess = { minors ->
                    _uiState.value = _uiState.value.copy(minors = minors)
                },
                onFailure = { exception ->
                    setLoadError(
                        exception.message
                            ?: "No se pudieron consultar los menores."
                    )
                }
            )
            finishOneLoad()
        }

        repository.loadPendingRequests(natilleraId) { result ->
            result.fold(
                onSuccess = { requests ->
                    _uiState.value = _uiState.value.copy(requests = requests)
                },
                onFailure = { exception ->
                    setLoadError(
                        exception.message
                            ?: "No se pudieron consultar las solicitudes."
                    )
                }
            )
            finishOneLoad()
        }
    }

    private fun finishOneLoad() {
        pendingLoads -= 1

        if (pendingLoads <= 0) {
            _uiState.value = _uiState.value.copy(isLoading = false)
        }
    }

    private fun setLoadError(message: String) {
        _uiState.value = _uiState.value.copy(
            message = message,
            isError = true
        )
    }

    fun requestMinor(name: String) {
        if (_uiState.value.isLoading || _uiState.value.isSubmitting) return

        _uiState.value = _uiState.value.copy(
            isSubmitting = true,
            message = null,
            isError = false
        )

        repository.requestMinor(name) { result ->
            result.fold(
                onSuccess = { request ->
                    val updatedRequests =
                        (_uiState.value.requests.filterNot {
                            it.id == request.id
                        } + request)

                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        requests = updatedRequests,
                        message = "Solicitud enviada. El administrador deberá aprobar el registro.",
                        isError = false
                    )
                },
                onFailure = { exception ->
                    _uiState.value = _uiState.value.copy(
                        isSubmitting = false,
                        message = exception.message
                            ?: "No se pudo enviar la solicitud.",
                        isError = true
                    )
                }
            )
        }
    }

    fun approveRequest(
        natilleraId: String,
        request: MinorRegistrationRequest
    ) {
        if (_uiState.value.isLoading ||
            _uiState.value.isSubmitting ||
            _uiState.value.processingRequestId != null
        ) {
            return
        }

        _uiState.value = _uiState.value.copy(
            processingRequestId = request.id,
            message = null,
            isError = false
        )

        repository.approveRequest(natilleraId, request) { result ->
            result.fold(
                onSuccess = { minor ->
                    _uiState.value = _uiState.value.copy(
                        processingRequestId = null,
                        requests = _uiState.value.requests.filterNot {
                            it.id == request.id
                        },
                        minors = (
                                _uiState.value.minors.filterNot {
                                    it.id == minor.id
                                } + minor
                                ).sortedBy { it.nombre.lowercase() },
                        message = "La cuenta de ahorro de ${minor.nombre} fue creada.",
                        isError = false
                    )
                },
                onFailure = { exception ->
                    _uiState.value = _uiState.value.copy(
                        processingRequestId = null,
                        message = exception.message
                            ?: "No se pudo aprobar la solicitud.",
                        isError = true
                    )
                }
            )
        }
    }

    fun rejectRequest(
        natilleraId: String,
        request: MinorRegistrationRequest
    ) {
        if (_uiState.value.isLoading ||
            _uiState.value.isSubmitting ||
            _uiState.value.processingRequestId != null
        ) {
            return
        }

        _uiState.value = _uiState.value.copy(
            processingRequestId = request.id,
            message = null,
            isError = false
        )

        repository.rejectRequest(natilleraId, request) { result ->
            result.fold(
                onSuccess = {
                    _uiState.value = _uiState.value.copy(
                        processingRequestId = null,
                        requests = _uiState.value.requests.filterNot {
                            it.id == request.id
                        },
                        message = "La solicitud de ${request.nombre} fue rechazada.",
                        isError = false
                    )
                },
                onFailure = { exception ->
                    _uiState.value = _uiState.value.copy(
                        processingRequestId = null,
                        message = exception.message
                            ?: "No se pudo rechazar la solicitud.",
                        isError = true
                    )
                }
            )
        }
    }
}