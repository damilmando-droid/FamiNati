package com.faminati.app

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import android.widget.Toast
import com.faminati.app.databinding.ActivitySettingsBinding
import com.faminati.app.ui.SystemBarInsets
import com.google.firebase.auth.FirebaseAuth

/** Ajustes locales de presentación para el menú principal. */
class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        SystemBarInsets.apply(
            root = binding.root,
            window = window
        )

        loadCurrentPreference()

        binding.btnBackSettings.setOnClickListener {
            finish()
        }

        binding.btnSaveSettings.setOnClickListener {
            savePreference()
        }
    }

    private fun loadCurrentPreference() {
        val preferenceKey = DashboardPreferences.keyForUser(
            FirebaseAuth.getInstance().currentUser?.uid
        )
        val currentView = getSharedPreferences(
            DashboardPreferences.PREFS_NAME,
            MODE_PRIVATE
        ).getString(
            preferenceKey,
            DashboardPreferences.VIEW_LIST
        )

        binding.rbGridView.isChecked = currentView == DashboardPreferences.VIEW_GRID
        binding.rbListView.isChecked = currentView != DashboardPreferences.VIEW_GRID
    }

    private fun savePreference() {
        val selectedId = binding.rgMenuView.checkedRadioButtonId
        if (selectedId == -1) {
            Toast.makeText(
                this,
                "Selecciona una presentación para el menú.",
                Toast.LENGTH_SHORT
            ).show()
            return
        }

        val selectedView = when (selectedId) {
            binding.rbGridView.id -> DashboardPreferences.VIEW_GRID
            binding.rbListView.id -> DashboardPreferences.VIEW_LIST
            else -> {
                Toast.makeText(
                    this,
                    "La opción seleccionada no es válida.",
                    Toast.LENGTH_SHORT
                ).show()
                return
            }
        }

        val preferenceKey = DashboardPreferences.keyForUser(
            FirebaseAuth.getInstance().currentUser?.uid
        )
        val saved = getSharedPreferences(
            DashboardPreferences.PREFS_NAME,
            MODE_PRIVATE
        ).edit()
            .putString(preferenceKey, selectedView)
            .commit()

        if (!saved) {
            Toast.makeText(
                this,
                "No se pudo guardar la preferencia. Inténtalo nuevamente.",
                Toast.LENGTH_LONG
            ).show()
            return
        }

        setResult(RESULT_OK)
        finish()
    }
}
