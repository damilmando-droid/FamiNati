
package com.faminati.app

import android.graphics.Rect
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.faminati.app.data.remote.CashboxRepository
import com.faminati.app.data.remote.CashboxReconciliationRepository
import com.faminati.app.databinding.ActivityCashboxBinding
import com.faminati.app.databinding.DialogRegisterCashMovementBinding
import com.faminati.app.feature.cashbox.CashMovement
import com.faminati.app.feature.cashbox.CashboxUiState
import com.faminati.app.feature.cashbox.CashboxViewModel
import com.faminati.app.feature.cashbox.CashboxViewModelFactory
import com.faminati.app.ui.SystemBarInsets
import com.faminati.app.ui.dialog.DialogForm
import com.faminati.app.ui.dialog.FamiNatiDialogs
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Libro de caja: lectura autorizada y registro manual exclusivo
 * del administrador.
 *
 * La conciliación es una consulta independiente de solo lectura.
 */
class CashboxActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCashboxBinding
    private lateinit var viewModel: CashboxViewModel
    private lateinit var natilleraId: String

    private lateinit var reconciliationRepository:
            CashboxReconciliationRepository

    private var isAdmin = false
    private var isReconciling = false
    private var lastToastedMessage: String? = null

    private data class Option(
        val key: String,
        val label: String
    )

    private val methods = listOf(
        Option(CashMovement.METHOD_CASH, "Efectivo"),
        Option(CashMovement.METHOD_TRANSFER, "Transferencia"),
        Option(CashMovement.METHOD_DEPOSIT, "Consignación"),
        Option(CashMovement.METHOD_OTHER, "Otro")
    )

    private val incomeCategories = listOf(
        Option(
            CashMovement.CATEGORY_OTHER_INCOME,
            "Otro ingreso"
        )
    )

    private val expenseCategories = listOf(
        Option(
            CashMovement.CATEGORY_ADMIN_EXPENSE,
            "Gasto administrativo"
        ),
        Option(
            CashMovement.CATEGORY_OTHER_EXPENSE,
            "Otro egreso"
        )
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityCashboxBinding.inflate(layoutInflater)
        setContentView(binding.root)

        SystemBarInsets.apply(
            root = binding.root,
            window = window
        )

        natilleraId = intent
            .getStringExtra(EXTRA_NATILLERA)
            .orEmpty()

        val role = intent
            .getStringExtra(EXTRA_ROLE)
            .orEmpty()

        isAdmin = role == "ADMIN"

        if (role !in setOf("ADMIN", "ASOCIADO") ||
            natilleraId.isBlank()
        ) {
            finish()
            return
        }

        binding.tvCashboxTitle.text = "Caja"

        binding.tvCashboxDescription.text =
            if (isAdmin) {
                "Entradas y salidas registradas, incluidos desembolsos y pagos de préstamos."
            } else {
                "Consulta de solo lectura habilitada por el administrador."
            }

        binding.btnBack.setOnClickListener {
            finish()
        }

        binding.btnCreateMovement.visibility =
            if (isAdmin) View.VISIBLE else View.GONE

        binding.btnCreateMovement.setOnClickListener {
            showCreateMovementDialog()
        }

        // La conciliación solo está disponible para administradores.
        binding.btnReconcileCashbox.visibility =
            if (isAdmin) View.VISIBLE else View.GONE

        reconciliationRepository =
            CashboxReconciliationRepository()

        binding.btnReconcileCashbox.setOnClickListener {
            showReadOnlyReconciliation()
        }

        viewModel = ViewModelProvider(
            this,
            CashboxViewModelFactory(CashboxRepository())
        )[CashboxViewModel::class.java]

        observeState()
        viewModel.loadMovements(natilleraId)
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

    private fun render(state: CashboxUiState) {
        binding.progressCashbox.visibility =
            if (state.isLoading || state.isSubmitting) {
                View.VISIBLE
            } else {
                View.GONE
            }

        binding.btnCreateMovement.isEnabled =
            isAdmin && !state.isSubmitting

        binding.btnCreateMovement.text =
            if (state.isSubmitting) {
                "Guardando movimiento…"
            } else {
                "+ Registrar movimiento manual"
            }

        if (state.message.isNullOrBlank()) {
            binding.tvCashboxMessage.visibility = View.GONE
            lastToastedMessage = null
        } else {
            binding.tvCashboxMessage.visibility = View.VISIBLE
            binding.tvCashboxMessage.text = state.message

            binding.tvCashboxMessage.setTextColor(
                getColor(
                    if (state.isError) {
                        R.color.fn_error
                    } else {
                        R.color.fn_teal_dark
                    }
                )
            )

            if (lastToastedMessage != state.message) {
                Toast.makeText(
                    this,
                    state.message,
                    Toast.LENGTH_LONG
                ).show()

                lastToastedMessage = state.message
            }
        }

        renderSummary(state.movements)
        renderMovements(state.movements)
    }

    /**
     * Consulta el informe preliminar sin escribir en Firestore.
     */
    private fun showReadOnlyReconciliation() {
        if (!isAdmin || isReconciling) return

        isReconciling = true
        binding.btnReconcileCashbox.isEnabled = false
        binding.btnReconcileCashbox.text = "Consultando conciliación…"

        reconciliationRepository.generateReport(natilleraId) { result ->

            if (isFinishing || isDestroyed) {
                return@generateReport
            }

            isReconciling = false
            binding.btnReconcileCashbox.isEnabled = true
            binding.btnReconcileCashbox.text =
                "Consultar conciliación (solo lectura)"

            result.fold(
                onSuccess = { report ->

                    val currency: (Long) -> String = { amount ->
                        NumberFormat.getCurrencyInstance(
                            Locale("es", "CO")
                        ).format(amount)
                    }

                    val message = buildString {
                        appendLine("INFORME DE CONCILIACIÓN")
                        appendLine()

                        appendLine(
                            "Movimientos de caja: ${report.totalMovimientos}"
                        )
                        appendLine(
                            "Total ingresos: ${currency(report.totalIngresos)}"
                        )
                        appendLine(
                            "Total egresos: ${currency(report.totalEgresos)}"
                        )
                        appendLine(
                            "Saldo contable: ${currency(report.saldoContable)}"
                        )

                        appendLine()
                        appendLine("VERIFICACIÓN DE ORIGEN")

                        appendLine(
                            "Orígenes verificados: ${report.origenesVerificados}"
                        )
                        appendLine(
                            "Movimientos sin origen: ${report.movimientosSinOrigen}"
                        )
                        appendLine(
                            "Orígenes sin movimiento de caja: " +
                                    report.origenesSinMovimientoCaja
                        )
                        appendLine(
                            "Inconsistencias detectadas: " +
                                    report.inconsistenciasDeOrigen
                        )

                        appendLine()
                        appendLine("CALIDAD DE LOS REGISTROS")

                        appendLine(
                            "Movimientos sin clasificar: " +
                                    report.movimientosSinClasificar
                        )
                        appendLine(
                            "Montos ausentes o inválidos: " +
                                    report.movimientosConMontoInvalido
                        )

                        if (report.observaciones.isNotEmpty()) {
                            appendLine()
                            appendLine("OBSERVACIONES")

                            report.observaciones.forEachIndexed {
                                    index, observation ->
                                appendLine("${index + 1}. $observation")
                            }
                        }

                        appendLine()
                        appendLine(
                            "Este informe compara los registros que se " +
                                    "pudieron consultar. No certifica el efectivo " +
                                    "físico disponible ni sustituye una revisión " +
                                    "contable de los registros históricos."
                        )
                    }

                    // El informe puede ser largo: se muestra en un área que se desplaza.
                    val reportForm = DialogForm(this)
                    reportForm.note(message.toString(), 14f, 0)
                    FamiNatiDialogs.custom(
                        activity = this,
                        title = "Conciliación de caja",
                        content = reportForm.root,
                        buttonText = "Cerrar",
                        eyebrow = "REVISIÓN",
                        mark = "≡"
                    )
                },

                onFailure = { error ->
                    Toast.makeText(
                        this,
                        "No se pudo consultar la conciliación: " +
                                (
                                        error.localizedMessage
                                            ?: "Error de lectura"
                                        ),
                        Toast.LENGTH_LONG
                    ).show()
                }
            )
        }
    }

    /**
     * Resume el libro de caja sin crear ni esperar un saldo inicial manual.
     * Los ahorros recibidos son un subconjunto de los ingresos totales.
     */
    private fun renderSummary(movements: List<CashMovement>) {
        val hasLegacyOpeningBalance = movements.any {
            it.fuente == CashMovement.SOURCE_MANUAL &&
                it.categoria == CashMovement.CATEGORY_OPENING_BALANCE
        }

        // Los saldos iniciales manuales antiguos se muestran en el historial,
        // pero se excluyen de la disponibilidad actual de caja.
        val validMovements = movements.filterNot {
            it.fuente == CashMovement.SOURCE_MANUAL &&
                it.categoria == CashMovement.CATEGORY_OPENING_BALANCE
        }

        val savingsReceived = validMovements
            .asSequence()
            .filter {
                it.tipo == CashMovement.TYPE_INCOME &&
                    it.fuente in setOf(
                        CashMovement.SOURCE_ASSOCIATE_SAVINGS,
                        CashMovement.SOURCE_MINOR_SAVINGS
                    )
            }
            .sumOf { it.monto }

        val income = validMovements
            .asSequence()
            .filter { it.tipo == CashMovement.TYPE_INCOME }
            .sumOf { it.monto }

        val expenses = validMovements
            .asSequence()
            .filter { it.tipo == CashMovement.TYPE_EXPENSE }
            .sumOf { it.monto }

        val balance = income - expenses

        // El layout conserva tvOpeningBalance por compatibilidad del ViewBinding,
        // pero visualmente representa ahora los ahorros efectivamente recibidos.
        binding.tvOpeningBalance.text = formatCOP(savingsReceived)
        binding.tvTotalIncome.text = formatCOP(income)
        binding.tvTotalExpense.text = formatCOP(expenses)
        binding.tvCashBalance.text = formatCOP(balance)

        val warnings = mutableListOf<String>()

        if (hasLegacyOpeningBalance) {
            warnings +=
                "Se encontró un saldo inicial manual antiguo. Se excluye del saldo actual; consulta la conciliación para revisarlo."
        }

        if (balance < 0L) {
            warnings +=
                "Los egresos registrados superan los ingresos. Revisa los movimientos antes de autorizar nuevos desembolsos."
        }

        if (warnings.isEmpty()) {
            binding.tvCashboxWarning.visibility = View.GONE
        } else {
            binding.tvCashboxWarning.visibility = View.VISIBLE
            binding.tvCashboxWarning.text = warnings.joinToString("\n\n")
        }
    }

    private fun renderMovements(
        movements: List<CashMovement>
    ) {
        binding.llCashMovements.removeAllViews()

        if (movements.isEmpty()) {
            binding.llCashMovements.addView(
                TextView(this).apply {
                    text = if (isAdmin) {
                        "Todavía no hay movimientos. La caja comienza en cero y aumenta con los recaudos e ingresos reales."
                    } else {
                        "No hay movimientos disponibles para consultar."
                    }

                    textSize = 13f
                    gravity = Gravity.CENTER

                    setTextColor(
                        getColor(R.color.fn_text_secondary)
                    )

                    setPadding(
                        dp(18),
                        dp(24),
                        dp(18),
                        dp(24)
                    )
                }
            )

            return
        }

        movements.forEach { movement ->
            addMovementCard(movement)
        }
    }

    private fun addMovementCard(
        movement: CashMovement
    ) {
        val card = MaterialCardView(this).apply {
            radius = dp(17).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)

            setStrokeColor(
                getColor(R.color.fn_border)
            )

            setCardBackgroundColor(
                getColor(R.color.white)
            )

            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL

            setPadding(
                dp(14),
                dp(13),
                dp(14),
                dp(13)
            )
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val labelColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL

            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }

        labelColumn.addView(
            TextView(this).apply {
                text = movement.concepto
                textSize = 15f

                setTextColor(
                    getColor(R.color.fn_navy)
                )

                setTypeface(
                    null,
                    android.graphics.Typeface.BOLD
                )
            }
        )

        labelColumn.addView(
            TextView(this).apply {
                text =
                    "${typeLabel(movement.tipo)} · " +
                            categoryLabel(movement.categoria)

                textSize = 11.5f

                setTextColor(
                    getColor(R.color.fn_text_secondary)
                )

                setPadding(0, dp(4), 0, 0)
            }
        )

        header.addView(labelColumn)

        header.addView(
            TextView(this).apply {
                val sign =
                    if (movement.tipo == CashMovement.TYPE_INCOME) {
                        "+"
                    } else {
                        "−"
                    }

                text = "$sign${formatCOP(movement.monto)}"
                textSize = 15f

                setTypeface(
                    null,
                    android.graphics.Typeface.BOLD
                )

                setTextColor(
                    getColor(
                        if (movement.tipo == CashMovement.TYPE_INCOME) {
                            R.color.fn_teal_dark
                        } else {
                            R.color.fn_navy
                        }
                    )
                )

                gravity = Gravity.END
            }
        )

        content.addView(header)

        addDetail(
            content,
            "Fecha",
            formatDate(movement.fechaMovimientoMillis)
        )

        addDetail(
            content,
            "Medio",
            methodLabel(movement.medio)
        )

        if (movement.referencia.isNotBlank()) {
            addDetail(
                content,
                "Referencia",
                movement.referencia
            )
        }

        if (movement.responsableNombre.isNotBlank()) {
            addDetail(
                content,
                "Asociado",
                movement.responsableNombre
            )
        }

        if (movement.nota.isNotBlank()) {
            addDetail(
                content,
                "Nota",
                movement.nota
            )
        }

        if (movement.fuente != CashMovement.SOURCE_MANUAL) {
            addDetail(
                content,
                "Origen",
                sourceLabel(movement.fuente)
            )
        }

        card.addView(content)
        binding.llCashMovements.addView(card)
    }

    private fun addDetail(
        container: LinearLayout,
        label: String,
        value: String
    ) {
        container.addView(
            TextView(this).apply {
                text = "$label: $value"
                textSize = 12f

                setTextColor(
                    getColor(R.color.fn_text_secondary)
                )

                setPadding(0, dp(6), 0, 0)
            }
        )
    }

    /**
     * Formulario original para el registro manual.
     * Se mantiene independiente de la conciliación.
     */
    private fun showCreateMovementDialog() {
        if (!isAdmin) return

        val form =
            DialogRegisterCashMovementBinding.inflate(layoutInflater)

        form.spMethod.adapter =
            createSpinnerAdapter(methods)

        fun updateCategories(type: String) {
            val options =
                if (type == CashMovement.TYPE_INCOME) {
                    incomeCategories
                } else {
                    expenseCategories
                }

            form.spCategory.adapter =
                createSpinnerAdapter(options)

            form.tilAmount.error = null
        }

        updateCategories(CashMovement.TYPE_INCOME)

        form.rgMovementType.setOnCheckedChangeListener {
                _, checkedId ->

            updateCategories(
                if (checkedId == form.rbExpense.id) {
                    CashMovement.TYPE_EXPENSE
                } else {
                    CashMovement.TYPE_INCOME
                }
            )
        }

        FamiNatiDialogs.custom(
            activity = this,
            title = "Registrar movimiento de caja",
            message = "Registra únicamente movimientos reales. Para corregir un error, crea un movimiento compensatorio con una nota explicativa.",
            content = form.root,
            buttonText = "Revisar y guardar",
            cancelText = "Cancelar",
            kind = FamiNatiDialogs.Kind.CONFIRMATION,
            onConfirm = { formDialog ->

                Toast.makeText(
                    this,
                    "Validando el movimiento…",
                    Toast.LENGTH_SHORT
                ).show()

                form.tilAmount.error = null
                form.tilConcept.error = null
                form.tilReference.error = null
                form.tilNote.error = null

                val type =
                    if (
                        form.rgMovementType.checkedRadioButtonId ==
                        form.rbExpense.id
                    ) {
                        CashMovement.TYPE_EXPENSE
                    } else {
                        CashMovement.TYPE_INCOME
                    }

                val amount = form.etAmount.text
                    ?.toString()
                    ?.trim()
                    ?.toLongOrNull()

                val concept = form.etConcept.text
                    ?.toString()
                    ?.trim()
                    .orEmpty()

                val reference = form.etReference.text
                    ?.toString()
                    ?.trim()
                    .orEmpty()

                val note = form.etNote.text
                    ?.toString()
                    ?.trim()
                    .orEmpty()

                val category =
                    (
                            if (type == CashMovement.TYPE_INCOME) {
                                incomeCategories
                            } else {
                                expenseCategories
                            }
                            ).getOrNull(
                            form.spCategory.selectedItemPosition
                        )?.key.orEmpty()

                val method = methods.getOrNull(
                    form.spMethod.selectedItemPosition
                )?.key.orEmpty()

                if (amount == null ||
                    amount !in 1L..1_000_000_000L
                ) {
                    form.tilAmount.error =
                        "Escribe un valor mayor que cero y hasta $1.000.000.000 COP."

                    revealFormField(form.root, form.etAmount)

                    Toast.makeText(
                        this,
                        "Revisa el valor del movimiento.",
                        Toast.LENGTH_SHORT
                    ).show()

                    return@custom
                }

                if (concept.length !in 3..120) {
                    form.tilConcept.error =
                        "El concepto debe tener entre 3 y 120 caracteres."

                    revealFormField(form.root, form.etConcept)

                    Toast.makeText(
                        this,
                        "Escribe un concepto para el movimiento.",
                        Toast.LENGTH_SHORT
                    ).show()

                    return@custom
                }

                if (reference.length > 100) {
                    form.tilReference.error =
                        "La referencia admite hasta 100 caracteres."

                    revealFormField(form.root, form.etReference)
                    return@custom
                }

                if (note.length > 300) {
                    form.tilNote.error =
                        "La nota admite hasta 300 caracteres."

                    revealFormField(form.root, form.etNote)
                    return@custom
                }

                if (category.isBlank() || method.isBlank()) {
                    Toast.makeText(
                        this,
                        "Selecciona categoría y medio.",
                        Toast.LENGTH_SHORT
                    ).show()

                    return@custom
                }

                val confirmMessage = buildString {
                    append("¿Confirmas este movimiento?\n\n")
                    append("Tipo: ${typeLabel(type)}\n")
                    append("Concepto: $concept\n")
                    append("Valor: ${formatCOP(amount)}\n")
                    append("Medio: ${methodLabel(method)}")

                }

                FamiNatiDialogs.confirm(
                    activity = this,
                    title = "Confirmar movimiento",
                    message = confirmMessage,
                    confirmText = "Guardar movimiento",
                    cancelText = "Volver",
                    kind = FamiNatiDialogs.Kind.CONFIRMATION
                ) {
                    formDialog.dismiss()

                    viewModel.createManualMovement(
                        natilleraId = natilleraId,
                        tipo = type,
                        categoria = category,
                        concepto = concept,
                        monto = amount,
                        medio = method,
                        referencia = reference,
                        nota = note
                    )
                }
            }
        )
    }

    /**
     * Desplaza el formulario hasta el campo que contiene un error.
     */
    private fun revealFormField(
        container: android.widget.ScrollView,
        field: View
    ) {
        field.requestFocus()

        container.post {
            val rect = Rect(
                0,
                0,
                field.width,
                field.height
            )

            container.offsetDescendantRectToMyCoords(
                field,
                rect
            )

            container.smoothScrollTo(
                0,
                rect.top.coerceAtLeast(0)
            )
        }
    }

    private fun createSpinnerAdapter(
        options: List<Option>
    ): ArrayAdapter<String> =
        ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            options.map { it.label }
        ).also {
            it.setDropDownViewResource(
                android.R.layout.simple_spinner_dropdown_item
            )
        }

    private fun typeLabel(type: String): String =
        when (type) {
            CashMovement.TYPE_INCOME -> "Ingreso"
            CashMovement.TYPE_EXPENSE -> "Egreso"
            else -> type
        }

    private fun categoryLabel(category: String): String =
        when (category) {
            CashMovement.CATEGORY_OPENING_BALANCE ->
                "Saldo inicial heredado"

            CashMovement.CATEGORY_OTHER_INCOME ->
                "Otro ingreso"

            CashMovement.CATEGORY_ADMIN_EXPENSE ->
                "Gasto administrativo"

            CashMovement.CATEGORY_OTHER_EXPENSE ->
                "Otro egreso"

            CashMovement.CATEGORY_LOAN_DISBURSEMENT ->
                "Desembolso de préstamo"

            CashMovement.CATEGORY_LOAN_PAYMENT ->
                "Pago de préstamo"

            CashMovement.CATEGORY_ACTIVITY_PROFIT ->
                "Ganancia de actividad"

            CashMovement.CATEGORY_ACTIVITY_LOSS ->
                "Pérdida de actividad"

            else -> category
                .replace('_', ' ')
                .lowercase()
                .replaceFirstChar { it.uppercase() }
        }

    private fun methodLabel(method: String): String =
        when (method) {
            CashMovement.METHOD_CASH -> "Efectivo"
            CashMovement.METHOD_TRANSFER -> "Transferencia"
            CashMovement.METHOD_DEPOSIT -> "Consignación"
            CashMovement.METHOD_OTHER -> "Otro"

            CashMovement.METHOD_NOT_SPECIFIED ->
                "No especificado en el registro original"

            else -> method.ifBlank {
                "No especificado"
            }
        }

    private fun sourceLabel(source: String): String =
        when (source) {
            CashMovement.SOURCE_LOAN_DISBURSEMENT ->
                "Automático · desembolso"

            CashMovement.SOURCE_LOAN_PAYMENT ->
                "Automático · pago recibido"

            CashMovement.SOURCE_ACTIVITY ->
                "Actividad de natillera"

            else -> source
        }
    private fun formatCOP(amount: Long): String =
        NumberFormat
            .getCurrencyInstance(Locale("es", "CO"))
            .format(amount)

    private fun formatDate(millis: Long): String {
        if (millis <= 0L) return "Fecha pendiente"

        return SimpleDateFormat(
            "dd/MM/yyyy HH:mm",
            Locale("es", "CO")
        ).format(Date(millis))
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_NATILLERA =
            "com.faminati.app.CASHBOX_NATILLERA"

        const val EXTRA_ROLE =
            "com.faminati.app.CASHBOX_ROLE"
    }
}
