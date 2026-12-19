package familyhub.app.model

/**
 * Where a module is shown (a tapped notification, a link) (`ModuleTabItem.Destination` of
 * `fh:ios/FamilyHub/UI/ModuleTabs/ModuleTabList.swift`, family-hub v1.11.0): its tab when the bar has one, else its screen
 * in Services when it has a tab that is not pinned, else its service page.
 */
sealed interface ModuleDestination {
    data class Tab(val id: String) : ModuleDestination

    data class Screen(val id: String) : ModuleDestination

    data class Service(val id: String) : ModuleDestination
}

/** [screens] are every module's tab ([moduleScreens]), not only the bar's; null: the account is not read yet. */
fun moduleDestination(moduleId: String, screens: List<ModuleScreen>?): ModuleDestination {
    val screen = screens?.firstOrNull { it.id == moduleId }
    return when {
        screen == null -> ModuleDestination.Service(moduleId)
        screen.pinned -> ModuleDestination.Tab(moduleId)
        else -> ModuleDestination.Screen(moduleId)
    }
}
