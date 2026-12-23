package familyhub.fakehub

import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.ModuleForm

/**
 * The mock modules' forms, as the hub answers them before the module's state (`FakeData.forms` of
 * `FakeHubForms.swift`): the school diary's note and portal login, opened by its document actions.
 */
internal object FakeForms {
    const val NOTE = "note"
    const val LOGIN = "portal_login"

    private fun text(value: String) = LocalizedText(mapOf("en" to value))

    val forms: Map<String, Map<String, ModuleForm>> = mapOf(
        "school" to mapOf(
            NOTE to ModuleForm(
                id = NOTE,
                title = text("New note"),
                description = text("A note for the family, with a reminder if you like."),
                submit = text("Add"),
                fields = listOf(
                    FormField("text", text("Note"), SetupFieldType.Text, required = true),
                    FormField(
                        "when", text("Remind at"), SetupFieldType.Datetime,
                        help = text("Leave it empty for a note without a reminder."),
                    ),
                ),
            ),
            LOGIN to ModuleForm(
                id = LOGIN,
                title = text("Portal login"),
                description = text("The diary signs in to the school portal with it."),
                fields = listOf(
                    FormField(
                        "site", text("Portal address"), SetupFieldType.Text, required = true, autocomplete = "url",
                        help = text("The page where you sign in to the portal."),
                    ),
                    FormField("login", text("Login"), SetupFieldType.Text, required = true, autocomplete = "username"),
                    FormField(
                        "password", text("Password"), SetupFieldType.Sealed, required = true,
                        autocomplete = "current-password",
                    ),
                ),
            ),
        ),
    )
}
