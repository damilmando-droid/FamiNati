package com.faminati.app.feature.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.faminati.app.data.remote.FirebaseConnectionRepository
import com.google.firebase.FirebaseNetworkException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Estados visibles que la Activity representa en el XML. */
enum class ConnectionStatus {
    IDLE,
    LOADING,
    SUCCESS,
    ERROR
}

data class FirebaseConnectionUiState(
    val status: ConnectionStatus = ConnectionStatus.IDLE,
    val message: String = "Firebase aún no se ha probado."
) {
    val isLoading: Boolean get() = status == ConnectionStatus.LOADING
}

class FirebaseConnectionViewModel(
    private val repository: FirebaseConnectionRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(FirebaseConnectionUiState())
    val uiState = _uiState.asStateFlow()

    fun testConnection() {
        if (_uiState.value.isLoading) return

        viewModelScope.launch {
            _uiState.value = FirebaseConnectionUiState(
                status = ConnectionStatus.LOADING,
                message = "Probando autenticación y lectura/escritura en Firestore…"
            )

            try {
                val message = repository.verifyConnection()
                _uiState.value = FirebaseConnectionUiState(
                    status = ConnectionStatus.SUCCESS,
                    message = message
                )
            } catch (exception: Exception) {
                _uiState.value = FirebaseConnectionUiState(
                    status = ConnectionStatus.ERROR,
                    message = userFriendlyMessage(exception)
                )
            }
        }
    }

    private fun userFriendlyMessage(exception: Exception): String = when (exception) {
        is FirebaseFirestoreException -> when (exception.code) {
            FirebaseFirestoreException.Code.PERMISSION_DENIED ->
                "Firestore rechazó la operación. Revisa que las reglas de diagnóstico estén publicadas."
            FirebaseFirestoreException.Code.UNAVAILABLE ->
                "Firestore no está disponible. Revisa la conexión a Internet e inténtalo de nuevo."
            FirebaseFirestoreException.Code.UNAUTHENTICATED ->
                "La sesión no está autenticada. Revisa el proveedor de acceso anónimo en Firebase."
            else -> "Error de Firestore (${exception.code.name}): ${exception.localizedMessage ?: "sin detalle"}"
        }
        is FirebaseAuthException ->
            "Falló Firebase Authentication (${exception.errorCode}). Comprueba que el acceso anónimo esté habilitado."
        is FirebaseNetworkException ->
            "No se pudo conectar a Firebase. Revisa la conexión a Internet del celular."
        else -> "No se pudo completar la prueba: ${exception.localizedMessage ?: exception.javaClass.simpleName}"
    }
}
