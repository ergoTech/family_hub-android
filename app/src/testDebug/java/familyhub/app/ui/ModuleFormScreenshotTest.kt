package familyhub.app.ui

import android.Manifest
import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureRoboImage
import familyhub.app.model.ConfirmPhone
import familyhub.app.model.FamilyApp
import familyhub.app.model.ModuleFormModel
import familyhub.app.model.SavedLoginRig
import familyhub.app.model.formField
import familyhub.app.theme.FamilyHubTheme
import familyhub.app.ui.tabs.LifecycleOwnerAt
import familyhub.app.ui.tabs.LocalQrCamera
import familyhub.app.ui.tabs.ModuleFormPage
import familyhub.app.ui.tunnel.FeedCamera
import familyhub.fakehub.FakeHub
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.FormOption
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.TabActionRequest
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A module's form: the portal login with a refusal, the newer field types, and the ones sealed to the device. */
@OptIn(ExperimentalRoborazziApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h720dp-xhdpi")
class ModuleFormScreenshotTest {
    private val app = FamilyApp.make(stepUpFresh = true)

    @After
    fun tearDown() = app.close()

    @Test
    fun loginRefused() = capture("module_form_login", login())

    @Test
    fun loginRefusedDark() = capture("module_form_login_dark", login(), darkTheme = true)

    @Test
    @Config(qualifiers = "+h1000dp")
    fun newTypes() {
        fun add(field: FormField) = app.fake.addFormField("school", "note", field)
        fun label(value: String) = LocalizedText(mapOf("en" to value))
        add(FormField("text", label("Note"), SetupFieldType.Text, required = true, value = "Buy milk"))
        add(FormField("icon", label("Icon"), SetupFieldType.Emoji, value = "🥛"))
        add(FormField("body", label("Details"), SetupFieldType.Textarea, help = label("Seen by the whole family.")))
        add(
            FormField(
                "kind", label("Kind"), SetupFieldType.Choice, value = "a",
                options = listOf(FormOption("a", "Task"), FormOption("b", "Event")),
            ),
        )
        add(
            FormField(
                "room", label("Room"), SetupFieldType.Choice, value = "r2",
                options = listOf("r1", "r2", "r3", "r4").map { FormOption(it, "Room $it") },
            ),
        )
        add(
            FormField(
                "who", label("For whom"), SetupFieldType.People, value = "p1",
                options = listOf(FormOption("p1", "Alice"), FormOption("p2", "Bob")),
            ),
        )
        capture("module_form_new_types", form("note", "add_note"))
    }

    /** A form that starts with an emoji and a text field, refused at the emoji with a long sentence. */
    @Test
    fun emojiHeaderRefused() {
        val refusal = HubError(
            HubErrorCode.FormRefused, 422, "This picture is already used by another note of the family, pick a different one.",
            details = JsonObject(mapOf("field" to JsonPrimitive("icon"))),
        )
        val icon = FormField("icon", LocalizedText(mapOf("en" to "Icon")), SetupFieldType.Emoji, value = "🥛")
        val refusing = FamilyApp.make(
            stepUpFresh = true,
            client = { fake ->
                object : HubApi by fake {
                    override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest) =
                        fake.form(moduleId, formId, language, opener).let { it.copy(fields = listOf(icon) + it.fields) }

                    override suspend fun submitForm(moduleId: String, formId: String, language: String, request: FormRequest) =
                        throw refusal
                }
            },
        )
        try {
            val model = ModuleFormModel("school", "note", TabActionRequest.document("add_note"), "note", refusing.hub, "en")
            runBlocking {
                model.load()
                model.type("text", "Buy milk")
                model.submit()
            }
            capture("module_form_emoji_header", model)
        } finally {
            refusing.close()
        }
    }

    @Test
    @Config(qualifiers = "+h2900dp", fontScale = 2f)
    fun everyTypeLargeType() = capture("module_form_large_type", refused(app.everyTypeForm()))

    @Test
    @Config(qualifiers = "+ar-ldrtl-h1700dp")
    fun everyTypeArabic() = capture("module_form_arabic", refused(app.everyTypeForm("ar")))

    @Test
    @Config(fontScale = 2f)
    fun emojiHeaderLargeType() = emojiHeader("module_form_emoji_large_type")

    @Test
    @Config(qualifiers = "+ar-ldrtl")
    fun emojiHeaderArabic() = emojiHeader("module_form_emoji_arabic", language = "ar")

    private fun emojiHeader(name: String, language: String = "en") {
        val (own, model) = emojiForm(language, refusal = "This picture is taken, pick a different one.")
        try {
            runBlocking { model.submit() }
            capture(name, model)
        } finally {
            own.close()
        }
    }

    /** The portal refuses an address without TLS: the problem shows at that field. */
    private fun refused(model: ModuleFormModel): ModuleFormModel = model.also {
        it.type("site", "http://school.example.org")
        runBlocking { it.submit() }
    }

    // Fields sealed to the device

    @Test
    fun sealedHubCannot() {
        app.fake.addFormField(
            "school", "portal_login",
            FormField("password", LocalizedText(mapOf("en" to "Password")), SetupFieldType.Sealed, seal = "device"),
        )
        capture("module_form_sealed_hub", form("portal_login", "portal_login"))
    }

    @Test
    fun sealedNeedsKeys() = sealed("module_form_sealed_keys") { rig ->
        rig.app.software.lost += rig.app.record()!!.alias
        rig.loaded()
    }

    @Test
    fun sealedWeakened() = sealed("module_form_sealed_weakened") { rig ->
        rig.loaded()
        rig.fake.addFormField("school", "edit", formField("password", SetupFieldType.Secret))
        rig.loaded()
    }

    @Test
    fun sealedPrefilled() = sealed("module_form_sealed_prefilled") { it.opened() }

    @Test
    fun sealedPrefilledDark() = sealed("module_form_sealed_prefilled_dark", darkTheme = true) { it.opened() }

    @Test
    fun sealedCovered() = sealed("module_form_sealed_covered", inFront = false) { it.opened() }

    @Test
    fun sealedLocked() = sealed("module_form_sealed_locked") { rig -> rig.opened().also { it.leaveScreen() } }

    @Test
    fun sealedCancelled() = sealed("module_form_sealed_cancelled") { rig ->
        rig.app.software.failure = DeviceKeyError.CANCELLED
        rig.loaded().also { it.type("password", "only the password") }
    }

    @Test
    fun sealedGone() = sealed("module_form_sealed_gone", offer = FakeHub.PrefillOffer.GONE) { rig ->
        rig.loaded().also { it.type("site", "https://login.example.net") }
    }

    private fun sealed(
        name: String,
        darkTheme: Boolean = false,
        inFront: Boolean = true,
        offer: FakeHub.PrefillOffer = FakeHub.PrefillOffer.REAL,
        arrange: suspend (SavedLoginRig) -> ModuleFormModel,
    ) {
        val rig = SavedLoginRig(offer)
        val form = runBlocking { arrange(rig) }
        val front = LifecycleOwnerAt(if (inFront) Lifecycle.State.RESUMED else Lifecycle.State.STARTED)
        if (!inFront) form.leaveFront()
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            CompositionLocalProvider(LocalLifecycleOwner provides front) {
                FamilyHubTheme(darkTheme = darkTheme) { ModuleFormPage(form, close = {}, submit = {}) }
            }
        }
        rig.app.close()
    }

    /** The hub once served the field for the receiver's code with `pins: receiver`, and now without: not drawn. */
    @Test
    fun aFieldForTheReceiversCodeThatWent() {
        val code = FormField("code", LocalizedText(mapOf("en" to "Code")), SetupFieldType.Text)
        val phone = ConfirmPhone(client = { fake ->
            object : HubApi by fake {
                var reads = 0
                override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest) =
                    fake.form(moduleId, formId, language, opener).let {
                        it.copy(fields = it.fields + if (reads++ == 0) code.copy(pins = "receiver") else code)
                    }
            }
        })
        fun read() = ModuleFormModel("school", "portal_login", TabActionRequest.document("portal_login"), "portal_login", phone.hub, "en")
            .also { runBlocking { it.load() } }
        read()
        capture("module_form_pins_dropped", read())
        phone.close()
    }

    @Test
    fun scanCamera() = scan("module_form_scan") { it.model.scanMode = ModuleFormModel.ScanMode.Camera }

    @Test
    fun scanCameraDark() = scan("module_form_scan_dark", darkTheme = true) { it.model.scanMode = ModuleFormModel.ScanMode.Camera }

    @Test
    fun scanRefused() = scan("module_form_scan_refused") {
        it.model.scanMode = ModuleFormModel.ScanMode.Camera
        it.model.type("code", "OLD")
        runBlocking { it.model.submit() }
    }

    /** The camera refused: the field, and where to allow it. */
    @Test
    fun scanDenied() = scan("module_form_scan_denied", allowed = false) {
        it.model.scanMode = ModuleFormModel.ScanMode.Code
        it.model.cameraDenied = true
    }

    @Test
    fun scanFieldButton() = scan("module_form_scan_field", others = true) {}

    private fun scan(
        name: String,
        darkTheme: Boolean = false,
        allowed: Boolean = true,
        others: Boolean = false,
        arrange: (ScanRig) -> Unit,
    ) {
        if (allowed) {
            shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.CAMERA)
        }
        ScanRig(others = others).use { rig ->
            arrange(rig)
            captureRoboImage("src/testDebug/screenshots/$name.png") {
                CompositionLocalProvider(LocalQrCamera provides FeedCamera()) {
                    FamilyHubTheme(darkTheme = darkTheme) { ModuleFormPage(rig.model, close = {}, submit = {}) }
                }
            }
        }
    }

    private fun login(): ModuleFormModel = form("portal_login", "portal_login").also { model ->
        model.type("site", "http://school.example.org")
        model.type("login", "bella")
        model.type("password", "secret")
        runBlocking { model.submit() }
    }

    private fun form(id: String, action: String): ModuleFormModel =
        ModuleFormModel("school", id, TabActionRequest.document(action), id, app.hub, "en").also { runBlocking { it.load() } }

    private fun capture(name: String, model: ModuleFormModel, darkTheme: Boolean = false) {
        captureRoboImage("src/testDebug/screenshots/$name.png") {
            FamilyHubTheme(darkTheme = darkTheme) { ModuleFormPage(model, close = {}, submit = {}) }
        }
    }
}
