package familyhub.hubkit.client

import familyhub.hubkit.models.InviteKind
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.html
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import okhttp3.CookieJar
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `HubClientTests` (`fh:ios/HubKit/Tests/HubKitTests/Client/HubClientTests.swift`, family-hub v1.11.0) for the calls
 * this client has, against a hub on MockWebServer over TLS: request building, the security headers and the session.
 */
class HubClientTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun RecordedRequest.json(): JsonObject = HubJson.parse(body!!.toByteArray()).jsonObject

    private fun RecordedRequest.bodyText(): String = body?.utf8() ?: ""

    @Test
    fun theClientKeepsNoCookiesNoCacheAndFollowsNoRedirect() = runBlocking<Unit> {
        // A base that keeps cookies, caches and follows redirects: the client switches all of it off.
        val jar = object : CookieJar {
            val kept = mutableListOf<okhttp3.Cookie>()
            override fun saveFromResponse(url: okhttp3.HttpUrl, cookies: List<okhttp3.Cookie>) {
                kept += cookies
            }
            override fun loadForRequest(url: okhttp3.HttpUrl) = kept.toList()
        }
        val cacheDir = java.nio.file.Files.createTempDirectory("hubcache").toFile()
        val base = hub.http.newBuilder().cookieJar(jar).cache(okhttp3.Cache(cacheDir, 1L shl 20))
            .followRedirects(true).followSslRedirects(true).build()
        val c = HubClient(hub.origin, "X-Family-Hub", testIdentity, InMemorySessionStore(), http = base)
        assertEquals(CookieJar.NO_COOKIES, c.http.cookieJar)
        assertNull(c.http.cache)
        assertFalse(c.http.followRedirects)
        assertFalse(c.http.followSslRedirects)
        // A cookie the hub sets is never sent back.
        hub.answer {
            MockResponse.Builder().code(200).setHeader("Content-Type", "application/json")
                .addHeader("Set-Cookie", "fh_session=secret; Path=/; Secure; HttpOnly").body(ME_JSON).build()
        }
        c.me()
        c.me()
        hub.requests.forEach { assertNull(it.headers["Cookie"]) }
        assertTrue(jar.kept.isEmpty())
        base.cache?.close()
        cacheDir.deleteRecursively()
    }

    @Test
    fun aGetSendsTheUserAgentAndNoCsrfHeaderOrCredentialWhenSignedOut() = runBlocking {
        hub.enqueue(json(200, ME_JSON))
        hub.client().me()
        val r = hub.last
        assertEquals("GET", r.method)
        assertEquals("${hub.origin}/api/me", r.url.toString())
        assertEquals("FamilyHub/1.0.0 (Pixel 9; Android 16)", r.headers["User-Agent"])
        assertEquals("application/json", r.headers["Accept"])
        assertNull(r.headers["X-Family-Hub"])
        assertNull(r.headers["Authorization"])
        assertNull(r.headers["Cookie"])
        assertNull(r.headers["Origin"])
        assertNull(r.headers["Content-Type"])
    }

    /**
     * NATIVE.md "CSRF and same-origin rules": a native client sends no `Origin` and no `Sec-Fetch-*`, and a finish
     * with the header transport that carries one is refused (`gk:auth/native.go:51`). Every request of every kind is
     * checked against the whole list of headers it may carry.
     */
    @Test
    fun noRequestSendsOriginOrFetchMetadata() = runBlocking {
        hub.answer { r ->
            when (r.url.encodedPath) {
                "/.well-known/family-hub" -> json(200, "{}")
                "/api/auth/login/begin" -> json(200, """{"options":{"challenge":"Y2hhbGxlbmdl"}}""")
                "/api/auth/login/finish" -> json(200, signedInJson(tokenA))
                "/api/me" -> json(200, ME_JSON)
                else -> noContent()
            }
        }
        val c = hub.client()
        c.discovery()
        c.loginBegin()
        c.loginFinish("""{"id":"abc"}""".encodeToByteArray())
        c.me()
        c.deleteSession("ses_other")
        c.logout()
        assertEquals(6, hub.requests.size)
        val allowed = setOf(
            "accept", "user-agent", "x-family-hub", "authorization", "content-type", "content-length", "host",
            "connection", "accept-encoding",
        )
        for (r in hub.requests) {
            for (name in r.headers.names()) {
                val n = name.lowercase()
                assertFalse("${r.url}: $name", n == "origin" || n.startsWith("sec-fetch-") || n == "referer")
                assertTrue("${r.url}: unexpected header $name", n in allowed || n.startsWith(":"))
            }
        }
    }

    @Test
    fun aSignInKeepsTheTokenAndEveryLaterRequestSendsIt() = runBlocking {
        val store = InMemorySessionStore()
        hub.answer { r ->
            when (r.url.encodedPath) {
                "/api/auth/login/finish" -> json(200, signedInJson(tokenA))
                "/api/me" -> json(200, ME_JSON)
                else -> noContent()
            }
        }
        val c = hub.client(store)
        val credential = """{"id":"abc","rawId":"abc","type":"public-key","response":{"clientDataJSON":"e30"}}"""
        val signedIn = c.loginFinish(credential.encodeToByteArray())
        assertEquals("Alice", signedIn.person.name)
        assertEquals("ses_phone22222222222", signedIn.session?.id)

        // The finish: no credential header yet, the CSRF header, the credential verbatim, the header transport.
        val finish = hub.last
        assertEquals("POST", finish.method)
        assertEquals("1", finish.headers["X-Family-Hub"])
        assertEquals("application/json", finish.headers["Content-Type"])
        assertNull(finish.headers["Authorization"])
        val body = finish.json()
        assertEquals("header", body["session_transport"]?.jsonPrimitive?.content)
        val cred = body["credential"]!!.jsonObject
        assertEquals("abc", cred["id"]?.jsonPrimitive?.content)
        assertEquals("e30", cred["response"]!!.jsonObject["clientDataJSON"]?.jsonPrimitive?.content)
        // Keys sorted, as Swift's encoder writes them.
        assertEquals(listOf("credential", "session_transport"), body.keys.toList())

        // Kept in the store under (origin, person).
        val saved = store.session(hub.origin, "per_alice22222222222")!!
        assertEquals(tokenA, saved.token)
        assertEquals("ses_phone22222222222", saved.sessionId)
        assertFalse(saved.toString().contains(tokenA))
        assertFalse(signedIn.session.toString().contains(tokenA))

        c.me()
        assertEquals("Session $tokenA", hub.last.headers["Authorization"])

        // A new client for the saved hub picks the session up.
        val again = HubClient(hub.origin, "X-Family-Hub", testIdentity, store, "per_alice22222222222", hub.http)
        assertEquals(tokenA, again.currentSession()?.token)
    }

    @Test
    fun aSignInWithoutAUsableSessionIsABadAnswer() {
        val person = """"person":{"id":"per_a","name":"A","role":"owner","superadmin":false},"account":{"id":"acc_a","name":"F"}"""
        listOf(
            "{$person}",
            """{$person,"session":{"id":"ses_a","token":"$tokenA","kind":"browser","expires_at":"2026-12-15T16:40:00.000Z","idle_timeout_seconds":1}}""",
            """{$person,"session":{"id":"ses_a","token":"short","kind":"app","expires_at":"2026-12-15T16:40:00.000Z","idle_timeout_seconds":1}}""",
        ).forEach { answer ->
            hub.answer { json(200, answer) }
            val c = hub.client()
            val e = hubError { c.loginFinish("{}".encodeToByteArray()) }
            assertEquals(answer, HubErrorCode.BadAnswer, e.code)
            assertNull(c.currentSession())
        }
    }

    /** A bad answer that carries a token never puts it into the error: not its message, not a cause's. */
    @Test
    fun aBadAnswerNeverCarriesTheToken() {
        val signedIn = signedInJson(tokenA).replace("\"name\":\"Alice\"", "\"name\":5")
        val rotated = """{"session":{"id":"ses_b","token":"$tokenA","kind":"app","expires_at":123,"idle_timeout_seconds":1}}"""
        val typed = signedInJson(tokenA).replace("43200", "\"$tokenA\"")
        for ((answer, call) in listOf<Pair<String, suspend (HubClient) -> Unit>>(
            signedIn to { it.loginFinish("{}".encodeToByteArray()) },
            typed to { it.loginFinish("{}".encodeToByteArray()) },
            rotated to { it.revokeOtherSessions() },
        )) {
            hub.answer { json(200, answer) }
            val c = hub.client(signedIn = true)
            val e = hubError { call(c) }
            assertEquals(HubErrorCode.BadAnswer, e.code)
            var t: Throwable? = e
            while (t != null) {
                assertFalse("$t", t.toString().contains(tokenA) || (t.message ?: "").contains(tokenA))
                t = t.cause
            }
        }
    }

    @Test
    fun aSignInOfAnotherPersonReplacesTheOldSession() = runBlocking {
        val store = InMemorySessionStore()
        hub.answer { json(200, signedInJson(tokenB)) }
        val c = hub.client(store, signedIn = true)
        c.loginFinish("{}".encodeToByteArray())
        assertEquals(listOf("per_alice22222222222"), store.all.map { it.personId })
        assertEquals(tokenB, c.currentSession()?.token)
    }

    @Test
    fun writesSendTheCsrfHeaderAndAnEmptyObjectWhenThereIsNoBody() = runBlocking {
        hub.answer { noContent() }
        val c = hub.client(signedIn = true)
        c.logout()
        val r = hub.last
        assertEquals("POST", r.method)
        assertEquals("/api/auth/logout", r.url.encodedPath)
        assertEquals("1", r.headers["X-Family-Hub"])
        assertEquals("Session $tokenA", r.headers["Authorization"])
        assertEquals("{}", r.bodyText())

        val signed = hub.client(signedIn = true)
        signed.deleteSession("inv/../x")
        val d = hub.last
        assertEquals("DELETE", d.method)
        assertTrue(d.url.toString(), d.url.toString().endsWith("/api/me/sessions/inv%2F..%2Fx"))
        assertEquals("/api/me/sessions/inv%2F..%2Fx", d.target)
        assertEquals("1", d.headers["X-Family-Hub"])
        assertEquals("", d.bodyText())
    }

    @Test
    fun revokingAnInviteIsADeleteOfItsEscapedPath() = runBlocking {
        hub.answer { json(200, "{}") }
        hub.client(signedIn = true).deleteInvite("inv/../x")
        val d = hub.last
        assertEquals("DELETE", d.method)
        assertEquals("/api/account/invites/inv%2F..%2Fx", d.target)
        assertEquals("1", d.headers["X-Family-Hub"])
        assertEquals("", d.bodyText())
    }

    /** `HubClient.seg`: every byte outside the safe set is escaped, and no id can name another path. */
    @Test
    fun pathSegmentsAreEncoded() = runBlocking {
        assertEquals("inv%2F..%2Fx", HubClient.seg("inv/../x"))
        assertEquals("a%20b%3F%23%3B%25%5C", HubClient.seg("a b?#;%\\"))
        assertEquals("ses_abc-._~!\$&'()*+,=:@", HubClient.seg("ses_abc-._~!\$&'()*+,=:@"))
        assertEquals("%D0%AF%F0%9F%98%80", HubClient.seg("\u042F\uD83D\uDE00"))
        assertEquals("..a", HubClient.seg("..a"))
        hub.answer { noContent() }
        val c = hub.client(signedIn = true)
        for (id in listOf("", ".", "..")) {
            val e = hubError { c.deleteSession(id) }
            assertEquals(id, HubErrorCode.Invalid, e.code)
        }
        // Nothing was sent: the session stays.
        assertEquals(0, hub.requests.size)
        assertNotNull(c.currentSession())
    }

    @Test
    fun noSessionDropsTheStoredToken() {
        val store = InMemorySessionStore()
        hub.answer { json(401, """{"error":"no_session","message":"no session"}""") }
        val c = hub.client(store, signedIn = true)
        val e = hubError { c.me() }
        assertEquals(HubErrorCode.NoSession, e.code)
        assertTrue(e.needsSignIn)
        assertNull(c.currentSession())
        assertNull(store.session(hub.origin, "per_a"))
    }

    /**
     * A `no_session` to a request that carried the old token, answered after a rotation replaced it, keeps the new
     * one: only the token the request carried is dropped.
     */
    @Test
    fun noSessionForTheOldTokenKeepsTheRotatedOne() = runBlocking {
        val store = InMemorySessionStore()
        val meSent = java.util.concurrent.CountDownLatch(1)
        val rotated = java.util.concurrent.CountDownLatch(1)
        hub.answer { r ->
            when (r.url.encodedPath) {
                "/api/me" -> {
                    meSent.countDown()
                    rotated.await(5, java.util.concurrent.TimeUnit.SECONDS)
                    json(401, """{"error":"no_session","message":"no session"}""")
                }
                else -> json(200, """{"session":{"id":"ses_b","token":"$tokenB","kind":"app","expires_at":"2026-12-15T16:40:00.000Z","idle_timeout_seconds":1}}""")
            }
        }
        val c = hub.client(store, signedIn = true)
        val me = async(kotlinx.coroutines.Dispatchers.IO) { runCatching { c.me() } }
        assertTrue(meSent.await(5, java.util.concurrent.TimeUnit.SECONDS))
        c.revokeOtherSessions()
        rotated.countDown()
        assertEquals(HubErrorCode.NoSession, (me.await().exceptionOrNull() as HubError).code)
        assertEquals("Session $tokenA", hub.requests.first { it.url.encodedPath == "/api/me" }.headers["Authorization"])
        assertEquals(tokenB, c.currentSession()?.token)
        assertEquals(tokenB, store.session(hub.origin, "per_a")?.token)
    }

    /** A stored token that is not well formed is no session: it is never put into a header. */
    @Test
    fun aMalformedStoredTokenIsNoSession() = runBlocking {
        val store = InMemorySessionStore()
        store.save(StoredSession(hub.origin, "per_a", "ses_a", "bad token\n", java.time.Instant.now().plusSeconds(60)))
        val c = HubClient(hub.origin, "X-Family-Hub", testIdentity, store, personId = "per_a", http = hub.http)
        assertNull(c.currentSession())
        hub.answer { json(200, ME_JSON) }
        c.me()
        assertNull(hub.last.headers["Authorization"])
    }

    /** A `no_session` to a request that carried no token (a sign-in's own calls) leaves the session alone. */
    @Test
    fun noSessionToARequestWithoutTheTokenKeepsIt() {
        val store = InMemorySessionStore()
        hub.answer { json(401, """{"error":"no_session","message":"no session"}""") }
        val c = hub.client(store, signedIn = true)
        assertEquals(HubErrorCode.NoSession, hubError { c.tokenInfo("t") }.code)
        assertNull(hub.last.headers["Authorization"])
        assertEquals(tokenA, c.currentSession()?.token)
        assertNotNull(store.session(hub.origin, "per_a"))
    }

    /** Another error, even a 401 with another code, keeps the session. */
    @Test
    fun otherErrorsKeepTheSession() {
        val c = hub.client(signedIn = true)
        listOf(
            json(403, """{"error":"step_up_required","message":"this needs a fresh passkey"}"""),
            json(401, """{"error":"unauthorized","message":"x"}"""),
            json(401, "{}"),
            html(401),
            json(500, """{"error":"internal","message":"x"}"""),
        ).forEach { answer ->
            hub.answer { answer }
            hubError { c.me() }
            assertEquals(tokenA, c.currentSession()?.token)
        }
    }

    @Test
    fun stepUpRequiredIsPassedOnAndKeepsTheSession() {
        hub.answer { json(403, """{"error":"step_up_required","message":"this needs a fresh passkey"}""") }
        val c = hub.client(signedIn = true)
        val e = hubError { c.stepUpFinish("{}".encodeToByteArray()) }
        assertTrue(e.needsStepUp)
        assertEquals(tokenA, c.currentSession()?.token)
    }

    @Test
    fun rotationsReplaceTheToken() = runBlocking {
        val store = InMemorySessionStore()
        hub.answer {
            json(200, """{"session":{"id":"ses_phone33333333333","token":"$tokenB","kind":"app","expires_at":"2026-12-15T16:40:00.000Z","idle_timeout_seconds":43200}}""")
        }
        val c = hub.client(store, signedIn = true)
        c.revokeOtherSessions()
        assertEquals(tokenB, c.currentSession()?.token)
        assertEquals("ses_phone33333333333", store.session(hub.origin, "per_a")?.sessionId)
        assertEquals("Session $tokenA", hub.last.headers["Authorization"])
        c.deletePasskey("pk_old")
        assertEquals("Session $tokenB", hub.last.headers["Authorization"])
        assertEquals("/api/me/passkeys/pk_old", hub.last.url.encodedPath)
        assertEquals(tokenB, c.currentSession()?.token)
        // A cookie answer (204) keeps the token.
        hub.answer { noContent() }
        c.revokeOtherSessions()
        assertEquals(tokenB, c.currentSession()?.token)
    }

    @Test
    fun aRotationWithoutASessionIsNoSession() {
        val e = hubError { hub.client().revokeOtherSessions() }
        assertEquals(HubErrorCode.NoSession, e.code)
        assertEquals(0, hub.requests.size)
    }

    @Test
    fun endingTheCurrentSessionOrLoggingOutForgetsIt() = runBlocking {
        val store = InMemorySessionStore()
        hub.answer { noContent() }
        val c = hub.client(store, signedIn = true)
        c.deleteSession("ses_other")
        assertNotNull(c.currentSession())
        c.deleteSession("ses_a")
        assertNull(c.currentSession())
        assertTrue(store.all.isEmpty())

        val c2 = hub.client(store, signedIn = true)
        c2.logout()
        assertEquals("/api/auth/logout", hub.last.url.encodedPath)
        assertEquals("Session $tokenA", hub.last.headers["Authorization"])
        assertNull(c2.currentSession())
        assertTrue(store.all.isEmpty())
    }

    @Test
    fun aFailedLogoutStillForgetsTheSession() {
        val store = InMemorySessionStore()
        hub.answer { html(502) }
        val c = hub.client(store, signedIn = true)
        hubError { c.logout() }
        assertNull(c.currentSession())
        assertTrue(store.all.isEmpty())
    }

    @Test
    fun aBeginAnswersTheOptionsVerbatim() = runBlocking {
        hub.answer {
            json(200, """{"options":{"challenge":"Y2hhbGxlbmdl","rpId":"hub.example.org","allowCredentials":[],"timeout":300000,"userVerification":"required","x":"a/b"}}""")
        }
        val c = hub.client()
        val options = HubJson.parse(c.loginBegin().json).jsonObject
        assertEquals("Y2hhbGxlbmdl", options["challenge"]?.jsonPrimitive?.content)
        assertEquals("hub.example.org", options["rpId"]?.jsonPrimitive?.content)
        assertEquals("300000", options["timeout"]?.jsonPrimitive?.content)
        // `/` is not escaped.
        assertTrue(c.loginBegin().json.decodeToString().contains("\"a/b\""))
        assertEquals("1", hub.last.headers["X-Family-Hub"])
        assertEquals("{}", hub.last.bodyText())

        c.registerBegin("tok", "Bella", null)
        assertEquals(
            JsonObject(mapOf("name" to JsonPrimitive("Bella"), "token" to JsonPrimitive("tok"))),
            hub.last.json(),
        )
        assertEquals("""{"name":"Bella","token":"tok"}""", hub.last.bodyText())
    }

    @Test
    fun aBeginWithoutOptionsIsABadAnswer() {
        listOf("{}", """{"options":"x"}""", """{"options":[1]}""", "null").forEach { body ->
            hub.answer { json(200, body) }
            assertEquals(body, HubErrorCode.BadAnswer, hubError { hub.client().loginBegin() }.code)
        }
    }

    @Test
    fun listsTheHubSendsAsNullAreEmpty() = runBlocking {
        hub.answer { json(200, "null") }
        assertTrue(hub.client().passkeys().isEmpty())
        assertTrue(hub.client().sessions().isEmpty())
    }

    @Test
    fun tokenInfoTypesTheNewKinds() = runBlocking {
        hub.answer {
            json(200, """{"kind":"recovery","name":"Bella","account_name":"The Example Family","issued_by":"Alice"}""")
        }
        val info = hub.client(signedIn = true).tokenInfo("t")
        assertEquals(InviteKind.Recovery, info.kind)
        assertEquals("Alice", info.issuedBy)
        assertFalse(info.coOwner)
        assertNull(hub.last.headers["Authorization"])
        assertEquals("""{"token":"t"}""", hub.last.bodyText())
    }

    @Test
    fun theReadsOfHubApiGoToTheirPaths() = runBlocking {
        hub.answer { r ->
            when (r.url.encodedPath) {
                "/api/me" -> json(200, ME_JSON)
                "/api/account" -> json(200, """{"id":"acc_a","name":"F","members":null}""")
                else -> json(200, "[]")
            }
        }
        val c = hub.client(signedIn = true)
        assertEquals("Alice", c.me().person.name)
        assertEquals("F", c.account().name)
        c.passkeys()
        c.sessions()
        assertEquals(
            listOf("/api/me", "/api/account", "/api/me/passkeys", "/api/me/sessions"),
            hub.requests.map { it.url.encodedPath },
        )
        hub.requests.forEach {
            assertEquals("GET", it.method)
            assertEquals("Session $tokenA", it.headers["Authorization"])
        }
    }

    /** A CSRF header name that is not a token, or that would send or replace a header the client controls. */
    @Test
    fun aClientIsNotMadeForAnUnusableCsrfHeaderName() {
        for (name in listOf(
            "X Family Hub", "", "Origin", "origin", "Sec-Fetch-Site", "sec-fetch-mode", "Authorization", "Cookie",
            "User-Agent", "Accept", "Content-Type", "Host", "Referer", "Proxy-Authorization",
        )) {
            val bad = runCatching { HubClient(hub.origin, name, testIdentity, InMemorySessionStore()) }
            assertTrue(name, bad.exceptionOrNull() is IllegalArgumentException)
            assertFalse(name, HubClient.isCsrfHeader(name))
        }
        assertTrue(HubClient.isCsrfHeader("X-Family-Hub"))
        assertTrue(HubClient.isCsrfHeader("X-Requested-With"))
    }
}
