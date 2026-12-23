package com.faminati.app.feature.associates

import androidx.lifecycle.ViewModel
import com.faminati.app.data.remote.AssociateRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Gestiona las operaciones y el estado visual de los asociados.
 */
class AssociateViewModel(
    private val repository: AssociateRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(AssociateUiState())
    val uiState: StateFlow<AssociateUiState> = _uiState.asStateFlow()

    fun load(natilleraId: String) {
        if (natilleraId.isBlank()) {
            _uiState.value = _uiState.value.copy(
                isLoading = false,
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

        repository.loadAssociates(natilleraId) { result ->
            result.fold(
                onSuccess = { associates ->
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        associates = associates,
                        message = if (associates.isEmpty()) {
                            "Todavía no hay asociados registrados."
                        } else {
                            "${associates.size} asociado(s) encontrado(s)."
                        },
                        isError = false
                    )
                },
                onFailure = {
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        message = "No se pudieron cargar los asociados. Comprueba tu conexión y las reglas de Firestore.",
                        isError = true
                    )
                }
            )
        }
    }

    /**
     * Crea un asociado sin permitir elegir su rol ni su natillera
     * desde datos proporcionados por el formulario.
     */
    fun createAssociate(
        name: String,
        email: String,
        natilleraId: String
    ) {
        val current = _uiState.value

        if (current.isLoading ||
            current.isCreating ||
            current.updatingUid != null
        ) {
            return
        }

        _uiState.value = current.copy(
            isCreating = true,
            message = null,
            isError = false
        )

        repository.createAssociate(
            nameInput = name,
            emailInput = email,
            natilleraId = natilleraId
        ) { result ->
            result.fold(
                onSuccess = { created ->
                    val newAssociate = AssociateProfile(
                        uid = created.uid,
                        nombre = created.nombre,
                        activo = true
                    )

                    val updatedAssociates =
                        (_uiState.value.associates.filterNot {
                            it.uid == created.uid
                        } + newAssociate)
                            .sortedBy { it.nombre.lowercase() }

                    _uiState.value = _uiState.value.copy(
                        isCreating = false,
                        associates = updatedAssociates,
                        message = if (created.resetEmailSent) {
                            "Asociado creado. Enviamos un correo para que establezca su contraseña."
                        } else {
                            "El asociado se creó, pero no se pudo enviar el correo. Revisa Firebase Authentication para reenviar el restablecimiento."
                        },
                        isError = !created.resetEmailSent
                    )
                },
                onFailure = { exception ->
                    _uiState.value = _uiState.value.copy(
                        isCreating = false,
                        message = exception.message
                            ?: "No se pudo crear el asociado.",
                        isError = true
                    )
                }
            )
        }
    }

    /**
     * Cambia el estado y actualiza la lista solo si Firestore confirma.
     */
    fun updateActive(
        associate: AssociateProfile,
        active: Boolean
    ) {
        val current = _uiState.value

        if (associate.activo == active ||
            current.isLoading ||
            current.isCreating ||
            current.updatingUid != null
        ) {
            return
        }

        _uiState.value = current.copy(
            updatingUid = associate.uid,
            message = null,
            isError = false
        )

        repository.updateActive(associate.uid, active) { result ->
            result.fold(
                onSuccess = {
                    val updatedList = _uiState.value.associates.map { item ->
                        if (item.uid == associate.uid) {
                            item.copy(activo = active)
                        } else {
                            item
                        }
                    }

                    _uiState.value = _uiState.value.copy(
                        associates = updatedList,
                        updatingUid = null,
                        message = if (active) {
                            "${associate.nombre} ahora tiene la cuenta activa."
                        } else {
                            "La cuenta de ${associate.nombre} ha sido desactivada."
                        },
                        isError = false
                    )
                },
                onFailure = {
                    _uiState.value = _uiState.value.copy(
                        updatingUid = null,
                        message = "No se pudo actualizar la cuenta. Comprueba los permisos de Firestore.",
                        isError = true
                    )
                }
            )
        }
    }
}