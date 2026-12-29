package familyhub.app.model

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.test.core.app.ApplicationProvider
import familyhub.app.R
import familyhub.fakehub.FakeHub
import familyhub.fakehub.FakeTunnelSample
import familyhub.fakehub.Scenario
import familyhub.hubkit.auth.PasskeyError
import familyhub.hubkit.client.HubApi
import familyhub.hubkit.client.HubError
import familyhub.hubkit.client.HubErrorCode
import familyhub.hubkit.models.TunnelBroken
import familyhub.hubkit.models.TunnelCheck
import familyhub.hubkit.models.TunnelEvent
import familyhub.hubkit.models.TunnelLimits
import familyhub.hubkit.models.TunnelModule
import familyhub.hubkit.models.TunnelModuleUpdate
import familyhub.hubkit.models.TunnelPhase
import familyhub.hubkit.models.TunnelProblem
import familyhub.hubkit.models.TunnelProfile
import familyhub.hubkit.models.TunnelProfileError
import familyhub.hubkit.models.TunnelRoute
import familyhub.hubkit.models.TunnelRouteCounts
import familyhub.hubkit.models.TunnelScope
import familyhub.hubkit.models.TunnelSession
import familyhub.hubkit.models.TunnelSetting
import familyhub.hubkit.models.TunnelState
import familyhub.hubkit.models.TunnelStatus
import familyhub.hubkit.tabs.TabTone
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/**
 * The tunnel card's words worked out from the hub's state, and its model on the fake hub: the step-up of an upload and of
 * opening a module's home network, a refused upload's problems, the kill switch
 * (`fh:ios/FamilyHubTests/Tunnel/TunnelCardTests.swift`, family-hub v1.23.0). Under «Android's own» are the cases iOS has
 * no test for.
 */
