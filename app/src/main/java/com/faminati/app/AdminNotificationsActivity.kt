package com.faminati.app

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.faminati.app.data.remote.AdminNotificationRepository
import com.faminati.app.databinding.ActivityAdminNotificationsBinding
import com.faminati.app.ui.SystemBarInsets
import com.google.firebase.firestore.ListenerRegistration

/**
 * Centro de notificaciones administrativas de Fami Nati.
 */
class AdminNotificationsActivity : AppCompatActivity() {

    private lateinit var binding: ActivityAdminNotificationsBinding
    private lateinit var natilleraId: String

    private var minorListener: ListenerRegistration? = null
    private var loanListener: ListenerRegistration? = null

    private var minorLoaded = false
    private var loanLoaded = false
    private var hasError = false

    private val notificationRepository by lazy {
        AdminNotificationRepository()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityAdminNotificationsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Aplicar los espacios seguros reutilizables de Fami Nati.
        SystemBarInsets.apply(
            root = binding.root,
            window = window
        )

        natilleraId = intent.getStringExtra(EXTRA_NATILLERA).orEmpty()
        val role = intent.getStringExtra(EXTRA_ROLE)

        if (role != "ADMIN" || natilleraId.isBlank()) {
            Toast.makeText(
                this,
                "No tienes permiso para consultar estas notificaciones.",
                Toast.LENGTH_LONG
            ).show()
            finish()
            return
        }

        binding.btnBack.setOnClickListener { finish() }

        binding.cardMinorRequests.setOnClickListener {
            startActivity(
                Intent(this, MinorAccountsActivity::class.java).apply {
                    putExtra(
                        MinorAccountsActivity.EXTRA_NATILLERA,
                        natilleraId
                    )
                    putExtra(
                        MinorAccountsActivity.EXTRA_ROLE,
                        "ADMIN"
                    )
                }
            )
        }

        binding.cardLoanRequests.setOnClickListener {
            startActivity(
                Intent(this, LoanRequestsActivity::class.java).apply {
                    putExtra(
                        LoanRequestsActivity.EXTRA_NATILLERA,
                        natilleraId
                    )
                    putExtra(
                        LoanRequestsActivity.EXTRA_ROLE,
                        "ADMIN"
                    )
                }
            )
        }
    }

    override fun onStart() {
        super.onStart()
        startListening()
    }

    override fun onStop() {
        minorListener?.remove()
        loanListener?.remove()
        minorListener = null
        loanListener = null

        super.onStop()
    }

    private fun startListening() {
        if (minorListener != null || loanListener != null) return

        if (natilleraId.isBlank()) return

        minorLoaded = false
        loanLoaded = false
        hasError = false

        binding.progressNotifications.visibility = View.VISIBLE
        binding.tvNotificationMessage.visibility = View.GONE

        minorListener =
            notificationRepository.observePendingMinorRequests(
                natilleraId = natilleraId,
                onCountChanged = { count ->
                    binding.tvMinorPendingCount.text = displayCount(count)
                    minorLoaded = true
                    updateLoadState()
                },
                onError = { exception ->
                    showError(
                        "No se pudieron consultar las solicitudes de menores."
                    )
                }
            )

        loanListener =
            notificationRepository.observePendingLoanRequests(
                natilleraId = natilleraId,
                onCountChanged = { count ->
                    binding.tvLoanPendingCount.text = displayCount(count)
                    loanLoaded = true
                    updateLoadState()
                },
                onError = { exception ->
                    showError(
                        "No se pudieron consultar las solicitudes de préstamos."
                    )
                }
            )
    }

    private fun updateLoadState() {
        if (minorLoaded && loanLoaded && !hasError) {
            binding.progressNotifications.visibility = View.GONE
            binding.tvNotificationMessage.visibility = View.VISIBLE
            binding.tvNotificationMessage.text =
                "Los contadores están actualizados."
            binding.tvNotificationMessage.setTextColor(
                getColor(R.color.fn_success)
            )
        }
    }

    private fun showError(message: String) {
        hasError = true
        binding.progressNotifications.visibility = View.GONE
        binding.tvNotificationMessage.visibility = View.VISIBLE
        binding.tvNotificationMessage.text = message
        binding.tvNotificationMessage.setTextColor(
            getColor(R.color.fn_error)
        )
    }

    private fun displayCount(count: Int): String =
        if (count > 99) "99+" else count.coerceAtLeast(0).toString()

    companion object {
        const val EXTRA_NATILLERA =
            "com.faminati.app.NOTIFICATIONS_NATILLERA"

        const val EXTRA_ROLE =
            "com.faminati.app.NOTIFICATIONS_ROLE"
    }
}