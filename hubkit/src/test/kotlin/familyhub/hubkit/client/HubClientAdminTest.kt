package familyhub.hubkit.client

import familyhub.hubkit.models.DeployRequest
import familyhub.hubkit.models.JobState
import familyhub.hubkit.models.ModuleDataChoice
import familyhub.hubkit.models.ModuleState
import familyhub.hubkit.models.ModuleVisibility
import familyhub.hubkit.models.PlanRequest
import familyhub.hubkit.models.RecoveryState
import familyhub.hubkit.models.ReleaseState
import familyhub.hubkit.models.TelegramUpdate
import familyhub.hubkit.testing.TestHub
import familyhub.hubkit.testing.TestHub.Companion.json
import familyhub.hubkit.testing.TestHub.Companion.noContent
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The superadmin's routes (`/api/admin/...`) against a hub on MockWebServer: the paths, the bodies, the answers and the
 * rules the Swift `Codable` models give them (the admin routes of `fh:ios/HubKit/Sources/HubKit/Client/HubClient.swift`
 * and `fh:ios/HubKit/Sources/HubKit/Models/AdminModels.swift`, family-hub v1.11.0).
 */
class HubClientAdminTest {
    private val hub = TestHub()

    @After
    fun close() = hub.close()

    private fun client() = hub.client(signedIn = true)

    private fun assertCall(method: String, path: String, query: String? = null, body: String? = null) {
        val r = hub.last
        assertEquals(method, r.method)
        assertEquals(path, r.url.encodedPath)
        assertEquals(query, r.url.encodedQuery)
        // The CSRF header goes with the writes only.
        assertEquals(if (method == "GET") null else "1", r.headers["X-Family-Hub"])
        assertEquals("Session $tokenA", r.headers["Authorization"])
        if (body != null) assertEquals(HubJson.parse(body), HubJson.parse(r.body!!.utf8()))
    }

    private val job = """{"id":"job_1","module":"school","kind":"stop","state":"running",
        "steps":[{"name":"stop","state":"running"}],"started_at":"2026-12-18T10:00:00Z"}"""

    @Test
    fun aPlanWaitsLongerThanAnyOtherCallForItsAnswer() = runBlocking {
        val timeouts = mutableMapOf<String, Int>()
        val base = hub.http.newBuilder().addInterceptor { chain ->
            timeouts[chain.request().url.encodedPath] = chain.readTimeoutMillis()
            chain.proceed(chain.request())
        }.build()
        val store = InMemorySessionStore()
        store.save(StoredSession(hub.origin, "per_a", "ses_a", tokenA, Instant.now().plusSeconds(3600)))
        val client = HubClient(hub.origin, "X-Family-Hub", testIdentity, store, personId = "per_a", http = base)
        hub.enqueue(json(200, """{"allowed":false,"manifest":{},"problems":null}"""))
        client.plan(PlanRequest(repo = "github.com/example/hello", ref = "main"))
        hub.enqueue(json(200, "[]"))
        client.adminModules()

        // The deployer clones the repo while `plan` waits; the hub itself gives that 6 minutes.
        assertEquals(7 * 60_000, timeouts["/api/admin/modules/plan"])
        assertEquals(60_000, timeouts["/api/admin/modules"])
    }

    // Reads

