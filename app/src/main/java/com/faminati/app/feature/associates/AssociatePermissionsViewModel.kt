package com.faminati.app.feature.associates

import androidx.lifecycle.ViewModel
import com.faminati.app.data.remote.AssociateRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Coordina la carga y el guardado de los permisos del asociado.
 */
class AssociatePermissionsViewModel(
    private val repository: AssociateRepository
) : ViewModel() {

    private val _uiState =
        MutableStateFlow(AssociatePermissionsUiState())

    val uiState: StateFlow<AssociatePermissionsUiState> =
        _uiState.asStateFlow()

    fun load(uid: String) {
        if (uid.isBlank()) {
            _uiState.value = AssociatePermissionsUiState(
                message = "No se recibió el identificador del asociado.",
                isError = true
            )
            return
        }

        _uiState.value = _uiState.value.copy(
            isLoading = true,
            message = null,
            isError = false
        )

        repository.loadPermissions(uid) { result ->
            result.fold(
                onSuccess = { permissions ->
                    _uiState.value = AssociatePermissionsUiState(
                        permissions = permissions,
                        message = null
                    )
                },
                onFailure = {
                    _uiState.value = AssociatePermissionsUiState(
                        message = "No se pudieron consultar los permisos. Comprueba tu sesión y las reglas de Firestore.",
                        isError = true
                    )
                }
            )
        }
    }

    fun save(
        uid: String,
        selectedPermissions: Map<String, Boolean>
    ) {
        if (uid.isBlank()) {
            _uiState.value = _uiState.value.copy(
                message = "No se encontró el asociado.",
                isError = true
            )
            return
        }

        val current = _uiState.value
        if (current.isLoading || current.isSaving) return

        val normalized =
            AssociatePermissionCatalog.normalize(selectedPermissions)

        _uiState.value = current.copy(
            isSaving = true,
            message = null,
            isError = false
        )

        repository.updatePermissions(uid, normalized) { result ->
            result.fold(
                onSuccess = {
                    _uiState.value = _uiState.value.copy(
                        isSaving = false,
                        permissions = normalized,
                        message = "Los permisos se guardaron correctamente.",
                        isError = false
                    )
                },
                onFailure = {
                    _uiState.value = _uiState.value.copy(
                        isSaving = false,
                        message = "No se pudieron guardar los permisos. Revisa que tu cuenta sea un administrador activo de esta natillera.",
                        isError = true
                    )
                }
            )
        }
    }
}