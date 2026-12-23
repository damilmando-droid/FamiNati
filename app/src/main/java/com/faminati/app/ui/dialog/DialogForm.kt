package com.faminati.app.ui.dialog

import android.content.Context
import android.text.InputType
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.faminati.app.R
import com.google.android.material.textfield.MaterialAutoCompleteTextView
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * Constructor de formularios para los diálogos de Fami Nati.
 *
 * Crea campos con el mismo estilo (esquinas redondeadas, colores del tema claro) para que todos
 * los diálogos se vean iguales. Uso:
 *
 *     val form = DialogForm(this)
 *     val nombre = form.field("Nombre", InputType.TYPE_CLASS_TEXT)
 *     FamiNatiDialogs.custom(activity = this, title = "...", content = form.root, ...)
 *
 * [root] es un ScrollView: si el formulario es largo, se desplaza dentro del diálogo.
 */
class DialogForm(private val context: Context) {

    /** Contenedor vertical donde se agregan los campos. */
    val body: LinearLayout = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }

    /** Vista que se entrega a [FamiNatiDialogs.custom]. */
    val root: ScrollView = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(body)
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()

    /** Agrega un texto informativo (por ejemplo, un resumen) y lo devuelve. */
    fun note(text: CharSequence, sizeSp: Float = 14f, topMarginDp: Int = 4): TextView {
        val view = TextView(context).apply {
            this.text = text
            textSize = sizeSp
            setTextColor(ContextCompat.getColor(context, R.color.fn_text_secondary))
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        body.addView(
            view,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(topMarginDp) }
        )
        return view
    }

    /** Envuelve un campo en un TextInputLayout con esquinas redondeadas y lo agrega al formulario. */
    private fun wrap(hint: String, topMarginDp: Int = 12): TextInputLayout {
        val layout = TextInputLayout(context).apply {
            this.hint = hint
            boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_OUTLINE
            val radius = dp(14).toFloat()
            setBoxCornerRadii(radius, radius, radius, radius)
        }
        body.addView(
            layout,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(topMarginDp) }
        )
        return layout
    }

    /** Campo de texto o número. [initial] es el valor inicial opcional. */
    fun field(hint: String, inputType: Int, initial: String? = null): TextInputEditText {
        val edit = TextInputEditText(context).apply {
            this.inputType = inputType
            if (!initial.isNullOrEmpty()) setText(initial)
        }
        wrap(hint).addView(edit)
        return edit
    }

    /** Lista desplegable de opciones fijas (no se puede escribir). */
    fun dropdown(hint: String, items: Array<String>, initial: String? = null): MaterialAutoCompleteTextView {
        val layout = wrap(hint)
        layout.endIconMode = TextInputLayout.END_ICON_DROPDOWN_MENU
        val field = MaterialAutoCompleteTextView(layout.context).apply {
            inputType = InputType.TYPE_NULL
            setSimpleItems(items)
            setText(initial ?: items.firstOrNull().orEmpty(), false)
        }
        layout.addView(field)
        return field
    }

    /** Campo con sugerencias que se filtran mientras se escribe (por ejemplo, para buscar un asociado). */
    fun autocomplete(hint: String, items: Array<String>): MaterialAutoCompleteTextView {
        val layout = wrap(hint)
        val field = MaterialAutoCompleteTextView(layout.context).apply {
            setSimpleItems(items)
            threshold = 1
            inputType = InputType.TYPE_CLASS_TEXT
        }
        layout.addView(field)
        return field
    }

    /** Lista desplegable con los medios de pago (Efectivo por defecto). */
    fun paymentMethod(hint: String): MaterialAutoCompleteTextView =
        dropdown(
            hint,
            context.resources.getStringArray(R.array.ticket_payment_methods),
            context.getString(R.string.ticket_method_cash)
        )

    companion object {
        /** Convierte el texto mostrado del medio de pago en el código que se guarda en Firestore. */
        fun paymentMethodCode(label: String?): String = when (label?.trim()) {
            "Transferencia" -> "TRANSFERENCIA"
            "Consignación" -> "CONSIGNACION"
            "Otro" -> "OTRO"
            else -> "EFECTIVO"
        }
    }
}
