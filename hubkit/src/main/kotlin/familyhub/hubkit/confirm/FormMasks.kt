package familyhub.hubkit.confirm

import familyhub.hubkit.client.HubOrigin
import java.io.File

/**
 * Which fields sealed to the device this phone ever drew, and ever drew masked, per hub, module and field key
 * (docs/CONTRACT.md "Sealed prefill", "Masking: the phone decides, never the form"). It only grows. So once this phone has
 * drawn a password masked, a form that turns the field into a plain one cannot show an opened value in the clear.
 *
 * Ported from `updateMasks` of ios/FamilyHub/UI/ModuleTabs/ModuleFormModel.swift (family-hub v1.23.0).
 *
 * @param file where the record outlives the process; null keeps it in memory.
 */
class FormMasks(file: File? = null) {
    private val seen = FormPins(file)

    /**
     * A form was read whose fields [device] are sealed to the device, of which it draws [masked] masked: the keys whose
     * opened value must be drawn masked, and the record learns this read. With no record of a key, or one that does not read,
     * it is masked. "Masked" and "seen" are written together: a record that cannot be written leaves a key unseen, which is
     * masked the next time too.
     */
    @Synchronized
    fun read(device: Set<String>, masked: Set<String>, origin: HubOrigin, module: String): Set<String> {
        val clear = try {
            seen.fields(origin, module, SEEN) - seen.fields(origin, module, MASKED) - masked
        } catch (_: FormPinsException) {
            emptySet()
        }
        try {
            seen.add(origin, module, mapOf(MASKED to (device intersect masked), SEEN to device))
        } catch (_: FormPinsException) {
        }
        return device - clear
    }

    /** Forgets every module of a hub (signing out of it, removing it). Throws [FormPinsException]. */
    fun deleteAll(origin: HubOrigin) = seen.deleteAll(origin)

    private companion object {
        const val SEEN = "seen"
        const val MASKED = "masked"
    }
}