@RunWith(RobolectricTestRunner::class)
class TunnelCardTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val words = TunnelWords(context.resources, Locale.ENGLISH)
    private val apps = mutableListOf<FamilyApp>()

    @After
    fun tearDown() = apps.forEach { it.close() }

    private fun s(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    private fun n(id: Int, count: Int, vararg args: Any): String = context.resources.getQuantityString(id, count, count, *args)

    private fun ago(seconds: Long): Instant = NOW.minusSeconds(seconds)

    private fun row(
        on: Boolean = true,
        killSwitch: Boolean? = null,
        lan: Boolean = false,
        effective: TunnelSetting = TunnelSetting(true, TunnelSetting.Source.Module),
        sessions: List<TunnelSession> = emptyList(),
    ) = TunnelModule("browser", "Browser", on = on, killSwitch = killSwitch, lan = lan, effectiveKillSwitch = effective, sessions = sessions)

    private fun family(status: TunnelStatus? = null) = TunnelState(TunnelScope.Family, profile = PROFILE, status = status)

    // The status row

    @Test
    fun workingShowsTheExitAfterACheckAndTheRouterBeforeOne() {
        val state = family(TunnelStatus(TunnelStatus.State.Up))
        val look = words.look(state)!!
        assertEquals(s(R.string.tunnel_up), look.title)
        assertEquals(listOf(s(R.string.tunnel_up_unchecked)), look.parts)
        assertEquals(TabTone.Success, look.tone)
        assertTrue(look.checks && !look.busy && !look.replaces)

        fun parts(check: TunnelCheck) = words.look(state.copy(check = check))!!.parts
        assertEquals(listOf(s(R.string.tunnel_exit_pl), "203.0.113.7"), parts(TunnelCheck(true, "203.0.113.7", "PL", at = ago(60))))
        // A failed check: the footnote says it.
        assertEquals(listOf(s(R.string.tunnel_up_unchecked)), parts(TunnelCheck(false, error = "the check through the tunnel failed", at = ago(60))))
        // Android's own: another country by its name, and a code that is none by the address alone.
        assertEquals(listOf(s(R.string.tunnel_exit_country, "Germany"), "203.0.113.7"), parts(TunnelCheck(true, "203.0.113.7", "DE")))
        assertEquals(listOf("203.0.113.7"), parts(TunnelCheck(true, "203.0.113.7", "??")))
        assertEquals(listOf("203.0.113.7"), parts(TunnelCheck(true, "203.0.113.7", "")))
    }

    @Test
    fun downSaysWhetherTheServicesWaitOrGoDirect() {
        val since = ago(480)
        val state = family(TunnelStatus(TunnelStatus.State.Down, downSince = since, error = "no handshake")).copy(modules = listOf(row()))
        val look = words.look(state)!!
        assertEquals(s(R.string.tunnel_down), look.title)
        assertEquals(listOf(s(R.string.tunnel_down_since, words.clock(since)), s(R.string.tunnel_down_wait)), look.parts)
        assertEquals(TabTone.Warning, look.tone)
        assertTrue(look.checks)
        assertNull("a family never sees the server's words", look.deployerWords)
        val direct = state.copy(modules = listOf(row(killSwitch = false, effective = TunnelSetting(false, TunnelSetting.Source.Override))))
        assertEquals(s(R.string.tunnel_down_direct), words.look(direct)!!.parts.last())
    }

    @Test
    fun theHubsDownLineCountsTheModulesAndShowsTheDeployersWords() {
        val state = TunnelState(
            TunnelScope.Hub, profile = PROFILE, routeCounts = TunnelRouteCounts(blocked = 2, direct = 1),
            status = TunnelStatus(TunnelStatus.State.Down, downSince = ago(480), error = "no handshake for 3m"),
        )
        val look = words.look(state)!!
        assertEquals(2, look.parts.size)
        assertEquals(n(R.plurals.tunnel_hub_down_wait, 2) + ", " + n(R.plurals.tunnel_hub_down_direct_after, 1), look.parts[1])
        assertEquals("no handshake for 3m", look.deployerWords)
        assertEquals(listOf(n(R.plurals.tunnel_hub_down_direct, 3)), words.hubDownParts(TunnelRouteCounts(direct = 3)))
        assertEquals(emptyList<String>(), words.hubDownParts(TunnelRouteCounts()))
    }

    @Test
    fun anErrorHasTheFixedTextTheExclamationAndReplace() {
        fun state(code: String, scope: TunnelScope = TunnelScope.Family) = TunnelState(
            scope, profile = PROFILE,
            status = TunnelStatus(TunnelStatus.State.Error, error = "the server could not set up this tunnel", errorCode = code),
        )
        val look = words.look(state("endpoint_unresolved"))!!
        assertEquals(s(R.string.tunnel_error_title), look.title)
        assertEquals(listOf(s(R.string.tunnel_error_endpoint_unresolved, "vpn.example.net")), look.parts)
        assertEquals(TabTone.Danger, look.tone)
        assertTrue(look.isError && look.replaces && !look.checks)
        assertNull(look.deployerWords)
        assertEquals(listOf(s(R.string.tunnel_error_address_refused, "10.66.0.2")), words.look(state("address_refused"))!!.parts)
        assertEquals(listOf(s(R.string.tunnel_error_tunnel_error)), words.look(state("something_new"))!!.parts)
        assertEquals("the server could not set up this tunnel", words.look(state("something_new", TunnelScope.Hub))!!.deployerWords)
    }

    @Test
    fun aLeftOutProfileAsksForANewOneAndApplyingSpins() {
        val refused = words.look(family().copy(profileError = TunnelProfileError.Refused))!!
        assertEquals(s(R.string.tunnel_profile_error_refused), refused.title)
        assertEquals(listOf(s(R.string.tunnel_profile_error_text)), refused.parts)
        assertTrue(refused.replaces)
        val applying = words.look(family(TunnelStatus(TunnelStatus.State.Applying)))!!
        assertEquals(s(R.string.tunnel_connecting), applying.title)
        assertTrue(applying.busy && !applying.checks)
    }

    // The footnote and the entry row

    @Test
    fun theFootnoteSaysWhenTheRouterAnsweredAndTheHubsWarnings() {
        val up = family(TunnelStatus(TunnelStatus.State.Up, latestHandshake = ago(20)))
            .copy(check = TunnelCheck(true, "203.0.113.7", "PL", at = ago(300)))
        val note = words.footnote(up, NOW)
        assertEquals(
            listOf(listOf(s(R.string.tunnel_answered, words.ago(ago(20), NOW)), s(R.string.tunnel_checked_at, words.clock(ago(300))))),
            note.lines,
        )
        assertTrue(note.warning.isEmpty())
        assertEquals(
            listOf(s(R.string.tunnel_check_failed)),
            words.footnote(up.copy(check = TunnelCheck(false, at = ago(10))), NOW).lines.last(),
        )
        assertEquals(
            listOf(listOf(s(R.string.tunnel_down_footnote))),
            words.footnote(family(TunnelStatus(TunnelStatus.State.Down, downSince = ago(60))), NOW).lines,
        )
        assertTrue("a state without a footnote", words.footnote(family(TunnelStatus(TunnelStatus.State.Applying)), NOW).isEmpty)

        val hub = TunnelState(
            TunnelScope.Hub, profile = PROFILE, routeCounts = TunnelRouteCounts(error = 1), status = TunnelStatus(TunnelStatus.State.Up),
            broken = listOf(TunnelBroken("acc_1", TunnelProfileError.Unreadable)),
        )
        assertEquals(
            listOf(n(R.plurals.tunnel_hub_warn_modules, 1), n(R.plurals.tunnel_hub_warn_families, 1)),
            words.footnote(hub, NOW).warning,
        )
    }

    @Test
    fun theEntryRowNamesEveryPhase() {
        assertEquals(TunnelEntry(s(R.string.tunnel_entry_unavailable), null), words.entry(TunnelState(TunnelScope.Family, available = false)))
        assertEquals(TunnelEntry(s(R.string.tunnel_entry_none), null), words.entry(TunnelState(TunnelScope.Family)))
        assertEquals(TabTone.Neutral, words.entry(family()).tone)
        assertEquals(TunnelEntry(s(R.string.tunnel_entry_up), TabTone.Success), words.entry(family(TunnelStatus(TunnelStatus.State.Up))))
        assertEquals(TabTone.Warning, words.entry(family(TunnelStatus(TunnelStatus.State.Down))).tone)
        assertEquals(
            TunnelEntry(s(R.string.tunnel_entry_error), TabTone.Danger),
            words.entry(family().copy(profileError = TunnelProfileError.Invalid)),
        )
    }

    // Module rows

    @Test
    fun aRowsSummarySaysTheKillSwitchItsSourceAndTheHomeNetwork() {
        assertEquals("off without settings of its own: the name only", emptyList<String>(), words.summary(row(on = false)))
        assertEquals(listOf(s(R.string.tunnel_summary_block), s(R.string.tunnel_summary_module)), words.summary(row()))
        assertNull(words.badge(row()))
        val own = row(killSwitch = false, effective = TunnelSetting(false, TunnelSetting.Source.Override))
        assertEquals(listOf(s(R.string.tunnel_summary_direct)), words.summary(own))
        assertEquals(s(R.string.tunnel_badge_own), words.badge(own)?.text)
        val home = row(on = false, lan = true, effective = TunnelSetting(true, TunnelSetting.Source.Tunnel))
        assertEquals(listOf(s(R.string.tunnel_summary_block), s(R.string.tunnel_summary_lan)), words.summary(home))
        assertNotNull(words.badge(home))
    }

    @Test
    fun routeBadgesHaveTheirTones() {
        val since = ago(600)
        assertEquals(
            TabScreen.Badge(s(R.string.tunnel_route_tunnel, words.clock(since)), TabTone.Success),
            words.route(TunnelRoute(TunnelRoute.State.Tunnel, since)),
        )
        assertEquals(TabScreen.Badge(s(R.string.tunnel_route_pending), TabTone.Neutral), words.route(null))
        assertEquals("held reads as waiting", TabTone.Neutral, words.route(TunnelRoute(TunnelRoute.State.Blocked)).tone)
        assertEquals(TabTone.Warning, words.route(TunnelRoute(TunnelRoute.State.Direct)).tone)
        assertEquals(TabTone.Danger, words.route(TunnelRoute(TunnelRoute.State.Error)).tone)
    }

    // Questions, problems, times, files

    @Test
    fun theQuestionsNameTheSessionsThatEnd() {
        val both = words.names(listOf("Alice", "Bob"))
        assertEquals("Alice and Bob", both)
        assertEquals(
            s(R.string.tunnel_remove_text) + " " + n(R.plurals.tunnel_remove_sessions, 2, both),
            words.removeText(family().copy(modules = listOf(row(sessions = SESSIONS)))),
        )
        assertEquals(s(R.string.tunnel_remove_text), words.removeText(family()))
        val question = words.endSessions(SESSIONS)
        assertEquals(n(R.plurals.tunnel_confirm_end_title, 2), question.title)
        assertEquals(s(R.string.tunnel_confirm_end_many, both), question.text)
        // Android's own: one person's two sessions name them once; nobody's name leaves the count alone.
        assertEquals(s(R.string.tunnel_confirm_end_one, "Alice"), words.endSessions(listOf(SESSIONS[0], SESSIONS[0])).text)
        assertEquals("", words.endSessions(listOf(TunnelSession("per_gone", ""))).text)
    }

    /**
     * A tick on or off and a kill-switch change ask first when they would end running sessions; the home network never
     * asks; without sessions nothing asks. Only opening the home network needs the step-up.
     */
    @Test
    fun whatAsksFirstAndWhatNeedsTheStepUp() {
        val running = row(sessions = SESSIONS)
        val idle = row()
        val off = row(on = false, sessions = SESSIONS)
        fun asks(on: Boolean, kill: Boolean?, lan: Boolean, row: TunnelModule) = row.endedBy(TunnelModuleUpdate(on, kill, lan)).isNotEmpty()
        assertTrue("the tick off ends the sessions", asks(false, null, false, running))
        assertTrue("the kill switch in effect changes: the traffic moves", asks(true, false, false, running))
        assertFalse("the value in effect stays: nothing moves", asks(true, true, false, running))
        assertFalse("an off row's kill switch: only its tick counts", asks(false, false, false, off))
        assertFalse("the home network keeps the address", asks(true, null, true, running))
        assertFalse("no change", asks(true, null, false, running))
        assertFalse("no sessions, no question", asks(false, null, false, idle))
        assertFalse(asks(true, false, false, idle))
        assertTrue("ticking on moves the running sessions into the tunnel", asks(true, null, false, off))
        assertFalse("the home network of an unticked module asks nothing", asks(false, null, true, off))
        assertFalse("an unticked module without sessions: no question", asks(true, null, false, row(on = false)))
        assertTrue(TunnelModuleUpdate(true, null, true).opensHome(running))
        assertFalse(TunnelModuleUpdate(true, null, false).opensHome(row(lan = true)))
    }

    /**
     * A kill switch or a removal ends only the sessions through the tunnel (the rows that are on); the general kill switch
     * only those of the rows that follow it.
     */
    @Test
    fun killSwitchesAndRemovalCountOnlyTheRowsThatAreOn() {
        val general = TunnelSetting(false, TunnelSetting.Source.Tunnel)
        val follows = row(effective = general, sessions = SESSIONS)
        val own = row(
            killSwitch = false, effective = TunnelSetting(false, TunnelSetting.Source.Override),
            sessions = listOf(TunnelSession("per_c", "Carol", 2)),
        )
        val off = row(on = false, effective = general, sessions = listOf(TunnelSession("per_d", "Dan", 3)))
        val state = family().copy(modules = listOf(follows, own, off))
        assertEquals(listOf("Alice", "Bob"), state.endedByGeneralKillSwitch(true).map { it.name })
        assertTrue("no value in effect changes", state.endedByGeneralKillSwitch(false).isEmpty())
        val names = listOf("Alice", "Bob", "Carol")
        assertEquals("a removal ends the on rows' sessions only", names, state.sessions.map { it.name })
        assertTrue(words.removeText(state).contains(n(R.plurals.tunnel_remove_sessions, 3, words.names(names))))
        assertFalse(TunnelModuleUpdate(false, true, false).endsSessions(off))
    }

    @Test
    fun aModuleIsNamedByItsTabTitle() {
        assertEquals("Browser", words.name(row()))
        val titled = row().copy(title = mapOf("en" to "Web browser", "uk" to "Браузер"))
        assertEquals("Web browser", words.name(titled))
        assertEquals("Браузер", TunnelWords(context.resources, Locale.forLanguageTag("uk")).name(titled))
        assertEquals("Web browser", TunnelWords(context.resources, Locale.GERMAN).name(titled))
    }

    @Test
    fun problemsReadByLineAndCode() {
        assertEquals(
            s(R.string.tunnel_problems_line, 6, s(R.string.tunnel_code_conf_unknown_key)),
            words.problem(TunnelProblem("conf_unknown_key", 6)),
        )
        val whole = words.problem(TunnelProblem(TunnelProblem.PARSE))
        assertTrue("the profile as a whole: the reason alone, capitalised", whole.first().isUpperCase())
        assertEquals(s(R.string.tunnel_problems_line, 1, s(R.string.tunnel_code_other)), words.problem(TunnelProblem("conf_new", 1)))
        assertEquals(s(R.string.tunnel_warn_conf_dns_ignored), words.warning("conf_dns_ignored"))
        assertNull(words.warning("conf_new"))
    }

    /** A warning among a refusal's problems is a note, never a broken rule, also one of a newer hub. */
    @Test
    fun aRefusalsWarningsAreNotesNotReasons() {
        val reason = TunnelProblem("conf_not_full_tunnel", 10)
        val dns = TunnelProblem("conf_dns_ignored", 4, "DNS is not used", warning = true)
        val narrow = s(R.string.tunnel_problems_line, 10, s(R.string.tunnel_code_conf_not_full_tunnel))

        assertEquals(listOf(narrow), words.refusals(listOf(dns, reason)))
        assertEquals(listOf(s(R.string.tunnel_problems_line, 4, s(R.string.tunnel_warn_conf_dns_ignored))), words.notes(listOf(dns, reason)))

        assertEquals(listOf(narrow), words.refusals(listOf(reason)))
        assertEquals(emptyList<String>(), words.notes(listOf(reason)))

        val unknown = TunnelProblem("conf_new", 5, "MTU is lowered", warning = true)
        assertEquals(listOf(narrow), words.refusals(listOf(unknown, reason)))
        assertEquals("the hub's words, as on the web", listOf(s(R.string.tunnel_problems_line, 5, "MTU is lowered")), words.notes(listOf(unknown)))
        assertEquals("the profile as a whole", listOf("MTU is lowered"), words.notes(listOf(unknown.copy(line = 0))))
        assertEquals("nothing to say", emptyList<String>(), words.notes(listOf(unknown.copy(message = ""))))
    }

    @Test
    fun aRefusalOfWarningsAloneStillHasAReason() {
        val dns = TunnelProblem("conf_dns_ignored", 4, "DNS is not used", warning = true)
        val (_, model) = card(FakeTunnelSample.Empty, client = { fake ->
            object : HubApi by fake {
                override suspend fun uploadTunnelProfile(scope: TunnelScope, conf: String): TunnelState = throw HubError(
                    HubErrorCode.Other("invalid_profile"), 400, "refused",
                    details = Json.parseToJsonElement(
                        """{"problems":[{"code":"conf_dns_ignored","line":4,"message":"DNS is not used","warning":true}]}""",
                    ).jsonObject,
                )
            }
        })
        model.upload(FakeHub.GOOD_TUNNEL_CONF)
        assertEquals(listOf(TunnelProblem(TunnelProblem.PARSE), dns), model.problems)
    }

    @Test
    fun timesAreWarsawsAndEventsDayRelative() {
        assertEquals("12:20", words.clock(NOW))
        assertEquals(s(R.string.tunnel_time_today, "11:20"), words.eventTime(ago(3600), NOW))
        assertEquals(s(R.string.tunnel_time_yesterday, "12:20"), words.eventTime(ago(86_400), NOW))
        assertEquals(s(R.string.tunnel_ago_seconds, 20), words.ago(ago(20), NOW))
        assertEquals(s(R.string.tunnel_ago_minutes, 3), words.ago(ago(180), NOW))
        assertEquals(n(R.plurals.tunnel_ago_days, 3), words.ago(ago(3 * 86_400), NOW))
        // Android's own: an older event has its date, one of another year the year too.
        assertEquals("December 18, 12:20", words.eventTime(ago(3 * 86_400), NOW))
        assertTrue(words.eventTime(ago(400L * 86_400), NOW).contains("2025"))
    }

    @Test
    fun aProfileFileMustBeText() {
        fun read(vararg bytes: Int) = TunnelFile.read(ByteArrayInputStream(ByteArray(bytes.size) { bytes[it].toByte() }))
        val text = TunnelFile.read(ByteArrayInputStream("[Interface]\nAddress = 10.66.0.2/32\n".encodeToByteArray()))
        assertTrue((text as TunnelFile.Text).conf.startsWith("[Interface]"))
        assertEquals(TunnelFile.Unreadable, read())
        assertEquals("a binary file", TunnelFile.Unreadable, read(0x50, 0x4B, 0x03, 0x04, 0x00, 0x14))
        assertEquals("no UTF-8", TunnelFile.Unreadable, read(0xFF, 0xFE, 0xFD))
    }

    // Android's own: the file

    /** An endless document: only the limit and a byte over it are read, whatever its provider says of the size. */
    @Test
    fun aFileIsReadNoFurtherThanTheHubTakes() {
        var taken = 0
        val endless = object : InputStream() {
            override fun read(): Int = 'a'.code.also { taken++ }
        }
        assertEquals(TunnelFile.TooLarge, TunnelFile.read(endless))
        assertEquals(TunnelLimits.MAX_PROFILE_BYTES + 1, taken)
        val largest = "a".repeat(TunnelLimits.MAX_PROFILE_BYTES)
        assertEquals(largest, (TunnelFile.read(ByteArrayInputStream(largest.encodeToByteArray())) as TunnelFile.Text).conf)
    }

    @Test
    fun aDocumentIsReadThroughItsProviderAndAFailureIsAnUnreadableFile() {
        val resolver = context.contentResolver
        val uri = Uri.parse("content://documents.example/router.conf")
        shadowOf(resolver).registerInputStream(uri, ByteArrayInputStream(FakeHub.GOOD_TUNNEL_CONF.encodeToByteArray()))
        assertEquals(FakeHub.GOOD_TUNNEL_CONF, runBlocking { TunnelFile.read(resolver, uri) as TunnelFile.Text }.conf)

        val broken = Uri.parse("content://documents.example/gone.conf")
        shadowOf(resolver).registerInputStream(broken, object : InputStream() {
            override fun read(): Int = throw IOException("gone")
        })
        assertEquals(TunnelFile.Unreadable, runBlocking { TunnelFile.read(resolver, broken) })
    }

    // The model on the fake hub

    /** The card of [sample] read once; a fresh step-up is spent, so every write that needs one asks. */
    private fun card(
        sample: FakeTunnelSample?,
        scope: TunnelScope = sample?.scope ?: TunnelScope.Family,
        scenario: Scenario = Scenario.Default,
        client: (FakeHub) -> HubApi = { it },
    ): Pair<FamilyApp, TunnelModel> {
        val app = FamilyApp.make(scenario, client = client).also { apps += it }
        sample?.let { app.fake.offerTunnel(it) }
        val model = TunnelModel.of(app.hub, scope)
        runBlocking { model.load() }
        return app to model
    }

    @Test
    fun aHubWithoutTunnelsDrawsNoEntry() {
        val (_, model) = card(null)
        assertTrue(model.unsupported)
        assertNull(model.state)
    }

    @Test
    fun aRefusedUploadListsItsProblemsAndAGoodOneAsksForTheStepUp() {
        val (app, model) = card(FakeTunnelSample.Empty)
        assertEquals(TunnelPhase.Empty, model.state?.phase)

        model.upload(FakeHub.BAD_TUNNEL_CONF)
        assertEquals("an upload asks for the step-up", 1, app.reasons.size)
        assertEquals(listOf(3, 6, 11), model.problems?.map { it.line })
        assertNull(model.state?.profile)
        assertNull(model.error)
        assertFalse(model.uploading)

        model.upload(FakeHub.GOOD_TUNNEL_CONF)
        assertNull(model.problems)
        assertEquals("vpn.example.net", model.state?.profile?.endpointHost)
        assertEquals(listOf("profile"), app.fake.tunnelWrites())
    }

    @Test
    fun openingAModulesHomeNetworkAsksAndEndsNoSession() {
        val (app, model) = card(FakeTunnelSample.Up)
        val row = model.state!!.modules.first()
        assertFalse(row.lan)
        assertEquals(2, row.sessions.size)

        model.setModule(row, TunnelModuleUpdate(row.on, row.killSwitch, lan = true))
        assertEquals("opening asks for the step-up", 1, app.reasons.size)
        assertTrue("the step-up names the module", app.reasons.last().contains("Browser"))
        val open = model.state!!.modules.first()
        assertTrue(open.lan)
        assertEquals("the home network ends no session", 2, open.sessions.size)

        app.fake.expireStepUp()
        model.setModule(open, TunnelModuleUpdate(open.on, open.killSwitch, lan = false))
        assertEquals("closing asks for nothing", 1, app.reasons.size)
        assertFalse(model.state!!.modules.first().lan)
        assertEquals(
            listOf("module browser on=true kill_switch=null lan=true", "module browser on=true kill_switch=null lan=false"),
            app.fake.tunnelWrites(),
        )
        assertNull(model.error)
    }

    @Test
    fun theGeneralSettingIsTheKillSwitchOnly() {
        val (app, model) = card(FakeTunnelSample.Hub)
        assertEquals(true, model.state?.killSwitch)
        model.setKillSwitch(false)
        assertEquals(false, model.state?.killSwitch)
        assertNull(model.error)
        assertEquals(listOf("settings kill_switch=false"), app.fake.tunnelWrites())
    }

    // Android's own: the model

    /** `fh:docs/CONTRACT.md` «Tunnel»: an upload, a removal and opening the home network; the rest asks for nothing. */
    @Test
    fun theRemovalsAskForTheStepUpAndTheOrdinarySettingsDoNot() {
        val (app, model) = card(FakeTunnelSample.Hub)
        val row = model.state!!.modules.first { it.id == "notes" }
        model.setModule(row, TunnelModuleUpdate(on = true, killSwitch = true, lan = false))
        model.setKillSwitch(false)
        model.check()
        assertEquals(emptyList<String>(), app.reasons)
        assertEquals(3, app.fake.tunnelWrites().size)

        model.removeBroken("acc_7q2mxk")
        assertEquals(1, app.reasons.size)
        assertEquals(emptyList<Any>(), model.state!!.broken)

        app.fake.expireStepUp()
        model.remove()
        assertEquals(2, app.reasons.size)
        assertEquals(TunnelPhase.Empty, model.state?.phase)
        assertNull(model.error)
    }

    @Test
    fun aCancelledStepUpSendsNothingAndSaysNothing() {
        val (app, model) = card(FakeTunnelSample.Empty)
        app.env.verifier.failure = PasskeyError.CANCELLED
        model.upload(FakeHub.GOOD_TUNNEL_CONF)
        assertEquals(1, app.reasons.size)
        assertEquals(emptyList<String>(), app.fake.tunnelWrites())
        assertNull(model.state?.profile)
        assertNull(model.error)
        assertNull(model.problems)
        assertFalse(model.uploading)
    }

    /** Too large for the hub: said as the hub would, with no step-up and nothing sent. */
    @Test
    fun aFileThatIsNoProfileIsNotSent() {
        val (app, model) = card(FakeTunnelSample.Empty)
        model.uploadFile { TunnelFile.TooLarge }
        assertEquals(listOf(TunnelProblem(TunnelProblem.PARSE)), model.problems)
        model.upload("# " + "a".repeat(TunnelLimits.MAX_PROFILE_BYTES))
        assertEquals(listOf(TunnelProblem(TunnelProblem.PARSE)), model.problems)
        model.uploadFile { TunnelFile.Unreadable }
        assertEquals(R.string.tunnel_file_unreadable, model.notice)
        assertEquals(emptyList<String>(), app.reasons)
        assertEquals(emptyList<String>(), app.fake.tunnelWrites())

        model.left()
        assertNull(model.problems)
        assertNull(model.notice)
    }

    @Test
    fun aSeventhCheckInAMinuteIsAShortWordNotAnError() {
        val (app, model) = card(FakeTunnelSample.Up)
        repeat(6) { model.check() }
        assertNull(model.flash)
        assertEquals("203.0.113.7", model.state?.check?.exitIp)
        model.check()
        assertEquals(R.string.tunnel_check_too_often, model.flash)
        assertNull(model.error)
        assertEquals(6, app.fake.tunnelWrites().size)
    }

    @Test
    fun aServerWithNoRoomForAnotherRouteSaysSo() {
        val (_, model) = card(FakeTunnelSample.Hub, client = { fake ->
            object : HubApi by fake {
                override suspend fun setTunnelModule(scope: TunnelScope, moduleId: String, update: TunnelModuleUpdate): TunnelState =
                    throw HubError(HubErrorCode.Other("too_many_routes"), 409, "no room")
            }
        })
        model.setModule(model.state!!.modules.first { it.id == "notes" }, TunnelModuleUpdate(true, null, false))
        assertEquals(R.string.tunnel_too_many_routes, model.notice)
        assertNull(model.error)
        assertEquals(emptySet<String>(), model.saving)
    }

    /** Someone who may not: no state to draw a row from, and not «no tunnels» either. */
    @Test
    fun aMemberIsRefusedAndHasNoRow() {
        val (app, model) = card(null, scenario = Scenario.Member)
        app.fake.offerTunnel(FakeTunnelSample.Up)
        runBlocking { model.load() }
        assertNull(model.state)
        assertFalse(model.unsupported)
        assertEquals(HubErrorCode.Forbidden, (model.loadError as HubError).code)
    }

    /** A read that began before a write must not bring the old state back over the write's answer. */
    @Test
    fun aReadOlderThanAWriteIsDropped() {
        var hold: CompletableDeferred<Unit>? = null
        val (app, model) = card(FakeTunnelSample.Hub, client = { fake ->
            object : HubApi by fake {
                override suspend fun tunnel(scope: TunnelScope): TunnelState {
                    val answer = fake.tunnel(scope)
                    hold?.await()
                    return answer
                }
            }
        })
        val gate = CompletableDeferred<Unit>().also { hold = it }
        app.hub.launch { model.load() }
        hold = null
        model.setKillSwitch(false)
        assertEquals(false, model.state?.killSwitch)
        gate.complete(Unit)
        assertEquals(false, model.state?.killSwitch)
    }

    /** A process made again reads the state and sends the chosen file at once: a refusal still leaves a page to say it on. */
    @Test
    fun aRefusedUploadDuringTheFirstReadStillGetsAState() {
        for (readEndsFirst in listOf(true, false)) {
            val read = CompletableDeferred<Unit>()
            val upload = CompletableDeferred<Unit>()
            var reads = 0
            val app = FamilyApp.make(Scenario.Default, client = { fake ->
                object : HubApi by fake {
                    override suspend fun tunnel(scope: TunnelScope): TunnelState {
                        val answer = fake.tunnel(scope)
                        if (reads++ == 0) read.await()
                        return answer
                    }

                    override suspend fun uploadTunnelProfile(scope: TunnelScope, conf: String): TunnelState {
                        upload.await()
                        return fake.uploadTunnelProfile(scope, conf)
                    }
                }
            }).also { apps += it }
            app.fake.offerTunnel(FakeTunnelSample.Empty)
            val model = TunnelModel.of(app.hub, TunnelScope.Family)
            app.hub.launch { model.load() }
            model.upload(FakeHub.BAD_TUNNEL_CONF)
            for (gate in if (readEndsFirst) listOf(read, upload) else listOf(upload, read)) {
                assertNull(model.state)
                gate.complete(Unit)
            }
            assertEquals(3, model.problems?.size)
            assertEquals(TunnelPhase.Empty, model.state?.phase)
            assertEquals(2, reads)
        }
    }

    /** The entry row's read happens once for each time the hub answered again. */
    @Test
    fun theEntryRowReadsOnceForAnEpoch() {
        var reads = 0
        val (_, model) = card(FakeTunnelSample.Up, client = { fake ->
            object : HubApi by fake {
                override suspend fun tunnel(scope: TunnelScope): TunnelState = fake.tunnel(scope).also { reads++ }
            }
        })
        val before = reads
        runBlocking { repeat(3) { model.loadOnce(7) } }
        assertEquals(before + 1, reads)
        runBlocking { model.loadOnce(8) }
        assertEquals(before + 2, reads)
    }

    /** What a later hub may say that this app cannot name is not drawn. */
    @Test
    fun anUnknownEventIsNotShown() {
        val state = family().copy(events = listOf(TunnelEvent(null, NOW), TunnelEvent(TunnelEvent.Kind.Restored, NOW)))
        assertEquals(listOf(TunnelEvent.Kind.Restored), state.shownEvents.map { it.kind })
        assertNull(words.event(null))
    }

    private companion object {
        /** 2026-12-21 12:20 in Warsaw. */
        val NOW: Instant = Instant.parse("2026-12-21T11:20:00Z")
        val PROFILE = TunnelProfile(address = "10.66.0.2/32", endpointHost = "vpn.example.net", peerFingerprint = "xTIBA5rb")
        val SESSIONS = listOf(TunnelSession("per_alice", "Alice", 1), TunnelSession("per_bob", "Bob", 4))
    }
}
