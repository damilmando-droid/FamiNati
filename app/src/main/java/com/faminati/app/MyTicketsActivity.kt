package com.faminati.app

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.faminati.app.data.remote.TicketSalesRepository
import com.faminati.app.databinding.ActivityMyTicketsBinding
import com.faminati.app.ui.SystemBarInsets
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.firebase.firestore.FirebaseFirestoreException
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Pantalla "Mis boletas": muestra al asociado las boletas que el administrador le asignó,
 * agrupadas por venta, indicando cuáles están pagadas y cuáles siguen pendientes de pago.
 *
 * Abre al instante con la última información conocida y se actualiza en segundo plano. Mientras
 * Firebase termina de preparar el índice de consulta muestra una animación de carga y reintenta
 * sola; el asociado nunca ve mensajes técnicos.
 */
class MyTicketsActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMyTicketsBinding
    private lateinit var repository: TicketSalesRepository
    private lateinit var natilleraId: String
    private val handler = Handler(Looper.getMainLooper())
    private val currency = NumberFormat.getCurrencyInstance(Locale.forLanguageTag("es-CO"))
        .apply { maximumFractionDigits = 0 }
    private val dateFormat = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.forLanguageTag("es-CO"))

    /** Identifica la carga vigente para ignorar respuestas de cargas anteriores. */
    private var requestToken = 0
    private var indexRetryCount = 0
    private var hasContent = false
    private var pulseAnimator: ObjectAnimator? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMyTicketsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        SystemBarInsets.apply(root = binding.root, window = window)

        natilleraId = intent.getStringExtra(EXTRA_NATILLERA).orEmpty()
        if (natilleraId.isBlank()) {
            Toast.makeText(this, "No se encontró una natillera válida.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        repository = TicketSalesRepository()
        binding.btnBackMyTickets.setOnClickListener { finish() }
    }

    override fun onResume() {
        super.onResume()
        // Se recarga siempre: el administrador puede asignar o cobrar boletas en cualquier momento.
        if (::repository.isInitialized && natilleraId.isNotBlank()) startLoading()
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacksAndMessages(null)
        stopPulse()
    }

    /**
     * Inicia la carga: si ya hay datos en memoria los muestra de inmediato; si no, muestra la
     * animación de carga e intenta primero con los datos guardados en el teléfono. En ambos casos
     * pide después la información actualizada al servidor.
     */
    private fun startLoading() {
        val token = ++requestToken
        indexRetryCount = 0
        handler.removeCallbacksAndMessages(null)

        val cached = repository.cachedMyTickets(natilleraId)
        if (cached != null) {
            renderGroups(cached)
            hasContent = true
            binding.progressMyTickets.visibility = View.VISIBLE // actualizando en segundo plano
        } else {
            hasContent = false
            binding.progressMyTickets.visibility = View.GONE
            showLoading("Estamos cargando tus boletas…", "Esto puede tardar un momento.")
            // Intento rápido con lo que el teléfono ya tiene guardado, sin esperar a la red.
            repository.loadMyTickets(natilleraId, fromCacheOnly = true) { result ->
                if (isFinishing || isDestroyed || token != requestToken || hasContent) return@loadMyTickets
                val groups = result.getOrNull()
                if (!groups.isNullOrEmpty()) {
                    renderGroups(groups)
                    hasContent = true
                    binding.progressMyTickets.visibility = View.VISIBLE
                }
            }
        }
        fetchFromServer(token)
    }

    /** Pide las boletas al servidor y entrega el resultado a [onLoaded] o [onLoadFailed]. */
    private fun fetchFromServer(token: Int) {
        repository.loadMyTickets(natilleraId) { result ->
            if (isFinishing || isDestroyed || token != requestToken) return@loadMyTickets
            result.fold(
                { groups -> onLoaded(groups) },
                { error -> onLoadFailed(error, token) }
            )
        }
    }

    /** Muestra las boletas recibidas del servidor. */
    private fun onLoaded(groups: List<TicketSalesRepository.MyTicketGroup>) {
        indexRetryCount = 0
        hasContent = true
        binding.progressMyTickets.visibility = View.GONE
        renderGroups(groups)
    }

    /**
     * Si el índice de Firebase aún se está construyendo, mantiene la animación y reintenta cada
     * pocos segundos. Si hay otro problema, o se agotan los reintentos, ofrece un botón para
     * volver a intentar. Si ya hay boletas en pantalla no se interrumpe al asociado.
     */
    private fun onLoadFailed(error: Throwable, token: Int) {
        Log.w(TAG, "No se pudieron cargar las boletas del asociado", error)
        binding.progressMyTickets.visibility = View.GONE
        if (error is TicketSalesRepository.IndexNotReadyException && indexRetryCount < MAX_INDEX_RETRIES) {
            indexRetryCount++
            if (!hasContent) {
                showLoading(
                    "Estamos preparando tus boletas…",
                    "La primera vez puede tardar unos minutos. Puedes dejar esta pantalla abierta."
                )
            }
            handler.postDelayed({
                if (!isFinishing && !isDestroyed && token == requestToken) fetchFromServer(token)
            }, RETRY_DELAY_MS)
            return
        }
        if (hasContent) return
        val message = if (error is TicketSalesRepository.IndexNotReadyException) {
            "Todavía estamos preparando tus boletas. Inténtalo de nuevo en unos minutos."
        } else {
            "No pudimos cargar tus boletas. Revisa tu conexión e inténtalo de nuevo."
        }
        val code = ((error as? FirebaseFirestoreException) ?: (error.cause as? FirebaseFirestoreException))?.code?.name
        showRetry(message, code)
    }

    /** Dibuja el resumen general y una tarjeta por venta con sus boletas. */
    private fun renderGroups(groups: List<TicketSalesRepository.MyTicketGroup>) {
        stopPulse()
        binding.myTicketsListContainer.removeAllViews()
        binding.tvMyTicketsMessage.visibility = View.GONE
        if (groups.isEmpty()) {
            showMessage("Aún no tienes boletas asignadas. Cuando el administrador te asigne boletas aparecerán aquí.")
            return
        }
        binding.myTicketsListContainer.addView(buildSummaryCard(groups))
        groups.forEach { binding.myTicketsListContainer.addView(buildSaleCard(it)) }
    }

    /** Tarjeta con animación de carga: círculo giratorio y texto que late suavemente. */
    private fun showLoading(title: String, subtitle: String) {
        stopPulse()
        binding.tvMyTicketsMessage.visibility = View.GONE
        binding.myTicketsListContainer.removeAllViews()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(32), dp(20), dp(32))
        }
        content.addView(ProgressBar(this).apply {
            isIndeterminate = true
            indeterminateTintList = ColorStateList.valueOf(getColor(R.color.fn_teal))
            layoutParams = LinearLayout.LayoutParams(dp(46), dp(46))
        })
        val titleView = label(title, 17f, getColor(R.color.fn_navy), true).apply {
            gravity = Gravity.CENTER
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
        }
        content.addView(titleView)
        content.addView(label(subtitle, 13f, getColor(R.color.fn_text_secondary), false).apply {
            gravity = Gravity.CENTER
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(6)
        })
        binding.myTicketsListContainer.addView(whiteCard(content))

        pulseAnimator = ObjectAnimator.ofFloat(titleView, View.ALPHA, 1f, 0.45f).apply {
            duration = 850
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            start()
        }
    }

    /** Mensaje amable con botón "Reintentar"; el código técnico se muestra pequeño al final. */
    private fun showRetry(message: String, code: String?) {
        stopPulse()
        binding.tvMyTicketsMessage.visibility = View.GONE
        binding.myTicketsListContainer.removeAllViews()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
        }
        content.addView(label(message, 15f, getColor(R.color.fn_navy), false).apply { gravity = Gravity.CENTER })
        content.addView(MaterialButton(this).apply {
            text = "Reintentar"
            setTextColor(getColor(R.color.white))
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.fn_navy))
            cornerRadius = dp(14)
            layoutParams = LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(16) }
            setOnClickListener { startLoading() }
        })
        if (!code.isNullOrBlank()) {
            content.addView(label("Código: $code", 11f, getColor(R.color.fn_text_secondary), false).apply {
                gravity = Gravity.CENTER
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
            })
        }
        binding.myTicketsListContainer.addView(whiteCard(content))
    }

    /** Tarjeta de resumen: total de boletas, pagadas, pendientes y dinero por pagar. */
    private fun buildSummaryCard(groups: List<TicketSalesRepository.MyTicketGroup>): View {
        val total = groups.sumOf { it.tickets.size }
        val paid = groups.sumOf { it.paidCount }
        val pending = total - paid
        val pendingAmount = groups.sumOf { it.pendingAmount }
        val paidAmount = groups.sumOf { it.paidAmount }

        val card = MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = 0f
            setCardBackgroundColor(getColor(R.color.fn_navy))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) }
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(18), dp(20), dp(18))
        }
        content.addView(label("Tus boletas asignadas", 13f, getColor(R.color.fn_white_muted), false))
        content.addView(label(total.toString(), 38f, getColor(R.color.white), true))
        content.addView(label("$paid pagadas · $pending pendientes", 15f, getColor(R.color.fn_mint), true).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(2)
        })
        if (paid > 0) {
            content.addView(label("Pagado: ${currency.format(paidAmount)}", 15f, getColor(R.color.white), false).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(6)
            })
        }
        if (pending > 0) {
            content.addView(label("Por pagar: ${currency.format(pendingAmount)}", 15f, getColor(R.color.white), false).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(if (paid > 0) 2 else 6)
            })
        }
        card.addView(content)
        return card
    }

    /** Tarjeta de una venta: nombre, valor por boleta, estado y cuadrícula de boletas. */
    private fun buildSaleCard(group: TicketSalesRepository.MyTicketGroup): View {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val stateText = if (group.saleState == TicketSalesRepository.SALE_OPEN) "Venta abierta" else "Venta cerrada"
        content.addView(label(group.saleName, 18f, getColor(R.color.fn_navy), true))
        content.addView(label("${currency.format(group.pricePerTicket)} por boleta · $stateText", 13f, getColor(R.color.fn_text_secondary), false))

        val summary = buildString {
            append("Tienes ${group.tickets.size} ${if (group.tickets.size == 1) "boleta" else "boletas"}: ")
            append("${group.paidCount} pagadas · ${group.pendingCount} pendientes")
            if (group.pendingCount > 0) append("\nPor pagar: ${currency.format(group.pendingAmount)}")
        }
        content.addView(label(summary, 14f, getColor(R.color.fn_text), false).apply {
            (layoutParams as LinearLayout.LayoutParams).topMargin = dp(10)
        })

        // Cuadrícula de boletas: cuatro por fila.
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        }
        group.tickets.chunked(TICKETS_PER_ROW).forEach { rowTickets ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) }
            }
            rowTickets.forEach { ticket -> row.addView(ticketPill(ticket)) }
            // Se completan los espacios vacíos para que las boletas de la última fila no se estiren.
            repeat(TICKETS_PER_ROW - rowTickets.size) {
                row.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(4); marginEnd = dp(4) }
                })
            }
            grid.addView(row)
        }
        content.addView(grid)
        content.addView(label("Verde: pagada · Ámbar: pendiente de pago", 12f, getColor(R.color.fn_text_secondary), false))

        // Historial de pagos de esta venta.
        val payments = group.paymentLines
        if (payments.isNotEmpty()) {
            content.addView(label("Pagos registrados", 15f, getColor(R.color.fn_navy), true).apply {
                (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16)
            })
            payments.forEach { content.addView(buildPaymentRow(it)) }
        }
        return whiteCard(content)
    }

    /** Fila del historial: fecha del pago, boletas que cubrió y valor pagado. */
    private fun buildPaymentRow(line: TicketSalesRepository.MyPaymentLine): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor(PAID_BACKGROUND))
            }
        }
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val count = line.numbers.size
        details.addView(label(dateFormat.format(Date(line.paidAtMillis)), 13f, getColor(R.color.fn_text_secondary), false))
        details.addView(label(
            "${if (count == 1) "1 boleta" else "$count boletas"}: ${line.numbers.joinToString(", ")}",
            14f, getColor(R.color.fn_text), false
        ))
        row.addView(details)
        row.addView(TextView(this).apply {
            text = currency.format(line.amount)
            textSize = 15f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(R.color.fn_teal_dark))
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(8) }
        })
        return row
    }

    /** Etiqueta con el número de una boleta; verde si está pagada y ámbar si está pendiente. */
    private fun ticketPill(ticket: TicketSalesRepository.MyTicket): View {
        val paid = ticket.estado == TicketSalesRepository.TICKET_PAID
        return TextView(this).apply {
            text = if (paid) "${ticket.numero} ✓" else ticket.numero
            textSize = 14f
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(if (paid) getColor(R.color.fn_teal_dark) else Color.parseColor(PENDING_TEXT))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (paid) Color.parseColor(PAID_BACKGROUND) else Color.parseColor(PENDING_BACKGROUND))
                setStroke(dp(1), if (paid) getColor(R.color.fn_teal) else Color.parseColor(PENDING_STROKE))
            }
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginStart = dp(4); marginEnd = dp(4) }
        }
    }

    /** Envuelve un contenido en una tarjeta blanca con borde suave. */
    private fun whiteCard(content: View): MaterialCardView = MaterialCardView(this).apply {
        radius = dp(16).toFloat()
        cardElevation = dp(1).toFloat()
        setCardBackgroundColor(getColor(R.color.white))
        strokeWidth = dp(1)
        setStrokeColor(ColorStateList.valueOf(getColor(R.color.fn_border)))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        addView(content)
    }

    /** Crea un texto con el estilo indicado. */
    private fun label(text: String, size: Float, color: Int, bold: Boolean): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) setTypeface(typeface, Typeface.BOLD)
        layoutParams = LinearLayout.LayoutParams(-1, -2)
    }

    /** Muestra un mensaje informativo (por ejemplo, cuando no hay boletas asignadas). */
    private fun showMessage(message: String) {
        binding.tvMyTicketsMessage.apply {
            text = message
            setTextColor(getColor(R.color.fn_text_secondary))
            visibility = View.VISIBLE
        }
    }

    /** Detiene la animación de carga si está en marcha. */
    private fun stopPulse() {
        pulseAnimator?.cancel()
        pulseAnimator = null
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        stopPulse()
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_NATILLERA = "extra_natillera_id"
        private const val TAG = "MyTicketsActivity"
        private const val TICKETS_PER_ROW = 4
        /** Reintentos mientras el índice se construye: 24 intentos cada 5 segundos (unos 2 minutos). */
        private const val MAX_INDEX_RETRIES = 24
        private const val RETRY_DELAY_MS = 5_000L
        private const val PAID_BACKGROUND = "#E6F8F3"
        private const val PENDING_BACKGROUND = "#FFF4D6"
        private const val PENDING_STROKE = "#F2C46D"
        private const val PENDING_TEXT = "#8A5A00"
    }
}
