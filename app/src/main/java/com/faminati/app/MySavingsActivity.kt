package com.faminati.app

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.faminati.app.data.remote.MySavingsRepository
import com.faminati.app.databinding.ActivityMySavingsBinding
import com.faminati.app.feature.mysavings.MySavingsSnapshot
import com.faminati.app.feature.mysavings.MySavingsUiState
import com.faminati.app.feature.mysavings.MySavingsViewModel
import com.faminati.app.feature.mysavings.MySavingsViewModelFactory
import com.faminati.app.feature.savings.SavingsMovement
import com.faminati.app.ui.SystemBarInsets
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pantalla de consulta de solo lectura de ahorros personales y familiares. */
class MySavingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMySavingsBinding
    private lateinit var viewModel: MySavingsViewModel
    private lateinit var natilleraId: String

    private val currencyFormat: NumberFormat = NumberFormat.getCurrencyInstance(
        Locale("es", "CO")
    ).apply {
        maximumFractionDigits = 0
        minimumFractionDigits = 0
    }

    private val dateFormat = SimpleDateFormat("dd/MM/yyyy · HH:mm", Locale("es", "CO"))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityMySavingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Mantener el espacio seguro para la barra de estado del dispositivo.
        SystemBarInsets.apply(root = binding.root, window = window)

        natilleraId = intent.getStringExtra(EXTRA_NATILLERA).orEmpty()
        val role = intent.getStringExtra(EXTRA_ROLE).orEmpty()

        if (role != "ASOCIADO" || natilleraId.isBlank()) {
            finish()
            return
        }

        binding.btnBack.setOnClickListener { finish() }
        binding.btnRefreshMySavings.setOnClickListener {
            viewModel.load(natilleraId)
        }

        viewModel = ViewModelProvider(
            this,
            MySavingsViewModelFactory(MySavingsRepository())
        )[MySavingsViewModel::class.java]

        observeState()
        viewModel.load(natilleraId)
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state -> render(state) }
            }
        }
    }

    private fun render(state: MySavingsUiState) {
        binding.progressMySavings.visibility =
            if (state.isLoading) View.VISIBLE else View.GONE
        binding.btnRefreshMySavings.isEnabled = !state.isLoading
        binding.btnRefreshMySavings.text =
            if (state.isLoading) "Consultando..." else "Actualizar información"

        if (state.message.isNullOrBlank()) {
            binding.tvMySavingsMessage.visibility = View.GONE
        } else {
            binding.tvMySavingsMessage.visibility = View.VISIBLE
            binding.tvMySavingsMessage.text = state.message
            binding.tvMySavingsMessage.setTextColor(
                getColor(if (state.isError) R.color.fn_error else R.color.fn_teal_dark)
            )
        }

        state.snapshot?.let(::renderSnapshot)
    }

    private fun renderSnapshot(snapshot: MySavingsSnapshot) {
        binding.tvVisibleSavingsTotal.text = formatCOP(snapshot.visibleTotal)

        binding.cardOwnSavings.visibility =
            if (snapshot.canViewOwnSavings) View.VISIBLE else View.GONE
        binding.cardMinorSavings.visibility =
            if (snapshot.canViewMinorSavings) View.VISIBLE else View.GONE

        if (snapshot.canViewOwnSavings) {
            binding.tvOwnSavingsTotal.text = formatCOP(snapshot.ownTotal)
            renderMovements(
                container = binding.llOwnSavingsMovements,
                movements = snapshot.ownMovements,
                emptyMessage = "Todavía no tienes aportes de ahorro registrados."
            )
        }

        if (snapshot.canViewMinorSavings) {
            binding.tvMinorSavingsTotal.text = formatCOP(snapshot.minorTotal)
            renderMovements(
                container = binding.llMinorSavingsMovements,
                movements = snapshot.minorMovements,
                emptyMessage = "Todavía no hay aportes registrados para tus menores a cargo."
            )
        }
    }

    private fun renderMovements(
        container: LinearLayout,
        movements: List<SavingsMovement>,
        emptyMessage: String
    ) {
        container.removeAllViews()

        if (movements.isEmpty()) {
            container.addView(TextView(this).apply {
                text = emptyMessage
                textSize = 13f
                setTextColor(getColor(R.color.fn_text_secondary))
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(10), dp(4), dp(10))
            })
            return
        }

        movements.forEach { movement ->
            container.addView(createMovementCard(movement))
        }
    }

    private fun createMovementCard(movement: SavingsMovement): MaterialCardView {
        val card = MaterialCardView(this).apply {
            radius = dp(14).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(getColor(R.color.fn_background))
            strokeWidth = dp(1)
            setStrokeColor(getColor(R.color.fn_border))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(8)
            }
        }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(13), dp(12), dp(13), dp(12))
        }

        column.addView(TextView(this).apply {
            text = formatCOP(movement.monto)
            textSize = 17f
            setTextColor(getColor(R.color.fn_teal_dark))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        val dateText = if (movement.fechaMovimientoMillis > 0L) {
            dateFormat.format(Date(movement.fechaMovimientoMillis))
        } else {
            "Fecha no disponible"
        }
        column.addView(detailText(dateText))

        val methodText = methodLabel(movement.medio)
        val referenceText = movement.referencia.takeIf { it.isNotBlank() }
        val details = buildList {
            add("Medio: $methodText")
            if (referenceText != null) add("Referencia: $referenceText")
        }.joinToString(" · ")
        column.addView(detailText(details))

        if (movement.titularTipo == "MENOR" && movement.titularNombre.isNotBlank()) {
            column.addView(detailText("Titular: ${movement.titularNombre}"))
        }
        if (movement.nota.isNotBlank()) {
            column.addView(detailText("Nota: ${movement.nota}"))
        }

        card.addView(column)
        return card
    }

    private fun detailText(value: String): TextView = TextView(this).apply {
        text = value
        textSize = 12f
        setTextColor(getColor(R.color.fn_text_secondary))
        setPadding(0, dp(4), 0, 0)
    }

    private fun methodLabel(value: String): String = when (value) {
        "EFECTIVO" -> "Efectivo"
        "TRANSFERENCIA" -> "Transferencia"
        "CONSIGNACION" -> "Consignación"
        "OTRO" -> "Otro"
        else -> value.ifBlank { "No especificado" }
    }

    private fun formatCOP(amount: Long): String = currencyFormat.format(amount)

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_NATILLERA = "com.faminati.app.MY_SAVINGS_NATILLERA"
        const val EXTRA_ROLE = "com.faminati.app.MY_SAVINGS_ROLE"
    }
}
