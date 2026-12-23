package com.faminati.app.feature.minors

/**
 * Cuenta de ahorro individual de un menor.
 * Todavía no incluye saldo ni movimientos financieros.
 */
data class MinorAccount(
    val id: String,
    val nombre: String,
    val responsableUid: String,
    val responsableNombre: String,
    val activo: Boolean
)

/**
 * Solicitud enviada por un asociado para registrar a un menor.
 */
data class MinorRegistrationRequest(
    val id: String,
    val nombre: String,
    val responsableUid: String,
    val responsableNombre: String,
    val estado: String
)