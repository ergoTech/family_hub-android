package familyhub.fakehub

import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FieldRule
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabAction

/**
 * The mock modules' forms, as the hub answers them before the module's state (`FakeData.forms` of
 * `FakeHubForms.swift`): the school diary's note and portal login, opened by its document actions, and its "Save a login"
 * with the "Edit" of a saved one, whose password is sealed to the person's own phone ([FakeHub.offerSavedLogins]).
 */
internal object FakeForms {
    const val NOTE = "note"
    const val LOGIN = "portal_login"
    const val SAVE = "add"
    const val EDIT = "edit"

    val saveLogin = TabAction(id = "save_login", title = "Save a login", form = SAVE)

    /** What a row of the diary's "Logins" offers. */
    val loginActions = listOf(TabAction(id = "log_in", title = "Log in"), TabAction(id = "edit", title = "Edit", form = EDIT))

    private fun text(value: String) = LocalizedText(mapOf("en" to value))

    private fun loginFields(required: Boolean) = listOf(
        FormField("site", text("Site"), SetupFieldType.Text, required = true, autocomplete = "url"),
        FormField("login", text("Login"), SetupFieldType.Text, autocomplete = "username"),
        FormField(
            "password", text("Password"), SetupFieldType.Sealed, required = required, autocomplete = "current-password",
            seal = FieldRule.DEVICE_SEAL,
        ),
        FormField(
            "alias", text("Short name"), SetupFieldType.Text,
            help = text("What assistants call this login. Empty: the site's name."),
        ),
    )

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
            SAVE to ModuleForm(id = SAVE, title = text("Save a login"), fields = loginFields(required = true)),
            // The sealed field may stay empty: the module keeps what it stores.
            EDIT to ModuleForm(id = EDIT, title = text("Edit login"), fields = loginFields(required = false)),
        ),
    )
}
