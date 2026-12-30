package familyhub.app.ui

import familyhub.app.model.FamilyApp
import familyhub.app.model.ModuleFormModel
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking

// Forms with a `scan: qr` field, shared by the scanner's tests and screenshots.

/** The code the module takes; any other it refuses. */
internal const val GOOD_CODE = "K7QXM2PAR9TDW4HE"

internal const val SCAN_REFUSAL = "This code has expired. Show a new one on the computer."

private fun words(en: String) = LocalizedText(mapOf("en" to en))

/** A form that is one required `scan: qr` field, or with [others] beside it. */
internal class ScanRig(others: Boolean = false, required: Boolean = true) : AutoCloseable {
    /** Every code that reached the module. */
    val sent = mutableListOf<String>()

    /** When set, the hub refuses a submit as malformed (400), and the reads of the form after it wait for this. */
    var slowReread: CompletableDeferred<Unit>? = null

    private val code = FormField("code", words("Code from the computer"), SetupFieldType.Text, required = required, scan = "qr")
    private val fields = if (others) listOf(FormField("name", words("Name"), SetupFieldType.Text), code) else listOf(code)

    private val app = FamilyApp.make(
        stepUpFresh = true,
        client = { fake ->
            object : HubApi by fake {
                override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest): ModuleForm {
                    if (sent.isNotEmpty()) slowReread?.await()
                    return ModuleForm(formId, words("Pair"), description = words("The computer shows the code."), fields = fields)
                }

                override suspend fun submitForm(
                    moduleId: String,
                    formId: String,
                    language: String,
                    request: FormRequest,
                ): TabActionResult {
                    val value = request.values.getValue("code")
                    sent += value
                    if (slowReread != null) throw HubError(HubErrorCode.Invalid, 400, "invalid")
                    if (value != GOOD_CODE) throw HubError(HubErrorCode.FormRefused, 422, SCAN_REFUSAL)
                    return TabActionResult(fake.tab(moduleId, language), "Paired")
                }
            }
        },
    )

    val model = ModuleFormModel("school", "pair", TabActionRequest.document("pair"), "Pair", app.hub, "en")
        .also { runBlocking { it.load() } }

    override fun close() = app.close()
}
