package com.routewise.app.domain

/** Colour theme chosen by the user: follow the phone, or always light, or always dark. */
enum class ThemeMode(val label: String) {
    SYSTEM("System"),
    LIGHT("Light"),
    DARK("Dark"),
    ;

    /** [systemDark] is the dark-theme setting of the phone; it only matters for [SYSTEM]. */
    fun useDark(systemDark: Boolean): Boolean =
        when (this) {
            SYSTEM -> systemDark
            LIGHT -> false
            DARK -> true
        }

    companion object {
        /** An unknown or missing stored value means "follow the phone". */
        fun parse(value: String?): ThemeMode = entries.firstOrNull { it.name == value } ?: SYSTEM
    }
}