    @Test
    fun aModuleListReadsNullListsAsEmptyAndAnUnknownStateAsOther() = runBlocking {
        hub.enqueue(
            json(
                200,
                """
                [{"id":"school","name":"School","version":"1.4.0","repo":"github.com/example/school-module","path":"app",
                  "commit":"0123456789abcdef0123456789abcdef01234567","tag":"v1.4.0","state":"running",
                  "deployed_at":"2026-12-10T10:00:00Z","visibility":{"all":false,"accounts":["acc_family"]},
                  "enabled_in":2,"secrets":["API_TOKEN"]},
                 {"id":"hello","name":"Hello","version":"0.1.0","repo":"github.com/example/hello","commit":"abc",
                  "state":"paused","deployed_at":"2026-12-11T10:00:00Z","visibility":{"all":true,"accounts":null},
                  "enabled_in":["acc_a","acc_b"],"secrets":null}]
                """,
            ),
        )
        val modules = client().adminModules()
        assertCall("GET", "/api/admin/modules")
        val (school, hello) = modules
        assertEquals("app", school.path)
        assertEquals("v1.4.0", school.tag)
        assertEquals(ModuleState.Running, school.state)
        assertEquals(ModuleVisibility(all = false, accounts = listOf("acc_family")), school.visibility)
        assertEquals(2, school.enabledIn)
        assertEquals(listOf("API_TOKEN"), school.secrets)
        assertEquals("", hello.path)
        assertNull(hello.tag)
        assertEquals(ModuleState.Other("paused"), hello.state)
        assertEquals(ModuleVisibility(all = true), hello.visibility)
        assertEquals("a count may be sent as the list itself", 2, hello.enabledIn)
        assertTrue(hello.secrets.isEmpty())
    }

    @Test
    fun aListThatIsNullIsEmptyAndAnObjectWithoutItsKeysIsAnError() = runBlocking {
        hub.enqueue(json(200, "null"))
        assertTrue(client().adminModules().isEmpty())
        hub.enqueue(json(200, """[{"id":"x"}]"""))
        assertEquals(HubErrorCode.BadAnswer, hubError { client().adminModules() }.code)
    }

    @Test
    fun theAccountsReadTheThreeStatesOfRecovery() = runBlocking {
        hub.enqueue(
            json(
                200,
                """
                [{"id":"acc_a","name":"A","members":2,"modules":1,"created_at":"2026-10-29T12:00:00Z"},
                 {"id":"acc_b","name":"B","members":1,"modules":0,"created_at":"2026-10-30T12:00:00Z","owners":[
                   {"id":"per_1","name":"One"},
                   {"id":"per_2","name":"Two","recovery":null},
                   {"id":"per_3","name":"Three","recovery":{"id":"inv_r","created_at":"2026-12-08T16:40:00Z",
                     "expires_at":"2026-12-09T16:40:00Z","created_by":{"id":"per_alice","name":"Alice"}}}]}]
                """,
            ),
        )
        val (a, b) = client().adminAccounts()
        assertCall("GET", "/api/admin/accounts")
        assertNull(a.owners)
        val owners = b.owners!!
        assertEquals(RecoveryState.NotAllowed, owners[0].recovery)
        assertEquals(RecoveryState.Allowed(null), owners[1].recovery)
        assertEquals("inv_r", (owners[2].recovery as RecoveryState.Allowed).link?.id)
    }

    @Test
    fun aReleaseCheckAsksForARefreshOnlyWhenToldTo() = runBlocking {
        val answer = """
            {"module":"school","state":"update","update":true,
             "installed":{"commit":"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa","tag":"v1.4.0"},
             "latest":{"commit":"bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb","tag":"v1.5.0","url":"https://github.com/example/school-module/releases/tag/v1.5.0"},
             "checked_at":"2026-12-18T10:00:00Z"}
        """
        hub.enqueue(json(200, answer))
        val release = client().release("school")
        assertCall("GET", "/api/admin/modules/school/release")
        assertEquals(ReleaseState.Update, release.state)
        assertTrue(release.update)
        assertEquals("v1.5.0", release.latest?.tag)
        assertEquals(Instant.parse("2026-12-18T10:00:00Z"), release.checkedAt)
        hub.enqueue(json(200, answer))
        client().release("school", refresh = true)
        assertCall("GET", "/api/admin/modules/school/release", query = "refresh=1")
        // A verdict of a newer deployer is kept as it is written.
        hub.enqueue(json(200, answer.replace("\"state\":\"update\"", "\"state\":\"newer-than-this-app\"")))
        assertEquals(ReleaseState.Other("newer-than-this-app"), client().release("school").state)
    }

