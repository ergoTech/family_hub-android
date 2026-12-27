package familyhub.hubkit.push

/**
 * The hub's public notify API (`fh:docs/PUSH.md`, "The device's own updates" and "Calls"): no session, because the
 * phone may be locked and the session gone. A device proves itself with its secret, a call with the device's
 * capability. [PublicNotifyClient] implements it over HTTPS, `FakeHub` in memory. Every method throws
 * [familyhub.hubkit.client.HubError] (or a cancellation); an unknown device, a wrong secret, an unknown call or a wrong
 * capability is `not_found`.
 *
 * Ported from `PushPublicAPI` in `fh:ios/HubKit/Sources/HubKit/Push/PublicNotifyClient.swift` (family-hub v1.11.0).
 * The confirmation routes (`confirms/{id}` and its answer) join with the task that decides confirmations.
 */
interface PushPublicApi {
    /**
     * `POST /api/notify/public/v1/devices/{device}/tokens` with `Authorization: Device <secret>`: a null token is left
     * as it is, an [alertToken] of "" clears the alert token.
     */
    suspend fun updateTokens(entry: PushDeviceEntry, voipToken: String?, alertToken: String?)

    /**
     * The same route for an Android phone: its new `fcm_token`, which FCM hands the app in the background
     * (`fh:docs/PUSH.md`, "Android"). Apple's tokens are refused there.
     */
    suspend fun updateFcmToken(entry: PushDeviceEntry, fcmToken: String)

    /** `DELETE /api/notify/public/v1/devices/{device}` with `Authorization: Device <secret>`. */
    suspend fun deleteDevice(entry: PushDeviceEntry)

    /** `GET /api/notify/public/v1/calls/{call}?cap=`. */
    suspend fun callState(call: PushCall): CallState

    /**
     * `POST /api/notify/public/v1/calls/{call}/answer`: the first answer or decline decides; a later one changes
     * nothing and still succeeds.
     */
    suspend fun answer(call: PushCall)

    /** `POST /api/notify/public/v1/calls/{call}/decline`. */
    suspend fun decline(call: PushCall)
}
