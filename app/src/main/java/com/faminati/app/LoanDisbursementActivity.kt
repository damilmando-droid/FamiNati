package com.faminati.app

import android.os.Bundle
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.faminati.app.data.remote.LoanDisbursementRepository
import com.faminati.app.databinding.ActivityLoanDisbursementBinding
import com.faminati.app.databinding.DialogLoanDisbursementBinding
import com.faminati.app.feature.loans.LoanDisbursementUiState
import com.faminati.app.feature.loans.LoanDisbursementViewModel
import com.faminati.app.feature.loans.LoanDisbursementViewModelFactory
import com.faminati.app.feature.loans.LoanForDisbursement
import com.faminati.app.ui.SystemBarInsets
import com.faminati.app.ui.dialog.FamiNatiDialogs
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.util.Locale

/** Pantalla administrativa para registrar desembolsos de préstamos aprobados. */
class LoanDisbursementActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoanDisbursementBinding
    private lateinit var viewModel: LoanDisbursementViewModel
    private lateinit var natilleraId: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityLoanDisbursementBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Aplicar los espacios seguros reutilizables de Fami Nati.
        SystemBarInsets.apply(
            root = binding.root,
            window = window
        )

        natilleraId = intent.getStringExtra(EXTRA_NATILLERA).orEmpty()
        val role = intent.getStringExtra(EXTRA_ROLE).orEmpty()

        if (role != "ADMIN" || natilleraId.isBlank()) {
            finish()
            return
        }

        binding.btnBack.setOnClickListener { finish() }
        binding.btnManagePayments.setOnClickListener {
            startActivity(
                Intent(this, LoanPaymentsActivity::class.java)
                    .putExtra(EXTRA_NATILLERA, natilleraId)
                    .putExtra(EXTRA_ROLE, "ADMIN")
            )
        }

        viewModel = ViewModelProvider(
            this,
            LoanDisbursementViewModelFactory(LoanDisbursementRepository())
        )[LoanDisbursementViewModel::class.java]

        observeState()
        viewModel.loadPendingLoans(natilleraId)
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    private fun render(state: LoanDisbursementUiState) {
        binding.progressLoans.visibility =
            if (state.isLoading || state.processingId != null) View.VISIBLE else View.GONE

        if (state.message.isNullOrBlank()) {
            binding.tvMessage.visibility = View.GONE
        } else {
            binding.tvMessage.visibility = View.VISIBLE
            binding.tvMessage.text = state.message
            binding.tvMessage.setTextColor(
                getColor(if (state.isError) R.color.fn_error else R.color.fn_success)
            )
        }

        renderLoans(state.loans, state.processingId)
    }

    private fun renderLoans(loans: List<LoanForDisbursement>, processingId: String?) {
        binding.llPendingLoans.removeAllViews()

        if (loans.isEmpty()) {
            val empty = TextView(this).apply {
                text = "No hay préstamos pendientes de desembolso."
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(getColor(R.color.fn_text_secondary))
                setPadding(dp(18), dp(28), dp(18), dp(28))
            }
            binding.llPendingLoans.addView(empty)
            return
        }

        loans.forEach { loan -> addLoanCard(loan, processingId) }
    }

    private fun addLoanCard(loan: LoanForDisbursement, processingId: String?) {
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(getColor(R.color.fn_border))
            setCardBackgroundColor(getColor(R.color.white))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
        }

        column.addView(TextView(this).apply {
            text = loan.responsableNombre
            textSize = 17f
            setTextColor(getColor(R.color.fn_navy))
            setTypeface(null, android.graphics.Typeface.BOLD)
        })

        addDetail(column, "Capital aprobado", formatCOP(loan.montoAprobado), true)
        addDetail(column, "Total pactado", formatCOP(loan.totalAPagar))
        addDetail(column, "Saldo inicial", formatCOP(loan.saldoPendiente))
        addDetail(column, "Código de préstamo", loan.id)

        column.addView(TextView(this).apply {
            text = "Estado: aprobado, pendiente de desembolso"
            textSize = 12f
            setTextColor(getColor(R.color.fn_teal_dark))
            setPadding(0, dp(8), 0, dp(4))
        })

        val busy = processingId != null
        column.addView(MaterialButton(this).apply {
            text = if (processingId == loan.id) "Registrando desembolso…" else "Registrar desembolso"
            isAllCaps = false
            isEnabled = !busy
            setTextColor(getColor(R.color.fn_navy))
            setBackgroundColor(getColor(R.color.fn_mint))
            minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply { topMargin = dp(10) }
            setOnClickListener { showDisbursementDialog(loan) }
        })

        card.addView(column)
        binding.llPendingLoans.addView(card)
    }

    private fun addDetail(column: LinearLayout, label: String, value: String, emphasize: Boolean = false) {
        column.addView(TextView(this).apply {
            text = "$label: $value"
            textSize = if (emphasize) 15f else 13f
            setTextColor(getColor(if (emphasize) R.color.fn_navy else R.color.fn_text_secondary))
            if (emphasize) setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(7), 0, 0)
        })
    }

    private fun showDisbursementDialog(loan: LoanForDisbursement) {
        val dialogBinding = DialogLoanDisbursementBinding.inflate(layoutInflater)
        dialogBinding.tvLoanSummary.text =
            "${loan.responsableNombre}\nMonto que se registrará como entregado: ${formatCOP(loan.montoAprobado)}"

        FamiNatiDialogs.custom(
            activity = this,
            title = "Registrar desembolso",
            message = "Confirma el método y registra una referencia cuando corresponda.",
            content = dialogBinding.root,
            buttonText = "Revisar desembolso",
            cancelText = "Cancelar",
            kind = FamiNatiDialogs.Kind.CONFIRMATION,
            onConfirm = { formDialog ->
                dialogBinding.tilReference.error = null
                val method = when (dialogBinding.rgDisbursementMethod.checkedRadioButtonId) {
                    dialogBinding.rbTransfer.id -> LoanDisbursementRepository.METHOD_TRANSFER
                    dialogBinding.rbCash.id -> LoanDisbursementRepository.METHOD_CASH
                    dialogBinding.rbDeposit.id -> LoanDisbursementRepository.METHOD_DEPOSIT
                    dialogBinding.rbOther.id -> LoanDisbursementRepository.METHOD_OTHER
                    else -> ""
                }
                val reference = dialogBinding.etReference.text?.toString()?.trim().orEmpty()

                if (method.isBlank()) {
                    dialogBinding.tilReference.error = "Selecciona el método de entrega."
                    return@custom
                }
                if ((method == LoanDisbursementRepository.METHOD_TRANSFER ||
                    method == LoanDisbursementRepository.METHOD_DEPOSIT) && reference.length !in 3..100
                ) {
                    dialogBinding.tilReference.error =
                        "Para transferencia o consignación, escribe una referencia de 3 a 100 caracteres."
                    return@custom
                }

                FamiNatiDialogs.confirm(
                    activity = this,
                    title = "Confirmar entrega",
                    message = "Se marcarán como entregados ${formatCOP(loan.montoAprobado)} para ${loan.responsableNombre}.\n\n" +
                        "Verifica que la entrega se haya realizado. Esta operación no registra las cuotas del préstamo.",
                    confirmText = "Sí, registrar",
                    cancelText = "Volver",
                    kind = FamiNatiDialogs.Kind.WARNING
                ) {
                    formDialog.dismiss()
                    viewModel.registerDisbursement(
                        natilleraId = natilleraId,
                        loan = loan,
                        method = method,
                        reference = reference
                    )
                }
            }
        )
    }

    private fun formatCOP(amount: Long): String =
        NumberFormat.getCurrencyInstance(Locale("es", "CO")).format(amount)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        // Se reutilizan las claves de extras de la pantalla de solicitudes.
        const val EXTRA_NATILLERA = "com.faminati.app.LOAN_NATILLERA"
        const val EXTRA_ROLE = "com.faminati.app.LOAN_ROLE"
    }
}
