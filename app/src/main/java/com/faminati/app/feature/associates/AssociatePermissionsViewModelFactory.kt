package com.faminati.app.feature.associates

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.faminati.app.data.remote.AssociateRepository

class AssociatePermissionsViewModelFactory(
    private val repository: AssociateRepository
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (
            modelClass.isAssignableFrom(
                AssociatePermissionsViewModel::class.java
            )
        ) {
            return AssociatePermissionsViewModel(repository) as T
        }

        throw IllegalArgumentException(
            "ViewModel no reconocido: ${modelClass.name}"
        )
    }
}