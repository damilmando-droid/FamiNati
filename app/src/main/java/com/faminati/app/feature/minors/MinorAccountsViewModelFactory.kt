package com.faminati.app.feature.minors

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.faminati.app.data.remote.MinorRepository

class MinorAccountsViewModelFactory(
    private val repository: MinorRepository
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MinorAccountsViewModel::class.java)) {
            return MinorAccountsViewModel(repository) as T
        }

        throw IllegalArgumentException(
            "ViewModel no reconocido: ${modelClass.name}"
        )
    }
}