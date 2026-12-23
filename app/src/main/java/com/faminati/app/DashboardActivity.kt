package com.faminati.app

import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.faminati.app.data.remote.AdminNotificationRepository
import com.faminati.app.data.remote.AuthRepository
import com.faminati.app.databinding.ActivityDashboardBinding
import com.faminati.app.ui.SystemBarInsets
import com.faminati.app.ui.navigation.LoanNavigation
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration

class DashboardActivity : AppCompatActivity() {

    private lateinit var binding: ActivityDashboardBinding

    private var currentRole: String = ""
    private var currentNatilleraId: String = ""

    private var minorNotificationListener: ListenerRegistration? = null
    private var loanNotificationListener: ListenerRegistration? = null

    private var pendingMinorCount = 0
    private var pendingLoanCount = 0
    private var minorCountLoaded = false
    private var loanCountLoaded = false
    private var notificationLoadError = false

    private val notificationRepository by lazy {
        AdminNotificationRepository()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        binding = ActivityDashboardBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // Aplicar los espacios seguros reutilizables de Fami Nati.
        SystemBarInsets.apply(
            root = binding.root,
            window = window
        )

        val name = intent.getStringExtra(EXTRA_NAME)
            ?.takeIf { it.isNotBlank() }
            ?: "Usuario"
        currentRole = intent.getStringExtra(EXTRA_ROLE) ?: "ASOCIADO"
        currentNatilleraId =
            intent.getStringExtra(EXTRA_NATILLERA).orEmpty()

        // La cabecera muestra únicamente el nombre del usuario.
        binding.tvWelcome.text = name

        configureRoleDashboard()
        configureActivitiesNavigation()
        configureAssociatesNavigation()
        configureMinorNavigation()
        configureLoanNavigation()
        configureSavingsNavigation()
        configureCashboxNavigation()
        configureNotifications()

        binding.btnLogout.setOnClickListener {
            removeNotificationListeners()
            AuthRepository().signOut()

            val loginIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TASK
            }

            startActivity(loginIntent)
            finish()
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            applyDashboardMenuLayout()
        }
    }

    override fun onStart() {
        super.onStart()

        if (currentRole == "ADMIN") {
            startObservingPendingRequests()
        }
    }

    override fun onStop() {
        removeNotificationListeners()
        super.onStop()
    }

    // Organiza únicamente las tarjetas visibles y reconstruye sus parámetros
    // cada vez que cambia la vista. Todas las tarjetas comparten la misma estructura.
    private fun applyDashboardMenuLayout() {
        if (!::binding.isInitialized) return

        val preferences = getSharedPreferences(
            DashboardPreferences.PREFS_NAME,
            MODE_PRIVATE
        )
        val preferenceKey = DashboardPreferences.keyForUser(
            FirebaseAuth.getInstance().currentUser?.uid
        )
        val gridMode = preferences.getString(
            preferenceKey,
            DashboardPreferences.VIEW_LIST
        ) == DashboardPreferences.VIEW_GRID

        val allCards: List<View> = listOf(
            binding.cardAssociates,
            binding.cardMinorAccounts,
            binding.cardSavings.root,
            binding.cardLoanRequests,
            binding.cardLoansCenter.root,
            binding.cardDisbursements.root,
            binding.cardCashbox.root,
            binding.cardActivities.root
        )

        val menu = binding.dashboardMenuGrid
        val visibleCards: List<View> = allCards.filter { view: View ->
            view.visibility == View.VISIBLE
        }

        // Se separan primero las vistas y luego se vuelven a añadir con parámetros
        // nuevos; así no se mezclan LayoutParams de lista y cuadrícula.
        menu.removeAllViews()
        menu.columnCount = if (gridMode) 2 else 1
        menu.rowCount = GridLayout.UNDEFINED

        visibleCards.forEach { card: View ->
            configureMenuCardContent(card, gridMode)

            val params = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED),
                GridLayout.spec(GridLayout.UNDEFINED, 1, GridLayout.FILL, 1f)
            ).apply {
                width = 0
                height = if (gridMode) dp(154) else ViewGroup.LayoutParams.WRAP_CONTENT
                val margin = dp(if (gridMode) 6 else 5)
                setMargins(margin, margin, margin, margin)
            }
            menu.addView(card, params)
        }

        menu.requestLayout()
    }

    // Las tarjetas solo muestran icono y nombre. El bloque del nombre queda
    // centrado en las dos presentaciones, incluso con etiquetas de varias palabras.
    private fun configureMenuCardContent(card: View, gridMode: Boolean) {
        val cardContainer = card as? ViewGroup ?: return
        val content = cardContainer.getChildAt(0) as? LinearLayout ?: return
        if (content.childCount < 2) return

        content.orientation = if (gridMode) {
            LinearLayout.VERTICAL
        } else {
            LinearLayout.HORIZONTAL
        }
        content.gravity = Gravity.CENTER
        content.setPadding(
            dp(if (gridMode) 10 else 16),
            dp(if (gridMode) 12 else 14),
            dp(if (gridMode) 10 else 16),
            dp(if (gridMode) 12 else 14)
        )

        val iconContainer = content.getChildAt(0)
        val iconParams = iconContainer.layoutParams as? LinearLayout.LayoutParams
            ?: LinearLayout.LayoutParams(dp(52), dp(52))
        val iconSize = dp(if (gridMode) 48 else 52)
        iconParams.width = iconSize
        iconParams.height = iconSize
        iconParams.weight = 0f
        iconParams.setMargins(
            0,
            0,
            if (gridMode) 0 else dp(12),
            if (gridMode) dp(10) else 0
        )
        iconContainer.layoutParams = iconParams

        val titleContainer = content.getChildAt(1) as? LinearLayout ?: return
        val titleParams = titleContainer.layoutParams as? LinearLayout.LayoutParams
            ?: LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        titleParams.width = if (gridMode) {
            ViewGroup.LayoutParams.MATCH_PARENT
        } else {
            0
        }
        titleParams.height = ViewGroup.LayoutParams.WRAP_CONTENT
        titleParams.weight = if (gridMode) 0f else 1f
        titleParams.setMargins(0, 0, 0, 0)
        titleContainer.layoutParams = titleParams
        titleContainer.gravity = Gravity.CENTER

        for (index in 0 until titleContainer.childCount) {
            val label = titleContainer.getChildAt(index) as? TextView ?: continue
            label.gravity = Gravity.CENTER
            label.maxLines = 3
            label.ellipsize = android.text.TextUtils.TruncateAt.END
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun configureRoleDashboard() {
        if (currentRole == "ADMIN") {
            binding.tvSectionTitle.text = "Administración"

            binding.cardAssociates.visibility = View.VISIBLE
            binding.cardMinorAccounts.visibility = View.VISIBLE

            binding.cardLoanRequests.visibility = View.VISIBLE
            binding.tvLoanCardTitle.text = "Solicitudes"

            binding.cardSavings.root.visibility = View.VISIBLE
            binding.cardSavings.tvSavingsTitle.text = "Ahorros"

            binding.cardLoansCenter.root.visibility = View.VISIBLE
            binding.cardLoansCenter.tvLoanCenterTitle.text = "Préstamos"

            // Acceso directo para que el administrador desembolse préstamos aprobados.
            binding.cardDisbursements.root.visibility = View.VISIBLE
            binding.cardDisbursements.tvDisbursementTitle.text = "Desembolsos"

            binding.cardCashbox.root.visibility = View.VISIBLE
            binding.cardCashbox.tvCashboxTitle.text = "Caja"

            binding.cardActivities.root.visibility = View.VISIBLE
            binding.cardActivities.tvActivitiesCardTitle.text = "Actividades"

            binding.tvMinorCardTitle.text = "Menores"

        } else {
            binding.tvSectionTitle.text = "Tu natillera"

            binding.cardAssociates.visibility = View.GONE
            binding.cardMinorAccounts.visibility = View.GONE

            binding.cardLoanRequests.visibility = View.VISIBLE
            binding.tvLoanCardTitle.text = "Pedir préstamo"

            binding.cardSavings.root.visibility = View.GONE

            binding.cardLoansCenter.root.visibility = View.VISIBLE
            binding.cardLoansCenter.tvLoanCenterTitle.text = "Mis préstamos"

            // Los desembolsos son una función exclusiva del administrador.
            binding.cardDisbursements.root.visibility = View.GONE

            binding.cardCashbox.root.visibility = View.GONE
            binding.cardActivities.root.visibility = View.GONE

            binding.tvMinorCardTitle.text = "Menores"


            checkSavingsPermission()
            checkMinorPermission()
            checkCashboxPermission()
            checkActivitiesPermission()
        }
    }

    /** Configura la navegación hacia el módulo de actividades. */
    private fun configureActivitiesNavigation() {
        binding.cardActivities.root.setOnClickListener {
            if (currentNatilleraId.isBlank() || currentRole !in setOf("ADMIN", "ASOCIADO")) {
                Toast.makeText(this, "No se encontró una natillera válida.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val canViewResults = currentRole == "ADMIN" ||
                (binding.cardActivities.root.visibility == View.VISIBLE && activitiesCanViewResults)
            startActivity(Intent(this, ActivitiesActivity::class.java).apply {
                putExtra(ActivitiesActivity.EXTRA_NATILLERA, currentNatilleraId)
                putExtra(ActivitiesActivity.EXTRA_ROLE, currentRole)
                putExtra(ActivitiesActivity.EXTRA_CAN_VIEW_RESULTS, canViewResults)
            })
        }
    }

    private var activitiesCanViewResults = true

    /** Muestra el módulo a asociados únicamente con permisos de actividades/resultados. */
    private fun checkActivitiesPermission() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid.isNullOrBlank() || currentNatilleraId.isBlank()) {
            binding.cardActivities.root.visibility = View.GONE
            return
        }
        binding.cardActivities.root.visibility = View.GONE
        FirebaseFirestore.getInstance().collection("users").document(uid).get()
            .addOnSuccessListener { profile ->
                val validAssociate = profile.exists() &&
                    profile.getBoolean("activo") == true &&
                    profile.getString("rol") == "ASOCIADO" &&
                    profile.getString("natilleraId") == currentNatilleraId
                if (!validAssociate) {
                    binding.cardActivities.root.visibility = View.GONE
                    return@addOnSuccessListener
                }
                val permissions = profile.get("permisos") as? Map<*, *>
                val hasActivities = permissions?.get("actividadesRealizadas") as? Boolean ?: true
                activitiesCanViewResults = permissions?.get("resultadosActividades") as? Boolean ?: true
                if (hasActivities || activitiesCanViewResults) {
                    binding.cardActivities.root.visibility = View.VISIBLE
                    binding.cardActivities.tvActivitiesCardTitle.text = "Actividades"
                    applyDashboardMenuLayout()
                }
            }
            .addOnFailureListener {
                binding.cardActivities.root.visibility = View.GONE
            }
    }

    /** Abre la gestión de solicitudes sin mezclarla con los pagos. */
    private fun configureLoanNavigation() {
        binding.cardLoanRequests.setOnClickListener {
            if (currentRole !in setOf("ADMIN", "ASOCIADO")) {
                Toast.makeText(
                    this,
                    "Tu cuenta no tiene un rol válido.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            startActivity(
                Intent(this, LoanRequestsActivity::class.java).apply {
                    putExtra(LoanRequestsActivity.EXTRA_NATILLERA, currentNatilleraId)
                    putExtra(LoanRequestsActivity.EXTRA_ROLE, currentRole)
                }
            )
        }

        // Este acceso lleva al centro de préstamos, desembolsos y pagos.
        // Para asociados, la Activity solo permite lectura e historial.
        binding.cardLoansCenter.root.setOnClickListener {
            LoanNavigation.openLoanCenter(
                activity = this,
                natilleraId = currentNatilleraId,
                role = currentRole
            )
        }

        // Abre directamente la pantalla que lista préstamos aprobados pendientes
        // de desembolso. Este acceso solo se muestra al administrador.
        binding.cardDisbursements.root.setOnClickListener {
            if (currentRole != "ADMIN" || currentNatilleraId.isBlank()) {
                Toast.makeText(
                    this,
                    "Solo el administrador puede gestionar desembolsos.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            startActivity(
                Intent(this, LoanDisbursementActivity::class.java).apply {
                    putExtra(
                        LoanDisbursementActivity.EXTRA_NATILLERA,
                        currentNatilleraId
                    )
                    putExtra(
                        LoanDisbursementActivity.EXTRA_ROLE,
                        currentRole
                    )
                }
            )
        }
    }

    /**
     * El administrador registra aportes; el asociado consulta sus propios
     * movimientos en una pantalla independiente de solo lectura.
     */
    private fun configureSavingsNavigation() {
        val openSavings = {
            if (currentNatilleraId.isBlank()) {
                Toast.makeText(
                    this,
                    "No se encontró una natillera asignada.",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                when (currentRole) {
                    "ADMIN" -> startActivity(
                        Intent(this, SavingsActivity::class.java).apply {
                            putExtra(SavingsActivity.EXTRA_NATILLERA, currentNatilleraId)
                            putExtra(SavingsActivity.EXTRA_ROLE, currentRole)
                        }
                    )
                    "ASOCIADO" -> startActivity(
                        Intent(this, MySavingsActivity::class.java).apply {
                            putExtra(MySavingsActivity.EXTRA_NATILLERA, currentNatilleraId)
                            putExtra(MySavingsActivity.EXTRA_ROLE, currentRole)
                        }
                    )
                    else -> Toast.makeText(
                        this,
                        "Tu cuenta no tiene un rol válido para consultar ahorros.",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        binding.cardSavings.root.setOnClickListener { openSavings() }
    }

    /** Muestra la tarjeta de consulta solo cuando el perfil tiene algún permiso de ahorro. */
    private fun checkSavingsPermission() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid.isNullOrBlank() || currentNatilleraId.isBlank()) {
            binding.cardSavings.root.visibility = View.GONE
            return
        }

        binding.cardSavings.root.visibility = View.GONE
        FirebaseFirestore.getInstance()
            .collection("users")
            .document(uid)
            .get()
            .addOnSuccessListener { document ->
                val validAssociate = document.exists() &&
                    document.getBoolean("activo") == true &&
                    document.getString("rol") == "ASOCIADO" &&
                    document.getString("natilleraId") == currentNatilleraId

                if (!validAssociate) {
                    binding.cardSavings.root.visibility = View.GONE
                    return@addOnSuccessListener
                }

                val hasPermissionsField = document.contains("permisos")
                val permissions = document.get("permisos") as? Map<*, *>
                if (hasPermissionsField && permissions == null) {
                    binding.cardSavings.root.visibility = View.GONE
                    return@addOnSuccessListener
                }
                val canViewOwn = if (permissions == null || !permissions.containsKey("miAhorroAcumulado")) {
                    true
                } else {
                    permissions["miAhorroAcumulado"] == true
                }
                val canViewMinors = if (permissions == null || !permissions.containsKey("ahorrosMenoresACargo")) {
                    true
                } else {
                    permissions["ahorrosMenoresACargo"] == true
                }

                if (!canViewOwn && !canViewMinors) {
                    binding.cardSavings.root.visibility = View.GONE
                    return@addOnSuccessListener
                }

                binding.cardSavings.root.visibility = View.VISIBLE
                when {
                    canViewOwn && canViewMinors -> {
                        binding.cardSavings.tvSavingsTitle.text = "Mis ahorros"
                    }
                    canViewOwn -> {
                        binding.cardSavings.tvSavingsTitle.text = "Mis ahorros"
                    }
                    else -> {
                        binding.cardSavings.tvSavingsTitle.text = "Ahorros de menores"
                    }
                }
                applyDashboardMenuLayout()
            }
            .addOnFailureListener {
                binding.cardSavings.root.visibility = View.GONE
                applyDashboardMenuLayout()
            }
    }

    /**
     * Acceso al libro de caja. Los asociados solo ven la tarjeta si el
     * permiso movimientosGeneralesCaja está explícitamente habilitado.
     */
    private fun configureCashboxNavigation() {
        val openCashbox = {
            if (currentRole !in setOf("ADMIN", "ASOCIADO") || currentNatilleraId.isBlank()) {
                Toast.makeText(
                    this,
                    "No se encontró una natillera o un perfil válido para abrir la caja.",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                startActivity(
                    Intent(this, CashboxActivity::class.java)
                        .putExtra(CashboxActivity.EXTRA_NATILLERA, currentNatilleraId)
                        .putExtra(CashboxActivity.EXTRA_ROLE, currentRole)
                )
            }
        }
        binding.cardCashbox.root.setOnClickListener { openCashbox() }
    }

    private fun checkCashboxPermission() {
        if (currentRole == "ADMIN") {
            binding.cardCashbox.root.visibility = View.VISIBLE
            return
        }
        val uid = FirebaseAuth.getInstance().currentUser?.uid
        if (uid.isNullOrBlank()) {
            binding.cardCashbox.root.visibility = View.GONE
            return
        }
        FirebaseFirestore.getInstance()
            .collection("users")
            .document(uid)
            .get()
            .addOnSuccessListener { document ->
                val permissions = document.get("permisos") as? Map<*, *>
                val allowed = permissions?.get("movimientosGeneralesCaja") as? Boolean ?: false
                val active = document.getBoolean("activo") == true
                val isAssociate = document.getString("rol") == "ASOCIADO"
                val belongsToNatillera = document.getString("natilleraId") == currentNatilleraId
                binding.cardCashbox.root.visibility = if (
                    document.exists() && active && isAssociate && belongsToNatillera && allowed
                ) View.VISIBLE else View.GONE
                if (allowed) {
                    binding.cardCashbox.tvCashboxTitle.text = "Caja"
                }
                applyDashboardMenuLayout()
            }
            .addOnFailureListener {
                binding.cardCashbox.root.visibility = View.GONE
                applyDashboardMenuLayout()
            }
    }

    private fun checkMinorPermission() {
        val uid = FirebaseAuth.getInstance().currentUser?.uid

        if (uid.isNullOrBlank()) {
            binding.cardMinorAccounts.visibility = View.GONE
            return
        }

        FirebaseFirestore.getInstance()
            .collection("users")
            .document(uid)
            .get()
            .addOnSuccessListener { document ->

                val permissions =
                    document.get("permisos") as? Map<*, *>

                val allowed =
                    permissions?.get("ahorrosMenoresACargo") as? Boolean
                        ?: true

                val active = document.getBoolean("activo") == true
                val isAssociate =
                    document.getString("rol") == "ASOCIADO"

                binding.cardMinorAccounts.visibility =
                    if (document.exists() && active &&
                        isAssociate && allowed
                    ) {
                        View.VISIBLE
                    } else {
                        View.GONE
                    }
                applyDashboardMenuLayout()
            }
            .addOnFailureListener {
                binding.cardMinorAccounts.visibility = View.GONE
                applyDashboardMenuLayout()
            }
    }

    private fun configureAssociatesNavigation() {
        binding.cardAssociates.setOnClickListener {
            if (currentRole != "ADMIN") {
                Toast.makeText(
                    this,
                    "No tienes permiso para gestionar asociados.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            startActivity(
                Intent(this, AssociateManagementActivity::class.java).apply {
                    putExtra(
                        AssociateManagementActivity.EXTRA_NATILLERA,
                        currentNatilleraId
                    )
                    putExtra(
                        AssociateManagementActivity.EXTRA_ROLE,
                        currentRole
                    )
                }
            )
        }
    }

    private fun configureMinorNavigation() {
        binding.cardMinorAccounts.setOnClickListener {
            if (currentRole != "ADMIN" &&
                currentRole != "ASOCIADO"
            ) {
                Toast.makeText(
                    this,
                    "Tu cuenta no tiene un rol válido.",
                    Toast.LENGTH_SHORT
                ).show()
                return@setOnClickListener
            }

            startActivity(
                Intent(this, MinorAccountsActivity::class.java).apply {
                    putExtra(
                        MinorAccountsActivity.EXTRA_NATILLERA,
                        currentNatilleraId
                    )
                    putExtra(
                        MinorAccountsActivity.EXTRA_ROLE,
                        currentRole
                    )
                }
            )
        }
    }

    private fun configureNotifications() {
        val isAdmin = currentRole == "ADMIN" &&
                currentNatilleraId.isNotBlank()

        binding.notificationContainer.visibility =
            if (isAdmin) View.VISIBLE else View.GONE

        binding.tvNotificationBadge.visibility = View.GONE

        binding.btnNotifications.setOnClickListener {
            if (!isAdmin) return@setOnClickListener

            startActivity(
                Intent(this, AdminNotificationsActivity::class.java).apply {
                    putExtra(
                        AdminNotificationsActivity.EXTRA_NATILLERA,
                        currentNatilleraId
                    )
                    putExtra(
                        AdminNotificationsActivity.EXTRA_ROLE,
                        currentRole
                    )
                }
            )
        }
    }

    /**
     * Escucha ambas categorías y suma sus pendientes confirmados.
     */
    private fun startObservingPendingRequests() {
        if (minorNotificationListener != null ||
            loanNotificationListener != null ||
            currentNatilleraId.isBlank()
        ) {
            return
        }

        pendingMinorCount = 0
        pendingLoanCount = 0
        minorCountLoaded = false
        loanCountLoaded = false
        notificationLoadError = false

        binding.tvNotificationBadge.visibility = View.GONE

        minorNotificationListener =
            notificationRepository.observePendingMinorRequests(
                natilleraId = currentNatilleraId,
                onCountChanged = { count ->
                    pendingMinorCount = count.coerceAtLeast(0)
                    minorCountLoaded = true
                    updateCombinedNotificationCount()
                },
                onError = { exception ->
                    notificationLoadError = true
                    binding.tvNotificationBadge.visibility = View.GONE
                    Log.e(
                        "DashboardActivity",
                        "Error consultando solicitudes de menores.",
                        exception
                    )
                }
            )

        loanNotificationListener =
            notificationRepository.observePendingLoanRequests(
                natilleraId = currentNatilleraId,
                onCountChanged = { count ->
                    pendingLoanCount = count.coerceAtLeast(0)
                    loanCountLoaded = true
                    updateCombinedNotificationCount()
                },
                onError = { exception ->
                    notificationLoadError = true
                    binding.tvNotificationBadge.visibility = View.GONE
                    Log.e(
                        "DashboardActivity",
                        "Error consultando solicitudes de préstamos.",
                        exception
                    )
                }
            )
    }

    private fun updateCombinedNotificationCount() {
        // No mostrar una suma incompleta ni presentar errores como cero.
        if (!minorCountLoaded ||
            !loanCountLoaded ||
            notificationLoadError
        ) {
            binding.tvNotificationBadge.visibility = View.GONE
            return
        }

        val total = pendingMinorCount + pendingLoanCount

        if (total == 0) {
            binding.tvNotificationBadge.visibility = View.GONE
            return
        }

        binding.tvNotificationBadge.text =
            if (total > 99) "99+" else total.toString()

        binding.tvNotificationBadge.visibility = View.VISIBLE
    }

    private fun removeNotificationListeners() {
        minorNotificationListener?.remove()
        loanNotificationListener?.remove()

        minorNotificationListener = null
        loanNotificationListener = null
    }

    companion object {
        const val EXTRA_NAME = "com.faminati.app.EXTRA_NAME"
        const val EXTRA_ROLE = "com.faminati.app.EXTRA_ROLE"
        const val EXTRA_NATILLERA = "com.faminati.app.EXTRA_NATILLERA"
    }
}