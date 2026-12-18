package familyhub.hubkit.confirm

import familyhub.hubkit.models.WireStrategy
import familyhub.hubkit.models.bool
import familyhub.hubkit.models.list
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.optional
import familyhub.hubkit.models.str
import familyhub.hubkit.models.string
import kotlinx.serialization.json.JsonElement

/**
 * Reads `GET /api/me/confirms` by the rules of the Swift `Codable` model (`PendingConfirm`, family-hub v1.11.0): `id` is
 * required; every other key may be missing or `null` and reads as empty (`module_name` as the module's id); a list Go
 * sends as `null` is empty. A key of the wrong type, or a receiver without its name or fingerprint, makes the whole
 * answer unreadable, as one element does on iOS.
 */
internal object ConfirmJson : WireStrategy<List<PendingConfirm>>("familyhub.PendingConfirms") {
    override fun read(root: JsonElement): List<PendingConfirm> = root.obj().list("confirms", ::pending)

    private fun pending(e: JsonElement): PendingConfirm {
        val o = e.obj()
        val module = o.optional("module")?.str() ?: ""
        return PendingConfirm(
            id = o.string("id"),
            module = module,
            moduleName = o.optional("module_name")?.str() ?: module,
            title = o.optional("title")?.str() ?: "",
            lines = o.list("lines") { it.str() },
            code = o.optional("code")?.str() ?: "",
            requires = o.optional("requires")?.str() ?: "",
            createdAt = o.optional("created_at")?.str() ?: "",
            expiresAt = o.optional("expires_at")?.str() ?: "",
            web = o.optional("web")?.bool() ?: false,
            receiver = o.optional("receiver")?.let {
                val r = it.obj()
                PendingConfirm.Receiver(name = r.string("name"), fingerprint = r.string("fingerprint"))
            },
        )
    }
}