    @Test
    fun theJobsAndTheAlertsAndTheAllowlistAreReadWhole() = runBlocking {
        hub.enqueue(json(200, job))
        val read = client().job("job_1")
        assertCall("GET", "/api/admin/jobs/job_1")
        assertEquals(JobState.Running, read.state)
        assertEquals("stop", read.steps.single().name)
        assertFalse(read.state.isDone)

        hub.enqueue(json(200, """[{"module":"school","account":"acc_a","since":"2026-12-18T09:00:00Z"},{"module":"hello","since":"2026-12-18T09:30:00Z"}]"""))
        val alerts = client().alerts()
        assertCall("GET", "/api/admin/alerts")
        assertEquals(listOf("acc_a", null), alerts.map { it.account })

        hub.enqueue(json(200, """{"patterns":["github.com/example/*@main"]}"""))
        assertEquals(listOf("github.com/example/*@main"), client().allowlist().patterns)
        assertCall("GET", "/api/admin/allowlist")

        hub.enqueue(json(200, "[]"))
        assertTrue(client().keptModules().isEmpty())
        assertCall("GET", "/api/admin/modules/kept")
    }

    // Writes

    @Test
    fun aFamilyIsCreatedAndDeletedWithItsBodies() = runBlocking {
        hub.enqueue(
            json(
                200,
                """{"account":{"id":"acc_new","name":"Rivera"},"invite":{"url":"https://hub.example.org/join#t=SECRET","expires_at":"2026-12-19T10:00:00Z"}}""",
            ),
        )
        val created = client().createAdminAccount("Rivera", "Dana")
        assertCall("POST", "/api/admin/accounts", body = """{"name":"Rivera","owner_name":"Dana"}""")
        assertEquals("Rivera", created.account.name)
        assertFalse("the invite is a secret until redeemed", created.toString().contains("SECRET"))
        hub.enqueue(noContent())
        client().deleteAdminAccount("acc_new", "Rivera")
        assertCall("DELETE", "/api/admin/accounts/acc_new", body = """{"confirm":"Rivera"}""")
    }

    @Test
    fun theDeployerWritesAnswerAJob() = runBlocking {
        for ((path, call) in listOf<Pair<String, suspend HubApi.() -> Unit>>(
            "rollback" to { rollback("school") },
            "start" to { start("school") },
            "stop" to { stop("school") },
        )) {
            hub.enqueue(json(200, job))
            client().call()
            assertCall("POST", "/api/admin/modules/school/$path")
        }
    }

    @Test
    fun aPlanAndADeployCarryTheirFieldsAndNoSecretInTheirPrintedForm() = runBlocking {
        hub.enqueue(
            json(
                200,
                """
                {"allowed":true,"commit":"0123456789abcdef0123456789abcdef01234567","tag":"v1.5.0",
                 "manifest":{"contract":1,"id":"school","name":"School","version":"1.5.0","http":{"port":8080,"health":"/health","mcp":"/mcp"},
                   "tools":[{"name":"list","title":"List","access":"read"}],"processes":{"web":{"command":["run"]}},
                   "storage":{"volume":true},"egress":["api.example.com"],"limits":{"memory":"256m","cpus":0.5,"pids":64},
                   "secrets":["API_TOKEN"]},
                 "problems":[{"code":"w","message":"careful","fatal":false}]}
                """,
            ),
        )
        val plan = client().plan(PlanRequest("github.com/example/school-module", "v1.5.0"))
        assertCall("POST", "/api/admin/modules/plan", body = """{"repo":"github.com/example/school-module","ref":"v1.5.0","path":""}""")
        assertTrue(plan.allowed)
        assertEquals("v1.5.0", plan.tag)
        assertEquals(listOf("API_TOKEN"), plan.manifest.secrets)
        assertEquals(0.5, plan.manifest.limits?.cpus!!, 0.0)
        assertFalse(plan.problems.single().fatal)

        hub.enqueue(json(200, job))
        val request = DeployRequest("github.com/example/school-module", plan.commit, "v1.5.0", secrets = mapOf("API_TOKEN" to "HUNTER2"))
        client().deploy("school", request)
        assertCall(
            "POST", "/api/admin/modules/school/deploy",
            body = """{"repo":"github.com/example/school-module","commit":"${plan.commit}","tag":"v1.5.0","path":"","secrets":{"API_TOKEN":"HUNTER2"}}""",
        )
        assertFalse(request.toString().contains("HUNTER2"))
    }

