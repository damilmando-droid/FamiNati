package com.faminati.app.ui

import android.view.View
import android.view.Window
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Gestiona los espacios seguros de las barras del sistema.
 *
 * Reutilizable desde cualquier Activity que necesite evitar que
 * su contenido quede debajo de la barra de estado o navegación.
 */
object SystemBarInsets {

    /**
     * Aplica los espacios de las barras del sistema conservando
     * el padding que ya esté definido en el XML.
     *
     * @param root Vista raíz de la pantalla.
     * @param window Ventana de la Activity.
     * @param lightStatusBar true para iconos oscuros en la barra superior.
     * @param lightNavigationBar true para iconos oscuros en la navegación.
     */
    fun apply(
        root: View,
        window: Window,
        lightStatusBar: Boolean = true,
        lightNavigationBar: Boolean = true
    ) {
        // Guardar el padding original para no duplicarlo al actualizar insets.
        val initialLeft = root.paddingLeft
        val initialTop = root.paddingTop
        val initialRight = root.paddingRight
        val initialBottom = root.paddingBottom

        // Mantener el contenido dentro del área visible y segura.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->

            val safeInsets = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout()
            )

            view.setPadding(
                initialLeft + safeInsets.left,
                initialTop + safeInsets.top,
                initialRight + safeInsets.right,
                initialBottom + safeInsets.bottom
            )

            // Permitir que otras vistas sigan recibiendo los insets.
            insets
        }

        // Solicitar a Android que calcule y aplique los insets.
        ViewCompat.requestApplyInsets(root)

        // Adaptar el color de los iconos al diseño de la aplicación.
        WindowInsetsControllerCompat(
            window,
            window.decorView
        ).apply {
            isAppearanceLightStatusBars = lightStatusBar
            isAppearanceLightNavigationBars = lightNavigationBar
        }
    }
}
