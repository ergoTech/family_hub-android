package familyhub.hubkit.push

/**
 * A kind of notification a module declares in its manifest's `notify` and a person switches per module
 * (`fh:docs/PUSH.md`, "Switches"; `NotifyKind` in `fh:ios/HubKit/Sources/HubKit/Push/PushModels.swift`, family-hub
 * v1.11.0).
 */
enum class NotifyKind(val wire: String) {
    ALERT("alert"),
    CALL("call"),
    CONFIRM("confirm"),
}
