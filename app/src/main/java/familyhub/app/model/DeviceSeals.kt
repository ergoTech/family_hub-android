package familyhub.app.model

import familyhub.app.R
import familyhub.hubkit.confirm.BundleBinding
import familyhub.hubkit.confirm.ConfirmException
import familyhub.hubkit.confirm.ConfirmFormat
import familyhub.hubkit.confirm.DeviceKeyError
import familyhub.hubkit.confirm.DeviceKeyException
import familyhub.hubkit.confirm.DeviceKeyRecord
import familyhub.hubkit.confirm.OpenedBundle
import familyhub.hubkit.confirm.SealedPrefill
import familyhub.hubkit.tabs.Autocomplete
import familyhub.hubkit.tabs.FormBundle
import familyhub.hubkit.tabs.ModuleForm

/** Whether a form with fields sealed to the device can be filled on this phone. */
enum class DeviceGate {
    /** This phone's confirmation keys are among the ones the hub takes: the form is drawn. */
    Ready,

    /** The hub takes such forms, but not with keys of this phone (none yet, ones it does not list, or ones that are lost). */
    NeedsKeys,

    /** The hub cannot take such a form: it sends no confirmations, or it predates such forms. */
    HubCannot,
    ;

    companion object {
        /**
         * The gate of [form]; null for one without fields sealed to the device.
         *
         * @param confirm the hub's discovery says `confirm`.
         * @param agreeKid the id of this phone's key agreement key; null without keys that work.
         */
        fun of(form: ModuleForm, confirm: Boolean, agreeKid: String?): DeviceGate? {
            if (!form.sealsToDevice) return null
            val device = form.device
            return when {
                !confirm || device == null -> HubCannot
                agreeKid == null || agreeKid !in device.agree -> NeedsKeys
                else -> Ready
            }
        }
    }
}

/**
 * What a module's form with fields sealed to the device (`fh:docs/CONTRACT.md`, "Sealed to the device" and "Sealed
 * prefill") needs of this phone: its keys, and what it remembers of the form's fields.
 *
 * @param module the module whose form it is, and [form] the form: with the hub and the session's account and person they
 *   are what a bundle is bound to, all from the phone's own state.
 */
internal class DeviceSeals(private val hub: ActiveHub, private val module: String, private val form: String) {
    private val phone: PhoneDevice? get() = hub.model.env.phone

    /** This phone's keys for the person; null without any, and for ones that work no more: what they seal never opens. */
    private suspend fun record(): DeviceKeyRecord? {
        val origin = hub.origin ?: return null
        val person = hub.me?.person?.id ?: return null
        return phone?.workingKeys(origin, person)
    }

    private fun binding(form: String): BundleBinding? {
        val origin = hub.origin ?: return null
        val me = hub.me ?: return null
        return BundleBinding(origin.string, module, me.account.id, me.person.id, form)
    }

    suspend fun gate(fresh: ModuleForm): DeviceGate? =
        if (fresh.sealsToDevice) DeviceGate.of(fresh, hub.document?.confirm == true, record()?.agreeKid) else null

    /**
     * The keys of fields this phone saw sealed to the device in this form that [fresh] no longer seals so: gone, of another
     * type, or sealed elsewhere. None: the ones it seals so now are remembered. Throws when this phone cannot tell.
     */
    suspend fun weakened(fresh: ModuleForm): List<String> {
        val origin = hub.origin ?: return emptyList()
        val phone = phone ?: return emptyList()
        return phone.onWork { phone.formSeals.missing(fresh.deviceFieldKeys, origin, module, form) }
    }

    /** The fields of [fresh], about to be drawn, whose opened value is drawn masked whatever the form says. */
    suspend fun masked(fresh: ModuleForm): Set<String> {
        val device = fresh.deviceFieldKeys
        val origin = hub.origin ?: return device
        val phone = phone ?: return device
        if (device.isEmpty()) return device
        val drawn = fresh.fields.filter { it.sealsToDevice && Autocomplete.isSecureEntry(it.type, it.autocomplete) }
        return phone.onWork { phone.formMasks.read(device, drawn.map { it.key }.toSet(), origin, module) }
    }

    /**
     * The bundle of a submission of [fresh] with [values]; null when no field sealed to the device has one.
     *
     * @throws DeviceKeyException this phone has no keys that work.
     * @throws ConfirmException the values do not fit.
     */
    suspend fun seal(fresh: ModuleForm, values: Map<String, String>): String? {
        val parts = fresh.bundleParts(values)
        if (parts.values.isEmpty()) return null
        val record = record()
        val binding = binding(form)
        val phone = phone
        if (record == null || binding == null || phone == null) throw DeviceKeyException(DeviceKeyError.INVALIDATED)
        return phone.onWork { phone.sealBundle(parts, record, binding) }
    }

    /** What becomes of the [bundle] offered with [fresh] before the prompt; null: ask for it ([open]). */
    suspend fun preflight(fresh: ModuleForm, bundle: FormBundle): SealedPrefill.Outcome? {
        val record = record() ?: return SealedPrefill.Outcome.GONE
        val binding = binding(bundle.form) ?: return SealedPrefill.Outcome.FAIL
        return SealedPrefill.preflight(fresh, bundle, record.agreeKid, record.bundlePublic, binding)
    }

    /**
     * One prompt, and [bundle] opened with the key agreement key alone.
     *
     * @throws DeviceKeyException no prompt, cancelled, or the keys are gone.
     * @throws ConfirmException it does not open.
     */
    suspend fun open(bundle: FormBundle): OpenedBundle {
        val record = record()
        val binding = binding(bundle.form)
        val phone = phone
        if (record == null || binding == null || phone == null) throw DeviceKeyException(DeviceKeyError.INVALIDATED)
        val name = ConfirmFormat.moduleLabel(hub.listedName(module), module)
        return phone.openBundle(bundle.value, record, binding, hub.text(R.string.ios_forms_prefill_reason, name))
    }
}
