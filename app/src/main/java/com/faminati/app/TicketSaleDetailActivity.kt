package com.faminati.app

import android.os.Bundle
import android.text.InputType
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.content.res.ColorStateList
import androidx.appcompat.app.AppCompatActivity
import com.faminati.app.data.remote.TicketSalesRepository
import com.faminati.app.databinding.ActivityTicketSaleDetailBinding
import com.faminati.app.ui.SystemBarInsets
import com.faminati.app.ui.dialog.DialogForm
import com.faminati.app.ui.dialog.FamiNatiDialogs
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import java.text.NumberFormat
import java.util.Locale

/** Gestiona asignación, pago y cierre de una venta de boletas. */
class TicketSaleDetailActivity : AppCompatActivity() {
    private lateinit var binding: ActivityTicketSaleDetailBinding
    private lateinit var repository: TicketSalesRepository
    private lateinit var natilleraId: String
    private lateinit var saleId: String
    private var sale: TicketSalesRepository.Sale? = null
    private var associates: List<TicketSalesRepository.Associate> = emptyList()
    private var tickets: List<TicketSalesRepository.Ticket> = emptyList()
    private val selectedTicketIds = mutableSetOf<String>()
    private val currency = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO")).apply { maximumFractionDigits = 0 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTicketSaleDetailBinding.inflate(layoutInflater)
        setContentView(binding.root)
        SystemBarInsets.apply(root = binding.root, window = window)
        natilleraId = intent.getStringExtra(EXTRA_NATILLERA).orEmpty()
        saleId = intent.getStringExtra(EXTRA_SALE_ID).orEmpty()
        if (natilleraId.isBlank() || saleId.isBlank() || intent.getStringExtra(EXTRA_ROLE) != "ADMIN") {
            Toast.makeText(this, "Venta o perfil no válido.", Toast.LENGTH_LONG).show(); finish(); return
        }
        repository = TicketSalesRepository()
        binding.btnBackTicketDetail.setOnClickListener { finish() }
        binding.btnAssignTickets.setOnClickListener { showAssignDialog() }
        binding.btnSelectAllTickets.setOnClickListener { toggleSelectAllPending() }
        binding.btnPaySelectedTickets.setOnClickListener { showPaymentDialog() }
        binding.btnCloseTicketSale.setOnClickListener { showCloseSaleDialog() }
        loadAssociates()
        loadTickets()
    }

    /** Carga la lista de asociados activos para el diálogo de asignación. */
    private fun loadAssociates() {
        repository.loadAssociates(natilleraId) { result ->
            if (isFinishing || isDestroyed) return@loadAssociates
            result.fold({ associates = it }, { showMessage(it.message ?: "No se pudieron cargar asociados.", true) })
        }
    }

    /** Actualiza la venta y sus boletas. */
    private fun loadTickets() {
        binding.progressTicketDetail.visibility = View.VISIBLE
        repository.loadSales(natilleraId) { salesResult ->
            if (isFinishing || isDestroyed) return@loadSales
            val found = salesResult.getOrNull()?.firstOrNull { it.id == saleId }
            if (found == null) {
                binding.progressTicketDetail.visibility = View.GONE
                showMessage(salesResult.exceptionOrNull()?.message ?: "No se encontró la venta.", true)
                return@loadSales
            }
            sale = found
            repository.loadTickets(natilleraId, saleId) { ticketResult ->
                if (isFinishing || isDestroyed) return@loadTickets
                binding.progressTicketDetail.visibility = View.GONE
                ticketResult.fold({
                    tickets = it
                    selectedTicketIds.retainAll(tickets.filter { t -> t.estado == TicketSalesRepository.TICKET_ASSIGNED }.map { t -> t.id }.toSet())
                    renderTickets()
                }, { error -> showMessage(error.message ?: "No se pudieron cargar las boletas.", true) })
            }
        }
    }

    /** Presenta resumen, acciones y boletas numeradas. */
    private fun renderTickets() {
        val current = sale ?: return
        val closed = current.estado == TicketSalesRepository.SALE_CLOSED
        binding.tvTicketDetailTitle.text = current.nombre
        binding.tvTicketDetailSummary.text = getString(
            R.string.ticket_detail_summary, current.nombre, currency.format(current.precioBoleta)
        )
        val pendingAmount = (current.boletasAsignadas - current.boletasPagadas).coerceAtLeast(0) * current.precioBoleta
        val stats = getString(
            R.string.ticket_detail_stats,
            current.totalBoletas,
            current.boletasAsignadas,
            current.boletasPagadas,
            currency.format(current.totalRecaudado),
            currency.format(pendingAmount),
            getString(if (closed) R.string.ticket_sale_closed else R.string.ticket_sale_open)
        )
        binding.tvTicketDetailStats.text = stats + (current.resultadoNeto?.let {
            "\\n" + getString(R.string.ticket_detail_net_result, currency.format(it))
        } ?: "")
        binding.btnAssignTickets.visibility = if (closed) View.GONE else View.VISIBLE
        binding.btnSelectAllTickets.visibility = if (closed) View.GONE else View.VISIBLE
        binding.btnPaySelectedTickets.visibility = if (closed) View.GONE else View.VISIBLE
        binding.btnCloseTicketSale.visibility = if (closed) View.GONE else View.VISIBLE
        binding.ticketDetailListContainer.removeAllViews()

        tickets.forEach { ticket ->
            val card = MaterialCardView(this).apply {
                radius = dp(12).toFloat(); cardElevation = 0f; setCardBackgroundColor(getColor(R.color.white));
                strokeWidth = dp(1); setStrokeColor(getColor(R.color.fn_border))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8)) }
            val text = TextView(this).apply {
                text = getString(
                    R.string.ticket_detail_ticket_item,
                    ticket.numero,
                    ticket.asociadoNombre.ifBlank { getString(R.string.ticket_unassigned) },
                    statusLabel(ticket.estado)
                )
                textSize = 13f; setTextColor(getColor(R.color.fn_text)); layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            }
            row.addView(text)
            if (!closed && ticket.estado == TicketSalesRepository.TICKET_ASSIGNED) {
                val check = CheckBox(this).apply {
                    isChecked = selectedTicketIds.contains(ticket.id)
                    setOnCheckedChangeListener { _, checked -> if (checked) selectedTicketIds.add(ticket.id) else selectedTicketIds.remove(ticket.id) }
                }
                row.addView(check)
            }
            card.addView(row); binding.ticketDetailListContainer.addView(card)
        }
        if (tickets.isEmpty()) showMessage("No se encontraron boletas.", false)
    }

    /** Marca todas las boletas asignadas pendientes o las desmarca si ya estaban seleccionadas. */
    private fun toggleSelectAllPending() {
        val pending = tickets.filter { it.estado == TicketSalesRepository.TICKET_ASSIGNED }.map { it.id }.toSet()
        if (pending.isEmpty()) {
            Toast.makeText(this, "No hay boletas pendientes de pago.", Toast.LENGTH_SHORT).show()
            return
        }
        if (selectedTicketIds.containsAll(pending)) selectedTicketIds.removeAll(pending)
        else selectedTicketIds.addAll(pending)
        binding.btnSelectAllTickets.text = getString(if (selectedTicketIds.containsAll(pending)) R.string.ticket_deselect_all_pending else R.string.ticket_select_all_pending)
        renderTickets()
    }

    /** Permite al administrador escoger números específicos y no consecutivos. */
    private fun showAssignDialog() {
        if (sale?.estado != TicketSalesRepository.SALE_OPEN) return
        if (associates.isEmpty()) {
            Toast.makeText(this, "No hay asociados activos disponibles.", Toast.LENGTH_LONG).show()
            return
        }
        val available = tickets.filter { it.estado == TicketSalesRepository.TICKET_AVAILABLE }
        if (available.isEmpty()) {
            Toast.makeText(this, "No hay boletas disponibles para asignar.", Toast.LENGTH_LONG).show()
            return
        }

        val form = DialogForm(this)

        // La posición del elemento en el popup cambia al filtrar. No se debe usar
        // associates[position], porque esa posición pertenece a la lista filtrada.
        var selectedAssociate: TicketSalesRepository.Associate? = null
        var selectingFromDropdown = false

        val associateField = form.autocomplete(
            getString(R.string.ticket_select_associate_hint),
            associates.map { it.nombre }.toTypedArray()
        ).apply {
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    if (!selectingFromDropdown) selectedAssociate = null
                }
                override fun afterTextChanged(s: Editable?) = Unit
            })
            setOnItemClickListener { parent, _, position, _ ->
                val selectedName = parent.getItemAtPosition(position)?.toString().orEmpty()
                selectingFromDropdown = true
                setText(selectedName, false)
                selectedAssociate = associates.firstOrNull {
                    it.nombre.trim().equals(selectedName.trim(), ignoreCase = true)
                }
                selectingFromDropdown = false
                error = if (selectedAssociate == null) "No se pudo identificar el asociado." else null
            }
        }

        val selected = mutableSetOf<String>()
        form.note("Selecciona los números que deseas asignar:", 14f, 16)
        val selectionSummary = form.note("Disponibles: ${available.size}. Seleccionadas: 0", 12f, 2)
        available.forEach { ticket ->
            val check = CheckBox(this).apply {
                text = "Boleta ${ticket.numero}"
                isChecked = false
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selected.add(ticket.id) else selected.remove(ticket.id)
                    selectionSummary.text = "Disponibles: ${available.size}. Seleccionadas: ${selected.size}"
                }
            }
            form.body.addView(check)
        }

        FamiNatiDialogs.custom(
            activity = this,
            title = "Asignar boletas",
            content = form.root,
            buttonText = "Asignar",
            cancelText = getString(R.string.cancel),
            eyebrow = "ASIGNACIÓN",
            mark = "#",
            onConfirm = { dialog ->
                val associate = selectedAssociate
                if (associate == null || associateField.text?.toString() != associate.nombre) {
                    associateField.error = "Selecciona un asociado de la lista."
                    return@custom
                }
                if (selected.isEmpty()) {
                    Toast.makeText(this, "Selecciona al menos una boleta.", Toast.LENGTH_SHORT).show()
                    return@custom
                }
                binding.progressTicketDetail.visibility = View.VISIBLE
                repository.assignTickets(natilleraId, saleId, associate, selected.toList()) { result ->
                    if (isFinishing || isDestroyed) return@assignTickets
                    binding.progressTicketDetail.visibility = View.GONE
                    result.fold(
                        { numbers -> dialog.dismiss(); selectedTicketIds.clear(); loadTickets(); showMessage("Asignadas boletas: ${numbers.joinToString(", ")}", false) },
                        { error -> showMessage(error.message ?: "No se pudieron asignar las boletas.", true) }
                    )
                }
            }
        )
    }

    /** Registra en caja el pago de todas las boletas seleccionadas. */
    private fun showPaymentDialog() {
        val ids = selectedTicketIds.toList()
        if (ids.isEmpty()) { Toast.makeText(this, "Marca las boletas que vas a pagar.", Toast.LENGTH_SHORT).show(); return }
        val price = sale?.precioBoleta ?: return
        val amount = price * ids.size

        val form = DialogForm(this)
        form.note(getString(R.string.ticket_selected_payment_summary, ids.size, currency.format(amount)), 16f)
        val method = form.paymentMethod(getString(R.string.ticket_payment_method_hint))

        FamiNatiDialogs.custom(
            activity = this,
            title = getString(R.string.ticket_register_payment_title),
            content = form.root,
            buttonText = getString(R.string.ticket_register_payment),
            cancelText = getString(R.string.cancel),
            eyebrow = "REGISTRAR PAGO",
            mark = "$",
            onConfirm = { dialog ->
                val selectedMethod = DialogForm.paymentMethodCode(method.text?.toString())
                binding.progressTicketDetail.visibility = View.VISIBLE
                repository.registerPayment(natilleraId, saleId, ids, selectedMethod) { result ->
                    if (isFinishing || isDestroyed) return@registerPayment
                    binding.progressTicketDetail.visibility = View.GONE
                    result.fold(
                        { received -> dialog.dismiss(); selectedTicketIds.clear(); loadTickets(); showMessage("Pago registrado en caja: ${currency.format(received)}", false) },
                        { error ->
                            // Si algún lote ya se registró, recarga para reflejar las boletas pagadas.
                            loadTickets()
                            showMessage(error.message ?: "No se pudo registrar el pago.", true)
                        }
                    )
                }
            }
        )
    }

    /** Cierra la venta y reconoce ganancia neta únicamente al finalizar. */
    private fun showCloseSaleDialog() {
        val current = sale ?: return
        if (current.estado != TicketSalesRepository.SALE_OPEN) return

        val form = DialogForm(this)
        form.note(getString(R.string.ticket_close_sale_description, currency.format(current.totalRecaudado)))
        val expenses = form.field(
            getString(R.string.ticket_close_expenses_hint),
            InputType.TYPE_CLASS_NUMBER,
            getString(R.string.ticket_default_expenses)
        )
        val method = form.paymentMethod(getString(R.string.ticket_expense_method_hint))

        FamiNatiDialogs.custom(
            activity = this,
            title = getString(R.string.ticket_close_sale_title),
            content = form.root,
            buttonText = getString(R.string.ticket_close_sale_action),
            cancelText = getString(R.string.cancel),
            eyebrow = "CERRAR VENTA",
            mark = "✓",
            onConfirm = { dialog ->
                val amount = expenses.text?.toString()?.toLongOrNull()
                if (amount == null || amount < 0) { expenses.error = "Ingresa un gasto válido."; return@custom }
                val selectedMethod = DialogForm.paymentMethodCode(method.text?.toString())
                binding.progressTicketDetail.visibility = View.VISIBLE
                repository.closeSale(natilleraId, saleId, amount, selectedMethod) { result ->
                    if (isFinishing || isDestroyed) return@closeSale
                    binding.progressTicketDetail.visibility = View.GONE
                    result.fold(
                        { net -> dialog.dismiss(); loadTickets(); showMessage("Venta cerrada. Ganancia neta registrada: ${currency.format(net)}", false) },
                        { error -> showMessage(error.message ?: "No se pudo cerrar la venta.", true) }
                    )
                }
            }
        )
    }

    private fun createInput(parent: LinearLayout, hint: String, type: Int): TextInputEditText {
        val wrapper = TextInputLayout(this).apply { this.hint = hint; boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE; layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) } }
        val edit = TextInputEditText(this).apply { inputType = type }
        wrapper.addView(edit); parent.addView(wrapper); return edit
    }
    private fun statusLabel(status: String) = when (status) {
        TicketSalesRepository.TICKET_AVAILABLE -> getString(R.string.ticket_status_available)
        TicketSalesRepository.TICKET_ASSIGNED -> getString(R.string.ticket_status_assigned)
        TicketSalesRepository.TICKET_PAID -> "Pagada"
        else -> status
    }
    private fun showMessage(message: String, error: Boolean) {
        binding.tvTicketDetailMessage.visibility = View.VISIBLE; binding.tvTicketDetailMessage.text = message
        binding.tvTicketDetailMessage.setTextColor(getColor(if (error) R.color.fn_danger else R.color.fn_teal_dark))
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_NATILLERA = "extra_natillera_id"
        const val EXTRA_ROLE = "extra_role"
        const val EXTRA_SALE_ID = "extra_ticket_sale_id"
    }
}
