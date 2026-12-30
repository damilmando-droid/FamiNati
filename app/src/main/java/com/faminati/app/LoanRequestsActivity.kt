package com.faminati.app

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.faminati.app.data.remote.LoanRequestRepository
import com.faminati.app.databinding.ActivityLoanRequestsBinding
import com.faminati.app.databinding.DialogApproveLoanBinding
import com.faminati.app.databinding.DialogRejectLoanBinding
import com.faminati.app.feature.loans.LoanRequest
import com.faminati.app.feature.loans.LoanDecisionNotification
import com.faminati.app.feature.loans.LoanRequestsUiState
import com.faminati.app.feature.loans.LoanRequestsViewModel
import com.faminati.app.feature.loans.LoanRequestsViewModelFactory
import com.faminati.app.ui.SystemBarInsets
import com.faminati.app.ui.dialog.FamiNatiDialogs
import com.faminati.app.ui.navigation.LoanNavigation
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

/**
 * Formulario de solicitud para asociados y aprobación financiera
 * inicial para administradores.
 */
class LoanRequestsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoanRequestsBinding
    private lateinit var viewModel: LoanRequestsViewModel
    private lateinit var natilleraId: String

    private var isAdmin = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityLoanRequestsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Aplicar los espacios seguros reutilizables de Fami Nati.
        SystemBarInsets.apply(
            root = binding.root,
            window = window
        )

        natilleraId = intent.getStringExtra(EXTRA_NATILLERA).orEmpty()
        val role = intent.getStringExtra(EXTRA_ROLE).orEmpty()
        isAdmin = role == "ADMIN"

        if (!isAdmin && role != "ASOCIADO") {
            finish()
            return
        }

        binding.btnBack.setOnClickListener { finish() }

        if (isAdmin) {
            binding.tvScreenTitle.text = "Solicitudes"
            binding.tvScreenDescription.text =
                "Revisa, aprueba o rechaza solicitudes de la natillera."
            binding.cardLoanForm.visibility = View.GONE
        } else {
            binding.tvScreenTitle.text = "Pedir préstamo"
            binding.tvScreenDescription.text =
                "Envía tu solicitud y consulta su estado."
            binding.cardLoanForm.visibility = View.VISIBLE
        }

        viewModel = ViewModelProvider(
            this,
            LoanRequestsViewModelFactory(LoanRequestRepository())
        )[LoanRequestsViewModel::class.java]

        binding.btnSubmitRequest.setOnClickListener {
            submitRequest()
        }

        observeState()
        if (!isAdmin) {
            viewModel.loadFamilySavingsSupport(natilleraId)
        }
    }

    override fun onStart() {
        super.onStart()
        if (!isAdmin && ::viewModel.isInitialized) {
            viewModel.startObservingMyNotifications()
        }
    }

    override fun onStop() {
        if (::viewModel.isInitialized) {
            viewModel.stopObservingMyNotifications()
        }
        super.onStop()
    }

    /** Actualiza los estados cuando se vuelve desde desembolsos o pagos. */
    override fun onResume() {
        super.onResume()
        if (!::viewModel.isInitialized || natilleraId.isBlank()) return
        if (isAdmin) {
            viewModel.loadAdminRequests(natilleraId)
        } else {
            viewModel.loadMemberRequests(natilleraId)
            viewModel.loadFamilySavingsSupport(natilleraId)
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    render(state)
                }
            }
        }
    }

    private fun render(state: LoanRequestsUiState) {
        val busy = state.isLoading ||
                state.isSubmitting ||
                state.processingId != null

        binding.progressLoanRequests.visibility =
            if (busy) View.VISIBLE else View.GONE

        binding.btnSubmitRequest.isEnabled = !busy && !state.isFamilySavingsLoading
        binding.btnSubmitRequest.text = when {
            state.isSubmitting -> "Enviando solicitud..."
            state.isFamilySavingsLoading -> "Consultando ahorro familiar..."
            else -> "Enviar solicitud"
        }
        renderFamilySavingsSupport(state)
        renderNotifications(state.notifications, state.notificationsError)

        if (state.message.isNullOrBlank()) {
            binding.tvLoanMessage.visibility = View.GONE
        } else {
            binding.tvLoanMessage.visibility = View.VISIBLE
            binding.tvLoanMessage.text = state.message
            binding.tvLoanMessage.setTextColor(
                getColor(
                    if (state.isError) R.color.fn_error
                    else R.color.fn_success
                )
            )
        }

        renderRequests(state.requests, state.processingId)
    }

    private fun renderFamilySavingsSupport(state: LoanRequestsUiState) {
        if (isAdmin) {
            binding.tvFamilySavingsSupport.visibility = View.GONE
            return
        }

        binding.tvFamilySavingsSupport.visibility = View.VISIBLE
        binding.tvFamilySavingsSupport.text = when {
            state.isFamilySavingsLoading -> "Consultando tu ahorro familiar..."
            state.familySavingsSupport != null -> {
                val support = state.familySavingsSupport
                "Respaldo familiar registrado: ${formatCOP(support.total)}\n" +
                    "Ahorro propio: ${formatCOP(support.ownSavingsAmount)}  ·  " +
                    "Ahorro de menores: ${formatCOP(support.minorSavingsAmount)}"
            }
            state.familySavingsChecked ->
                "No pudimos consultar el ahorro familiar. Puedes continuar; el administrador verificará el respaldo al revisar la solicitud."
            else -> "El respaldo familiar se consultará antes de enviar."
        }
    }

    private fun submitRequest() {
        binding.tilAmount.error = null

        val amount = binding.etAmount.text
            ?.toString()
            ?.trim()
            ?.toLongOrNull()

        if (amount == null || amount !in 1L..1_000_000_000L) {
            binding.tilAmount.error =
                "Escribe un monto válido de hasta $1.000.000.000 COP."
            return
        }

        val state = viewModel.uiState.value
        if (state.isFamilySavingsLoading) {
            Toast.makeText(this, "Espera a que termine la consulta del ahorro familiar.", Toast.LENGTH_SHORT).show()
            return
        }

        val support = state.familySavingsSupport
        when {
            support == null -> {
                FamiNatiDialogs.confirm(
                    activity = this,
                    title = "No se pudo verificar el ahorro",
                    message = "No fue posible consultar tu respaldo familiar. Puedes continuar con la solicitud, pero el administrador tendrá que verificar el ahorro antes de decidir.",
                    confirmText = "Continuar con solicitud",
                    cancelText = "Volver",
                    kind = FamiNatiDialogs.Kind.WARNING
                ) {
                    sendLoanRequest(amount)
                }
            }
            amount > support.total -> {
                val difference = amount - support.total
                FamiNatiDialogs.confirm(
                    activity = this,
                    title = "Solicitud superior al ahorro familiar",
                    message = "El monto solicitado (${formatCOP(amount)}) supera tu ahorro familiar acumulado (${formatCOP(support.total)}) por ${formatCOP(difference)}.\n\nPuedes continuar. El administrador evaluará si autoriza el préstamo como excepción. Esta advertencia no significa que el préstamo esté aprobado.",
                    confirmText = "Continuar con solicitud",
                    cancelText = "Modificar monto",
                    kind = FamiNatiDialogs.Kind.WARNING
                ) {
                    sendLoanRequest(amount)
                }
            }
            else -> sendLoanRequest(amount)
        }
    }

    private fun sendLoanRequest(amount: Long) {
        viewModel.createRequest(amount = amount, natilleraId = natilleraId)
        binding.etAmount.text?.clear()
    }

    private fun renderNotifications(
        notifications: List<LoanDecisionNotification>,
        error: String?
    ) {
        binding.llLoanNotifications.removeAllViews()
        val shouldShow = notifications.isNotEmpty() || !error.isNullOrBlank()
        binding.tvLoanNotificationsTitle.visibility = if (shouldShow && !isAdmin) View.VISIBLE else View.GONE
        binding.llLoanNotifications.visibility = if (shouldShow && !isAdmin) View.VISIBLE else View.GONE
        if (isAdmin) return

        if (!error.isNullOrBlank()) {
            binding.llLoanNotifications.addView(TextView(this).apply {
                text = error
                textSize = 12f
                setTextColor(getColor(R.color.fn_error))
                setPadding(dp(10), dp(8), dp(10), dp(8))
            })
        }

        notifications.forEach { notification ->
            val card = MaterialCardView(this).apply {
                radius = dp(16).toFloat()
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
                setPadding(dp(13), dp(12), dp(13), dp(12))
            }
            content.addView(TextView(this).apply {
                text = notification.titulo + if (!notification.leida) "  ·  NUEVA" else ""
                textSize = 14f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(getColor(if (notification.estadoSolicitud == "RECHAZADA") R.color.fn_error else R.color.fn_navy))
            })
            content.addView(TextView(this).apply {
                text = notification.mensaje
                textSize = 13f
                setTextColor(getColor(R.color.fn_text))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(5) }
            })
            if (notification.nota.isNotBlank()) {
                content.addView(TextView(this).apply {
                    text = "Nota del administrador: ${notification.nota}"
                    textSize = 13f
                    setTextColor(getColor(R.color.fn_navy))
                    setPadding(dp(9), dp(8), dp(9), dp(8))
                    setBackgroundColor(getColor(R.color.fn_background))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                })
            }
            if (!notification.leida) {
                content.addView(makeActionButton(
                    label = "Marcar como leída",
                    enabled = true,
                    backgroundColor = R.color.fn_mint
                ).apply {
                    setOnClickListener { viewModel.markNotificationRead(notification.id) }
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        dp(40)
                    ).apply { topMargin = dp(8) }
                })
            }
            card.addView(content)
            binding.llLoanNotifications.addView(card)
        }
    }

    private fun renderRequests(
        requests: List<LoanRequest>,
        processingId: String?
    ) {
        binding.llLoanRequests.removeAllViews()

        if (requests.isEmpty()) {
            val message = TextView(this).apply {
                text = if (isAdmin) {
                    "Todavía no hay solicitudes de préstamo."
                } else {
                    "Todavía no has solicitado un préstamo."
                }
                textSize = 13f
                setTextColor(getColor(R.color.fn_text_secondary))
                setPadding(dp(12), dp(12), dp(12), dp(12))
            }

            binding.llLoanRequests.addView(message)
            return
        }

        requests.forEach { request ->
            addRequestCard(request, processingId)
        }
    }

    private fun addRequestCard(
        request: LoanRequest,
        processingId: String?
    ) {
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(getColor(R.color.fn_border))
            setCardBackgroundColor(getColor(R.color.white))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        column.addView(TextView(this).apply {
            text = formatCOP(request.montoSolicitado)
            textSize = 20f
            setTextColor(getColor(R.color.fn_navy))
            setTypeface(null, android.graphics.Typeface.BOLD)
        })

        column.addView(TextView(this).apply {
            text = "Estado: ${statusLabel(request.estado)}"
            textSize = 13f
            setTextColor(
                getColor(
                    if (request.estado == "RECHAZADA") R.color.fn_error
                    else R.color.fn_teal_dark
                )
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(5)
            }
        })

        column.addView(TextView(this).apply {
            text = if (isAdmin) {
                "Solicitante: ${request.responsableNombre}"
            } else {
                "Tu solicitud"
            }
            textSize = 13f
            setTextColor(getColor(R.color.fn_text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(8)
            }
        })

        if (isAdmin) {
            val supportInfo = TextView(this).apply {
                text = "Respaldo por ahorros\n" +
                    "Ahorro propio: ${formatCOP(request.ownSavingsAmount)}\n" +
                    "Ahorro de menores a cargo: ${formatCOP(request.minorSavingsAmount)}\n" +
                    "Total disponible como respaldo: ${formatCOP(request.totalSavingsSupport)}"
                textSize = 13f
                setTextColor(getColor(R.color.fn_navy))
                setPadding(dp(12), dp(10), dp(12), dp(10))
                setBackgroundColor(getColor(R.color.fn_background))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(10)
                }
            }
            column.addView(supportInfo)

            if (request.montoSolicitado > request.totalSavingsSupport) {
                val difference =
                    request.montoSolicitado - request.totalSavingsSupport
                column.addView(TextView(this).apply {
                    text = "ATENCIÓN: la solicitud supera el respaldo de ahorro por " +
                        "${formatCOP(difference)}. El administrador puede valorar " +
                        "una excepción. El desembolso seguirá sujeto al saldo real de caja."
                    textSize = 12f
                    setTextColor(getColor(R.color.fn_error))
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        topMargin = dp(8)
                    }
                })
            }
        }

        if (!request.notaAdministrador.isNullOrBlank()) {
            column.addView(TextView(this).apply {
                text = "Nota del administrador: ${request.notaAdministrador}"
                textSize = 13f
                setTextColor(getColor(R.color.fn_navy))
                setPadding(dp(10), dp(8), dp(10), dp(8))
                setBackgroundColor(getColor(R.color.fn_background))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(8) }
            })
        }

        if (request.estado == "APROBADA") {
            column.addView(TextView(this).apply {
                text = "La solicitud fue aprobada. Desde el centro de préstamos puedes consultar el estado, gestionar el desembolso y revisar los pagos."
                textSize = 13f
                setTextColor(getColor(R.color.fn_teal_dark))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(10)
                }
            })

            // La aprobación crea un préstamo aparte; esta acción conduce al módulo correspondiente.
            column.addView(makeActionButton(
                label = if (isAdmin) "Gestionar préstamo y pagos" else "Ver mi préstamo e historial",
                enabled = processingId == null,
                backgroundColor = R.color.fn_mint
            ).apply {
                setOnClickListener { openLoanCenter() }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(48)
                ).apply { topMargin = dp(10) }
            })
        }

        if (isAdmin &&
            (request.estado == "PENDIENTE" ||
                    request.estado == "EN_REVISION")
        ) {
            addAdminActions(column, request, processingId)
        }

        card.addView(column)
        binding.llLoanRequests.addView(card)
    }

    private fun addAdminActions(
        column: LinearLayout,
        request: LoanRequest,
        processingId: String?
    ) {
        val busy = processingId != null

        if (request.estado == "PENDIENTE") {
            val firstRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(12)
                }
            }

            firstRow.addView(makeActionButton(
                label = "En revisión",
                enabled = !busy,
                backgroundColor = R.color.fn_background
            ).apply {
                setOnClickListener {
                    confirmReview(request, "EN_REVISION")
                }
            }, weightedButtonParams())

            firstRow.addView(makeActionButton(
                label = "Rechazar",
                enabled = !busy,
                backgroundColor = R.color.fn_error,
                whiteText = true
            ).apply {
                setOnClickListener {
                    confirmReview(request, "RECHAZADA")
                }
            }, weightedButtonParams(marginStart = dp(8)))

            column.addView(firstRow)
        } else {
            column.addView(makeActionButton(
                label = "Rechazar solicitud",
                enabled = !busy,
                backgroundColor = R.color.fn_background
            ).apply {
                setOnClickListener {
                    confirmReview(request, "RECHAZADA")
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(46)
                ).apply {
                    topMargin = dp(10)
                }
            })
        }

        column.addView(makeActionButton(
            label = "Aprobar préstamo",
            enabled = !busy,
            backgroundColor = R.color.fn_mint
        ).apply {
            setOnClickListener {
                showApproveLoanDialog(request)
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(48)
            ).apply {
                topMargin = dp(8)
            }
        })
    }

    private fun makeActionButton(
        label: String,
        enabled: Boolean,
        backgroundColor: Int,
        whiteText: Boolean = false
    ): MaterialButton {
        return MaterialButton(this).apply {
            text = label
            isAllCaps = false
            isEnabled = enabled
            setTextColor(
                getColor(
                    if (whiteText) R.color.white else R.color.fn_navy
                )
            )
            setBackgroundColor(getColor(backgroundColor))
            minHeight = dp(46)
        }
    }

    private fun weightedButtonParams(
        marginStart: Int = 0
    ) = LinearLayout.LayoutParams(
        0,
        dp(46),
        1f
    ).apply {
        this.marginStart = marginStart
    }

    /**
     * Solicita los términos financieros y envía la aprobación al ViewModel.
     */
    private fun showApproveLoanDialog(request: LoanRequest) {
        val dialogBinding = DialogApproveLoanBinding.inflate(layoutInflater)
        dialogBinding.etApprovedAmount.setText(request.montoSolicitado.toString())

        val supportWarning = if (request.montoSolicitado > request.totalSavingsSupport) {
            "\n\nATENCIÓN: el monto solicitado (${formatCOP(request.montoSolicitado)}) " +
                "supera el respaldo de ahorro (${formatCOP(request.totalSavingsSupport)}). " +
                "Puedes revisar una excepción o reducir el capital aprobado."
        } else {
            ""
        }
        val supportBreakdown = "\n\nRespaldo por ahorros:\n" +
            "Ahorro propio: ${formatCOP(request.ownSavingsAmount)}\n" +
            "Ahorro de menores: ${formatCOP(request.minorSavingsAmount)}\n" +
            "Total: ${formatCOP(request.totalSavingsSupport)}"

        FamiNatiDialogs.custom(
            activity = this,
            title = "Aprobar préstamo",
            message = "Define el capital aprobado, la tasa mensual y el plazo. " +
                "Revisa el resumen antes de confirmar. La aprobación requiere que la caja tenga " +
                "fondos suficientes para el capital aprobado." + supportBreakdown + supportWarning,
            content = dialogBinding.root,
            buttonText = "Revisar aprobación",
            cancelText = "Cancelar",
            kind = FamiNatiDialogs.Kind.CONFIRMATION,
            onConfirm = { formDialog ->
                dialogBinding.tilApprovedAmount.error = null
                dialogBinding.tilMonthlyRate.error = null
                dialogBinding.tilTermMonths.error = null
                dialogBinding.tilAdminNote.error = null

                val adminNote = dialogBinding.etAdminNote.text?.toString()?.trim().orEmpty()
                if (adminNote.length > 500) {
                    dialogBinding.tilAdminNote.error = "La observación no puede superar 500 caracteres."
                    return@custom
                }

                val approvedAmount = dialogBinding.etApprovedAmount.text
                    ?.toString()?.trim()?.toLongOrNull()
                val rateText = dialogBinding.etMonthlyRate.text
                    ?.toString()?.trim()?.replace(',', '.').orEmpty()
                val termMonths = dialogBinding.etTermMonths.text
                    ?.toString()?.trim()?.toIntOrNull()

                if (approvedAmount == null || approvedAmount !in 1L..request.montoSolicitado) {
                    dialogBinding.tilApprovedAmount.error =
                        "El monto debe ser positivo y no superar lo solicitado."
                    return@custom
                }

                val ratePercent = rateText.toBigDecimalOrNull()
                if (ratePercent == null || ratePercent < BigDecimal.ZERO ||
                    ratePercent > BigDecimal("10")
                ) {
                    dialogBinding.tilMonthlyRate.error =
                        "Introduce una tasa entre 0 y 10 % mensual."
                    return@custom
                }

                val rateBps = try {
                    ratePercent.multiply(BigDecimal("100"))
                        .setScale(0, RoundingMode.HALF_UP).intValueExact()
                } catch (_: ArithmeticException) {
                    dialogBinding.tilMonthlyRate.error = "La tasa no es válida."
                    return@custom
                }

                if (termMonths == null || termMonths !in 1..60) {
                    dialogBinding.tilTermMonths.error = "El plazo debe estar entre 1 y 60 meses."
                    return@custom
                }

                // Repite el mismo redondeo usado por LoanRequestRepository para mostrar el total correcto.
                val interestNumerator = approvedAmount * rateBps.toLong() * termMonths.toLong()
                val totalInterest = (interestNumerator + 5_000L) / 10_000L
                val totalToPay = approvedAmount + totalInterest

                val approvalIsException =
                    approvedAmount > request.totalSavingsSupport

                val exceptionMessage = when {
                    approvalIsException -> "\n\nAPROBACIÓN COMO EXCEPCIÓN: el capital aprobado supera " +
                        "el respaldo de ahorro por ${formatCOP(approvedAmount - request.totalSavingsSupport)}. " +
                        "Solo continúa si, como administrador, decides asumir esta excepción."
                    request.montoSolicitado > request.totalSavingsSupport -> "\n\nEl capital aprobado queda dentro del respaldo de ahorro, " +
                        "aunque el monto originalmente solicitado lo superaba."
                    else -> ""
                }

                FamiNatiDialogs.confirm(
                    activity = this,
                    title = if (approvalIsException) "Confirmar excepción" else "Confirmar condiciones",
                    message = "Solicitante: ${request.responsableNombre}\n\n" +
                        "Capital aprobado: ${formatCOP(approvedAmount)}\n" +
                        "Respaldo por ahorros: ${formatCOP(request.totalSavingsSupport)}\n" +
                        "Intereses totales: ${formatCOP(totalInterest)}\n" +
                        "Total pactado: ${formatCOP(totalToPay)}\n" +
                        "Plazo: $termMonths meses\n" +
                        "Tasa mensual: ${ratePercent.stripTrailingZeros().toPlainString()} %" +
                        exceptionMessage +
                        "\n\nSe comprobará el saldo actual de caja antes de aprobar. " +
                        "También se volverá a validar al realizar el desembolso.",
                    confirmText = if (approvalIsException) "Aprobar como excepción" else "Aprobar préstamo",
                    cancelText = "Volver",
                    kind = if (approvalIsException) FamiNatiDialogs.Kind.WARNING
                        else FamiNatiDialogs.Kind.CONFIRMATION
                ) {
                    formDialog.dismiss()
                    viewModel.approveLoan(
                        natilleraId = natilleraId,
                        request = request,
                        approvedAmount = approvedAmount,
                        interestRateBps = rateBps,
                        termMonths = termMonths,
                        adminNote = adminNote
                    )
                }
            }
        )
    }

    /** Abre préstamos y pagos. El rol se revalida con el perfil de Firestore. */
    private fun openLoanCenter() {
        LoanNavigation.openLoanCenter(
            activity = this,
            natilleraId = natilleraId,
            role = if (isAdmin) "ADMIN" else "ASOCIADO"
        )
    }

    private fun confirmReview(
        request: LoanRequest,
        newStatus: String
    ) {
        if (newStatus == "RECHAZADA") {
            val dialogBinding = DialogRejectLoanBinding.inflate(layoutInflater)
            FamiNatiDialogs.custom(
                activity = this,
                title = "Rechazar solicitud",
                message = "Escribe una nota clara para que el asociado conozca la razón de la decisión. Esta nota se enviará como notificación.",
                content = dialogBinding.root,
                buttonText = "Rechazar y notificar",
                cancelText = "Volver",
                kind = FamiNatiDialogs.Kind.WARNING,
                onConfirm = { formDialog ->
                    dialogBinding.tilRejectNote.error = null
                    val note = dialogBinding.etRejectNote.text?.toString()?.trim().orEmpty()
                    if (note.length !in 10..500) {
                        dialogBinding.tilRejectNote.error = "Escribe entre 10 y 500 caracteres."
                        return@custom
                    }
                    formDialog.dismiss()
                    viewModel.review(natilleraId, request, newStatus, note)
                }
            )
            return
        }

        FamiNatiDialogs.confirm(
            activity = this,
            title = "Marcar en revisión",
            message = "La solicitud de ${request.responsableNombre} quedará marcada en revisión.",
            confirmText = "Marcar en revisión",
            cancelText = "Cancelar",
            kind = FamiNatiDialogs.Kind.CONFIRMATION
        ) {
            viewModel.review(natilleraId, request, newStatus)
        }
    }

    private fun formatCOP(amount: Long): String =
        NumberFormat.getCurrencyInstance(
            Locale("es", "CO")
        ).format(amount)

    private fun statusLabel(status: String): String =
        when (status) {
            "PENDIENTE" -> "Pendiente"
            "EN_REVISION" -> "En revisión"
            "APROBADA" -> "Aprobada"
            "RECHAZADA" -> "Rechazada"
            else -> status
        }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_NATILLERA =
            "com.faminati.app.LOAN_NATILLERA"

        const val EXTRA_ROLE =
            "com.faminati.app.LOAN_ROLE"
    }
}