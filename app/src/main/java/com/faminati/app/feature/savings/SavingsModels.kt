package com.faminati.app.feature.savings

/** Persona a la que se le registra un ahorro. Los menores siempre conservan su responsable. */
data class SavingsParticipant(
    val id: String,
    val tipo: String,
    val nombre: String,
    val responsableUid: String,
    val responsableNombre: String
) {
    val displayName: String
        get() = if (tipo == TYPE_MINOR) {
            "Menor · $nombre (a cargo de $responsableNombre)"
        } else {
            "Asociado · $nombre"
        }

    companion object {
        const val TYPE_ASSOCIATE = "ASOCIADO"
        const val TYPE_MINOR = "MENOR"
    }
}

/** Registro inmutable de un aporte recibido. */
data class SavingsMovement(
    val id: String,
    val natilleraId: String,
    val titularTipo: String,
    val titularId: String,
    val titularNombre: String,
    val responsableUid: String,
    val responsableNombre: String,
    val monto: Long,
    val medio: String,
    val referencia: String,
    val nota: String,
    val registradoPor: String,
    val fechaMovimientoMillis: Long
)
