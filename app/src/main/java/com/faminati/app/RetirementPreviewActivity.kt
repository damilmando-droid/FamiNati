package com.faminati.app

import android.os.Bundle
import android.view.View
import android.widget.TextView
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.faminati.app.data.remote.LoanPaymentsRepository
import com.faminati.app.data.remote.MinorRepository
import com.faminati.app.data.remote.SavingsRepository
import com.faminati.app.databinding.ActivityRetirementPreviewBinding
import com.faminati.app.feature.loans.LoanForPayment
import com.faminati.app.feature.minors.MinorAccount
import com.faminati.app.feature.retirement.FamilyRetirementSettlement
import com.faminati.app.feature.retirement.RetirementHolder
import com.faminati.app.feature.retirement.RetirementSettlementCalculator
import com.faminati.app.feature.savings.SavingsMovement
import com.faminati.app.feature.savings.SavingsParticipant
import com.faminati.app.ui.SystemBarInsets
import java.text.NumberFormat
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/** Vista previa de liquidación familiar. No realiza retiros ni escribe movimientos. */
class RetirementPreviewActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRetirementPreviewBinding
    private lateinit var natilleraId: String
    private lateinit var associateUid: String
    private lateinit var associateName: String

    private var savings: List<SavingsMovement> = emptyList()
    private var loans: List<LoanForPayment> = emptyList()
    private var minors: List<MinorAccount> = emptyList()
    private var dataLoaded = false
    private val debtAllocationInputs = linkedMapOf<String, EditText>()
    private var debtAllocationByHolder = mutableMapOf<String, Long>()

    private val moneyFormat = NumberFormat.getCurrencyInstance(Locale("es", "CO")).apply {
        maximumFractionDigits = 0
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRetirementPreviewBinding.inflate(layoutInflater)
        setContentView(binding.root)
        SystemBarInsets.apply(root = binding.root, window = window)

        natilleraId = intent.getStringExtra(EXTRA_NATILLERA).orEmpty()
        associateUid = intent.getStringExtra(EXTRA_ASSOCIATE_UID).orEmpty()
        associateName = intent.getStringExtra(EXTRA_ASSOCIATE_NAME).orEmpty()
        val role = intent.getStringExtra(EXTRA_ROLE)

        if (role != "ADMIN" || natilleraId.isBlank() || associateUid.isBlank() || associateName.isBlank()) {
            Toast.makeText(this, "No se pudo validar el asociado o el acceso administrativo.", Toast.LENGTH_LONG).show()
            finish()
            return
        }

        binding.btnBack.setOnClickListener { finish() }
        binding.tvAssociateName.text = "Responsable: $associateName"
        binding.checkEarlyRetirement.isChecked = true
        binding.checkEarlyRetirement.setOnCheckedChangeListener { _, _ -> renderSettlement() }
        binding.btnApplyDebtAllocation.setOnClickListener { applyDebtAllocationSelection() }
        binding.tvCalculationNotice.text =
            "Esta es una vista previa. No se registra ningún retiro ni movimiento de Caja. " +
            "El reparto de intereses y ganancias de actividades aún no está definido en el sistema; " +
            "por seguridad, esos conceptos no se incluyen en este subtotal."

        loadFinancialData()
    }

    /** Carga los datos desde los repositorios existentes sin modificar registros. */
    private fun loadFinancialData() {
        binding.progress.visibility = View.VISIBLE
        binding.tvMessage.visibility = View.GONE
        val remaining = AtomicInteger(3)
        var firstError: Throwable? = null

        fun completeIfReady() {
            if (remaining.decrementAndGet() == 0) {
                binding.progress.visibility = View.GONE
                val error = firstError
                if (error != null) {
                    binding.tvMessage.visibility = View.VISIBLE
                    binding.tvMessage.text = "No se pudo construir la liquidación: ${error.message ?: "error de consulta"}"
                    binding.tvMessage.setTextColor(getColor(com.faminati.app.R.color.fn_error))
                    return
                }
                dataLoaded = true
                renderSettlement()
            }
        }

        SavingsRepository().loadMovements(natilleraId) { result ->
            result.fold(onSuccess = { savings = it }, onFailure = { if (firstError == null) firstError = it })
            completeIfReady()
        }
        LoanPaymentsRepository().loadLoans(natilleraId) { result ->
            result.fold(onSuccess = { loans = it }, onFailure = { if (firstError == null) firstError = it })
            completeIfReady()
        }
        MinorRepository().loadAllMinors(natilleraId) { result ->
            result.fold(onSuccess = { all -> minors = all.filter { it.responsableUid == associateUid } },
                onFailure = { if (firstError == null) firstError = it })
            completeIfReady()
        }
    }

    /** Calcula y presenta los valores separados por titular. */
    private fun renderSettlement() {
        if (!dataLoaded) return
        val familyMinors = minors.map {
            RetirementHolder(it.id, it.nombre, SavingsParticipant.TYPE_MINOR)
        }
        val result = try {
            RetirementSettlementCalculator.calculate(
                responsible = RetirementHolder(associateUid, associateName, SavingsParticipant.TYPE_ASSOCIATE),
                minors = familyMinors,
                savingsMovements = savings,
                loans = loans,
                isEarlyRetirement = binding.checkEarlyRetirement.isChecked,
                debtAllocationByHolder = debtAllocationByHolder
            )
        } catch (exception: Exception) {
            binding.tvMessage.visibility = View.VISIBLE
            binding.tvMessage.text = "No se pudo calcular el resumen: ${exception.message}"
            return
        }

        binding.llSettlementLines.removeAllViews()
        debtAllocationInputs.clear()
        result.lines.forEach { line ->
            val card = com.google.android.material.card.MaterialCardView(this).apply {
                radius = 18f * resources.displayMetrics.density
                cardElevation = 1f
                setCardBackgroundColor(getColor(com.faminati.app.R.color.white))
                strokeWidth = (1 * resources.displayMetrics.density).toInt()
                setStrokeColor(getColor(com.faminati.app.R.color.fn_border))
                val params = android.widget.LinearLayout.LayoutParams(
                    android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                    android.widget.LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = (10 * resources.displayMetrics.density).toInt() }
                layoutParams = params
            }
            val content = android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
                setPadding(16, 14, 16, 14)
            }
            content.addView(textView(line.holder.name, 17, true, R.color.fn_navy))
            content.addView(textView(if (line.holder.type == SavingsParticipant.TYPE_MINOR) "Menor · ahorro individual" else "Asociado responsable", 12, false, R.color.fn_text_secondary))
            content.addView(textView("Ahorros: ${formatMoney(line.savings)}", 14, false, R.color.fn_navy))
            content.addView(textView("Intereses reconocidos: ${formatMoney(line.recognizedInterest)}", 14, false, R.color.fn_navy))
            content.addView(textView("Ganancias de actividades: ${formatMoney(line.recognizedActivityProfit)}", 14, false, R.color.fn_navy))
            content.addView(textView("Deuda identificada a nombre del responsable: ${formatMoney(line.outstandingDebt)}", 14, false, R.color.fn_navy).apply {
                if (line.outstandingDebt == 0L) visibility = View.GONE
            })
            content.addView(textView("Aplicado por decisión administrativa: ${formatMoney(line.appliedToDebt)}", 14, true, R.color.fn_navy))
            content.addView(textView("A entregar a este titular: ${formatMoney(line.amountToDeliver)}", 15, true, R.color.fn_teal_dark))
            val allocationLabel = textView("Valor de los ahorros de este titular que se aplicará a la deuda", 12, false, R.color.fn_text_secondary)
            content.addView(allocationLabel)
            val allocationInput = EditText(this).apply {
                inputType = android.text.InputType.TYPE_CLASS_NUMBER
                setSingleLine(true)
                hint = "0"
                setText((debtAllocationByHolder[line.holder.id] ?: 0L).toString())
                contentDescription = "Compensación de deuda de ${line.holder.name}"
            }
            debtAllocationInputs[line.holder.id] = allocationInput
            content.addView(allocationInput)
            if (line.receivableBalance > 0L) {
                content.addView(textView("Cuenta por cobrar pendiente: ${formatMoney(line.receivableBalance)}", 14, true, R.color.fn_error))
            }
            card.addView(content)
            binding.llSettlementLines.addView(card)
        }

        binding.tvFamilyTotals.text = buildString {
            append("Ahorros familiares: ${formatMoney(result.totalSavings)}\n")
            append("Deudas identificadas: ${formatMoney(result.totalDebt)}\n")
            append("Aplicado por decisión del administrador: ${formatMoney(result.totalDebt - result.totalReceivable)}\n")
            append("Intereses incluidos: ${formatMoney(result.totalRecognizedInterest)}\n")
            append("Ganancias incluidas: ${formatMoney(result.totalRecognizedActivityProfit)}\n")
            append("Deuda que continúa como cuenta por cobrar: ${formatMoney(result.totalReceivable)}")
        }
        binding.tvAmountToDeliver.text = "Subtotal familiar a entregar: ${formatMoney(result.totalToDeliver)}"
        binding.tvMessage.visibility = View.GONE
    }


    /** Lee la decisión explícita del administrador y recalcula sin guardar movimientos. */
    private fun applyDebtAllocationSelection() {
        val selected = mutableMapOf<String, Long>()
        for ((holderId, input) in debtAllocationInputs) {
            val raw = input.text?.toString()?.trim().orEmpty()
            val amount = raw.toLongOrNull()
            if (amount == null || amount < 0L) {
                input.error = "Ingresa un valor válido, igual o mayor que cero."
                return
            }
            if (amount > 0L) selected[holderId] = amount
        }
        debtAllocationByHolder = selected
        renderSettlement()
        Toast.makeText(this, "Vista previa actualizada. Aún no se ha guardado ningún retiro.", Toast.LENGTH_LONG).show()
    }

    private fun textView(text: String, size: Int, bold: Boolean, color: Int) = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(getColor(color))
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, 4, 0, 4)
    }

    private fun formatMoney(value: Long): String = moneyFormat.format(value)

    companion object {
        const val EXTRA_NATILLERA = "com.faminati.app.RETIREMENT_NATILLERA"
        const val EXTRA_ASSOCIATE_UID = "com.faminati.app.RETIREMENT_ASSOCIATE_UID"
        const val EXTRA_ASSOCIATE_NAME = "com.faminati.app.RETIREMENT_ASSOCIATE_NAME"
        const val EXTRA_ROLE = "com.faminati.app.RETIREMENT_ROLE"
    }
}
