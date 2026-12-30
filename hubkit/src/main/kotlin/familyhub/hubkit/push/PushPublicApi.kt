package familyhub.hubkit.push

import familyhub.hubkit.confirm.ConfirmAnswerBody
import familyhub.hubkit.confirm.ConfirmDocument

/**
 * The hub's public notify API (`fh:docs/PUSH.md`, "The device's own updates", "Calls" and "Confirmations"): no session, because the
 * phone may be locked and the session gone. A device proves itself with its secret, a call or a
 * confirmation with the device's capability. [PublicNotifyClient] implements it over HTTPS, `FakeHub` in memory. Every method throws
 * [familyhub.hubkit.client.HubError] (or a cancellation); an unknown device, a wrong secret, an unknown call or
 * confirmation or a wrong capability is `not_found`.
 *
 * Ported from `PushPublicAPI` in `fh:ios/HubKit/Sources/HubKit/Push/PublicNotifyClient.swift` (family-hub v1.23.0).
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

    /** `GET /api/notify/public/v1/confirms/{confirm}?cap=`: the whole confirmation while it is open, then its state only. */
    suspend fun confirmation(ref: PushConfirmRef): ConfirmDocument

    /**
     * `POST /api/notify/public/v1/confirms/{confirm}/answer`: the first answer decides. The same one again succeeds; after
     * another it is `409 decided` ([familyhub.hubkit.client.HubError.decidedState]), past `expires_at` + 15 s `410
     * expired`.
     */
    suspend fun answerConfirmation(ref: PushConfirmRef, answer: ConfirmAnswerBody)
}
