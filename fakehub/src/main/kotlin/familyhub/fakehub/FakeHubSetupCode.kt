package familyhub.fakehub

import familyhub.hubkit.models.LocalizedText
import familyhub.hubkit.models.ManifestTool
import familyhub.hubkit.models.ModuleManifest
import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.models.SetupScope
import familyhub.hubkit.models.SetupStep

// FakeHub's setup codes (`fh:docs/CONTRACT.md`, "Setup codes"; `FakeHubSetupCode.swift` of
// `fh:ios/HubKit/Sources/HubKit/Fakes/`, family-hub v1.24.0): a sample module whose personal setup links another device.
// Its first step takes a phone number; its second shows a pairing code (a `code` field, its value in the answer's
// `codes`) and waits, with only that field, until the other device is linked: when a test links it
// ([FakeHub.linkSetupCode]) or, with [SetupCodeLinking.AfterReads], once the app has read the step that many times (its
// re-reads and «Check» are reads alike). The hub's own rules are in FakeHub.kt: a PUT that names a code's key is refused
// (400 `invalid`), a PUT with no values changes nothing, and a sign-out sends every other key "".

/** How the linked-device sample finishes its waiting step. */
sealed interface SetupCodeLinking {
    /** Nothing the app does links it: only [FakeHub.linkSetupCode], the other device. */
    data object Manual : SetupCodeLinking

    /** The step's [reads]-th read (GET, any client's: the Services tab reads it too, «Check» is one) links it. */
    data class AfterReads(val reads: Int) : SetupCodeLinking
}

/** The linked-device sample's fixed data. */
internal object FakeSetupCode {
    const val ID = "linked"

    /** Alice's family, which the sample is offered to. */
    const val FAMILY = "acc_family"

    /** The field of its waiting step. */
    const val FIELD = "pairing"

    /** The pairing code the sample shows. */
    const val CODE = "K7QM-2X9P"

    private fun label(uk: String, en: String) = LocalizedText(mapOf("uk" to uk, "en" to en))

    /** A personal setup in two steps: a phone number, then a pairing code to type on the other device. */
    val manifest = Manifest(
        id = ID,
        name = "Linked device",
        description = "A sample service that links another device of yours.",
        version = "0.1.0",
        tools = listOf(ManifestTool("status", "Status", access = "read")),
        storage = ModuleManifest.Storage(volume = true),
        setup = listOf(
            ManifestSetupField("phone", label("Номер телефону", "Phone number"), SetupFieldType.Text, required = true, step = "phone"),
            ManifestSetupField(FIELD, label("Код прив'язки", "Pairing code"), SetupFieldType.Code, required = false, step = "pair"),
        ),
        setupScope = SetupScope.Person,
        setupSteps = listOf(
            SetupStep("phone", label("Номер телефону, яким користується інший пристрій.", "The phone number the other device uses.")),
            SetupStep(
                "pair",
                label(
                    "Введіть цей код на іншому пристрої: Налаштування → Пов'язані пристрої.",
                    "Type this code on your other device: Settings → Linked devices.",
                ),
            ),
        ),
    )
}
