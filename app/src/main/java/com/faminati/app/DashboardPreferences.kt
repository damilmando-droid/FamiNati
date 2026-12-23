package com.faminati.app

/** Preferencias de presentación locales y separadas por cuenta. */
internal object DashboardPreferences {
    const val PREFS_NAME = "faminati_preferences"
    const val KEY_MENU_VIEW = "dashboard_menu_view"

    const val VIEW_LIST = "LIST"
    const val VIEW_GRID = "GRID"

    fun keyForUser(uid: String?): String =
        if (uid.isNullOrBlank()) KEY_MENU_VIEW else "${KEY_MENU_VIEW}_$uid"
}
