package familyhub.app.appearance

/**
 * How the app looks, kept on this phone. Following the system is the default.
 * The port of `AppearanceSetting` in `ios/FamilyHub/UI/Family/AppearanceView.swift`.
 */
enum class AppearanceSetting(val storedValue: String) {
    SYSTEM("system"),
    LIGHT("light"),
    DARK("dark"),
    ;

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }

    companion object {
        /** A missing or unknown value follows the system. */
        fun fromStored(value: String?): AppearanceSetting =
            entries.firstOrNull { it.storedValue == value } ?: SYSTEM
    }
}
