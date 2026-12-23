package com.faminati.app.feature.savings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.faminati.app.data.remote.SavingsRepository

class SavingsViewModelFactory(
    private val repository: SavingsRepository
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(SavingsViewModel::class.java)) {
            return SavingsViewModel(repository) as T
        }
        throw IllegalArgumentException("ViewModel no compatible: ${modelClass.name}")
    }
}
