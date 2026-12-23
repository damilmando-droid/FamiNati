package com.faminati.app

import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.faminati.app.data.remote.ActivitiesRepository
import com.faminati.app.data.remote.TicketSalesRepository
import com.faminati.app.databinding.ActivityActivitiesBinding
import com.faminati.app.ui.SystemBarInsets
import com.faminati.app.ui.dialog.DialogForm
import com.faminati.app.ui.dialog.FamiNatiDialogs
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Pantalla de actividades económicas y sus resultados netos. */
class ActivitiesActivity : AppCompatActivity() {

    private lateinit var binding: ActivityActivitiesBinding
    private lateinit var repository: ActivitiesRepository
    private lateinit var natilleraId: String

    private var isAdmin = false
    private var canViewResults = true
    private var isSubmitting = false

    private val currencyFormat = NumberFormat.getCurrencyInstance(Locale("es", "CO")).apply {
        maximumFractionDigits = 0
    }
    private val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("es", "CO"))

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityActivitiesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        SystemBarInsets.apply(root = binding.root, window = window)

        natilleraId = intent.getStringExtra(EXTRA_NATILLERA).orEmpty()
        val role = intent.getStringExtra(EXTRA_ROLE).orEmpty()
        isAdmin = role == "ADMIN"
        canViewResults = isAdmin || intent.getBooleanExtra(EXTRA_CAN_VIEW_RESULTS, false)

        if (natilleraId.isBlank() || role !in setOf("ADMIN", "ASOCIADO")) {
            Toast.makeText(this, "No se encontró el perfil o la natillera.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        repository = ActivitiesRepository()
        binding.tvActivitiesTitle.text = "Actividades"
        binding.btnBackActivities.setOnClickListener { finish() }
        binding.btnCreateActivity.visibility = if (isAdmin) View.VISIBLE else View.GONE
        binding.btnCreateActivity.setOnClickListener { showCreateActivityDialog() }
        // El mismo botón sirve a los dos perfiles: el administrador gestiona las ventas de boletas
        // y el asociado consulta las boletas que le asignaron (solo se muestra si tiene boletas).
        binding.btnTicketSales.visibility = if (isAdmin) View.VISIBLE else View.GONE
        binding.btnTicketSales.setOnClickListener {
            if (isAdmin) {
                startActivity(android.content.Intent(this, TicketSalesActivity::class.java).apply {
                    putExtra(TicketSalesActivity.EXTRA_NATILLERA, natilleraId)
                    putExtra(TicketSalesActivity.EXTRA_ROLE, role)
                })
            } else {
                startActivity(android.content.Intent(this, MyTicketsActivity::class.java).apply {
                    putExtra(MyTicketsActivity.EXTRA_NATILLERA, natilleraId)
                })
            }
        }
        binding.cardActivitiesSummary.visibility = if (canViewResults) View.VISIBLE else View.GONE
        if (!canViewResults) {
            binding.tvActivitiesSummaryDetail.text = "Resultados financieros no habilitados para este perfil."
        }
        loadActivities()
    }

    override fun onResume() {
        super.onResume()
        // Las boletas pueden asignarse o cobrarse en cualquier momento: se consulta al volver.
        if (::repository.isInitialized && !isAdmin) refreshMyTicketsButton()
    }

    /**
     * Muestra el botón "Mis boletas" al asociado solo si tiene boletas asignadas en alguna venta
     * de boletas existente. Si la consulta falla (por ejemplo, falta el índice de Firebase) el
     * botón se muestra igualmente para que, al abrirlo, se vea el motivo del error.
     */
    private fun refreshMyTicketsButton() {
        TicketSalesRepository().loadMyTickets(natilleraId) { result ->
            if (isFinishing || isDestroyed) return@loadMyTickets
            result.fold(
                { groups ->
                    if (groups.isEmpty()) {
                        binding.btnTicketSales.visibility = View.GONE
                    } else {
                        val pending = groups.sumOf { it.pendingCount }
                        binding.btnTicketSales.text =
                            if (pending > 0) "🎟 Mis boletas · $pending por pagar" else "🎟 Mis boletas"
                        binding.btnTicketSales.visibility = View.VISIBLE
                    }
                    Unit
                },
                {
                    binding.btnTicketSales.text = "🎟 Mis boletas"
                    binding.btnTicketSales.visibility = View.VISIBLE
                }
            )
        }
    }

    /** Obtiene los registros desde Firestore y muestra los resultados acumulados. */
    private fun loadActivities() {
        binding.progressActivities.visibility = View.VISIBLE
        binding.tvActivitiesMessage.visibility = View.GONE
        repository.loadActivities(natilleraId) { result ->
            if (isFinishing || isDestroyed) return@loadActivities
            binding.progressActivities.visibility = View.GONE
            result.fold(
                onSuccess = { records -> renderActivities(records) },
                onFailure = { error ->
                    showMessage(error.message ?: "No se pudieron cargar las actividades.", true)
                }
            )
        }
    }

    /** Dibuja tarjetas de actividad sin modificar registros financieros anteriores. */
    private fun renderActivities(records: List<ActivitiesRepository.ActivityRecord>) {
        binding.activitiesListContainer.removeAllViews()
        if (canViewResults) {
            val total = records.sumOf { it.resultadoNeto ?: 0L }
            binding.tvActivitiesTotal.text = currencyFormat.format(total)
            binding.tvActivitiesTotal.setTextColor(
                getColor(if (total >= 0L) R.color.fn_teal_dark else R.color.fn_error)
            )
            binding.tvActivitiesSummaryDetail.text =
                "${records.size} actividades · resultados netos registrados"
        }

        if (records.isEmpty()) {
            showMessage("Todavía no hay actividades registradas.", false)
            return
        }

        records.forEach { record ->
            binding.activitiesListContainer.addView(createActivityCard(record))
        }
    }

    /** Crea una tarjeta visual para una actividad. */
    private fun createActivityCard(record: ActivitiesRepository.ActivityRecord): View {
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            cardElevation = dp(1).toFloat()
            setCardBackgroundColor(getColor(R.color.white))
            strokeWidth = dp(1)
            setStrokeColor(getColor(R.color.fn_border))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
        }
        content.addView(TextView(this).apply {
            text = record.nombre
            setTextColor(getColor(R.color.fn_navy))
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        if (record.fechaMillis > 0L) {
            content.addView(TextView(this).apply {
                text = dateFormat.format(Date(record.fechaMillis))
                setTextColor(getColor(R.color.fn_text_secondary))
                textSize = 12f
                setPadding(0, dp(3), 0, dp(8))
            })
        }
        if (record.descripcion.isNotBlank()) {
            content.addView(TextView(this).apply {
                text = record.descripcion
                setTextColor(getColor(R.color.fn_text))
                textSize = 13f
                setPadding(0, 0, 0, dp(8))
            })
        }
        if (canViewResults) {
            content.addView(TextView(this).apply {
                text = "Ingresos: ${currencyFormat.format(record.ingresos ?: 0L)}"
                setTextColor(getColor(R.color.fn_text_secondary))
                textSize = 13f
            })
            content.addView(TextView(this).apply {
                text = "Gastos: ${currencyFormat.format(record.gastos ?: 0L)}"
                setTextColor(getColor(R.color.fn_text_secondary))
                textSize = 13f
                setPadding(0, dp(2), 0, dp(5))
            })
            content.addView(TextView(this).apply {
                val net = record.resultadoNeto ?: 0L
                text = "Resultado neto: ${currencyFormat.format(net)}"
                setTextColor(getColor(if (net >= 0L) R.color.fn_teal_dark else R.color.fn_error))
                textSize = 16f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
        }
        if (isAdmin) {
            val deleteButton = MaterialButton(this).apply {
                text = "Eliminar actividad"
                icon = androidx.appcompat.content.res.AppCompatResources.getDrawable(this@ActivitiesActivity, android.R.drawable.ic_menu_delete)
                setTextColor(getColor(R.color.fn_danger))
                strokeColor = android.content.res.ColorStateList.valueOf(getColor(R.color.fn_danger))
                strokeWidth = dp(1)
                backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.white))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
                setOnClickListener { confirmDeleteActivity(record) }
            }
            content.addView(deleteButton)
        }
        card.addView(content)
        return card
    }

    /** Confirma la eliminación; si la actividad movió caja, se registra el reverso de su resultado. */
    private fun confirmDeleteActivity(record: ActivitiesRepository.ActivityRecord) {
        // Las actividades de venta de boletas se eliminan junto con su venta.
        val saleId = record.ventaBoletasId
        if (saleId != null) {
            confirmDeleteTicketSaleActivity(record, saleId)
            return
        }
        FamiNatiDialogs.confirm(
            activity = this,
            title = "Eliminar actividad",
            message = "¿Deseas eliminar \"${record.nombre}\"? Si la actividad movió dinero en caja " +
                "(resultado neto: ${currencyFormat.format(record.resultadoNeto ?: 0L)}), se registrará en caja " +
                "un movimiento que lo revierte. Esta acción no se puede deshacer.",
            confirmText = "Eliminar",
            kind = FamiNatiDialogs.Kind.WARNING,
            onConfirm = {
                repository.deleteActivity(natilleraId, record.id) { result ->
                    if (isFinishing || isDestroyed) return@deleteActivity
                    result.fold(
                        {
                            Toast.makeText(this, "Actividad eliminada.", Toast.LENGTH_SHORT).show()
                            loadActivities()
                        },
                        { error -> showMessage(error.message ?: "No se pudo eliminar la actividad.", true) }
                    )
                }
            }
        )
    }

    /**
     * Elimina una actividad de venta de boletas: revierte en caja su resultado neto (egreso si
     * dejó ganancia, ingreso si dejó pérdida) y borra la venta con sus boletas, pagos, actividad y resultado.
     */
    private fun confirmDeleteTicketSaleActivity(record: ActivitiesRepository.ActivityRecord, saleId: String) {
        // Efecto neto de la actividad en caja (ingresos - gastos): es lo que se revierte.
        val netEffect = record.resultadoNeto ?: 0L
        val cashNote = when {
            netEffect > 0L -> " Se registrará en caja un egreso de ${currencyFormat.format(netEffect)} para restar el resultado neto de la actividad."
            netEffect < 0L -> " Se registrará en caja un ingreso de ${currencyFormat.format(-netEffect)} para reponer la pérdida de la actividad."
            else -> " El resultado neto es cero: no se modifica la caja."
        }
        val message = "Se eliminarán \"${record.nombre}\" con su venta, boletas y pagos.$cashNote Esta acción no se puede deshacer."

        // Elimina la venta y la actividad usando el medio elegido para el movimiento de caja.
        fun deleteWith(methodCode: String) {
            TicketSalesRepository().deleteSale(natilleraId, saleId, methodCode) { result ->
                if (isFinishing || isDestroyed) return@deleteSale
                result.fold(
                    { returned ->
                        Toast.makeText(
                            this,
                            when {
                                returned > 0L -> "Actividad eliminada. Restado de caja: ${currencyFormat.format(returned)}"
                                returned < 0L -> "Actividad eliminada. Repuesto en caja: ${currencyFormat.format(-returned)}"
                                else -> "Actividad eliminada."
                            },
                            Toast.LENGTH_LONG
                        ).show()
                        loadActivities()
                    },
                    { error -> showMessage(error.message ?: "No se pudo eliminar la actividad.", true) }
                )
            }
        }

        if (netEffect != 0L) {
            // Habrá un movimiento en caja: se pide el medio con el que se registra.
            val form = DialogForm(this)
            val method = form.paymentMethod("Medio del movimiento en caja")
            FamiNatiDialogs.custom(
                activity = this,
                title = "Eliminar actividad de boletas",
                message = message,
                content = form.root,
                buttonText = "Eliminar",
                cancelText = "Cancelar",
                kind = FamiNatiDialogs.Kind.WARNING,
                onConfirm = { dialog ->
                    dialog.dismiss()
                    deleteWith(DialogForm.paymentMethodCode(method.text?.toString()))
                }
            )
        } else {
            FamiNatiDialogs.confirm(
                activity = this,
                title = "Eliminar actividad de boletas",
                message = message,
                confirmText = "Eliminar",
                kind = FamiNatiDialogs.Kind.WARNING,
                onConfirm = { deleteWith("EFECTIVO") }
            )
        }
    }

    /** Presenta el formulario de ingreso y gasto de una actividad. */
    private fun showCreateActivityDialog() {
        if (!isAdmin || isSubmitting) return

        val form = DialogForm(this)
        val nameField = form.field("Nombre de la actividad", InputType.TYPE_CLASS_TEXT)
        val descriptionField = form.field(
            "Descripción (opcional)",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        ).apply { maxLines = 3 }
        val incomeField = form.field("Ingresos recibidos (COP)", InputType.TYPE_CLASS_NUMBER, "0")
        val expenseField = form.field("Gastos de la actividad (COP)", InputType.TYPE_CLASS_NUMBER, "0")
        val methodField = form.paymentMethod("Medio de pago predominante")

        FamiNatiDialogs.custom(
            activity = this,
            title = "Registrar actividad",
            message = "Registra los ingresos y gastos. El resultado neto se aplica a la caja.",
            content = form.root,
            buttonText = "Registrar",
            cancelText = "Cancelar",
            eyebrow = "NUEVA ACTIVIDAD",
            mark = "+",
            onConfirm = { dialog ->
                if (isSubmitting) return@custom
                val name = nameField.text?.toString().orEmpty().trim()
                val description = descriptionField.text?.toString().orEmpty().trim()
                val incomes = incomeField.text?.toString()?.trim()?.toLongOrNull()
                val expenses = expenseField.text?.toString()?.trim()?.toLongOrNull()
                val method = DialogForm.paymentMethodCode(methodField.text?.toString())

                if (name.length !in 3..100) {
                    nameField.error = "Ingresa un nombre de 3 a 100 caracteres."
                    return@custom
                }
                if (incomes == null || expenses == null) {
                    Toast.makeText(this, "Ingresa los ingresos y gastos. Usa 0 cuando corresponda.", Toast.LENGTH_LONG).show()
                    return@custom
                }
                if (description.length > 300) {
                    descriptionField.error = "Máximo 300 caracteres."
                    return@custom
                }

                isSubmitting = true
                val confirmButton = dialog.findViewById<View>(R.id.btnDialogConfirm)
                confirmButton?.isEnabled = false
                binding.btnCreateActivity.isEnabled = false
                binding.btnCreateActivity.text = "Registrando actividad…"
                repository.createActivity(
                    natilleraId = natilleraId,
                    nombreInput = name,
                    descripcionInput = description,
                    ingresos = incomes,
                    gastos = expenses,
                    medio = method
                ) { result ->
                    if (isFinishing || isDestroyed) return@createActivity
                    isSubmitting = false
                    confirmButton?.isEnabled = true
                    binding.btnCreateActivity.isEnabled = true
                    binding.btnCreateActivity.text = "+ Registrar actividad"
                    result.fold(
                        onSuccess = {
                            dialog.dismiss()
                            loadActivities()
                            showMessage("Actividad registrada y resultado aplicado a caja.", false)
                        },
                        onFailure = { error ->
                            showMessage(error.message ?: "No se pudo registrar la actividad.", true)
                        }
                    )
                }
            }
        )
    }

    /** Crea un campo Material reutilizable para el formulario. */
    private fun createInput(parent: LinearLayout, hintText: String, inputType: Int): TextInputEditText {
        val layout = TextInputLayout(this).apply {
            hint = hintText
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        val edit = TextInputEditText(this).apply {
            this.inputType = inputType
            if (inputType == InputType.TYPE_CLASS_NUMBER) setText("0")
        }
        layout.addView(edit)
        parent.addView(layout)
        return edit
    }

    private fun showMessage(message: String, isError: Boolean) {
        binding.tvActivitiesMessage.visibility = View.VISIBLE
        binding.tvActivitiesMessage.text = message
        binding.tvActivitiesMessage.setTextColor(
            getColor(if (isError) R.color.fn_danger else R.color.fn_teal_dark)
        )
        if (!isError) {
            lifecycleScope.launch {
                delay(3500)
                if (binding.tvActivitiesMessage.text == message) {
                    binding.tvActivitiesMessage.visibility = View.GONE
                }
            }
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
    const val EXTRA_NATILLERA = "extra_natillera_id"
    const val EXTRA_ROLE = "extra_role"
    const val EXTRA_CAN_VIEW_RESULTS = "extra_can_view_activity_results"
    }
}
