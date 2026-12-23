package com.faminati.app

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.faminati.app.data.remote.TicketSalesRepository
import com.faminati.app.databinding.ActivityTicketSalesBinding
import com.faminati.app.ui.SystemBarInsets
import com.faminati.app.ui.dialog.DialogForm
import com.faminati.app.ui.dialog.FamiNatiDialogs
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import java.text.NumberFormat
import java.util.Locale

/** Pantalla que lista y crea actividades de venta de boletas. */
class TicketSalesActivity : AppCompatActivity() {
    private lateinit var binding: ActivityTicketSalesBinding
    private lateinit var repository: TicketSalesRepository
    private lateinit var natilleraId: String
    private var isAdmin = false
    private val currency = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO")).apply { maximumFractionDigits = 0 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityTicketSalesBinding.inflate(layoutInflater)
        setContentView(binding.root)
        SystemBarInsets.apply(root = binding.root, window = window)
        natilleraId = intent.getStringExtra(EXTRA_NATILLERA).orEmpty()
        isAdmin = intent.getStringExtra(EXTRA_ROLE) == "ADMIN"
        if (natilleraId.isBlank() || !isAdmin) {
            Toast.makeText(this, "La gestión de boletas está disponible para administradores.", Toast.LENGTH_LONG).show()
            finish(); return
        }
        repository = TicketSalesRepository()
        binding.btnBackTicketSales.setOnClickListener { finish() }
        binding.btnCreateTicketSale.setOnClickListener { showCreateSaleDialog() }
    }

    override fun onResume() {
        super.onResume()
        if (::repository.isInitialized && natilleraId.isNotBlank()) loadSales()
    }

    /** Obtiene las ventas y presenta solo las abiertas; las cerradas se ven en Actividades y ganancias. */
    private fun loadSales() {
        binding.progressTicketSales.visibility = View.VISIBLE
        binding.tvTicketSalesMessage.visibility = View.GONE
        repository.loadSales(natilleraId) { result ->
            if (isFinishing || isDestroyed) return@loadSales
            binding.progressTicketSales.visibility = View.GONE
            result.fold({ sales ->
                binding.ticketSalesListContainer.removeAllViews()
                // Las ventas cerradas ya son actividades: se ven en "Actividades y ganancias", no aquí.
                val openSales = sales.filter { it.estado == TicketSalesRepository.SALE_OPEN }
                if (openSales.isEmpty()) {
                    showMessage("No hay ventas de boletas abiertas. Las ventas cerradas aparecen en Actividades y ganancias.", false)
                }
                openSales.forEach { sale ->
                    val card = MaterialCardView(this).apply {
                        radius = dp(16).toFloat(); cardElevation = dp(1).toFloat()
                        setCardBackgroundColor(getColor(R.color.white)); strokeWidth = dp(1)
                        setStrokeColor(getColor(R.color.fn_border))
                        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) }
                    }
                    val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(14), dp(16), dp(14)) }
                    content.addView(TextView(this).apply {
                        text = sale.nombre; textSize = 17f; setTextColor(getColor(R.color.fn_navy)); setTypeface(typeface, android.graphics.Typeface.BOLD)
                    })
                    content.addView(TextView(this).apply {
                        val saleStatus = getString(
                            if (sale.estado == TicketSalesRepository.SALE_OPEN) R.string.ticket_sale_open
                            else R.string.ticket_sale_closed
                        )
                        val details = getString(
                            R.string.ticket_sale_card_details,
                            currency.format(sale.precioBoleta),
                            sale.totalBoletas,
                            sale.boletasAsignadas,
                            sale.boletasPagadas,
                            currency.format(sale.totalRecaudado),
                            saleStatus
                        )
                        text = details + (sale.resultadoNeto?.let {
                            "\n" + getString(R.string.ticket_sale_card_net, currency.format(it))
                        } ?: "")
                        textSize = 13f; setTextColor(getColor(R.color.fn_text_secondary)); setPadding(0, dp(7), 0, 0)
                    })
                    // Solo las ventas abiertas (no terminadas) se pueden eliminar.
                    if (sale.estado == TicketSalesRepository.SALE_OPEN) {
                        content.addView(MaterialButton(this).apply {
                            text = "Eliminar venta"
                            setTextColor(getColor(R.color.fn_danger))
                            strokeColor = android.content.res.ColorStateList.valueOf(getColor(R.color.fn_danger))
                            strokeWidth = dp(1)
                            backgroundTintList = android.content.res.ColorStateList.valueOf(getColor(R.color.white))
                            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
                            setOnClickListener { confirmDeleteSale(sale) }
                        })
                    }
                    card.addView(content)
                    card.setOnClickListener {
                        startActivity(Intent(this, TicketSaleDetailActivity::class.java).apply {
                            putExtra(TicketSaleDetailActivity.EXTRA_NATILLERA, natilleraId)
                            putExtra(TicketSaleDetailActivity.EXTRA_ROLE, "ADMIN")
                            putExtra(TicketSaleDetailActivity.EXTRA_SALE_ID, sale.id)
                        })
                    }
                    binding.ticketSalesListContainer.addView(card)
                }
            }, { error -> showMessage(error.message ?: "No se pudieron cargar las ventas.", true) })
        }
    }

    /**
     * Confirma la eliminación de una venta abierta. Si ya recaudó dinero, pide el medio con el que
     * se devuelve y registra el egreso de devolución en caja antes de borrar la venta.
     */
    private fun confirmDeleteSale(sale: TicketSalesRepository.Sale) {
        val refund = sale.totalRecaudado
        val cashNote = if (refund > 0L) {
            " Se registrará en caja un egreso de ${currency.format(refund)} por la devolución del recaudo."
        } else {
            " No hay dinero recaudado que devolver."
        }
        val message = "Se eliminarán la venta \"${sale.nombre}\", sus ${sale.totalBoletas} boletas y sus pagos.$cashNote " +
            "Esta acción no se puede deshacer."

        // Elimina la venta usando el medio elegido para el movimiento de caja.
        fun deleteWith(methodCode: String) {
            binding.progressTicketSales.visibility = View.VISIBLE
            repository.deleteSale(natilleraId, sale.id, methodCode) { result ->
                if (isFinishing || isDestroyed) return@deleteSale
                binding.progressTicketSales.visibility = View.GONE
                result.fold({ returned ->
                    Toast.makeText(
                        this,
                        if (returned > 0L) "Venta eliminada. Devuelto: ${currency.format(returned)}" else "Venta eliminada.",
                        Toast.LENGTH_LONG
                    ).show()
                    loadSales()
                }, { error -> showMessage(error.message ?: "No se pudo eliminar la venta.", true) })
            }
        }

        if (refund > 0L) {
            // Hay dinero que devolver: se pide el medio del movimiento de caja.
            val form = DialogForm(this)
            val method = form.paymentMethod("Medio de la devolución")
            FamiNatiDialogs.custom(
                activity = this,
                title = "Eliminar venta de boletas",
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
                title = "Eliminar venta de boletas",
                message = message,
                confirmText = "Eliminar",
                kind = FamiNatiDialogs.Kind.WARNING,
                onConfirm = { deleteWith("EFECTIVO") }
            )
        }
    }

    /** Abre formulario para crear una venta y generar sus números de boleta. */
    private fun showCreateSaleDialog() {
        val form = DialogForm(this)
        val name = form.field(getString(R.string.ticket_sale_name_hint), InputType.TYPE_CLASS_TEXT)
        val description = form.field(
            getString(R.string.ticket_sale_description_hint),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        ).apply { maxLines = 3 }
        val price = form.field(getString(R.string.ticket_sale_price_hint), InputType.TYPE_CLASS_NUMBER, getString(R.string.ticket_default_price))
        val count = form.field(getString(R.string.ticket_sale_count_hint), InputType.TYPE_CLASS_NUMBER, getString(R.string.ticket_default_count))

        FamiNatiDialogs.custom(
            activity = this,
            title = getString(R.string.ticket_create_sale_title),
            message = "Define el nombre, el valor de cada boleta y cuántas boletas se generarán.",
            content = form.root,
            buttonText = getString(R.string.ticket_create_sale_action),
            cancelText = getString(R.string.cancel),
            eyebrow = "NUEVA VENTA",
            mark = "+",
            onConfirm = { dialog ->
                val saleName = name.text?.toString().orEmpty().trim()
                val saleDescription = description.text?.toString().orEmpty().trim()
                val ticketPrice = price.text?.toString()?.toLongOrNull()
                val ticketCount = count.text?.toString()?.toIntOrNull()
                if (saleName.length !in 3..100) { name.error = "Nombre entre 3 y 100 caracteres."; return@custom }
                if (ticketPrice == null || ticketCount == null) {
                    Toast.makeText(this, "Revisa valor y cantidad.", Toast.LENGTH_SHORT).show()
                    return@custom
                }
                binding.btnCreateTicketSale.isEnabled = false
                repository.createSale(natilleraId, saleName, saleDescription, ticketPrice, ticketCount) { result ->
                    if (isFinishing || isDestroyed) return@createSale
                    binding.btnCreateTicketSale.isEnabled = true
                    result.fold({ saleId ->
                        dialog.dismiss(); loadSales()
                        startActivity(Intent(this, TicketSaleDetailActivity::class.java).apply {
                            putExtra(TicketSaleDetailActivity.EXTRA_NATILLERA, natilleraId)
                            putExtra(TicketSaleDetailActivity.EXTRA_ROLE, "ADMIN")
                            putExtra(TicketSaleDetailActivity.EXTRA_SALE_ID, saleId)
                        })
                    }, { error -> showMessage(error.message ?: "No se pudo crear la venta.", true) })
                }
            }
        )
    }

    private fun input(parent: LinearLayout, hint: String, type: Int): TextInputEditText {
        val wrapper = TextInputLayout(this).apply {
            this.hint = hint; boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
        }
        val edit = TextInputEditText(this).apply { inputType = type }
        wrapper.addView(edit); parent.addView(wrapper); return edit
    }

    private fun showMessage(message: String, error: Boolean) {
        binding.tvTicketSalesMessage.visibility = View.VISIBLE
        binding.tvTicketSalesMessage.text = message
        binding.tvTicketSalesMessage.setTextColor(getColor(if (error) R.color.fn_danger else R.color.fn_text_secondary))
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_NATILLERA = "extra_natillera_id"
        const val EXTRA_ROLE = "extra_role"
    }
}
