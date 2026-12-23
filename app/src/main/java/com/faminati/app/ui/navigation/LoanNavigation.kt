package com.faminati.app.ui.navigation

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import com.faminati.app.LoanPaymentsActivity
import com.faminati.app.LoanDisbursementActivity

/** Centraliza la navegación al centro de préstamos desde el dashboard. */
object LoanNavigation {

    /**
     * ADMIN entra a gestionar pagos; ASOCIADO entra a consultar sus propios préstamos.
     * La autorización real siempre se vuelve a comprobar en el repositorio y Firestore.
     */
    fun openLoanCenter(
        activity: Activity,
        natilleraId: String,
        role: String
    ) {
        if (natilleraId.isBlank() || role !in setOf("ADMIN", "ASOCIADO")) {
            Toast.makeText(
                activity,
                "No se encontró una natillera o un perfil válido para abrir los préstamos.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        activity.startActivity(
            Intent(activity, LoanPaymentsActivity::class.java)
                .putExtra(LoanDisbursementActivity.EXTRA_NATILLERA, natilleraId)
                .putExtra(LoanDisbursementActivity.EXTRA_ROLE, role)
        )
    }
}
