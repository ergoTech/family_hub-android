package familyhub.hubkit.push

import familyhub.hubkit.client.ClientIdentity
import familyhub.hubkit.client.HubAnswer
import familyhub.hubkit.client.HubClient
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.client.HubJson
import familyhub.hubkit.client.HubOrigin
import familyhub.hubkit.client.HubTransport
import familyhub.hubkit.confirm.ConfirmAnswerBody
import familyhub.hubkit.confirm.ConfirmDocument
import familyhub.hubkit.confirm.ConfirmDocumentJson
import familyhub.hubkit.confirm.json
import java.util.concurrent.TimeUnit
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The public notify API over HTTPS. The base URL is never configured: a device's updates go to the hub of its entry,
 * a call's to the hub of the device entry its push was opened with ([PushCall], whose `api` was checked against it).
 *
 * Cookies, caching, redirects and authentication retries are off, as in [HubClient] ([HubTransport.hardened]); the
 * connection, each read and write, and the whole call time out after [TIMEOUT_SECONDS]. Every request sends the app's
 * `User-Agent` and `Accept: application/json`, and no session and no CSRF header (these routes have no session to
 * protect). Only the device routes send `Authorization: Device <secret>`.
 *
 * Ported from `PublicNotifyClient` in `fh:ios/HubKit/Sources/HubKit/Push/PublicNotifyClient.swift` (family-hub
 * v1.11.0).
 *
 * @param http the base OkHttp client; the hardening and the timeouts are set on a copy whatever it says.
 * @param isOnline whether the device has a network, asked when a request fails: false makes the failure `offline`.
 */
class PublicNotifyClient(
    val identity: ClientIdentity,
    http: OkHttpClient = HubTransport.defaultClient,
    private val isOnline: () -> Boolean = { true },
) : PushPublicApi {
    /** The OkHttp client in use. */
    val http: OkHttpClient = HubTransport.hardened(http).newBuilder()
        .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    override suspend fun updateTokens(entry: PushDeviceEntry, voipToken: String?, alertToken: String?) {
        val tokens = buildMap {
            voipToken?.let { put("voip_token", JsonPrimitive(it)) }
            alertToken?.let { put("alert_token", JsonPrimitive(it)) }
        }
        sendTokens(entry, tokens)
    }

    override suspend fun updateFcmToken(entry: PushDeviceEntry, fcmToken: String) =
        sendTokens(entry, mapOf("fcm_token" to JsonPrimitive(fcmToken)))

    private suspend fun sendTokens(entry: PushDeviceEntry, tokens: Map<String, JsonElement>) {
        val path = "devices/${HubClient.seg(entry.deviceId)}/tokens"
        send(request("POST", entry.origin, path, body = JsonObject(tokens), device = entry))
    }

    override suspend fun deleteDevice(entry: PushDeviceEntry) {
        send(request("DELETE", entry.origin, "devices/${HubClient.seg(entry.deviceId)}", device = entry))
    }

    override suspend fun callState(call: PushCall): CallState {
        val answer = send(request("GET", call.origin, "calls/${HubClient.seg(call.id)}", query = listOf("cap" to call.cap)))
        return read(CallStateJson, answer, "CallState")
    }

    private fun <T> read(model: DeserializationStrategy<T>, answer: HubAnswer, name: String): T {
        if (!HubTransport.isJson(answer.headers)) throw HubError.unreachable(answer.status, "the hub answered without JSON")
        return try {
            HubJson.decode(model, answer.body)
        } catch (_: IllegalArgumentException) {
            // Neither the exception nor its message is kept: either may quote the body.
            throw HubError.badAnswer(answer.status, "$name: not the expected shape")
        }
    }

    override suspend fun answer(call: PushCall) = decide(call, "answer")

    override suspend fun decline(call: PushCall) = decide(call, "decline")

    override suspend fun confirmation(ref: PushConfirmRef): ConfirmDocument {
        val path = "confirms/${HubClient.seg(ref.id)}"
        return read(ConfirmDocumentJson, send(request("GET", ref.origin, path, query = listOf("cap" to ref.cap))), "ConfirmDocument")
    }

    override suspend fun answerConfirmation(ref: PushConfirmRef, answer: ConfirmAnswerBody) {
        send(request("POST", ref.origin, "confirms/${HubClient.seg(ref.id)}/answer", body = answer.json()))
    }

    private suspend fun decide(call: PushCall, verb: String) {
        val body = JsonObject(mapOf("cap" to JsonPrimitive(call.cap), "device" to JsonPrimitive(call.device)))
        send(request("POST", call.origin, "calls/${HubClient.seg(call.id)}/$verb", body = body))
    }

    /**
     * Builds `method <origin>/api/notify/public/v1/<path>`. [path] is already percent-encoded (each id through
     * [HubClient.seg]). An entry given as [device] without a secret is refused with `invalid` before anything is sent.
     */
    internal fun request(
        method: String,
        origin: HubOrigin,
        path: String,
        query: List<Pair<String, String>> = emptyList(),
        body: JsonElement? = null,
        device: PushDeviceEntry? = null,
    ): Request {
        val fullPath = "$PUBLIC_API_PATH/$path"
        val url = HttpUrl.Builder()
            .scheme("https")
            .host(origin.host)
            .port(origin.port ?: HTTPS_PORT)
            .encodedPath(fullPath)
            .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        // OkHttp resolves `.` and `..` segments (also escaped): an id must never move the request elsewhere.
        if (url.encodedPath != fullPath) throw HubError(HubErrorCode.Invalid, message = "not a path the app sends: $path")
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", identity.userAgent)
        if (device != null) {
            val secret = device.secret
            if (secret.isNullOrEmpty()) {
                throw HubError(HubErrorCode.Invalid, message = "the device has no secret: register it first")
            }
            builder.header("Authorization", "Device $secret")
        }
        val payload = body?.let {
            HubJson.json.encodeToString(JsonElement.serializer(), HubClient.sorted(it)).encodeToByteArray().toRequestBody(JSON)
        }
        return builder.method(method, payload).build()
    }

    /** Sends a request; anything but a `2xx` throws [HubError]. */
    private suspend fun send(request: Request): HubAnswer {
        val answer = HubTransport.send(http, request, isOnline)
        if (answer.status !in 200..299) throw HubTransport.error(answer)
        return answer
    }

    companion object {
        /** The timeout of the connection, of each read and write, and of the whole call. */
        const val TIMEOUT_SECONDS = 5L

        private const val HTTPS_PORT = 443
        private val JSON = "application/json".toMediaType()
    }
}
