package com.faminati.app.feature.mysavings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.faminati.app.data.remote.MySavingsRepository

class MySavingsViewModelFactory(
    private val repository: MySavingsRepository
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(MySavingsViewModel::class.java)) {
            return MySavingsViewModel(repository) as T
        }
        throw IllegalArgumentException("ViewModel no compatible: ${modelClass.name}")
    }
}
