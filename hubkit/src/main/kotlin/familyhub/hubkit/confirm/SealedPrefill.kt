package familyhub.hubkit.confirm

import familyhub.hubkit.models.SetupFieldType
import familyhub.hubkit.tabs.FieldRule
import familyhub.hubkit.tabs.FormBundle
import familyhub.hubkit.tabs.FormField
import familyhub.hubkit.tabs.ModuleForm

/**
 * The sealed prefill (`fh:docs/CONTRACT.md`, "Sealed prefill"; Go's `confirm.Prefill`): a module may offer, with a form's
 * state, the bundle it stores for the row being edited ([ModuleForm.bundle]). Only the phone that sealed it can open it.
 *
 * Before the prompt the phone checks with its own state only ([preflight]) that the form takes a prefill (A2), that the
 * bundle parses (A3), is sealed to its own key agreement key (A4) and is signed by its own bundle key for this hub, module,
 * account, person and form (A5). After the one prompt ([DeviceKeyring.openBundle]) it checks ([fill]) that every sealed
 * value is for a field sealed to the device (C2), every bound key is a text field (C3), and every text the module prefilled
 * is, byte for byte, the text the bundle was sealed with (C4). So a stored secret is only ever shown, and sealed again, next
 * to the exact text it was sealed with. `vectors/confirm/prefill-vector.json` is the shared vector.
 *
 * Ported from ios/HubKit/Sources/HubKit/Confirm/SealedPrefill.swift (family-hub v1.23.0).
 */
object SealedPrefill {
    /** The phone's decision on an offered bundle (Go's `Prefill*` outcomes). */
    enum class Outcome(val wire: String) {
        /** The form takes no prefill (A2): the bundle is ignored. */
        NONE("none"),

        /** Opened and checked: the fields sealed to the device are filled. */
        FILL("fill"),

        /** Sealed to another of the person's devices (A4): no prompt. */
        OTHER("other"),

        /** Sealed to a key no device of the person holds now (A4), or this phone's keys are gone: no prompt. */
        GONE("gone"),

        /** Malformed, forged, foreign, or it does not open (A3, A5, C1, C2). */
        FAIL("fail"),

        /** Its bound text differs from the form's (C3, C4). */
        MISMATCH("mismatch"),
    }

    /** What [fill] made of an opened bundle. */
    sealed interface Result {
        /** The value of every field sealed to the device, "" for one the bundle does not hold. Secrets: never log them. */
        class Filled(val values: Map<String, String>) : Result

        data class Refused(val outcome: Outcome) : Result
    }

    /**
     * A2: the keys are unique and of the key form (with a shared key an opened secret would be sent under the other field in
     * the clear), the form has a field sealed to the device, no field of another type names `seal: device`, and it has no
     * `pins` field.
     */
    fun takesPrefill(form: ModuleForm): Boolean =
        form.hasValidKeys && form.sealsToDevice &&
            form.fields.none { it.seal == FieldRule.DEVICE_SEAL && !it.sealsToDevice } &&
            form.fields.none { it.pins != null }

    /**
     * A2 to A5, before the prompt. Null: ask for it and open the bundle; otherwise the outcome, decided without one.
     *
     * @param own this phone's key agreement key id ([DeviceKeyRecord.agreeKid]).
     * @param bundleKey this phone's bundle key (65 bytes).
     * @param binding the hub, account and person of the session and the module whose form was read, all of the phone's own
     *   state, with the form [bundle] names.
     */
    fun preflight(form: ModuleForm, bundle: FormBundle, own: String, bundleKey: ByteArray, binding: BundleBinding): Outcome? {
        if (!takesPrefill(form)) return Outcome.NONE
        if (!DeviceBundle.isKey(bundle.form)) return Outcome.FAIL // A3
        val parsed = try {
            DeviceBundle.parse(bundle.value)
        } catch (_: ConfirmException) {
            return Outcome.FAIL // A3
        }
        if (parsed.kid != own) { // A4
            return if (parsed.kid in form.device?.agree.orEmpty()) Outcome.OTHER else Outcome.GONE
        }
        return try {
            parsed.verify(bundleKey, binding.copy(form = bundle.form))
            null
        } catch (_: ConfirmException) {
            Outcome.FAIL // A5
        }
    }

    /**
     * C2 to C4 on an [opened] bundle. [values] are the form's prefilled values as the module sent them. A form that takes no
     * prefill (A2, its keys above all) is refused here too, whoever calls this.
     */
    fun fill(form: ModuleForm, values: Map<String, String>, opened: OpenedBundle): Result {
        if (!takesPrefill(form)) return Result.Refused(Outcome.FAIL)
        // The keys are unique (A2): a field is found by its key alone.
        val fields = form.fields.associateBy(FormField::key)
        if (opened.values.keys.any { fields[it]?.sealsToDevice != true }) return Result.Refused(Outcome.FAIL) // C2
        if (opened.bound.keys.any { fields[it]?.type != SetupFieldType.Text }) return Result.Refused(Outcome.MISMATCH) // C3
        // C4. Kotlin compares UTF-16 code units, which for the well-formed text of both sides is comparing the bytes.
        val differs = form.fields.any {
            it.type == SetupFieldType.Text && values[it.key].orEmpty() != opened.bound[it.key].orEmpty()
        }
        if (differs) return Result.Refused(Outcome.MISMATCH)
        return Result.Filled(form.deviceFieldKeys.associateWith { opened.values[it].orEmpty() })
    }

    /**
     * What a filled form is frozen to: every field's key, type, `seal`, `autocomplete`, `pins` and `scan`, in order. A later
     * read of the form that differs drops the opened values.
     */
    fun schema(form: ModuleForm): List<List<String?>> =
        form.fields.map { listOf(it.key, it.type.wire, it.seal, it.autocomplete, it.pins, it.scan) }
}
