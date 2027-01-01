package familyhub.hubkit.client

import familyhub.hubkit.auth.AppConnectToken
import familyhub.hubkit.auth.KeyAttestation
import familyhub.hubkit.confirm.ConfirmDecision
import familyhub.hubkit.confirm.ConfirmDocument
import familyhub.hubkit.confirm.ConfirmDocumentJson
import familyhub.hubkit.confirm.ConfirmJson
import familyhub.hubkit.confirm.PendingConfirm
import familyhub.hubkit.discovery.Discovery
import familyhub.hubkit.discovery.DiscoveryDocument
import familyhub.hubkit.discovery.DiscoveryFetch
import familyhub.hubkit.icons.PngCheck
import familyhub.hubkit.live.LiveConnection
import familyhub.hubkit.live.LiveWire
import familyhub.hubkit.live.WebSocketLiveConnection
import familyhub.hubkit.models.Account
import familyhub.hubkit.models.AccountConnection
import familyhub.hubkit.models.AccountJson
import familyhub.hubkit.models.AdminAccount
import familyhub.hubkit.models.AdminAccountCreated
import familyhub.hubkit.models.AdminAccountCreatedJson
import familyhub.hubkit.models.AdminAccountsJson
import familyhub.hubkit.models.AdminJson
import familyhub.hubkit.models.AdminModule
import familyhub.hubkit.models.AdminModuleJson
import familyhub.hubkit.models.AdminModulesJson
import familyhub.hubkit.models.AdminWorkers
import familyhub.hubkit.models.AdminWorkersJson
import familyhub.hubkit.models.Allowlist
import familyhub.hubkit.models.AllowlistJson
import familyhub.hubkit.models.AuditEntry
import familyhub.hubkit.models.AuditJson
import familyhub.hubkit.models.BundleCard
import familyhub.hubkit.models.BundleJson
import familyhub.hubkit.models.ConnectionsJson
import familyhub.hubkit.models.CreatedLink
import familyhub.hubkit.models.CreatedRecoveryLink
import familyhub.hubkit.models.DeviceJson
import familyhub.hubkit.models.DeviceAnswerJson
import familyhub.hubkit.models.DeviceLink
import familyhub.hubkit.models.DeviceRegistered
import familyhub.hubkit.models.DeviceRegisteredJson
import familyhub.hubkit.models.DeviceRegistration
import familyhub.hubkit.models.PushDevice
import familyhub.hubkit.models.TestAnswerJson
import familyhub.hubkit.models.DeployRequest
import familyhub.hubkit.models.DeployerJob
import familyhub.hubkit.models.DeployerJobJson
import familyhub.hubkit.models.IconHashesJson
import familyhub.hubkit.models.KeptModule
import familyhub.hubkit.models.KeptModulesJson
import familyhub.hubkit.models.Me
import familyhub.hubkit.models.ModuleAccess
import familyhub.hubkit.models.ModuleAccessJson
import familyhub.hubkit.models.ModuleAlert
import familyhub.hubkit.models.ModuleAlertsJson
import familyhub.hubkit.models.ModuleDataChoice
import familyhub.hubkit.models.ModuleJson
import familyhub.hubkit.models.ModuleRelease
import familyhub.hubkit.models.ModuleReleaseJson
import familyhub.hubkit.models.ModuleStatus
import familyhub.hubkit.models.ModuleStatusJson
import familyhub.hubkit.models.NotifyJson
import familyhub.hubkit.models.NotifySettings
import familyhub.hubkit.models.NotifySettingsJson
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.models.Passkey
import familyhub.hubkit.models.PlanRequest
import familyhub.hubkit.models.PlanResponse
import familyhub.hubkit.models.PlanResponseJson
import familyhub.hubkit.models.RotatedSession
import familyhub.hubkit.models.SessionInfo
import familyhub.hubkit.models.SessionKind
import familyhub.hubkit.models.SessionToken
import familyhub.hubkit.models.SetupState
import familyhub.hubkit.models.SetupStateJson
import familyhub.hubkit.models.SignedIn
import familyhub.hubkit.models.StepUp
import familyhub.hubkit.models.TelegramSettings
import familyhub.hubkit.models.TelegramSettingsJson
import familyhub.hubkit.models.TelegramUpdate
import familyhub.hubkit.models.TokenInfo
import familyhub.hubkit.models.TunnelCheck
import familyhub.hubkit.models.TunnelCheckJson
import familyhub.hubkit.models.TunnelJson
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelState
import familyhub.hubkit.models.TunnelStateJson
import familyhub.hubkit.models.WebAuthnOptions
import familyhub.hubkit.tabs.FormJson
import familyhub.hubkit.tabs.FormRequest
import familyhub.hubkit.tabs.ModuleForm
import familyhub.hubkit.tabs.ModuleFormJson
import familyhub.hubkit.tabs.TabActionRequest
import familyhub.hubkit.tabs.TabActionResult
import familyhub.hubkit.tabs.TabActionResultJson
import familyhub.hubkit.tabs.TabDocument
import familyhub.hubkit.tabs.TabDocumentJson
import familyhub.hubkit.tabs.TabJson
import familyhub.hubkit.tabs.TabPage
import familyhub.hubkit.tabs.TabPageJson
import familyhub.hubkit.tabs.TabPin
import familyhub.hubkit.tabs.TabPinsJson
import familyhub.hubkit.push.NotifyKind
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.nullable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * The client of one hub: JSON over HTTPS to the hub's `public_url`, authenticated with `Authorization: Session
 * <token>`, with no cookies at all (`gk:docs/NATIVE.md` v0.9.0, "Native session transport"). Ported from
 * `fh:ios/HubKit/Sources/HubKit/Client/HubClient.swift` (family-hub v1.11.0).
 *
 * - Every write (`POST`, `PUT`, `PATCH`, `DELETE`) sends `<csrf_header>: 1`; no request sends `Origin` or any
 *   `Sec-Fetch-*` header (NATIVE.md, "CSRF and same-origin rules"; a finish with the header transport that carries
 *   them is refused).
 * - Every request sends `Accept: application/json` and the app's `User-Agent` ([ClientIdentity]).
 * - The session lives in a [SessionStore] under (origin, person id). Sign-in and registration finishes save it,
 *   rotations replace it, logout and `no_session` delete it.
 * - Errors are [HubError]. `no_session` and `step_up_required` are passed to the caller, which signs in again or
 *   steps up and repeats the request once.
 *
 * Only the calls of [HubApi] and the ones that create, rotate or end the session exist yet; the rest of the iOS client
 * joins with the tasks that need it.
 *
 * @param csrfHeader `gatekeeper.csrf_header` from discovery.
 * @param personId the person whose saved session to use (a saved hub's); null before the first sign-in.
 * @param http the base OkHttp client, shared by the app's hub clients; cookies, caching and redirects are switched
 *   off on a copy whatever it says ([HubTransport.hardened]).
 * @param isOnline whether the device has a network, asked when a request fails: false makes the failure `offline`.
 */
class HubClient(
    val origin: HubOrigin,
    val csrfHeader: String,
    val identity: ClientIdentity,
    private val store: SessionStore,
    personId: String? = null,
    http: OkHttpClient = HubTransport.defaultClient,
    private val isOnline: () -> Boolean = { true },
) : HubApi {
    /** The OkHttp client in use: cookies, caching and redirects off. */
    val http: OkHttpClient = HubTransport.hardened(http)

    /**
     * The client of `plan`: the deployer clones the repo while the call waits, and the hub gives that 6 minutes
     * (`fh:internal/deployclient/deployclient.go`, `PlanTimeout`), so the usual read timeout would cut a slow one.
     */
    private val planHttp: OkHttpClient by lazy { this.http.newBuilder().readTimeout(PLAN_TIMEOUT_MINUTES, TimeUnit.MINUTES).build() }

    /**
     * The client of the tunnel's profile writes: the hub waits up to 45 seconds for the workers through the tunnel to go,
     * then up to 10 for the deployer and 10 for the workers whose route changed (`fh:internal/tunnels/api.go`,
     * `drainTimeout` and `syncTimeout`), longer than the usual read timeout.
     */
    private val tunnelHttp: OkHttpClient by lazy {
        this.http.newBuilder().readTimeout(TUNNEL_TIMEOUT_SECONDS, TimeUnit.SECONDS).build()
    }

    private val lock = Any()
    private var stored: StoredSession? = personId?.let {
        // As Swift's `try?`: a store that cannot be read is no session. A token that is not well formed could not
        // even be put into a header: no session either.
        try {
            store.session(origin, it)?.takeIf { s -> SessionToken.isWellFormed(s.token) }
        } catch (_: Exception) {
            null
        }
    }

    init {
        require(isCsrfHeader(csrfHeader)) { "not a usable CSRF header name: $csrfHeader" }
    }

    // The session

    /** The session this client sends, if any. */
    fun currentSession(): StoredSession? = synchronized(lock) { stored }

    /** Drops the session here and in the store. */
    fun forgetSession() {
        // The store changes under the same lock as the memory, so a logout and a rotation cannot leave them apart.
        synchronized(lock) {
            val s = stored ?: return
            stored = null
            store.delete(s.origin, s.personId)
        }
    }

    /** Drops the session only if it is still the one with [token]. */
    private fun forgetSession(token: String) {
        synchronized(lock) {
            val s = stored?.takeIf { it.token == token } ?: return
            stored = null
            store.delete(s.origin, s.personId)
        }
    }

    /**
     * Keeps the session a sign-in or registration handed over, replacing any other person's on this hub. Reading the
     * session in use, deleting the other person's and saving the new one is one step under the lock: two sign-ins at
     * once cannot leave a session of the first person behind in the store.
     */
    private fun keep(signedIn: SignedIn, status: Int) {
        val token = signedIn.session
        if (token == null || token.kind != SessionKind.App || !SessionToken.isWellFormed(token.token)) {
            throw HubError.badAnswer(status, "the sign-in answer has no usable session")
        }
        synchronized(lock) {
            val old = stored
            if (old != null && old.personId != signedIn.person.id) {
                // As Swift's `try?`: a session that cannot be deleted does not stop the new one.
                try {
                    store.delete(old.origin, old.personId)
                } catch (_: Exception) {
                }
            }
            replace(token, signedIn.person.id, status)
        }
    }

    /** Saves a new token for [personId] and uses it from now on. */
    private fun replace(token: SessionToken, personId: String, status: Int) {
        if (!SessionToken.isWellFormed(token.token)) {
            throw HubError.badAnswer(status, "the answer has a malformed session token")
        }
        val s = StoredSession(origin, personId, token.id, token.token, token.expiresAt)
        synchronized(lock) {
            stored = s
            store.save(s)
        }
    }

    // Requests

    /**
     * Builds the request for `method path`. [path] is already percent-encoded (each id through [seg]); OkHttp must not
     * change it, or the request is refused before it leaves.
     */
    internal fun request(
        method: String,
        path: String,
        body: ByteArray? = null,
        authenticated: Boolean = true,
        query: List<Pair<String, String>> = emptyList(),
    ): Request {
        val url = HttpUrl.Builder()
            .scheme("https")
            .host(origin.host)
            .port(origin.port ?: HTTPS_PORT)
            .encodedPath(path)
            .apply { query.forEach { (name, value) -> addQueryParameter(name, value) } }
            .build()
        // OkHttp resolves `.` and `..` segments (also escaped): an id must never move the request elsewhere.
        if (url.encodedPath != path) throw notAnId(path)
        val write = method != "GET" && method != "HEAD"
        val requestBody = if (write && body != null) body.toRequestBody(JSON) else null
        val builder = Request.Builder()
            .url(url)
            .method(method, requestBody)
            .header("Accept", "application/json")
            .header("User-Agent", identity.userAgent)
        if (write) builder.header(csrfHeader, "1")
        if (authenticated) currentSession()?.let { builder.header("Authorization", "Session ${it.token}") }
        return builder.build()
    }

    /**
     * Sends a request and returns the answer of a `2xx`; anything else throws [HubError]. A `no_session` answer to a
     * request that carried the current token drops it.
     */
    private suspend fun send(
        method: String,
        path: String,
        body: JsonElement? = null,
        authenticated: Boolean = true,
        query: List<Pair<String, String>> = emptyList(),
        maxBody: Int? = null,
        client: OkHttpClient = http,
    ): HubAnswer {
        val payload = when {
            body != null -> HubJson.json.encodeToString(JsonElement.serializer(), sorted(body)).encodeToByteArray()
            method == "POST" || method == "PUT" || method == "PATCH" -> EMPTY_OBJECT
            else -> null
        }
        val request = request(method, path, payload, authenticated, query)
        val used = if (authenticated) request.header("Authorization")?.removePrefix("Session ") else null
        val answer = HubTransport.send(client, request, isOnline, maxBody)
        if (answer.status !in 200..299) {
            val error = HubTransport.error(answer)
            if (error.code == HubErrorCode.NoSession && used != null) forgetSession(used)
            throw error
        }
        return answer
    }

    /** A call that answers JSON read by [strategy]. */
    private suspend fun <T> call(
        strategy: DeserializationStrategy<T>,
        method: String,
        path: String,
        body: JsonElement? = null,
        authenticated: Boolean = true,
        query: List<Pair<String, String>> = emptyList(),
    ): T = decode(strategy, send(method, path, body = body, authenticated = authenticated, query = query))

    /** A call whose answer carries nothing the caller needs (`204`, or a body that is ignored). */
    private suspend fun perform(method: String, path: String, body: JsonElement? = null) {
        send(method, path, body = body)
    }

    private fun <T> decode(strategy: DeserializationStrategy<T>, answer: HubAnswer): T {
        if (answer.status == 204 || !HubTransport.isJson(answer.headers)) {
            throw HubError.unreachable(answer.status, "the hub answered without JSON")
        }
        return try {
            HubJson.decode(strategy, answer.body)
        } catch (_: IllegalArgumentException) {
            // kotlinx.serialization's SerializationException, and its MissingFieldException. Neither its message nor
            // the exception itself is kept: either may quote the body, and the body may hold a session token.
            throw HubError.badAnswer(answer.status, "${strategy.descriptor.serialName}: not the expected shape")
        }
    }

    /** A list Go may answer as `null`. */
    private suspend fun <T> list(item: KSerializer<T>, path: String): List<T> =
        call(ListSerializer(item).nullable, "GET", path) ?: emptyList()

    /** The options of a ceremony's begin, as raw JSON. */
    private suspend fun options(path: String, body: JsonElement? = null, authenticated: Boolean = true): WebAuthnOptions {
        val answer = send("POST", path, body = body, authenticated = authenticated)
        val options = try {
            if (HubTransport.isJson(answer.headers)) (HubJson.parse(answer.body) as? JsonObject)?.get("options") else null
        } catch (_: IllegalArgumentException) {
            null
        }
        if (options !is JsonObject) throw HubError.badAnswer(answer.status, "a begin without options")
        return WebAuthnOptions(HubJson.json.encodeToString(JsonElement.serializer(), options).encodeToByteArray())
    }

    /** The body of a finish: the credential as raw JSON, the session transport and the passkey's name. */
    private fun finishBody(credential: ByteArray, transport: String?, name: String?): JsonObject {
        val raw = try {
            HubJson.parse(credential)
        } catch (e: IllegalArgumentException) {
            throw IllegalArgumentException("the credential is not JSON", e)
        }
        return JsonObject(
            buildMap {
                put("credential", raw)
                transport?.let { put("session_transport", JsonPrimitive(it)) }
                name?.let { put("name", JsonPrimitive(it)) }
            },
        )
    }

    // Discovery

    override suspend fun discovery(): DiscoveryFetch = Discovery.fetch(origin, identity, http, isOnline)

    // Auth

    /** `POST /api/auth/token`: what a link is. */
    override suspend fun tokenInfo(token: String): TokenInfo =
        call(TokenInfo.serializer(), "POST", "/api/auth/token", body = obj("token" to token), authenticated = false)

    /**
     * `POST /api/auth/app-connect/token`: the callback's code and the verifier, with the app's proof where the hub wants one,
     * for a device-link token.
     */
    override suspend fun exchangeAppConnect(
        code: String,
        verifier: String,
        attestation: KeyAttestation?,
    ): AppConnectToken = call(
        AppConnectToken.Wire.serializer(),
        "POST",
        "/api/auth/app-connect/token",
        body = JsonObject(
            buildMap {
                put("code", JsonPrimitive(code))
                put("verifier", JsonPrimitive(verifier))
                if (attestation != null) {
                    put("attestation_format", JsonPrimitive(KeyAttestation.FORMAT))
                    put("certificate_chain", JsonArray(attestation.wireChain.map(::JsonPrimitive)))
                }
            },
        ),
        authenticated = false,
    ).grant()

    /** `POST /api/auth/register/begin` with a link's token. */
    override suspend fun registerBegin(token: String, name: String?, accountName: String?): WebAuthnOptions =
        options(
            "/api/auth/register/begin",
            body = obj("token" to token, "name" to name, "account_name" to accountName),
            authenticated = false,
        )

    /** `POST /api/auth/register/finish` with the header transport; keeps the session. */
    override suspend fun registerFinish(credential: ByteArray): SignedIn = finishSignIn("/api/auth/register/finish", credential)

    /** `POST /api/auth/login/begin`. */
    override suspend fun loginBegin(): WebAuthnOptions = options("/api/auth/login/begin", authenticated = false)

    /** `POST /api/auth/login/finish` with the header transport; keeps the session. */
    override suspend fun loginFinish(credential: ByteArray): SignedIn = finishSignIn("/api/auth/login/finish", credential)

    private suspend fun finishSignIn(path: String, credential: ByteArray): SignedIn {
        val answer = send("POST", path, body = finishBody(credential, transport = "header", name = null), authenticated = false)
        val signedIn = decode(SignedIn.serializer(), answer)
        keep(signedIn, answer.status)
        return signedIn
    }

    /** `POST /api/auth/stepup/begin`. */
    override suspend fun stepUpBegin(): WebAuthnOptions = options("/api/auth/stepup/begin")

    /** `POST /api/auth/stepup/finish`: the session and its token stay. */
    override suspend fun stepUpFinish(credential: ByteArray): StepUp =
        call(StepUp.serializer(), "POST", "/api/auth/stepup/finish", body = finishBody(credential, null, null))

    /** `POST /api/auth/logout`; the session is forgotten whatever the answer. */
    override suspend fun logout() {
        try {
            if (currentSession() != null) perform("POST", "/api/auth/logout")
        } finally {
            forgetSession()
        }
    }

    // Me

    override suspend fun me(): Me = call(Me.serializer(), "GET", "/api/me")

    override suspend fun acknowledgeRecoveryNotice() = perform("DELETE", "/api/me/recovery-notice")

    override suspend fun passkeys(): List<Passkey> = list(Passkey.serializer(), "/api/me/passkeys")

    override suspend fun passkeyBegin(): WebAuthnOptions = options("/api/me/passkeys/begin")

    override suspend fun passkeyFinish(credential: ByteArray, name: String?): Passkey =
        call(Passkey.serializer(), "POST", "/api/me/passkeys/finish", body = finishBody(credential, transport = null, name = name))

    override suspend fun renamePasskey(id: String, name: String): Passkey =
        call(Passkey.serializer(), "PATCH", "/api/me/passkeys/${seg(id)}", body = obj("name" to name))

    /** `DELETE /api/me/passkeys/{id}`: a rotation, the hub answers this device's new session. */
    override suspend fun deletePasskey(id: String) = rotate("DELETE", "/api/me/passkeys/${seg(id)}")

    /** `POST /api/me/sessions/revoke` ("sign out on other devices"): a rotation. */
    override suspend fun revokeOtherSessions() = rotate("POST", "/api/me/sessions/revoke")

    /** A rotation: the hub ends every session of the person and answers this device's new one. */
    private suspend fun rotate(method: String, path: String) {
        val person = currentSession()?.personId
            ?: throw HubError(HubErrorCode.NoSession, message = "no session on this device")
        val answer = send(method, path)
        if (answer.status == 204) return
        replace(decode(RotatedSession.serializer(), answer).session, person, answer.status)
    }

    override suspend fun sessions(): List<SessionInfo> =
        list(SessionInfo.serializer(), "/api/me/sessions")

    /** `DELETE /api/me/sessions/{id}`; ending this device's own session forgets it. */
    override suspend fun deleteSession(id: String) {
        perform("DELETE", "/api/me/sessions/${seg(id)}")
        if (currentSession()?.sessionId == id) forgetSession()
    }

    // Notifications

    override suspend fun notifySettings(): NotifySettings = call(NotifySettingsJson, "GET", "/api/me/notify")

    override suspend fun setNotify(moduleId: String, kind: NotifyKind, on: Boolean) =
        perform("PUT", "/api/me/notify/${seg(moduleId)}", body = NotifyJson.switchBody(kind, on))

    override suspend fun registerDevice(deviceId: String, registration: DeviceRegistration): DeviceRegistered =
        call(DeviceRegisteredJson, "PUT", "/api/me/devices/${seg(deviceId)}", body = DeviceJson.body(registration))

    override suspend fun deleteDevice(deviceId: String) = perform("DELETE", "/api/me/devices/${seg(deviceId)}")

    override suspend fun setDeviceRing(deviceId: String, ring: Boolean): PushDevice = call(
        DeviceAnswerJson, "PATCH", "/api/me/devices/${seg(deviceId)}", body = DeviceJson.ringBody(ring),
    )

    override suspend fun testDevice(deviceId: String, kind: NotifyKind): String {
        require(kind != NotifyKind.CONFIRM) { "the hub tests calls and alerts only" }
        return call(TestAnswerJson, "POST", "/api/me/devices/${seg(deviceId)}/test", body = DeviceJson.testBody(kind))
    }

    override suspend fun deviceLinks(): List<DeviceLink> = list(DeviceLink.serializer(), "/api/me/device-links")

    override suspend fun createDeviceLink(): CreatedLink = call(CreatedLink.serializer(), "POST", "/api/me/device-links")

    override suspend fun deleteDeviceLink(id: String) = perform("DELETE", "/api/me/device-links/${seg(id)}")

    // Account

    override suspend fun account(): Account = call(AccountJson, "GET", "/api/account")

    /** `DELETE /api/account`; the session is forgotten once the hub says the family is gone. */
    override suspend fun deleteAccount(confirm: String) {
        perform("DELETE", "/api/account", body = obj("confirm" to confirm))
        forgetSession()
    }

    /** `DELETE /api/me`; the session is forgotten once the hub says the person is gone. */
    override suspend fun deleteMe(confirm: String) {
        perform("DELETE", "/api/me", body = obj("confirm" to confirm))
        forgetSession()
    }

    override suspend fun accountAudit(before: String?, limit: Int): List<AuditEntry> =
        call(AuditJson, "GET", "/api/account/audit", query = auditQuery(before, limit))

    override suspend fun adminAudit(before: String?, limit: Int): List<AuditEntry> =
        call(AuditJson, "GET", "/api/admin/audit", query = auditQuery(before, limit))

    private fun auditQuery(before: String?, limit: Int): List<Pair<String, String>> =
        listOfNotNull(before?.takeIf { it.isNotEmpty() }?.let { "before" to it }, "limit" to limit.toString())

    override suspend fun deleteInvite(id: String) = perform("DELETE", "/api/account/invites/${seg(id)}")

    override suspend fun createInvite(name: String): CreatedLink =
        call(CreatedLink.serializer(), "POST", "/api/account/invites", body = obj("name" to name))

    override suspend fun removeMember(id: String) = perform("DELETE", "/api/account/members/${seg(id)}")

    override suspend fun createMemberRecovery(personId: String): CreatedRecoveryLink =
        call(CreatedRecoveryLink.serializer(), "POST", "/api/account/members/${seg(personId)}/recovery")

    override suspend fun deleteMemberRecovery(personId: String) =
        perform("DELETE", "/api/account/members/${seg(personId)}/recovery")

    override suspend fun createOwnerRecovery(personId: String): CreatedRecoveryLink =
        call(CreatedRecoveryLink.serializer(), "POST", "/api/admin/owners/${seg(personId)}/recovery")

    override suspend fun deleteOwnerRecovery(personId: String) =
        perform("DELETE", "/api/admin/owners/${seg(personId)}/recovery")

    override suspend fun connections(): List<AccountConnection> =
        call(ConnectionsJson, "GET", "/api/account/connections")

    override suspend fun revokeConnection(id: String) = perform("DELETE", "/api/account/connections/${seg(id)}")

    override suspend fun bundle(): BundleCard = call(BundleJson, "GET", "/api/account/bundle")

    override suspend fun setBundle(modules: List<String>): BundleCard =
        call(BundleJson, "PUT", "/api/account/bundle", body = BundleJson.body(modules))

    // The family's modules

    override suspend fun setModuleEnabled(id: String, enabled: Boolean) =
        perform("POST", "/api/account/modules/${seg(id)}/${if (enabled) "enable" else "disable"}")

    override suspend fun setModuleAccess(id: String, access: ModuleAccess): ModuleAccess =
        call(ModuleAccessJson, "PUT", "/api/account/modules/${seg(id)}/access", body = ModuleJson.accessBody(access))

    override suspend fun setTabPin(moduleId: String, pinned: Boolean) =
        perform("PUT", "/api/me/tabs/${seg(moduleId)}", body = JsonObject(mapOf("pinned" to JsonPrimitive(pinned))))

    override suspend fun tabPins(): List<TabPin> = call(TabPinsJson, "GET", "/api/me/tabs")

    override suspend fun tab(moduleId: String, language: String): TabDocument =
        call(TabDocumentJson, "GET", "/api/account/modules/${seg(moduleId)}/tab", query = listOf("lang" to language))

    override suspend fun tabAction(moduleId: String, language: String, request: TabActionRequest): TabActionResult =
        call(
            TabActionResultJson,
            "POST",
            "/api/account/modules/${seg(moduleId)}/tab/action",
            body = TabJson.requestBody(request),
            query = listOf("lang" to language),
        )

    override suspend fun tabPage(moduleId: String, language: String, section: String, row: String): TabPage =
        call(
            TabPageJson,
            "GET",
            "/api/account/modules/${seg(moduleId)}/tab/page",
            query = listOf("lang" to language, "section" to section, "row" to row),
        )

    /** The request of a live session's viewer; [HubErrorCode.Invalid] for ids that are not a module's and a session's. */
    internal fun liveRequest(moduleId: String, session: String): Request =
        request("GET", LiveWire.viewerPath(moduleId, session) ?: throw HubError(HubErrorCode.Invalid, message = "not a live session of a module"))

    override suspend fun openLive(moduleId: String, session: String): LiveConnection {
        val request = liveRequest(moduleId, session)
        return try {
            WebSocketLiveConnection.open(http, request, isOnline)
        } catch (e: HubError) {
            if (e.code == HubErrorCode.NoSession) request.header("Authorization")?.let { forgetSession(it.removePrefix("Session ")) }
            throw e
        }
    }

    override suspend fun form(moduleId: String, formId: String, language: String, opener: TabActionRequest): ModuleForm =
        call(
            ModuleFormJson,
            "GET",
            "/api/account/modules/${seg(moduleId)}/forms/${seg(formId)}",
            query = listOf("lang" to language, "section" to opener.section, "row" to opener.row, "action" to opener.action),
        )

    override suspend fun submitForm(moduleId: String, formId: String, language: String, request: FormRequest): TabActionResult =
        call(
            TabActionResultJson,
            "POST",
            "/api/account/modules/${seg(moduleId)}/forms/${seg(formId)}",
            body = FormJson.requestBody(request),
            query = listOf("lang" to language),
        )

    override suspend fun setup(moduleId: String): SetupState =
        call(SetupStateJson, "GET", "/api/account/modules/${seg(moduleId)}/setup")

    override suspend fun putSetup(moduleId: String, values: Map<String, String>): SetupState =
        call(SetupStateJson, "PUT", "/api/account/modules/${seg(moduleId)}/setup", body = ModuleJson.setupBody(values))

    override suspend fun moduleStatus(id: String): ModuleStatus =
        call(ModuleStatusJson, "GET", "/api/account/modules/${seg(id)}/status")

    override suspend fun pendingConfirms(): List<PendingConfirm> = try {
        call(ConfirmJson, "GET", "/api/me/confirms")
    } catch (e: HubError) {
        // A hub from before confirmations has no such route: its 404 (a Go mux's plain-text one is not JSON, so it reads
        // as `unreachable` with the status) says there are none, not that the hub is down.
        if (e.status == 404) emptyList() else throw e
    }

    override suspend fun approveConfirm(id: String) = decideConfirm(id, ConfirmDecision.APPROVED)

    override suspend fun denyConfirm(id: String) = decideConfirm(id, ConfirmDecision.DENIED)

    override suspend fun confirmDocument(id: String, device: String): ConfirmDocument =
        call(ConfirmDocumentJson, "GET", "/api/me/confirms/${seg(id)}", query = listOf("device" to device))

    private suspend fun decideConfirm(id: String, decision: ConfirmDecision) =
        perform("POST", "/api/me/confirms/${seg(id)}", body = obj("decision" to decision.wire))

    override suspend fun tunnel(scope: TunnelScope): TunnelState = try {
        call(TunnelStateJson, "GET", scope.path)
    } catch (e: HubError) {
        // A hub from before tunnels: its Go mux's plain-text 404 is not JSON, so it reads as `unreachable` with the
        // status. It says there are no tunnels, not that the hub is down.
        if (e.status == 404) throw HubError(HubErrorCode.NotFound, status = 404, cause = e) else throw e
    }

    override suspend fun uploadTunnelProfile(scope: TunnelScope, conf: String): TunnelState =
        decode(TunnelStateJson, send("PUT", "${scope.path}/profile", body = obj("conf" to conf), client = tunnelHttp))

    override suspend fun removeTunnel(scope: TunnelScope) {
        send("DELETE", scope.path, client = tunnelHttp)
    }

    override suspend fun setTunnelKillSwitch(scope: TunnelScope, on: Boolean): TunnelState =
        call(TunnelStateJson, "PUT", "${scope.path}/settings", body = JsonObject(mapOf("kill_switch" to JsonPrimitive(on))))

    override suspend fun setTunnelModule(scope: TunnelScope, moduleId: String, update: TunnelModuleUpdate): TunnelState =
        call(TunnelStateJson, "PUT", "${scope.path}/modules/${seg(moduleId)}", body = TunnelJson.body(update))

    override suspend fun checkTunnel(scope: TunnelScope): TunnelCheck = call(TunnelCheckJson, "POST", "${scope.path}/check")

    override suspend fun removeBrokenTunnel(account: String) {
        send("DELETE", "${TunnelScope.Hub.path}/families/${seg(account)}", client = tunnelHttp)
    }

    override suspend fun moduleIcons(): Map<String, String> = call(IconHashesJson, "GET", "/api/account/icons")

    override suspend fun moduleIcon(id: String, hash: String): ByteArray {
        // The body is read only as far as one byte past the icon limit: the check refuses an icon that is too large,
        // and a hub that streams without end costs no more than that.
        val answer = send("GET", "/api/account/icons/${seg(id)}", query = listOf("v" to hash), maxBody = PngCheck.MAX_BYTES)
        val type = (answer.headers["Content-Type"] ?: "").lowercase()
        if (!type.startsWith("image/png")) throw HubError.badAnswer(answer.status, "an icon that is not image/png")
        return answer.body
    }

    // Superadmin: families

    override suspend fun adminAccounts(): List<AdminAccount> = call(AdminAccountsJson, "GET", "/api/admin/accounts")

    override suspend fun createAdminAccount(name: String, ownerName: String): AdminAccountCreated =
        call(AdminAccountCreatedJson, "POST", "/api/admin/accounts", body = obj("name" to name, "owner_name" to ownerName))

    override suspend fun deleteAdminAccount(id: String, confirm: String) =
        perform("DELETE", "/api/admin/accounts/${seg(id)}", body = obj("confirm" to confirm))

    // Superadmin: modules

    override suspend fun adminModules(): List<AdminModule> = call(AdminModulesJson, "GET", "/api/admin/modules")

    override suspend fun keptModules(): List<KeptModule> = call(KeptModulesJson, "GET", "/api/admin/modules/kept")

    override suspend fun release(moduleId: String, refresh: Boolean): ModuleRelease = decode(
        ModuleReleaseJson,
        send(
            "GET", "/api/admin/modules/${seg(moduleId)}/release",
            query = if (refresh) listOf("refresh" to "1") else emptyList(),
        ),
    )

    override suspend fun plan(request: PlanRequest): PlanResponse = decode(
        PlanResponseJson,
        send("POST", "/api/admin/modules/plan", body = AdminJson.planBody(request), client = planHttp),
    )

    override suspend fun deploy(moduleId: String, request: DeployRequest): DeployerJob =
        call(DeployerJobJson, "POST", "/api/admin/modules/${seg(moduleId)}/deploy", body = AdminJson.deployBody(request))

    override suspend fun rollback(moduleId: String): DeployerJob =
        call(DeployerJobJson, "POST", "/api/admin/modules/${seg(moduleId)}/rollback")

    override suspend fun start(moduleId: String): DeployerJob =
        call(DeployerJobJson, "POST", "/api/admin/modules/${seg(moduleId)}/start")

    override suspend fun stop(moduleId: String): DeployerJob =
        call(DeployerJobJson, "POST", "/api/admin/modules/${seg(moduleId)}/stop")

    override suspend fun removeModule(id: String, data: ModuleDataChoice, confirm: String?): DeployerJob? {
        val answer = send(
            "DELETE", "/api/admin/modules/${seg(id)}",
            body = confirm?.let { obj("confirm" to it) },
            query = listOf("data" to data.wire),
        )
        return if (answer.status == 204) null else decode(DeployerJobJson, answer)
    }

    override suspend fun setSecrets(moduleId: String, values: Map<String, String>) = perform(
        "PUT", "/api/admin/modules/${seg(moduleId)}/secrets",
        body = JsonObject(mapOf("values" to JsonObject(values.mapValues { JsonPrimitive(it.value) }))),
    )

    override suspend fun setVisibility(moduleId: String, visibility: ModuleVisibility): AdminModule = call(
        AdminModuleJson, "PUT", "/api/admin/modules/${seg(moduleId)}/visibility", body = AdminJson.writeVisibility(visibility),
    )

    override suspend fun adminWorkers(moduleId: String): AdminWorkers =
        call(AdminWorkersJson, "GET", "/api/admin/modules/${seg(moduleId)}/workers")

    override suspend fun setWorkerLimit(moduleId: String, limit: Int): AdminWorkers = call(
        AdminWorkersJson, "PUT", "/api/admin/modules/${seg(moduleId)}/workers",
        body = JsonObject(mapOf("limit" to JsonPrimitive(limit))),
    )

    override suspend fun stopWorker(moduleId: String, id: String) =
        perform("POST", "/api/admin/modules/${seg(moduleId)}/workers/${seg(id)}/stop")

    override suspend fun job(id: String): DeployerJob = call(DeployerJobJson, "GET", "/api/admin/jobs/${seg(id)}")

    override suspend fun allowlist(): Allowlist = call(AllowlistJson, "GET", "/api/admin/allowlist")

    override suspend fun alerts(): List<ModuleAlert> = call(ModuleAlertsJson, "GET", "/api/admin/alerts")

    override suspend fun telegramSettings(): TelegramSettings = call(TelegramSettingsJson, "GET", "/api/admin/alerts/telegram")

    override suspend fun updateTelegramSettings(update: TelegramUpdate): TelegramSettings =
        call(TelegramSettingsJson, "PUT", "/api/admin/alerts/telegram", body = AdminJson.telegramBody(update))

    override suspend fun testTelegram() = perform("POST", "/api/admin/alerts/telegram/test")

    companion object {
        private const val HTTPS_PORT = 443
        private const val PLAN_TIMEOUT_MINUTES = 7L
        private const val TUNNEL_TIMEOUT_SECONDS = 90L
        private val JSON = "application/json".toMediaType()
        private val EMPTY_OBJECT = "{}".encodeToByteArray()

        /**
         * A client for the hub a discovery document describes (its `public_url` and `csrf_header`). Null when the
         * document's `public_url` is not an https origin or its `csrf_header` is not usable ([isCsrfHeader]).
         */
        fun fromDiscovery(
            discovery: DiscoveryDocument,
            identity: ClientIdentity,
            store: SessionStore,
            personId: String? = null,
            http: OkHttpClient = HubTransport.defaultClient,
            isOnline: () -> Boolean = { true },
        ): HubClient? {
            val origin = discovery.origin ?: return null
            if (!isCsrfHeader(discovery.gatekeeper.csrfHeader)) return null
            return HubClient(origin, discovery.gatekeeper.csrfHeader, identity, store, personId, http, isOnline)
        }

        /**
         * One path segment, percent-encoded (an id from the API): every byte of its UTF-8 but the unreserved
         * characters and `!$&'()*+,=:@` is escaped, `/`, `;`, `?`, `#` and `%` included. `.`, `..` and the empty
         * string are not ids: they would name another path, so they are refused with [HubErrorCode.Invalid] before
         * anything is sent.
         */
        fun seg(s: String): String {
            if (s.isEmpty() || s == "." || s == "..") throw notAnId(s)
            val out = StringBuilder()
            for (b in s.encodeToByteArray()) {
                val c = b.toInt() and 0xFF
                if (c < 0x80 && c.toChar().let { it.isLetterOrDigit() || it in SEGMENT_MARKS }) {
                    out.append(c.toChar())
                } else {
                    out.append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
                }
            }
            return out.toString()
        }

        /**
         * Whether [name] can be the CSRF header: a header name (RFC 9110 token) that is none of the headers the client
         * sets itself or must never send. A hub naming `Origin`, a `Sec-Fetch-*` header or `Authorization` would
         * otherwise make the client send what NATIVE.md forbids, or lose its own header.
         */
        fun isCsrfHeader(name: String): Boolean {
            if (!Discovery.isHeaderName(name)) return false
            val lower = name.lowercase()
            return lower !in RESERVED_HEADERS && !lower.startsWith("sec-") && !lower.startsWith("proxy-")
        }

        private val RESERVED_HEADERS = setOf(
            "accept", "accept-encoding", "authorization", "connection", "content-length", "content-type", "cookie",
            "host", "origin", "referer", "te", "transfer-encoding", "upgrade", "user-agent",
        )

        private const val SEGMENT_MARKS = "-._~!$&'()*+,=:@"
        private const val HEX = "0123456789ABCDEF"

        /** A JSON object of strings; null values are left out. */
        private fun obj(vararg pairs: Pair<String, String?>): JsonObject =
            JsonObject(pairs.mapNotNull { (k, v) -> v?.let { k to JsonPrimitive(it) } }.toMap())

        /** [e] with every object's keys sorted, as Swift's encoder writes request bodies (`.sortedKeys`). */
        internal fun sorted(e: JsonElement): JsonElement = when (e) {
            is JsonObject -> JsonObject(e.entries.sortedBy { it.key }.associate { it.key to sorted(it.value) })
            is JsonArray -> JsonArray(e.map(::sorted))
            else -> e
        }

        private fun notAnId(s: String) = HubError(HubErrorCode.Invalid, message = "\"$s\" is not a path the app sends")
    }
}
