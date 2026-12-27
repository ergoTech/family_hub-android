package familyhub.hubkit.models

import familyhub.hubkit.push.NotifyKind
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * A module among the viewer's services that declares `notify`, with the viewer's switches (`NotifyModule` in
 * `fh:ios/HubKit/Sources/HubKit/Push/PushModels.swift`, family-hub v1.11.0; `fh:docs/PUSH.md`, "Switches").
 */
data class NotifyModule(
    val id: String,
    val name: String,
    /** The manifest's kinds: only a declared kind has a switch. */
    val kinds: List<NotifyKind>,
    /** Meaningful only when [kinds] has [NotifyKind.ALERT]. A switch never set is on. */
    val alert: Boolean = true,
    /** Meaningful only when [kinds] has [NotifyKind.CALL]. */
    val call: Boolean = true,
    /**
     * The push of the module's confirmations; meaningful only when [kinds] has [NotifyKind.CONFIRM]. Off, the hub still
     * takes them (they wait in the app's list) but sends no push.
     */
    val confirm: Boolean = true,
) {
    /** The module declares [kind]. */
    fun declares(kind: NotifyKind): Boolean = kind in kinds

    /** The switch of [kind]. */
    fun isOn(kind: NotifyKind): Boolean = when (kind) {
        NotifyKind.ALERT -> alert
        NotifyKind.CALL -> call
        NotifyKind.CONFIRM -> confirm
    }

    /** This module with the switch of [kind] set to [on]. */
    fun with(kind: NotifyKind, on: Boolean): NotifyModule = when (kind) {
        NotifyKind.ALERT -> copy(alert = on)
        NotifyKind.CALL -> copy(call = on)
        NotifyKind.CONFIRM -> copy(confirm = on)
    }
}

/** `GET /api/me/notify`: whether the hub sends pushes at all, the viewer's switches per module, and their devices. */
data class NotifySettings(
    val push: Boolean,
    val modules: List<NotifyModule>,
    /** Every device of the viewer on this hub, an iPhone and a watch too. */
    val devices: List<PushDevice> = emptyList(),
)

/** Reads `GET /api/me/notify` and writes the body of `PUT /api/me/notify/{module}`. */
internal object NotifyJson {
    fun module(e: JsonElement): NotifyModule {
        val o = e.obj()
        val id = o.string("id")
        return NotifyModule(
            id = id,
            name = o.optional("name")?.str() ?: id,
            // A kind this app does not know is left out: it has no switch here.
            kinds = o.list("kinds") { it.str() }.mapNotNull { wire -> NotifyKind.entries.firstOrNull { it.wire == wire } },
            alert = o.optional("alert")?.bool() ?: true,
            call = o.optional("call")?.bool() ?: true,
            confirm = o.optional("confirm")?.bool() ?: true,
        )
    }

    /** The body of one switch write: only the kind that changes. */
    fun switchBody(kind: NotifyKind, on: Boolean): JsonObject = JsonObject(mapOf(kind.wire to JsonPrimitive(on)))
}

/** `GET /api/me/notify`. */
internal object NotifySettingsJson : WireStrategy<NotifySettings>("familyhub.NotifySettings") {
    override fun read(root: JsonElement): NotifySettings {
        val o = root.obj()
        return NotifySettings(
            push = o.optional("push")?.bool() ?: false,
            modules = o.list("modules", NotifyJson::module),
            devices = o.list("devices", DeviceJson::device),
        )
    }
}
