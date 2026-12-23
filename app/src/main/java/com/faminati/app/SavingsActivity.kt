package com.faminati.app

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.faminati.app.data.remote.SavingsRepository
import com.faminati.app.databinding.ActivitySavingsBinding
import com.faminati.app.feature.cashbox.CashMovement
import com.faminati.app.feature.savings.SavingsMovement
import com.faminati.app.feature.savings.SavingsParticipant
import com.faminati.app.feature.savings.SavingsUiState
import com.faminati.app.feature.savings.SavingsViewModel
import com.faminati.app.feature.savings.SavingsViewModelFactory
import com.faminati.app.ui.SystemBarInsets
import com.faminati.app.ui.dialog.FamiNatiDialogs
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pantalla administrativa para recibir ahorros y generar el ingreso atómico de caja. */
class SavingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySavingsBinding
    private lateinit var viewModel: SavingsViewModel
    private lateinit var natilleraId: String

    private data class Option(val key: String, val label: String)

    private val holderTypeOptions = listOf(
        Option(SavingsParticipant.TYPE_ASSOCIATE, "Asociado"),
        Option(SavingsParticipant.TYPE_MINOR, "Menor a cargo")
    )

    private val methodOptions = listOf(
        Option(CashMovement.METHOD_CASH, "Efectivo"),
        Option(CashMovement.METHOD_TRANSFER, "Transferencia"),
        Option(CashMovement.METHOD_DEPOSIT, "Consignación"),
        Option(CashMovement.METHOD_OTHER, "Otro")
    )

    private var selectedHolderType = SavingsParticipant.TYPE_ASSOCIATE
    private var selectedMethod = CashMovement.METHOD_CASH
    private var selectedParticipant: SavingsParticipant? = null
    private var currentParticipants: List<SavingsParticipant> = emptyList()
    private var filteredParticipants: List<SavingsParticipant> = emptyList()
    private var currentMovements: List<SavingsMovement> = emptyList()
    private var lastState: SavingsUiState = SavingsUiState()
    private var wasSubmitting = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivitySavingsBinding.inflate(layoutInflater)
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
        configureDropdowns()
        configureViewModel()
        observeState()
        viewModel.loadData(natilleraId)
    }

    private fun configureDropdowns() {
        binding.actvHolderType.threshold = 0
        binding.actvHolderType.setOnClickListener { binding.actvHolderType.showDropDown() }
        binding.actvHolderType.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_dropdown_item_1line,
                holderTypeOptions.map { it.label }
            )
        )
        binding.actvHolderType.setText(holderTypeOptions.first().label, false)
        binding.actvHolderType.setOnItemClickListener { _, _, position, _ ->
            selectedHolderType = holderTypeOptions[position].key
            selectedParticipant = null
            updateParticipantDropdown()
            updateSelectedSavingsAmount()
        }

        binding.actvParticipant.threshold = 0
        binding.actvParticipant.setOnClickListener { binding.actvParticipant.showDropDown() }
        binding.actvParticipant.setOnItemClickListener { _, _, position, _ ->
            selectedParticipant = filteredParticipants.getOrNull(position)
            binding.tilParticipant.error = null
            updateSelectedSavingsAmount()
        }

        binding.actvMethod.threshold = 0
        binding.actvMethod.setOnClickListener { binding.actvMethod.showDropDown() }
        binding.actvMethod.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_dropdown_item_1line,
                methodOptions.map { it.label }
            )
        )
        binding.actvMethod.setText(methodOptions.first().label, false)
        binding.actvMethod.setOnItemClickListener { _, _, position, _ ->
            selectedMethod = methodOptions[position].key
            binding.tilMethod.error = null
        }

        binding.btnRegisterSaving.setOnClickListener { confirmDeposit() }
        updateParticipantDropdown()
    }

    private fun configureViewModel() {
        viewModel = ViewModelProvider(
            this,
            SavingsViewModelFactory(SavingsRepository())
        )[SavingsViewModel::class.java]
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    private fun render(state: SavingsUiState) {
        val busy = state.isLoading || state.isSubmitting
        binding.progressSavings.visibility = if (busy) View.VISIBLE else View.GONE
        binding.btnRegisterSaving.isEnabled = !busy
        binding.btnRegisterSaving.text = when {
            state.isSubmitting -> "Registrando aporte…"
            state.isLoading -> "Cargando información…"
            else -> "Confirmar recaudo"
        }

        if (state.message.isNullOrBlank()) {
            binding.tvSavingsMessage.visibility = View.GONE
        } else {
            binding.tvSavingsMessage.visibility = View.VISIBLE
            binding.tvSavingsMessage.text = state.message
            binding.tvSavingsMessage.setTextColor(
                getColor(if (state.isError) R.color.fn_error else R.color.fn_teal_dark)
            )
        }

        if (state.participants != currentParticipants) {
            currentParticipants = state.participants
            if (selectedParticipant != null && currentParticipants.none {
                    it.id == selectedParticipant?.id && it.tipo == selectedParticipant?.tipo
                }
            ) {
                selectedParticipant = null
            }
            updateParticipantDropdown()
        }

        currentMovements = state.movements
        binding.tvTotalSavings.text = formatCOP(currentMovements.sumOf { it.monto })
        updateSelectedSavingsAmount()
        renderMovements(currentMovements)

        // Limpiar el formulario únicamente cuando el envío pasó de ocupado a exitoso.
        if (wasSubmitting && !state.isSubmitting && !state.isError &&
            state.message == SUCCESS_MESSAGE
        ) {
            binding.etAmount.text?.clear()
            binding.etReference.text?.clear()
            binding.etNote.text?.clear()
            binding.tilAmount.error = null
            binding.tilReference.error = null
            binding.tilNote.error = null
        }
        wasSubmitting = state.isSubmitting
        lastState = state
    }

    private fun updateParticipantDropdown() {
        filteredParticipants = currentParticipants
            .filter { it.tipo == selectedHolderType }
            .sortedBy { it.nombre.lowercase() }

        binding.actvParticipant.setAdapter(
            ArrayAdapter(
                this,
                android.R.layout.simple_dropdown_item_1line,
                filteredParticipants.map { it.displayName }
            )
        )

        if (selectedParticipant?.tipo != selectedHolderType) {
            selectedParticipant = null
            binding.actvParticipant.setText("", false)
        } else {
            val currentIndex = filteredParticipants.indexOfFirst {
                it.id == selectedParticipant?.id
            }
            if (currentIndex >= 0) {
                binding.actvParticipant.setText(filteredParticipants[currentIndex].displayName, false)
            } else {
                selectedParticipant = null
                binding.actvParticipant.setText("", false)
            }
        }

        binding.actvParticipant.isEnabled = filteredParticipants.isNotEmpty()
        binding.tilParticipant.helperText = if (filteredParticipants.isEmpty()) {
            if (selectedHolderType == SavingsParticipant.TYPE_ASSOCIATE) {
                "No hay asociados activos en esta natillera."
            } else {
                "No hay menores activos registrados en esta natillera."
            }
        } else {
            null
        }
        updateSelectedSavingsAmount()
    }

    private fun updateSelectedSavingsAmount() {
        val participant = selectedParticipant
        val amount = if (participant == null) {
            0L
        } else {
            currentMovements.asSequence()
                .filter {
                    it.titularTipo == participant.tipo && it.titularId == participant.id
                }
                .sumOf { it.monto }
        }
        binding.tvSelectedSavingsAmount.text =
            "Ahorro acumulado registrado: ${formatCOP(amount)}"
    }

    private fun confirmDeposit() {
        binding.tilHolderType.error = null
        binding.tilParticipant.error = null
        binding.tilAmount.error = null
        binding.tilMethod.error = null
        binding.tilReference.error = null
        binding.tilNote.error = null

        val participant = selectedParticipant
        if (participant == null) {
            binding.tilParticipant.error = "Selecciona al asociado o al menor que entrega el ahorro."
            return
        }

        val amount = binding.etAmount.text?.toString()?.trim()?.toLongOrNull()
        if (amount == null || amount !in 1L..1_000_000_000L) {
            binding.tilAmount.error = "Escribe un valor entero mayor que cero y hasta \$1.000.000.000 COP."
            return
        }

        val reference = binding.etReference.text?.toString()?.trim().orEmpty()
        val note = binding.etNote.text?.toString()?.trim().orEmpty()
        if (reference.length > 100) {
            binding.tilReference.error = "La referencia admite hasta 100 caracteres."
            return
        }
        if (note.length > 300) {
            binding.tilNote.error = "La nota admite hasta 300 caracteres."
            return
        }
        if (selectedMethod in setOf(CashMovement.METHOD_TRANSFER, CashMovement.METHOD_DEPOSIT) && reference.length < 3) {
            binding.tilReference.error = "Para transferencia o consignación, escribe una referencia de al menos 3 caracteres."
            return
        }

        val methodLabel = methodOptions.firstOrNull { it.key == selectedMethod }?.label.orEmpty()
        FamiNatiDialogs.confirm(
            activity = this,
            title = "Confirmar recaudo de ahorro",
            message = buildString {
                append("Titular: ${participant.nombre}\n")
                if (participant.tipo == SavingsParticipant.TYPE_MINOR) {
                    append("Responsable: ${participant.responsableNombre}\n")
                }
                append("Valor recibido: ${formatCOP(amount)}\n")
                append("Medio: $methodLabel\n\n")
                append("Se guardará el aporte y el ingreso de caja en una sola operación.")
            },
            confirmText = "Registrar ahorro",
            cancelText = "Volver",
            kind = FamiNatiDialogs.Kind.CONFIRMATION
        ) {
            viewModel.registerDeposit(
                natilleraId = natilleraId,
                participant = participant,
                amount = amount,
                method = selectedMethod,
                reference = reference,
                note = note
            )
        }
    }

    private fun renderMovements(movements: List<SavingsMovement>) {
        binding.llSavingsMovements.removeAllViews()
        if (movements.isEmpty()) {
            binding.llSavingsMovements.addView(TextView(this).apply {
                text = if (lastState.isLoading) {
                    "Cargando aportes…"
                } else {
                    "Todavía no hay aportes registrados. Al recibir el primero, aparecerá aquí y en caja."
                }
                textSize = 13f
                setTextColor(getColor(R.color.fn_text_secondary))
                gravity = Gravity.CENTER
                setPadding(dp(18), dp(22), dp(18), dp(22))
            })
            return
        }

        movements.forEach { movement ->
            val card = MaterialCardView(this).apply {
                radius = dp(17).toFloat()
                cardElevation = 0f
                strokeWidth = dp(1)
                setStrokeColor(getColor(R.color.fn_border))
                setCardBackgroundColor(getColor(R.color.white))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(9) }
            }
            val content = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(13), dp(14), dp(13))
            }
            val header = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val details = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            details.addView(TextView(this).apply {
                text = movement.titularNombre
                textSize = 15f
                setTextColor(getColor(R.color.fn_navy))
                setTypeface(null, android.graphics.Typeface.BOLD)
            })
            details.addView(TextView(this).apply {
                text = "${holderTypeLabel(movement.titularTipo)} · ${methodLabel(movement.medio)}"
                textSize = 12f
                setTextColor(getColor(R.color.fn_text_secondary))
                setPadding(0, dp(4), 0, 0)
            })
            header.addView(details)
            header.addView(TextView(this).apply {
                text = "+${formatCOP(movement.monto)}"
                textSize = 15f
                setTypeface(null, android.graphics.Typeface.BOLD)
                setTextColor(getColor(R.color.fn_teal_dark))
                gravity = Gravity.END
            })
            content.addView(header)
            addDetail(content, "Fecha", formatDate(movement.fechaMovimientoMillis))
            if (movement.titularTipo == SavingsParticipant.TYPE_MINOR) {
                addDetail(content, "Responsable", movement.responsableNombre)
            }
            if (movement.referencia.isNotBlank()) addDetail(content, "Referencia", movement.referencia)
            if (movement.nota.isNotBlank()) addDetail(content, "Nota", movement.nota)
            card.addView(content)
            binding.llSavingsMovements.addView(card)
        }
    }

    private fun addDetail(container: LinearLayout, label: String, value: String) {
        container.addView(TextView(this).apply {
            text = "$label: $value"
            textSize = 12f
            setTextColor(getColor(R.color.fn_text_secondary))
            setPadding(0, dp(6), 0, 0)
        })
    }

    private fun holderTypeLabel(type: String): String = when (type) {
        SavingsParticipant.TYPE_ASSOCIATE -> "Ahorro de asociado"
        SavingsParticipant.TYPE_MINOR -> "Ahorro de menor"
        else -> type
    }

    private fun methodLabel(method: String): String = when (method) {
        CashMovement.METHOD_CASH -> "Efectivo"
        CashMovement.METHOD_TRANSFER -> "Transferencia"
        CashMovement.METHOD_DEPOSIT -> "Consignación"
        CashMovement.METHOD_OTHER -> "Otro"
        else -> method
    }

    private fun formatCOP(amount: Long): String =
        NumberFormat.getCurrencyInstance(Locale("es", "CO")).format(amount)

    private fun formatDate(millis: Long): String {
        if (millis <= 0L) return "Fecha pendiente de sincronización"
        return SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "CO")).format(Date(millis))
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_NATILLERA = "com.faminati.app.SAVINGS_NATILLERA"
        const val EXTRA_ROLE = "com.faminati.app.SAVINGS_ROLE"
        private const val SUCCESS_MESSAGE = "Aporte registrado y caja actualizada correctamente."
    }
}
