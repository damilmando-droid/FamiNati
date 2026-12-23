package com.faminati.app.feature.connection

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.faminati.app.data.remote.FirebaseConnectionRepository

class FirebaseConnectionViewModelFactory(
    private val repository: FirebaseConnectionRepository
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(FirebaseConnectionViewModel::class.java)) {
            return FirebaseConnectionViewModel(repository) as T
        }
        throw IllegalArgumentException("ViewModel desconocido: ${modelClass.name}")
    }
}
