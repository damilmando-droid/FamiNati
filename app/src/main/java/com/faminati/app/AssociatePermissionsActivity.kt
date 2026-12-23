package com.faminati.app

import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.faminati.app.data.remote.AssociateRepository
import com.faminati.app.databinding.ActivityAssociatePermissionsBinding
import com.faminati.app.feature.associates.AssociatePermissionCatalog
import com.faminati.app.feature.associates.AssociatePermissionOption
import com.faminati.app.feature.associates.AssociatePermissionsUiState
import com.faminati.app.feature.associates.AssociatePermissionsViewModel
import com.faminati.app.feature.associates.AssociatePermissionsViewModelFactory
import com.faminati.app.ui.SystemBarInsets
import com.google.android.material.card.MaterialCardView
import com.google.android.material.checkbox.MaterialCheckBox
import kotlinx.coroutines.launch

/**
 * Permite al administrador configurar la visibilidad de cada asociado.
 */
class AssociatePermissionsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAssociatePermissionsBinding
    private lateinit var viewModel: AssociatePermissionsViewModel

    private lateinit var associateUid: String
    private var optionsRendered = false

    private val permissionChecks =
        linkedMapOf<String, MaterialCheckBox>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityAssociatePermissionsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Aplicar los espacios seguros reutilizables de Fami Nati.
        SystemBarInsets.apply(
            root = binding.root,
            window = window
        )

        associateUid = intent.getStringExtra(EXTRA_UID).orEmpty()
        val associateName =
            intent.getStringExtra(EXTRA_NAME) ?: "Asociado"
        val role = intent.getStringExtra(EXTRA_ROLE)

        // Protección de navegación; Firestore aplica la seguridad real.
        if (role != "ADMIN" || associateUid.isBlank()) {
            finish()
            return
        }

        binding.tvAssociateName.text = associateName
        binding.btnBack.setOnClickListener { finish() }

        viewModel = ViewModelProvider(
            this,
            AssociatePermissionsViewModelFactory(
                AssociateRepository(applicationContext)
            )
        )[AssociatePermissionsViewModel::class.java]

        binding.btnSavePermissions.setOnClickListener {
            val selected = permissionChecks.mapValues { entry ->
                entry.value.isChecked
            }

            viewModel.save(
                uid = associateUid,
                selectedPermissions = selected
            )
        }

        observeState()
        viewModel.load(associateUid)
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

    private fun render(state: AssociatePermissionsUiState) {
        val busy = state.isLoading || state.isSaving

        binding.progressPermissions.visibility =
            if (busy) View.VISIBLE else View.GONE

        binding.btnSavePermissions.isEnabled =
            !busy && optionsRendered

        binding.btnSavePermissions.text = when {
            state.isSaving -> "Guardando..."
            else -> "Guardar permisos"
        }

        if (state.message.isNullOrBlank()) {
            binding.tvPermissionsMessage.visibility = View.GONE
        } else {
            binding.tvPermissionsMessage.visibility = View.VISIBLE
            binding.tvPermissionsMessage.text = state.message
            binding.tvPermissionsMessage.setTextColor(
                getColor(
                    if (state.isError) R.color.fn_error
                    else R.color.fn_success
                )
            )
        }

        if (!optionsRendered && state.permissions.isNotEmpty()) {
            buildPermissionOptions(state.permissions)
            optionsRendered = true
            binding.btnSavePermissions.isEnabled = !busy
        }
    }

    /**
     * Construye la lista a partir del catálogo central de permisos.
     */
    private fun buildPermissionOptions(
        values: Map<String, Boolean>
    ) {
        binding.llPermissionOptions.removeAllViews()
        permissionChecks.clear()

        var lastGroup: String? = null

        AssociatePermissionCatalog.options.forEach { option ->
            if (option.group != lastGroup) {
                addGroupTitle(option.group)
                lastGroup = option.group
            }

            addPermissionCard(
                option = option,
                enabled = values[option.key] ?: option.defaultEnabled
            )
        }
    }

    private fun addGroupTitle(title: String) {
        val label = TextView(this).apply {
            text = title
            textSize = 12f
            setTextColor(getColor(R.color.fn_teal_dark))
            setTypeface(null, Typeface.BOLD)
            letterSpacing = 0.07f
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(14)
                bottomMargin = dp(8)
            }
        }

        binding.llPermissionOptions.addView(label)
    }

    private fun addPermissionCard(
        option: AssociatePermissionOption,
        enabled: Boolean
    ) {
        val card = MaterialCardView(this).apply {
            radius = dp(16).toFloat()
            cardElevation = 0f
            strokeWidth = dp(1)
            setStrokeColor(getColor(R.color.fn_border))
            setCardBackgroundColor(getColor(R.color.white))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
            isClickable = true
            isFocusable = true
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }

        val textColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        }

        val title = TextView(this).apply {
            text = option.title
            textSize = 15f
            setTextColor(getColor(R.color.fn_navy))
            setTypeface(null, Typeface.BOLD)
        }

        val description = TextView(this).apply {
            text = option.description
            textSize = 12f
            setTextColor(getColor(R.color.fn_text_secondary))
            setLineSpacing(dp(2).toFloat(), 1f)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(5)
            }
        }

        textColumn.addView(title)
        textColumn.addView(description)

        val check = MaterialCheckBox(this).apply {
            isChecked = enabled
            contentDescription = option.title
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(8)
            }
        }

        permissionChecks[option.key] = check

        // Permitir pulsar en la tarjeta, además del interruptor.
        textColumn.setOnClickListener {
            check.isChecked = !check.isChecked
        }

        card.setOnClickListener {
            check.isChecked = !check.isChecked
        }

        row.addView(textColumn)
        row.addView(check)
        card.addView(row)
        binding.llPermissionOptions.addView(card)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_UID = "com.faminati.app.PERMISSION_UID"
        const val EXTRA_NAME = "com.faminati.app.PERMISSION_NAME"
        const val EXTRA_ROLE = "com.faminati.app.PERMISSION_ROLE"
    }
}