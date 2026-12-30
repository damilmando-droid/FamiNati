package com.faminati.app

import android.content.Intent
import android.util.Patterns
import android.view.View
import android.widget.TextView
import android.widget.Toast
import android.os.Bundle
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.faminati.app.data.remote.AssociateRepository
import com.faminati.app.databinding.ActivityAssociateManagementBinding
import com.faminati.app.databinding.DialogCreateAssociateBinding
import com.faminati.app.feature.associates.AssociateProfile
import com.faminati.app.feature.associates.AssociateUiState
import com.faminati.app.feature.associates.AssociateViewModel
import com.faminati.app.feature.associates.AssociateViewModelFactory
import com.faminati.app.ui.SystemBarInsets
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.faminati.app.ui.dialog.FamiNatiDialogs
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch

/**
 * Consulta y administra los asociados de la natillera.
 */
class AssociateManagementActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAssociateManagementBinding
    private lateinit var viewModel: AssociateViewModel
    private lateinit var natilleraId: String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityAssociateManagementBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Aplicar los espacios seguros reutilizables de Fami Nati.
        SystemBarInsets.apply(
            root = binding.root,
            window = window
        )

        natilleraId = intent.getStringExtra(EXTRA_NATILLERA).orEmpty()
        val role = intent.getStringExtra(EXTRA_ROLE)

        if (role != "ADMIN") {
            Toast.makeText(
                this,
                "No tienes permiso para gestionar asociados.",
                Toast.LENGTH_LONG
            ).show()
            finish()
            return
        }

        binding.tvNatillera.text = "Natillera: $natilleraId"
        binding.btnBack.setOnClickListener { finish() }

        viewModel = ViewModelProvider(
            this,
            AssociateViewModelFactory(
                AssociateRepository(applicationContext)
            )
        )[AssociateViewModel::class.java]

        binding.btnAddAssociate.setOnClickListener {
            showCreateAssociateDialog()
        }

        binding.btnRefresh.setOnClickListener {
            viewModel.load(natilleraId)
        }

        observeState()
        viewModel.load(natilleraId)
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

    private fun render(state: AssociateUiState) {
        val busy = state.isLoading ||
                state.isCreating ||
                state.updatingUid != null

        binding.progressAssociates.visibility =
            if (busy) View.VISIBLE else View.GONE

        binding.btnRefresh.isEnabled = !busy
        binding.btnAddAssociate.isEnabled = !busy

        if (state.message.isNullOrBlank()) {
            binding.tvAssociateMessage.visibility = View.GONE
        } else {
            binding.tvAssociateMessage.visibility = View.VISIBLE
            binding.tvAssociateMessage.text = state.message
            binding.tvAssociateMessage.setTextColor(
                getColor(
                    if (state.isError) R.color.fn_error
                    else R.color.fn_text_secondary
                )
            )
        }

        binding.llAssociates.removeAllViews()

        state.associates.forEach { associate ->
            addAssociateRow(associate, busy)
        }
    }

    /** Formulario para crear una cuenta de asociado con el diálogo reutilizable de Fami Nati. */
    private fun showCreateAssociateDialog() {
        val dialogBinding =
            DialogCreateAssociateBinding.inflate(layoutInflater)

        FamiNatiDialogs.custom(
            activity = this,
            title = "Nuevo asociado",
            content = dialogBinding.root,
            buttonText = "Crear cuenta",
            cancelText = "Cancelar",
            eyebrow = "NUEVO ASOCIADO",
            mark = "+",
            onConfirm = { dialog ->
                val name = dialogBinding.etName.text
                    ?.toString()
                    ?.trim()
                    .orEmpty()

                val email = dialogBinding.etEmail.text
                    ?.toString()
                    ?.trim()
                    .orEmpty()

                dialogBinding.tilName.error = null
                dialogBinding.tilEmail.error = null

                if (name.length !in 2..100) {
                    dialogBinding.tilName.error =
                        "Escribe un nombre de entre 2 y 100 caracteres."
                    return@custom
                }

                if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
                    dialogBinding.tilEmail.error =
                        "Escribe un correo electrónico válido."
                    return@custom
                }

                dialog.dismiss()
                viewModel.createAssociate(
                    name = name,
                    email = email,
                    natilleraId = natilleraId
                )
            }
        )
    }

    private fun addAssociateRow(
        associate: AssociateProfile,
        isBusy: Boolean
    ) {
        val row = layoutInflater.inflate(
            R.layout.item_associate,
            binding.llAssociates,
            false
        )

        val name = row.findViewById<TextView>(R.id.tvAssociateName)
        val status = row.findViewById<TextView>(R.id.tvAssociateStatus)
        val activeSwitch =
            row.findViewById<SwitchMaterial>(R.id.switchActive)
        val permissionsButton =
            row.findViewById<View>(R.id.btnPermissions)
        val retirementButton =
            row.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnPrepareRetirement)

        name.text = associate.nombre
        status.text = if (associate.activo) {
            "Cuenta activa"
        } else {
            "Cuenta desactivada"
        }

        status.setTextColor(
            getColor(
                if (associate.activo) R.color.fn_success
                else R.color.fn_error
            )
        )

        activeSwitch.setOnCheckedChangeListener(null)
        activeSwitch.isChecked = associate.activo
        activeSwitch.isEnabled = !isBusy

        activeSwitch.setOnCheckedChangeListener { _, isChecked ->
            viewModel.updateActive(associate, isChecked)
        }

        retirementButton.isEnabled = !isBusy && associate.activo
        retirementButton.setOnClickListener {
            startActivity(
                Intent(this, RetirementPreviewActivity::class.java).apply {
                    putExtra(RetirementPreviewActivity.EXTRA_NATILLERA, natilleraId)
                    putExtra(RetirementPreviewActivity.EXTRA_ASSOCIATE_UID, associate.uid)
                    putExtra(RetirementPreviewActivity.EXTRA_ASSOCIATE_NAME, associate.nombre)
                    putExtra(RetirementPreviewActivity.EXTRA_ROLE, "ADMIN")
                }
            )
        }

        permissionsButton.isEnabled = !isBusy
        permissionsButton.setOnClickListener {
            startActivity(
                Intent(
                    this,
                    AssociatePermissionsActivity::class.java
                ).apply {
                    putExtra(
                        AssociatePermissionsActivity.EXTRA_UID,
                        associate.uid
                    )
                    putExtra(
                        AssociatePermissionsActivity.EXTRA_NAME,
                        associate.nombre
                    )
                    putExtra(
                        AssociatePermissionsActivity.EXTRA_ROLE,
                        "ADMIN"
                    )
                }
            )
        }

        binding.llAssociates.addView(row)
    }

    companion object {
        const val EXTRA_NATILLERA =
            "com.faminati.app.ASSOCIATE_NATILLERA"

        const val EXTRA_ROLE =
            "com.faminati.app.ASSOCIATE_ROLE"
    }
}