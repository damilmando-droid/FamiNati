package com.faminati.app.feature.loans

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.faminati.app.data.remote.LoanDisbursementRepository

class LoanDisbursementViewModelFactory(
    private val repository: LoanDisbursementRepository
) : ViewModelProvider.Factory {

    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(LoanDisbursementViewModel::class.java)) {
            return LoanDisbursementViewModel(repository) as T
        }
        throw IllegalArgumentException("ViewModel desconocido: ${modelClass.name}")
    }
}
