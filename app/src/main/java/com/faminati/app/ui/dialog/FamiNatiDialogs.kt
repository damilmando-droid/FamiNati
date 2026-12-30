package com.faminati.app.ui.dialog

import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.faminati.app.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Diálogos reutilizables de Fami Nati.
 * Mantiene un único lenguaje visual: tarjeta clara, bordes suaves y botones consistentes.
 */
object FamiNatiDialogs {

    enum class Kind {
        INFO,
        CONFIRMATION,
        SUCCESS,
        WARNING,
        ERROR
    }

    /** Muestra una confirmación y ejecuta onConfirm solo cuando el usuario confirma. */
    fun confirm(
        activity: AppCompatActivity,
        title: String,
        message: String,
        confirmText: String = "Confirmar",
        cancelText: String = "Cancelar",
        kind: Kind = Kind.CONFIRMATION,
        eyebrow: String? = null,
        mark: String? = null,
        onConfirm: () -> Unit
    ): AlertDialog {
        val dialog = createDialog(
            activity = activity,
            title = title,
            message = message,
            kind = kind,
            cancelText = cancelText,
            confirmText = confirmText,
            onCancel = { },
            onConfirm = onConfirm,
            eyebrow = eyebrow,
            mark = mark
        )
        dialog.show()
        sizeWindow(dialog.window, activity)
        return dialog
    }

    /** Muestra información, éxito o un error sin acción destructiva. */
    fun message(
        activity: AppCompatActivity,
        title: String,
        message: String,
        kind: Kind = Kind.INFO,
        buttonText: String = "Entendido"
    ): AlertDialog {
        val dialog = createDialog(
            activity = activity,
            title = title,
            message = message,
            kind = kind,
            cancelText = null,
            confirmText = buttonText,
            onCancel = { },
            onConfirm = { }
        )
        dialog.show()
        sizeWindow(dialog.window, activity)
        return dialog
    }

    /**
     * Muestra contenido personalizado, por ejemplo el historial de pagos,
     * dentro del mismo marco visual de los demás diálogos.
     */
    fun custom(
        activity: AppCompatActivity,
        title: String,
        message: String? = null,
        content: View,
        buttonText: String = "Cerrar",
        cancelText: String? = null,
        kind: Kind = Kind.INFO,
        eyebrow: String? = null,
        mark: String? = null,
        onConfirm: ((AlertDialog) -> Unit)? = null
    ): AlertDialog {
        val root = activity.layoutInflater.inflate(R.layout.dialog_fami_nati, null, false)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(root)
            .create()

        bindCommon(root, title, message, kind, eyebrow, mark)
        root.findViewById<View>(R.id.btnDialogClose).setOnClickListener { dialog.dismiss() }
        val contentFrame = root.findViewById<FrameLayout>(R.id.flDialogCustomContent)
        contentFrame.visibility = View.VISIBLE

        // El formulario ocupa lo que necesite, pero nunca más de la mitad de la pantalla:
        // si es largo se desplaza y los botones del pie siempre quedan visibles.
        (contentFrame as? MaxHeightFrameLayout)?.maxHeightPx =
            (activity.resources.displayMetrics.heightPixels * 0.44f).toInt()

        if (content.parent is ViewGroup) {
            (content.parent as ViewGroup).removeView(content)
        }
        contentFrame.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val cancelButton = root.findViewById<MaterialButton>(R.id.btnDialogCancel)
        if (cancelText == null) {
            cancelButton.visibility = View.GONE
        } else {
            cancelButton.text = cancelText
            cancelButton.setOnClickListener { dialog.dismiss() }
        }

        root.findViewById<MaterialButton>(R.id.btnDialogConfirm).apply {
            text = buttonText
            setOnClickListener {
                if (onConfirm == null) dialog.dismiss() else onConfirm(dialog)
            }
        }

        dialog.setOnShowListener { styleWindow(dialog.window, activity) }
        dialog.show()
        sizeWindow(dialog.window, activity)
        return dialog
    }

