package com.faminati.app

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.animation.AnimationUtils
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.faminati.app.data.remote.AuthRepository
import com.faminati.app.databinding.ActivityLoginBinding
import com.faminati.app.feature.auth.LoginUiState
import com.faminati.app.feature.auth.LoginViewModel
import com.faminati.app.feature.auth.LoginViewModelFactory
import com.google.firebase.FirebaseApp
import kotlinx.coroutines.launch
import kotlin.jvm.java
import com.faminati.app.ui.SystemBarInsets

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private lateinit var loginViewModel: LoginViewModel
    private var hasNavigated = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Aplicar los espacios seguros reutilizables de Fami Nati.
        SystemBarInsets.apply(
            root = binding.root,
            window = window
        )

        // Presenta el formulario con una animación suave.
        binding.loginContent.startAnimation(
            AnimationUtils.loadAnimation(this, R.anim.fade_slide_up)
        )

        // Verifica que la configuración de Firebase esté disponible.
        try {
            val firebaseApp = FirebaseApp.initializeApp(applicationContext)

            if (firebaseApp == null) {
                showStartupError(
                    "No se encontró la configuración de Firebase. Revisa google-services.json."
                )
                return
            }
        } catch (exception: Exception) {
            showStartupError(
                "No se pudo inicializar Firebase. Comprueba la configuración."
            )
            return
        }

        configureLogin()
        observeLoginState()
    }

    private fun configureLogin() {
        loginViewModel = ViewModelProvider(
            this,
            LoginViewModelFactory(AuthRepository())
        )[LoginViewModel::class.java]

        binding.btnLogin.setOnClickListener {
            binding.tilEmail.error = null
            binding.tilPassword.error = null

            loginViewModel.login(
                emailInput = binding.etEmail.text?.toString().orEmpty(),
                password = binding.etPassword.text?.toString().orEmpty()
            )
        }

        binding.etPassword.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                binding.btnLogin.performClick()
                true
            } else {
                false
            }
        }
    }

    private fun observeLoginState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                loginViewModel.uiState.collect { state ->
                    renderLoginState(state)
                }
            }
        }
    }

    /**
     * Actualiza mensajes, progreso y habilitación del formulario.
     */
    private fun renderLoginState(state: LoginUiState) {
        binding.loginProgress.visibility =
            if (state.isLoading) View.VISIBLE else View.GONE

        binding.btnLogin.isEnabled = !state.isLoading
        binding.btnLogin.text =
            if (state.isLoading) "Validando cuenta..." else "Iniciar sesión"

        if (state.message.isNullOrBlank()) {
            binding.tvLoginMessage.visibility = View.GONE
        } else {
            binding.tvLoginMessage.text = state.message
            binding.tvLoginMessage.visibility = View.VISIBLE

            val color = if (state.isError) {
                R.color.fn_error
            } else {
                R.color.fn_teal_dark
            }

            binding.tvLoginMessage.setTextColor(getColor(color))
        }

        val profile = state.profile

        if (state.isSuccess && profile != null && !hasNavigated) {
            hasNavigated = true

            val intent = Intent(this, DashboardActivity::class.java).apply {
                putExtra(DashboardActivity.EXTRA_NAME, profile.nombre)
                putExtra(DashboardActivity.EXTRA_ROLE, profile.rol)
                putExtra(DashboardActivity.EXTRA_NATILLERA, profile.natilleraId)
            }

            startActivity(intent)
            finish()
        }
    }

    private fun showStartupError(message: String) {
        binding.tvLoginMessage.text = message
        binding.tvLoginMessage.visibility = View.VISIBLE
        binding.tvLoginMessage.setTextColor(getColor(R.color.fn_error))
        binding.btnLogin.isEnabled = false
    }
}