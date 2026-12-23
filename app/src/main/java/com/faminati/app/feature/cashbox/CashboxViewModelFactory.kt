package com.faminati.app.feature.cashbox

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.faminati.app.data.remote.CashboxRepository

class CashboxViewModelFactory(
    private val repository: CashboxRepository
) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(CashboxViewModel::class.java)) {
            return CashboxViewModel(repository) as T
        }
        throw IllegalArgumentException("ViewModel no reconocido: ${modelClass.name}")
    }
}