    private fun createDialog(
        activity: AppCompatActivity,
        title: String,
        message: String,
        kind: Kind,
        cancelText: String?,
        confirmText: String,
        onCancel: () -> Unit,
        onConfirm: () -> Unit,
        eyebrow: String? = null,
        mark: String? = null
    ): AlertDialog {
        val root = activity.layoutInflater.inflate(R.layout.dialog_fami_nati, null, false)
        val dialog = MaterialAlertDialogBuilder(activity)
            .setView(root)
            .create()

        bindCommon(root, title, message, kind, eyebrow, mark)
        root.findViewById<View>(R.id.btnDialogClose).setOnClickListener {
            dialog.dismiss()
            onCancel()
        }

        val cancel = root.findViewById<MaterialButton>(R.id.btnDialogCancel)
        if (cancelText == null) {
            cancel.visibility = View.GONE
        } else {
            cancel.text = cancelText
            cancel.setOnClickListener {
                dialog.dismiss()
                onCancel()
            }
        }

        root.findViewById<MaterialButton>(R.id.btnDialogConfirm).apply {
            text = confirmText
            setOnClickListener {
                dialog.dismiss()
                onConfirm()
            }
        }

        dialog.setOnShowListener { styleWindow(dialog.window, activity) }
        return dialog
    }

    private fun bindCommon(
        root: View,
        title: String,
        message: String?,
        kind: Kind,
        eyebrowOverride: String? = null,
        markOverride: String? = null
    ) {
        root.findViewById<TextView>(R.id.tvDialogTitle).text = title
        root.findViewById<TextView>(R.id.tvDialogEyebrow).text = when (kind) {
            Kind.INFO -> "INFORMACIÓN"
            Kind.CONFIRMATION -> "CONFIRMACIÓN"
            Kind.SUCCESS -> "OPERACIÓN EXITOSA"
            Kind.WARNING -> "ATENCIÓN"
            Kind.ERROR -> "NO SE PUDO COMPLETAR"
        }
        val messageView = root.findViewById<TextView>(R.id.tvDialogMessage)
        if (message.isNullOrBlank()) {
            messageView.visibility = View.GONE
        } else {
            messageView.visibility = View.VISIBLE
            messageView.text = message
        }

        val iconContainer = root.findViewById<MaterialCardView>(R.id.dialogIconContainer)
        val mark = root.findViewById<TextView>(R.id.tvDialogMark)
        val confirmButton = root.findViewById<MaterialButton>(R.id.btnDialogConfirm)
        val buttonIsDestructive = kind == Kind.WARNING || kind == Kind.ERROR
        // Botón principal siempre visible: azul marino (normal) o rojo (acciones delicadas), texto blanco.
        confirmButton.backgroundTintList = ColorStateList.valueOf(
            color(root, if (buttonIsDestructive) R.color.fn_danger else R.color.fn_navy)
        )
        confirmButton.setTextColor(color(root, R.color.white))
        when (kind) {
            Kind.INFO -> {
                iconContainer.setCardBackgroundColor(color(root, R.color.fn_background))
                mark.text = "i"
                mark.setTextColor(color(root, R.color.fn_navy))
            }
            Kind.CONFIRMATION -> {
                iconContainer.setCardBackgroundColor(color(root, R.color.fn_mint))
                mark.text = "?"
                mark.setTextColor(color(root, R.color.fn_navy))
            }
            Kind.SUCCESS -> {
                iconContainer.setCardBackgroundColor(color(root, R.color.fn_mint))
                mark.text = "✓"
                mark.setTextColor(color(root, R.color.fn_navy))
            }
            Kind.WARNING -> {
                iconContainer.setCardBackgroundColor(color(root, R.color.fn_danger_soft))
                mark.text = "!"
                mark.setTextColor(color(root, R.color.fn_danger))
            }
            Kind.ERROR -> {
                iconContainer.setCardBackgroundColor(color(root, R.color.fn_error))
                mark.text = "!"
                mark.setTextColor(color(root, R.color.white))
            }
        }

        // Textos personalizados (por ejemplo "NUEVA VENTA" y "+") para formularios de creación.
        if (eyebrowOverride != null) root.findViewById<TextView>(R.id.tvDialogEyebrow).text = eyebrowOverride
        if (markOverride != null) mark.text = markOverride
    }

    private fun color(view: View, colorRes: Int): Int =
        ContextCompat.getColor(view.context, colorRes)

    private fun styleWindow(window: Window?, activity: AppCompatActivity) {
        window ?: return
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setDimAmount(0.42f)
        // Permite que el diálogo se ajuste cuando aparece el teclado.
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        sizeWindow(window, activity)
    }

    private fun sizeWindow(window: Window?, activity: AppCompatActivity) {
        window ?: return
        val width = (activity.resources.displayMetrics.widthPixels * 0.92f).toInt()
        window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
    }
}
