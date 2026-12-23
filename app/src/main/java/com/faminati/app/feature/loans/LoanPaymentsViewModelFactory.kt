package com.faminati.app.feature.loans

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.faminati.app.data.remote.LoanPaymentsRepository

class LoanPaymentsViewModelFactory(
    private val repository: LoanPaymentsRepository
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(LoanPaymentsViewModel::class.java)) {
            return LoanPaymentsViewModel(repository) as T
        }
        throw IllegalArgumentException("ViewModel desconocido: ${modelClass.name}")
    }
}
