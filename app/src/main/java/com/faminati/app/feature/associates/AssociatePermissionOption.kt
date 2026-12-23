package com.faminati.app.feature.associates

/**
 * Describe una opción de visualización disponible en Fami Nati.
 */
data class AssociatePermissionOption(
    val key: String,
    val title: String,
    val description: String,
    val group: String,
    val defaultEnabled: Boolean
)

/**
 * Catálogo único para la interfaz y los permisos almacenados en Firestore.
 */
object AssociatePermissionCatalog {

    val options = listOf(
        AssociatePermissionOption(
            key = "actividadesRealizadas",
            title = "Actividades realizadas",
            description = "Consultar las actividades de la natillera.",
            group = "ACTIVIDADES E INFORMACIÓN",
            defaultEnabled = true
        ),
        AssociatePermissionOption(
            key = "resultadosActividades",
            title = "Resultados de las actividades",
            description = "Consultar los resultados publicados.",
            group = "ACTIVIDADES E INFORMACIÓN",
            defaultEnabled = true
        ),
        AssociatePermissionOption(
            key = "gananciasGenerales",
            title = "Ganancias generales",
            description = "Consultar la información general de ganancias autorizada.",
            group = "ACTIVIDADES E INFORMACIÓN",
            defaultEnabled = true
        ),
        AssociatePermissionOption(
            key = "directorioAsociados",
            title = "Directorio de asociados",
            description = "Consultar el directorio de integrantes.",
            group = "ACTIVIDADES E INFORMACIÓN",
            defaultEnabled = true
        ),
        AssociatePermissionOption(
            key = "miAhorroAcumulado",
            title = "Mi ahorro acumulado",
            description = "Consultar el ahorro personal del asociado.",
            group = "MIS FINANZAS",
            defaultEnabled = true
        ),
        AssociatePermissionOption(
            key = "misPrestamosPagos",
            title = "Mis préstamos y pagos",
            description = "Consultar sus propios préstamos y pagos.",
            group = "MIS FINANZAS",
            defaultEnabled = true
        ),
        AssociatePermissionOption(
            key = "ahorrosMenoresACargo",
            title = "Ahorros de menores a mi cargo",
            description = "Consultar los menores registrados bajo su responsabilidad.",
            group = "MIS FINANZAS",
            defaultEnabled = true
        ),
        AssociatePermissionOption(
            key = "ahorrosTodosAsociados",
            title = "Ahorros de todos los asociados",
            description = "Consultar los ahorros individuales de otros integrantes.",
            group = "INFORMACIÓN COLECTIVA",
            defaultEnabled = false
        ),
        AssociatePermissionOption(
            key = "prestamosTodosAsociados",
            title = "Préstamos de todos los asociados",
            description = "Consultar los préstamos de otros integrantes.",
            group = "INFORMACIÓN COLECTIVA",
            defaultEnabled = false
        ),
        AssociatePermissionOption(
            key = "movimientosGeneralesCaja",
            title = "Movimientos generales de caja",
            description = "Consultar los movimientos generales de caja.",
            group = "INFORMACIÓN COLECTIVA",
            defaultEnabled = false
        ),
        AssociatePermissionOption(
            key = "informesCierreAnual",
            title = "Informes de cierre anual",
            description = "Consultar los informes del cierre del periodo.",
            group = "INFORMACIÓN COLECTIVA",
            defaultEnabled = false
        )
    )

    fun defaults(): Map<String, Boolean> =
        options.associate { it.key to it.defaultEnabled }

    /**
     * Los perfiles anteriores que no tengan la nueva opción recibirán
     * el valor predeterminado, sin perder sus otras configuraciones.
     */
    fun normalize(values: Map<String, *>?): Map<String, Boolean> =
        options.associate { option ->
            option.key to (
                    values?.get(option.key) as? Boolean
                        ?: option.defaultEnabled
                    )
        }
}