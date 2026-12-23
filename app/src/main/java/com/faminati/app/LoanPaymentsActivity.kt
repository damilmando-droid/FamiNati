package com.faminati.app

import android.os.Bundle
import android.content.Intent
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.widget.NestedScrollView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.faminati.app.data.remote.LoanPaymentsRepository
import com.faminati.app.databinding.ActivityLoanPaymentsBinding
import com.faminati.app.databinding.DialogRegisterLoanPaymentBinding
import com.faminati.app.feature.loans.LoanForPayment
import com.faminati.app.feature.loans.LoanPaymentRecord
import com.faminati.app.feature.loans.LoanPaymentsUiState
import com.faminati.app.feature.loans.LoanPaymentsViewModel
import com.faminati.app.feature.loans.LoanPaymentsViewModelFactory
import com.faminati.app.ui.SystemBarInsets
import com.faminati.app.ui.dialog.FamiNatiDialogs
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ADMIN: registra pagos y consulta historiales.
 * ASOCIADO: consulta exclusivamente sus préstamos e historiales; no puede modificarlos.
 */
class LoanPaymentsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoanPaymentsBinding
    private lateinit var viewModel: LoanPaymentsViewModel
    private lateinit var natilleraId: String
    private var isAdmin: Boolean = false

    private val paymentTypeLabels = listOf(
        "Cuota (intereses primero, luego capital)",
        "Abono a capital",
        "Pago de solo intereses"
    )
    private val paymentMethodLabels = listOf(
        "Efectivo",
        "Transferencia",
        "Consignación",
        "Otro"
    )

    // Estado visual del historial expandible, conservado mientras se reconstruyen las tarjetas.
    private val expandedHistoryLoanIds = mutableSetOf<String>()
    private val paymentHistoryCache = mutableMapOf<String, List<LoanPaymentRecord>>()
    private val loadingHistoryLoanIds = mutableSetOf<String>()
    private val historyErrors = mutableMapOf<String, String>()
    private val historyNeedsReloadLoanIds = mutableSetOf<String>()
    private var displayedLoans: List<LoanForPayment> = emptyList()
    private var displayedProcessingId: String? = null
    private var lastHandledPaymentId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoanPaymentsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Aplicar los espacios seguros reutilizables de Fami Nati.
        SystemBarInsets.apply(
            root = binding.root,
            window = window
        )

        natilleraId = intent.getStringExtra(LoanDisbursementActivity.EXTRA_NATILLERA).orEmpty()
        val role = intent.getStringExtra(LoanDisbursementActivity.EXTRA_ROLE).orEmpty()
        isAdmin = role == "ADMIN"

        if (role !in setOf("ADMIN", "ASOCIADO") || natilleraId.isBlank()) {
            finish()
            return
        }

        binding.btnBack.setOnClickListener { finish() }
        configureRoleView()

        viewModel = ViewModelProvider(
            this,
            LoanPaymentsViewModelFactory(LoanPaymentsRepository())
        )[LoanPaymentsViewModel::class.java]

        observeState()
    }

    /** Recarga la lista al volver del desembolso para reflejar el estado más reciente. */
    override fun onResume() {
        super.onResume()
        if (::viewModel.isInitialized && natilleraId.isNotBlank()) {
            viewModel.loadLoans(natilleraId)
        }
    }

    /** Ajusta los títulos y oculta cualquier control financiero al asociado. */
    private fun configureRoleView() {
        if (isAdmin) {
            binding.tvScreenTitle.text = "Préstamos"
            binding.tvScreenDescription.text =
                "Gestiona desembolsos, registra cuotas y consulta el historial de la natillera."
            binding.tvLoansTitle.text = "Préstamos de la natillera"
            binding.cardPaymentGuide.visibility = View.VISIBLE
        } else {
            binding.tvScreenTitle.text = "Mis préstamos"
            binding.tvScreenDescription.text =
                "Consulta tus préstamos, saldos e historial de pagos. Esta vista es solo de lectura."
            binding.tvLoansTitle.text = "Mis préstamos registrados"
            binding.cardPaymentGuide.visibility = View.GONE
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    private fun render(state: LoanPaymentsUiState) {
        var refreshExpandedHistories = false
        state.lastPaymentResult?.let { result ->
            if (result.paymentId != lastHandledPaymentId) {
                lastHandledPaymentId = result.paymentId
                paymentHistoryCache.clear()
                historyErrors.clear()
                refreshExpandedHistories = true
            }
        }

        if (state.message.isNullOrBlank()) {
            binding.tvMessage.visibility = View.GONE
        } else {
            binding.tvMessage.visibility = View.VISIBLE
            binding.tvMessage.text = buildString {
                append(state.message)
                state.lastPaymentResult?.let { result ->
                    append("\nValor recibido: ${formatCOP(result.monto)}")
                    append("\nAplicado a capital: ${formatCOP(result.capitalAplicado)}")
                    append("\nAplicado a intereses: ${formatCOP(result.interesAplicado)}")
                    append("\nSaldo restante: ${formatCOP(result.saldoNuevo)}")
                }
            }
            binding.tvMessage.setTextColor(
                getColor(if (state.isError) R.color.fn_error else R.color.fn_success)
            )
        }

        displayedLoans = state.loans
        displayedProcessingId = state.processingId

        if (refreshExpandedHistories) {
            expandedHistoryLoanIds.forEach { loanId ->
                val loan = state.loans.firstOrNull { it.id == loanId }
                if (loanId in loadingHistoryLoanIds) {
                    // Si una lectura antigua aún está en curso, volveremos a cargar
                    // al terminar para no dejar el historial anterior al pago.
                    historyNeedsReloadLoanIds.add(loanId)
                } else if (loan != null) {
                    loadHistoryForLoan(loan)
                }
            }
        }
        renderLoans(state.loans, state.processingId)
    }

    private fun renderLoans(loans: List<LoanForPayment>, processingId: String?) {
        displayedLoans = loans
        displayedProcessingId = processingId
        binding.llLoans.removeAllViews()
        if (loans.isEmpty()) {
            binding.llLoans.addView(TextView(this).apply {
                text = if (isAdmin) {
                    "Todavía no hay préstamos aprobados o desembolsados para gestionar."
                } else {
                    "Todavía no tienes préstamos registrados en esta natillera."
                }
                textSize = 14f
                gravity = Gravity.CENTER
                setTextColor(getColor(R.color.fn_text_secondary))
                setPadding(dp(18), dp(28), dp(18), dp(28))
            })
            return
        }
        loans.forEach { addLoanCard(it, processingId) }
    }

    private fun addLoanCard(loan: LoanForPayment, processingId: String?) {
        val card = MaterialCardView(this).apply {
            radius = dp(20).toFloat()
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
            setPadding(dp(17), dp(16), dp(17), dp(16))
        }

        column.addView(TextView(this).apply {
            text = if (isAdmin) loan.responsableNombre else "Mi préstamo"
            textSize = 17f
            setTextColor(getColor(R.color.fn_navy))
            setTypeface(null, android.graphics.Typeface.BOLD)
        })

        addDetail(column, "Capital aprobado", formatCOP(loan.montoAprobado), true)
        addDetail(column, "Intereses pactados", formatCOP(loan.interesTotal))
        addDetail(column, "Total pactado", formatCOP(loan.totalAPagar))
        addDetail(column, "Total abonado", formatCOP(loan.totalAbonado))
        addDetail(column, "Saldo pendiente", formatCOP(loan.saldoPendiente), true)
        addDetail(column, "Estado", statusLabel(loan.estado))
        if (isAdmin) addDetail(column, "Código de préstamo", loan.id)

        if (isAdmin) {
            val actions = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(13) }
            }

            val isAwaitingDisbursement =
                loan.estado == LoanPaymentsRepository.STATUS_PENDING_DISBURSEMENT
            val canRegisterPayment = loan.saldoPendiente > 0L &&
                loan.estado in setOf(
                    LoanPaymentsRepository.STATUS_DISBURSED,
                    LoanPaymentsRepository.STATUS_PARTIAL
                )
            val primaryLabel = when {
                processingId == loan.id -> "Guardando…"
                isAwaitingDisbursement -> "Registrar desembolso"
                loan.estado == LoanPaymentsRepository.STATUS_PAID -> "Préstamo pagado"
                else -> "Registrar pago"
            }
            actions.addView(MaterialButton(this).apply {
                text = primaryLabel
                isAllCaps = false
                isEnabled = processingId == null && (isAwaitingDisbursement || canRegisterPayment)
                setTextColor(getColor(R.color.fn_navy))
                setBackgroundColor(getColor(R.color.fn_mint))
                minHeight = dp(46)
                setOnClickListener {
                    if (isAwaitingDisbursement) {
                        openDisbursementCenter()
                    } else if (canRegisterPayment) {
                        showPaymentDialog(loan)
                    }
                }
            }, LinearLayout.LayoutParams(0, dp(46), 1f))

            actions.addView(MaterialButton(this).apply {
                text = historyToggleLabel(loan, compact = true)
                isAllCaps = false
                setTextColor(getColor(R.color.fn_navy))
                setBackgroundColor(getColor(R.color.fn_background))
                minHeight = dp(46)
                setOnClickListener { togglePaymentHistory(loan) }
            }, LinearLayout.LayoutParams(0, dp(46), 1f).apply { marginStart = dp(8) })

            column.addView(actions)
        } else {
            column.addView(TextView(this).apply {
                text = "Vista de consulta: no puedes registrar ni modificar pagos."
                textSize = 12f
                setTextColor(getColor(R.color.fn_text_secondary))
                setPadding(0, dp(10), 0, dp(3))
            })
            column.addView(MaterialButton(this).apply {
                text = historyToggleLabel(loan, compact = false)
                isAllCaps = false
                setTextColor(getColor(R.color.fn_navy))
                setBackgroundColor(getColor(R.color.fn_background))
                minHeight = dp(46)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(46)
                ).apply { topMargin = dp(9) }
                setOnClickListener { togglePaymentHistory(loan) }
            })
        }

        if (loan.id in expandedHistoryLoanIds) {
            addExpandedHistory(column, loan)
        }

        card.addView(column)
        binding.llLoans.addView(card)
    }

    private fun addDetail(
        column: LinearLayout,
        label: String,
        value: String,
        emphasize: Boolean = false
    ) {
        column.addView(TextView(this).apply {
            text = "$label: $value"
            textSize = if (emphasize) 15f else 13f
            setTextColor(getColor(if (emphasize) R.color.fn_navy else R.color.fn_text_secondary))
            if (emphasize) setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(7), 0, 0)
        })
    }

    /** Abre el módulo administrativo que confirma el desembolso real. */
    private fun openDisbursementCenter() {
        if (!isAdmin) return
        startActivity(
            Intent(this, LoanDisbursementActivity::class.java)
                .putExtra(LoanDisbursementActivity.EXTRA_NATILLERA, natilleraId)
                .putExtra(LoanDisbursementActivity.EXTRA_ROLE, "ADMIN")
        )
    }

    private fun showPaymentDialog(loan: LoanForPayment) {
        if (!isAdmin) return

        val dialogBinding = DialogRegisterLoanPaymentBinding.inflate(layoutInflater)
        dialogBinding.tvLoanSummary.text = buildString {
            append(loan.responsableNombre)
            append("\nSaldo pendiente: ${formatCOP(loan.saldoPendiente)}")
            append("\nIntereses pendientes: ${formatCOP((loan.interesTotal - loan.interesAbonado).coerceAtLeast(0L))}")
            append("\nCapital pendiente: ${formatCOP((loan.montoAprobado - loan.capitalAbonado).coerceAtLeast(0L))}")
        }
        dialogBinding.spPaymentType.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            paymentTypeLabels
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        dialogBinding.spPaymentMethod.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            paymentMethodLabels
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        val suggestedAmount = if (loan.cuotaBase > 0L) {
            minOf(loan.cuotaBase, loan.saldoPendiente)
        } else loan.saldoPendiente
        dialogBinding.etAmount.setText(suggestedAmount.toString())

        FamiNatiDialogs.custom(
            activity = this,
            title = "Registrar pago",
            message = "Verifica el valor recibido y el concepto antes de continuar.",
            content = dialogBinding.root,
            buttonText = "Revisar pago",
            cancelText = "Cancelar",
            kind = FamiNatiDialogs.Kind.CONFIRMATION,
            onConfirm = { formDialog ->
                dialogBinding.tilAmount.error = null
                dialogBinding.tilNote.error = null
                val amount = dialogBinding.etAmount.text?.toString()?.trim()?.toLongOrNull()
                val note = dialogBinding.etNote.text?.toString()?.trim().orEmpty()
                if (amount == null || amount !in 1L..loan.saldoPendiente) {
                    dialogBinding.tilAmount.error =
                        "El pago debe ser positivo y no superar ${formatCOP(loan.saldoPendiente)}."
                    return@custom
                }
                if (note.length > 200) {
                    dialogBinding.tilNote.error = "La nota no puede superar 200 caracteres."
                    return@custom
                }
                val selectedPosition = dialogBinding.spPaymentType.selectedItemPosition
                if (selectedPosition !in paymentTypeLabels.indices) {
                    Toast.makeText(this, "Selecciona un tipo de pago.", Toast.LENGTH_SHORT).show()
                    return@custom
                }
                val paymentType = when (selectedPosition) {
                    0 -> LoanPaymentsRepository.TYPE_INSTALLMENT
                    1 -> LoanPaymentsRepository.TYPE_CAPITAL
                    2 -> LoanPaymentsRepository.TYPE_INTEREST
                    else -> return@custom
                }
                if (paymentType == LoanPaymentsRepository.TYPE_CAPITAL &&
                    amount > loan.montoAprobado - loan.capitalAbonado
                ) {
                    dialogBinding.tilAmount.error = "El abono supera el capital pendiente."
                    return@custom
                }
                if (paymentType == LoanPaymentsRepository.TYPE_INTEREST &&
                    amount > loan.interesTotal - loan.interesAbonado
                ) {
                    dialogBinding.tilAmount.error = "El pago supera los intereses pendientes."
                    return@custom
                }

                val paymentMethod = when (dialogBinding.spPaymentMethod.selectedItemPosition) {
                    0 -> LoanPaymentsRepository.METHOD_CASH
                    1 -> LoanPaymentsRepository.METHOD_TRANSFER
                    2 -> LoanPaymentsRepository.METHOD_DEPOSIT
                    3 -> LoanPaymentsRepository.METHOD_OTHER
                    else -> {
                        Toast.makeText(this, "Selecciona un medio de pago.", Toast.LENGTH_SHORT).show()
                        return@custom
                    }
                }
                val typeDescription = paymentTypeLabels[selectedPosition]
                val methodDescription = paymentMethodLabels[dialogBinding.spPaymentMethod.selectedItemPosition]
                FamiNatiDialogs.confirm(
                    activity = this,
                    title = "Confirmar pago",
                    message = "¿Confirmas que recibiste ${formatCOP(amount)} de ${loan.responsableNombre}?\n\n" +
                        "Tipo: $typeDescription\n" +
                        "Medio: $methodDescription\n\n" +
                        "La operación actualizará el saldo, guardará el historial y registrará el ingreso en caja.",
                    confirmText = "Registrar pago",
                    cancelText = "Volver",
                    kind = FamiNatiDialogs.Kind.CONFIRMATION
                ) {
                    formDialog.dismiss()
                    viewModel.registerPayment(
                        natilleraId = natilleraId,
                        loan = loan,
                        amount = amount,
                        paymentType = paymentType,
                        paymentMethod = paymentMethod,
                        note = note
                    )
                }
            }
        )
    }

    /** Etiqueta del control que abre o pliega el historial dentro de la tarjeta. */
    private fun historyToggleLabel(loan: LoanForPayment, compact: Boolean): String {
        if (loan.id in expandedHistoryLoanIds) {
            return if (compact) "Ocultar" else "Ocultar historial"
        }
        val records = paymentHistoryCache[loan.id]
        return when {
            records == null && compact -> "Historial"
            records == null -> "Ver historial de pagos"
            compact -> "Historial (${records.size})"
            else -> "Ver historial (${records.size})"
        }
    }

    /** Expande el historial de este préstamo; solo consulta Firestore la primera vez. */
    private fun togglePaymentHistory(loan: LoanForPayment) {
        if (expandedHistoryLoanIds.remove(loan.id)) {
            renderLoans(displayedLoans, displayedProcessingId)
            return
        }

        expandedHistoryLoanIds.add(loan.id)
        if (!paymentHistoryCache.containsKey(loan.id) && loan.id !in loadingHistoryLoanIds) {
            loadHistoryForLoan(loan)
        }
        renderLoans(displayedLoans, displayedProcessingId)
    }

    private fun loadHistoryForLoan(loan: LoanForPayment) {
        if (!loadingHistoryLoanIds.add(loan.id)) return
        historyErrors.remove(loan.id)

        viewModel.loadHistory(natilleraId, loan) { result ->
            if (isFinishing || isDestroyed) return@loadHistory
            loadingHistoryLoanIds.remove(loan.id)
            result.fold(
                onSuccess = { records ->
                    paymentHistoryCache[loan.id] = records
                    historyErrors.remove(loan.id)
                },
                onFailure = { error ->
                    historyErrors[loan.id] = error.message
                        ?: "No se pudo cargar el historial. Comprueba tu conexión."
                }
            )

            if (historyNeedsReloadLoanIds.remove(loan.id) &&
                loan.id in expandedHistoryLoanIds
            ) {
                // La primera consulta pudo haber terminado después de registrar el pago.
                loadHistoryForLoan(loan)
            }
            renderLoans(displayedLoans, displayedProcessingId)
        }
    }

    /**
     * Muestra los pagos en un panel expandible y acotado. Con muchos movimientos,
     * la zona del historial conserva una altura máxima y se desplaza por separado.
     */
    private fun addExpandedHistory(column: LinearLayout, loan: LoanForPayment) {
        val historyCard = MaterialCardView(this).apply {
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(getColor(R.color.fn_border))
            setCardBackgroundColor(getColor(R.color.fn_background))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        val records = paymentHistoryCache[loan.id]
        panel.addView(TextView(this).apply {
            text = if (records != null) "Historial de pagos · ${records.size} movimientos" else "Historial de pagos"
            textSize = 14f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.fn_navy))
        })

        when {
            loan.id in loadingHistoryLoanIds -> {
                val loadingRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(12), 0, dp(5))
                }
                loadingRow.addView(ProgressBar(this).apply {
                    isIndeterminate = true
                }, LinearLayout.LayoutParams(dp(24), dp(24)))
                loadingRow.addView(TextView(this).apply {
                    text = "Cargando movimientos…"
                    textSize = 13f
                    setTextColor(getColor(R.color.fn_text_secondary))
                    setPadding(dp(10), 0, 0, 0)
                })
                panel.addView(loadingRow)
            }
            historyErrors[loan.id] != null -> {
                panel.addView(TextView(this).apply {
                    text = historyErrors[loan.id]
                    textSize = 13f
                    setTextColor(getColor(R.color.fn_error))
                    setPadding(0, dp(10), 0, dp(4))
                })
                panel.addView(MaterialButton(this).apply {
                    text = "Reintentar"
                    isAllCaps = false
                    setTextColor(getColor(R.color.fn_navy))
                    setBackgroundColor(getColor(R.color.white))
                    setOnClickListener {
                        loadHistoryForLoan(loan)
                        renderLoans(displayedLoans, displayedProcessingId)
                    }
                })
            }
            records.isNullOrEmpty() -> {
                panel.addView(TextView(this).apply {
                    text = if (loan.estado == LoanPaymentsRepository.STATUS_PENDING_DISBURSEMENT) {
                        "Este préstamo aún no se ha desembolsado, por eso no tiene pagos registrados."
                    } else {
                        "Este préstamo todavía no tiene pagos registrados."
                    }
                    textSize = 13f
                    setTextColor(getColor(R.color.fn_text_secondary))
                    setPadding(0, dp(10), 0, dp(6))
                })
            }
            else -> {
                val recordsContainer = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(8), 0, 0)
                }
                records.forEach { record -> addHistoryRecordCard(recordsContainer, record) }

                // Una entrada dispone de espacio suficiente; a partir de ahí el scroll
                // queda limitado a 360dp para no alargar indefinidamente la pantalla.
                val visibleHeight = minOf(dp(180) * minOf(records.size, 2), dp(360))
                val historyScroll = NestedScrollView(this).apply {
                    isFillViewport = true
                    isNestedScrollingEnabled = true
                    overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        visibleHeight.coerceAtLeast(dp(180))
                    )
                    addView(recordsContainer)
                }
                panel.addView(historyScroll)
            }
        }

        historyCard.addView(panel)
        column.addView(historyCard)
    }

    private fun addHistoryRecordCard(
        container: LinearLayout,
        record: LoanPaymentRecord
    ) {
        val card = MaterialCardView(this).apply {
            radius = dp(13).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(getColor(R.color.fn_border))
            setCardBackgroundColor(getColor(R.color.white))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        content.addView(TextView(this).apply {
            text = "Pago #${record.numeroPago} · ${formatDate(record.fechaPagoMillis)}"
            textSize = 13f
            setTextColor(getColor(R.color.fn_navy))
            setTypeface(null, android.graphics.Typeface.BOLD)
        })
        historyDetail(content, "Valor recibido", formatCOP(record.monto), true)
        historyDetail(content, "Tipo", paymentTypeLabel(record.tipoPago))
        historyDetail(content, "Aplicado a capital", formatCOP(record.capitalAplicado))
        historyDetail(content, "Aplicado a intereses", formatCOP(record.interesAplicado))
        historyDetail(
            content,
            "Saldo antes / después",
            "${formatCOP(record.saldoAnterior)} → ${formatCOP(record.saldoNuevo)}"
        )
        if (record.nota.isNotBlank()) historyDetail(content, "Nota", record.nota)
        card.addView(content)
        container.addView(card)
    }

    private fun historyDetail(
        container: LinearLayout,
        label: String,
        value: String,
        emphasize: Boolean = false
    ) {
        container.addView(TextView(this).apply {
            text = "$label: $value"
            textSize = if (emphasize) 14f else 12f
            setTextColor(getColor(if (emphasize) R.color.fn_navy else R.color.fn_text_secondary))
            if (emphasize) setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(6), 0, 0)
        })
    }

    private fun paymentTypeLabel(type: String): String = when (type) {
        LoanPaymentsRepository.TYPE_INSTALLMENT -> "Cuota"
        LoanPaymentsRepository.TYPE_CAPITAL -> "Abono a capital"
        LoanPaymentsRepository.TYPE_INTEREST -> "Solo intereses"
        else -> type
    }

    private fun paymentMethodLabel(method: String): String = when (method) {
        LoanPaymentsRepository.METHOD_CASH -> "Efectivo"
        LoanPaymentsRepository.METHOD_TRANSFER -> "Transferencia"
        LoanPaymentsRepository.METHOD_DEPOSIT -> "Consignación"
        LoanPaymentsRepository.METHOD_OTHER -> "Otro"
        else -> "No especificado en el registro original"
    }

    private fun statusLabel(status: String): String = when (status) {
        "APROBADO_PENDIENTE_DESEMBOLSO" -> "Aprobado · pendiente de desembolso"
        LoanPaymentsRepository.STATUS_DISBURSED -> "Desembolsado · sin pagos"
        LoanPaymentsRepository.STATUS_PARTIAL -> "Pago parcial"
        LoanPaymentsRepository.STATUS_PAID -> "Pagado completamente"
        else -> status.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
    }

    private fun formatCOP(amount: Long): String =
        NumberFormat.getCurrencyInstance(Locale("es", "CO")).format(amount)

    private fun formatDate(millis: Long): String {
        if (millis <= 0L) return "Fecha pendiente"
        return SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "CO")).format(Date(millis))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