    @Test
    fun removingAModuleChoosesItsDataAndAnswersAJobOrNothing() = runBlocking {
        hub.enqueue(json(200, job.replace("\"stop\"", "\"remove\"")))
        val removed = client().removeModule("hello", ModuleDataChoice.Keep, null)
        assertCall("DELETE", "/api/admin/modules/hello", query = "data=keep")
        assertEquals("remove", removed?.kind)
        hub.enqueue(noContent())
        assertNull(client().removeModule("weather", ModuleDataChoice.Wipe, "weather"))
        assertCall("DELETE", "/api/admin/modules/weather", query = "data=wipe", body = """{"confirm":"weather"}""")
    }

    @Test
    fun secretsAndVisibilityAreAPutOfTheirOwnBodies() = runBlocking {
        hub.enqueue(noContent())
        client().setSecrets("school", mapOf("API_TOKEN" to "v"))
        assertCall("PUT", "/api/admin/modules/school/secrets", body = """{"values":{"API_TOKEN":"v"}}""")
        hub.enqueue(
            json(
                200,
                """{"id":"school","name":"School","version":"1","repo":"r","commit":"c","state":"running",
                    "deployed_at":"2026-12-10T10:00:00Z","visibility":{"all":false,"accounts":["acc_a"]},"enabled_in":1}""",
            ),
        )
        val updated = client().setVisibility("school", ModuleVisibility(all = false, accounts = listOf("acc_a")))
        assertCall("PUT", "/api/admin/modules/school/visibility", body = """{"all":false,"accounts":["acc_a"]}""")
        assertEquals(listOf("acc_a"), updated.visibility.accounts)
    }

    @Test
    fun telegramSendsOnlyWhatChangesAndNeverReadsTheTokenBack() = runBlocking {
        hub.enqueue(json(200, """{"chat_id":"-1001234567890","token_set":true,"watched":["school"]}"""))
        val settings = client().updateTelegramSettings(TelegramUpdate(chatId = "-1001234567890", watched = listOf("school")))
        assertCall("PUT", "/api/admin/alerts/telegram", body = """{"chat_id":"-1001234567890","watched":["school"]}""")
        assertTrue(settings.tokenSet)
        assertFalse(TelegramUpdate(token = "123456:SECRETTOKEN").toString().contains("SECRETTOKEN"))
        hub.enqueue(json(200, """{"token_set":false,"watched":null}"""))
        val empty = client().telegramSettings()
        assertCall("GET", "/api/admin/alerts/telegram")
        assertEquals("", empty.chatId)
        assertTrue(empty.watched.isEmpty())
        hub.enqueue(noContent())
        client().testTelegram()
        assertCall("POST", "/api/admin/alerts/telegram/test")
    }

    @Test
    fun aRefusalComesThroughAsItsCode() {
        hub.enqueue(json(403, """{"error":"forbidden","message":"superadmin only"}"""))
        assertEquals(HubErrorCode.Forbidden, hubError { client().adminModules() }.code)
    }

    @Test
    fun anIdThatMovesThePathIsRefusedBeforeAnythingIsSent() {
        for (id in listOf("", ".", "..")) {
            assertEquals(HubErrorCode.Invalid, hubError { client().stop(id) }.code)
            assertEquals(HubErrorCode.Invalid, hubError { client().job(id) }.code)
        }
        assertEquals(0, hub.requests.size)
    }
}
