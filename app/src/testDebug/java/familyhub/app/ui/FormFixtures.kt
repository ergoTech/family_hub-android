package familyhub.app.ui

import familyhub.app.model.FamilyApp
import familyhub.app.model.ModuleFormModel
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormOption
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.TabActionRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// Forms with every field type, shared by the form's screenshot and accessibility tests.

private fun words(en: String, ar: String) = LocalizedText(mapOf("en" to en, "ar" to ar))

/** A text, a text area, a choice of two, one of four, people, a secret and a date-time, some with a help line. */
internal fun FamilyApp.everyTypeForm(language: String = "en"): ModuleFormModel {
    val fields = listOf(
        FormField(
            "note", words("A rather long name of the note", "اسم طويل نوعا ما للملاحظة"), SetupFieldType.Text,
            value = "Buy milk for the school trip", help = words("Shown in the list of notes.", "يظهر في قائمة الملاحظات."),
        ),
        FormField(
            "body", words("Details", "التفاصيل"), SetupFieldType.Textarea, value = "Two bottles, please.",
            help = words("Seen by the whole family.", "تراه العائلة كلها."),
        ),
        FormField(
            "kind", words("Kind", "النوع"), SetupFieldType.Choice, required = true, value = "a",
            help = words("An event is also put in the calendar.", "يُضاف الحدث إلى التقويم أيضا."),
            options = listOf(FormOption("a", "Task"), FormOption("b", "Reminder"), FormOption("c", "Event")),
        ),
        FormField(
            "room", words("Room", "الغرفة"), SetupFieldType.Choice, value = "r2",
            options = listOf("r1", "r2", "r3", "r4").map { FormOption(it, "Room $it") },
        ),
        FormField(
            "who", words("For whom", "لمن"), SetupFieldType.People, value = "p1",
            help = words("They get a notification.", "يصلهم إشعار."),
            options = listOf(FormOption("p1", "Alice"), FormOption("p2", "Bartholomew Montgomery")),
        ),
        FormField("pin", words("Code", "الرمز"), SetupFieldType.Secret, required = false),
        FormField(
            "when", words("When", "متى"), SetupFieldType.Datetime, value = "2026-03-05T09:30:00+01:00",
            help = words("In your time zone.", "بتوقيتك المحلي."),
        ),
        FormField("until", words("Until", "حتى"), SetupFieldType.Datetime),
    )
    fields.forEach { fake.addFormField("school", "portal_login", it) }
    return ModuleFormModel("school", "portal_login", TabActionRequest.document("portal_login"), "Portal", hub, language)
        .also { model ->
            runBlocking { model.load() }
            // The required fields filled, so the submit button is on.
            model.type("site", "https://school.example.org")
            model.type("login", "bella")
            model.type("password", "secret")
        }
}

/**
 * A form that starts with an emoji and a text field. [refusal] is what a submit is refused with, at [refusedField];
 * without one the form is the fake hub's to answer. Close the returned app after use.
 */
internal fun emojiForm(
    language: String = "en",
    refusal: String? = null,
    refusedField: String = "icon",
): Pair<FamilyApp, ModuleFormModel> {
    val icon = FormField(
        "icon", words("Icon", "الأيقونة"), SetupFieldType.Emoji, value = "📕",
        help = words("Shown beside the note.", "تظهر بجانب الملاحظة."),
    )
    val app = FamilyApp.make(
        stepUpFresh = true,
        client = { fake ->
            object : HubApi by fake {
                override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest) =
                    fake.form(moduleId, formId, language, opener).let { it.copy(fields = listOf(icon) + it.fields) }

                override suspend fun submitForm(moduleId: String, formId: String, language: String, request: FormRequest) =
                    if (refusal == null) {
                        fake.submitForm(moduleId, formId, language, request)
                    } else {
                        throw HubError(
                            HubErrorCode.FormRefused, 422, refusal,
                            details = JsonObject(mapOf("field" to JsonPrimitive(refusedField))),
                        )
                    }
            }
        },
    )
    val model = ModuleFormModel("school", "note", TabActionRequest.document("add_note"), "Note", app.hub, language)
    runBlocking { model.load() }
    model.type("text", "Buy milk")
    return app to model
}
