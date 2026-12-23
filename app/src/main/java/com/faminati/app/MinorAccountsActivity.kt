package com.faminati.app

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.faminati.app.data.remote.MinorRepository
import com.faminati.app.databinding.ActivityMinorAccountsBinding
import com.faminati.app.databinding.DialogRegisterMinorBinding
import com.faminati.app.feature.minors.MinorAccount
import com.faminati.app.feature.minors.MinorAccountsUiState
import com.faminati.app.feature.minors.MinorAccountsViewModel
import com.faminati.app.feature.minors.MinorAccountsViewModelFactory
import com.faminati.app.feature.minors.MinorRegistrationRequest
import com.faminati.app.ui.SystemBarInsets
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.faminati.app.ui.dialog.FamiNatiDialogs
import kotlinx.coroutines.launch

/**
 * Pantalla compartida de menores:
 * - Asociado: consulta sus menores y solicita nuevos registros.
 * - Administrador: revisa solicitudes y consulta menores registrados.
 */
class MinorAccountsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMinorAccountsBinding
    private lateinit var viewModel: MinorAccountsViewModel
    private lateinit var natilleraId: String

    private var isAdmin = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMinorAccountsBinding.inflate(layoutInflater)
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
            binding.tvScreenTitle.text = "Menores"
            binding.tvSubtitle.text =
                "Revisa las solicitudes y consulta las cuentas de ahorro registradas."
            binding.tvMinorListTitle.text = "Menores registrados"
            binding.tvRequestsTitle.text = "Solicitudes pendientes"
            binding.btnRequestMinor.visibility = View.GONE
        } else {
            binding.tvScreenTitle.text = "Menores"
            binding.tvSubtitle.text =
                "Consulta los menores a tu cargo y solicita nuevos registros."
            binding.tvMinorListTitle.text = "Mis menores a cargo"
            binding.tvRequestsTitle.text = "Mis solicitudes"
            binding.btnRequestMinor.visibility = View.VISIBLE
        }

        viewModel = ViewModelProvider(
            this,
            MinorAccountsViewModelFactory(MinorRepository())
        )[MinorAccountsViewModel::class.java]

        binding.btnRequestMinor.setOnClickListener {
            showRegisterMinorDialog()
        }

        observeState()

        if (isAdmin) {
            viewModel.loadAdminData(natilleraId)
        } else {
            viewModel.loadMemberData(natilleraId)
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

    private fun render(state: MinorAccountsUiState) {
        val busy = state.isLoading ||
                state.isSubmitting ||
                state.processingRequestId != null

        binding.progressMinorAccounts.visibility =
            if (busy) View.VISIBLE else View.GONE

        binding.btnRequestMinor.isEnabled = !busy
        binding.btnRequestMinor.text =
            if (state.isSubmitting) "Enviando solicitud..."
            else "Solicitar registro de un menor"

        if (state.message.isNullOrBlank()) {
            binding.tvMinorMessage.visibility = View.GONE
        } else {
            binding.tvMinorMessage.visibility = View.VISIBLE
            binding.tvMinorMessage.text = state.message
            binding.tvMinorMessage.setTextColor(
                getColor(
                    if (state.isError) R.color.fn_error
                    else R.color.fn_success
                )
            )
        }

        renderMinors(state.minors)
        renderRequests(state.requests, state.processingRequestId)
    }

    private fun renderMinors(minors: List<MinorAccount>) {
        binding.llMinorAccounts.removeAllViews()

        if (minors.isEmpty()) {
            addPlaceholder(
                binding.llMinorAccounts,
                if (isAdmin) {
                    "Todavía no hay menores registrados."
                } else {
                    "Cuando el administrador apruebe tu solicitud, el menor aparecerá aquí."
                }
            )
            return
        }

        minors.forEach { minor ->
            val details = if (isAdmin) {
                "Responsable: ${minor.responsableNombre}"
            } else {
                if (minor.activo) {
                    "Registro aprobado · ahorro individual"
                } else {
                    "Cuenta inactiva"
                }
            }

            addInfoCard(
                container = binding.llMinorAccounts,
                title = minor.nombre,
                description = details
            )
        }
    }

    private fun renderRequests(
        requests: List<MinorRegistrationRequest>,
        processingId: String?
    ) {
        binding.llMinorRequests.removeAllViews()

        if (requests.isEmpty()) {
            addPlaceholder(
                binding.llMinorRequests,
                if (isAdmin) {
                    "No hay solicitudes pendientes."
                } else {
                    "Todavía no has enviado solicitudes."
                }
            )
            return
        }

        requests.forEach { request ->
            if (isAdmin) {
                addAdminRequestCard(request, processingId)
            } else {
                val statusText = when (request.estado) {
                    "PENDIENTE" -> "Pendiente de revisión del administrador"
                    "APROBADA" -> "Solicitud aprobada"
                    "RECHAZADA" -> "Solicitud rechazada"
                    else -> "Estado: ${request.estado}"
                }

                addInfoCard(
                    container = binding.llMinorRequests,
                    title = request.nombre,
                    description = statusText
                )
            }
        }
    }

    private fun addPlaceholder(
        container: LinearLayout,
        message: String
    ) {
        val text = TextView(this).apply {
            this.text = message
            textSize = 13f
            setTextColor(getColor(R.color.fn_text_secondary))
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        container.addView(text)
    }

    private fun addInfoCard(
        container: LinearLayout,
        title: String,
        description: String
    ) {
        val card = createCard()
        val column = createColumn()

        column.addView(createTitle(title))
        column.addView(createDescription(description))

        card.addView(column)
        container.addView(card)
    }

    private fun addAdminRequestCard(
        request: MinorRegistrationRequest,
        processingId: String?
    ) {
        val card = createCard()
        val column = createColumn()

        column.addView(createTitle(request.nombre))
        column.addView(
            createDescription("Solicitado por: ${request.responsableNombre}")
        )
        column.addView(
            createDescription("Estado: pendiente de aprobación")
        )

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12)
            }
        }

        val rejectButton = MaterialButton(this).apply {
            text = "Rechazar"
            isAllCaps = false
            setTextColor(getColor(R.color.fn_navy))
            setBackgroundColor(getColor(R.color.fn_background))
            isEnabled = processingId == null
        }

        val approveButton = MaterialButton(this).apply {
            text = "Aprobar"
            isAllCaps = false
            setTextColor(getColor(R.color.fn_navy))
            setBackgroundColor(getColor(R.color.fn_mint))
            isEnabled = processingId == null
        }

        rejectButton.setOnClickListener {
            FamiNatiDialogs.confirm(
                activity = this,
                title = "Rechazar solicitud",
                message = "¿Deseas rechazar el registro de ${request.nombre}?",
                confirmText = "Rechazar",
                kind = FamiNatiDialogs.Kind.WARNING,
                onConfirm = { viewModel.rejectRequest(natilleraId, request) }
            )
        }

        approveButton.setOnClickListener {
            FamiNatiDialogs.confirm(
                activity = this,
                title = "Aprobar menor",
                message = "Se creará una cuenta individual de ahorro para ${request.nombre}, vinculada a ${request.responsableNombre}.",
                confirmText = "Aprobar",
                onConfirm = { viewModel.approveRequest(natilleraId, request) }
            )
        }

        buttons.addView(
            rejectButton,
            LinearLayout.LayoutParams(
                0,
                dp(46),
                1f
            ).apply {
                marginEnd = dp(6)
            }
        )

        buttons.addView(
            approveButton,
            LinearLayout.LayoutParams(
                0,
                dp(46),
                1f
            ).apply {
                marginStart = dp(6)
            }
        )

        column.addView(buttons)
        card.addView(column)
        binding.llMinorRequests.addView(card)
    }

    private fun createCard(): MaterialCardView =
        MaterialCardView(this).apply {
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

    private fun createColumn(): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

    private fun createTitle(textValue: String): TextView =
        TextView(this).apply {
            text = textValue
            textSize = 16f
            setTextColor(getColor(R.color.fn_navy))
            setTypeface(null, android.graphics.Typeface.BOLD)
        }

    private fun createDescription(textValue: String): TextView =
        TextView(this).apply {
            text = textValue
            textSize = 13f
            setTextColor(getColor(R.color.fn_text_secondary))
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(5)
            }
        }

    /** Formulario para solicitar el registro de un menor con el diálogo reutilizable de Fami Nati. */
    private fun showRegisterMinorDialog() {
        val dialogBinding =
            DialogRegisterMinorBinding.inflate(layoutInflater)

        FamiNatiDialogs.custom(
            activity = this,
            title = "Registrar un menor",
            content = dialogBinding.root,
            buttonText = "Enviar solicitud",
            cancelText = "Cancelar",
            eyebrow = "NUEVO MENOR",
            mark = "+",
            onConfirm = { dialog ->
                val name = dialogBinding.etMinorName.text
                    ?.toString()
                    ?.trim()
                    .orEmpty()

                dialogBinding.tilMinorName.error = null

                if (name.length !in 2..100) {
                    dialogBinding.tilMinorName.error =
                        "Escribe un nombre de entre 2 y 100 caracteres."
                    return@custom
                }

                dialog.dismiss()
                viewModel.requestMinor(name)
            }
        )
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_NATILLERA =
            "com.faminati.app.MINOR_NATILLERA"

        const val EXTRA_ROLE =
            "com.faminati.app.MINOR_ROLE"
    }
}