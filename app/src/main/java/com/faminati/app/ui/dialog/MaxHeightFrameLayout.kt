package com.faminati.app.ui.dialog

import android.content.Context
import android.util.AttributeSet
import android.widget.FrameLayout

/**
 * Contenedor que crece según su contenido pero nunca supera [maxHeightPx].
 *
 * Se usa en el cuerpo de los diálogos: si el formulario es corto, el diálogo se ajusta a él;
 * si es largo (por ejemplo una lista de boletas), el contenido se desplaza y los botones del
 * pie siempre quedan visibles en pantalla.
 */
class MaxHeightFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    /** Altura máxima en píxeles. Con 0 no hay límite. */
    var maxHeightPx: Int = 0
        set(value) {
            field = value
            requestLayout()
        }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        var heightSpec = heightMeasureSpec
        if (maxHeightPx > 0) {
            val mode = MeasureSpec.getMode(heightSpec)
            val size = MeasureSpec.getSize(heightSpec)
            if (mode != MeasureSpec.EXACTLY) {
                val limited = if (mode == MeasureSpec.UNSPECIFIED) maxHeightPx else minOf(size, maxHeightPx)
                heightSpec = MeasureSpec.makeMeasureSpec(limited, MeasureSpec.AT_MOST)
            }
        }
        super.onMeasure(widthMeasureSpec, heightSpec)
    }
}
