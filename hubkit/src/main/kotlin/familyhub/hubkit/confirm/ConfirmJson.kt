package familyhub.hubkit.confirm

import familyhub.hubkit.models.WireStrategy
import familyhub.hubkit.models.bool
import familyhub.hubkit.models.int
import familyhub.hubkit.models.list
import familyhub.hubkit.models.notNumber
import familyhub.hubkit.models.obj
import familyhub.hubkit.models.optional
import familyhub.hubkit.models.required
import familyhub.hubkit.models.str
import familyhub.hubkit.models.string
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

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

/**
 * Reads one confirmation (`GET confirms/{id}`) by the rules of the Swift `Codable` models (`ConfirmDocument` and its
 * parts, family-hub v1.23.0): unknown keys are ignored, what the phone cannot do without is required, and any other key
 * may be missing or `null` and reads as empty.
 */
internal object ConfirmDocumentJson : WireStrategy<ConfirmDocument>("familyhub.ConfirmDocument") {
    override fun read(root: JsonElement): ConfirmDocument {
        val o = root.obj()
        return ConfirmDocument(
            state = o.string("state"),
            hub = o.optional("hub")?.str(),
            id = o.optional("id")?.str(),
            module = o.optional("module")?.str(),
            moduleName = o.optional("module_name")?.str(),
            item = o.optional("item")?.obj()?.let(::item),
            cap = o.optional("cap")?.str(),
        )
    }

    private fun item(o: JsonObject) = ConfirmItem(
        id = o.string("id"),
        account = o.string("acc"),
        person = o.string("person"),
        kind = o.text("kind"),
        title = o.text("title"),
        lines = o.list("lines") { it.str() },
        code = o.text("code"),
        requires = o.text("requires"),
        createdAt = o.text("created_at"),
        expiresAt = o.text("expires_at"),
        bundle = o.optional("bundle")?.obj()?.let {
            ConfirmBundleRef(
                form = it.string("form"),
                value = it.string("value"),
                expect = it.texts("expect"),
                receiver = it.receiver(),
                context = it.text("context"),
                show = it.number("show"),
            )
        },
        trust = o.optional("trust")?.obj()?.let {
            ConfirmTrust(id = it.string("id"), name = it.string("name"), identity = it.string("identity"))
        },
        mint = o.optional("mint")?.obj()?.let {
            ConfirmMint(
                form = it.text("form"),
                values = it.texts("values"),
                generate = it.optional("generate")?.obj()?.mapValues { (_, rule) -> rule(rule.obj()) }.orEmpty(),
                bound = it.texts("bound"),
                receiver = it.receiver(),
                context = it.text("context"),
            )
        },
    )

    private fun rule(o: JsonObject) = GenerateRule(
        length = o.number("length"),
        symbols = o.text("symbols"),
        min = o.number("min"),
        max = o.number("max"),
        maxConsecutive = o.number("max_consecutive"),
        pattern = o.text("pattern"),
    )

    private fun JsonObject.receiver(): ConfirmReceiver? = optional("receiver")?.obj()?.let {
        ConfirmReceiver(
            id = it.string("id"),
            name = it.string("name"),
            identity = it.string("identity"),
            key = it.string("key"),
            keyExp = (it.required("key_exp") as? JsonPrimitive)?.takeIf { p -> !p.isString }?.longOrNull ?: throw notNumber(),
            keyNonce = it.text("key_nonce"),
            keySig = it.string("key_sig"),
        )
    }

    private fun JsonObject.text(key: String): String = optional(key)?.str().orEmpty()

    private fun JsonObject.number(key: String): Int = optional(key)?.int() ?: 0

    private fun JsonObject.texts(key: String): Map<String, String> =
        optional(key)?.obj()?.mapValues { (_, value) -> value.str() }.orEmpty()
}

/** The body of `POST confirms/{id}/answer`; what the answer does not have is left out. */
internal fun ConfirmAnswerBody.json(): JsonObject = JsonObject(
    buildMap {
        put("cap", JsonPrimitive(cap))
        put("device", JsonPrimitive(device))
        put("decision", JsonPrimitive(decision.wire))
        if (reason.isNotEmpty()) put("reason", JsonPrimitive(reason))
        put("decided_at", JsonPrimitive(decidedAt))
        deviceKey?.let { put("device_key", JsonPrimitive(it)) }
        envelope?.let { put("envelope", JsonPrimitive(it)) }
        bundle?.let { put("bundle", JsonPrimitive(it)) }
        sig?.let { put("sig", JsonPrimitive(it)) }
    },
)
