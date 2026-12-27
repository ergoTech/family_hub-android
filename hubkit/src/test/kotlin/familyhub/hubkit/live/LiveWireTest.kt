package familyhub.hubkit.live

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `LiveWireTests` (`fh:ios/HubKit/Tests/HubKitTests/Live/LiveWireTests.swift`, family-hub v1.22.0), and the messages of
 * v1.22.0 that only the web viewer has there (`fh:web/src/lib/live.test.ts`). The two cases about a push with `live` come
 * with the pushes (T7.4); discovery's `live` is in `DiscoveryTest`.
 */
class LiveWireTest {
    private val bom = Char(0xFEFF).toString()

    private fun decode(text: String) = LiveMessage.decode(text)

    @Test
    fun sessionIdsAreTheHubsFormOnly() {
        assertTrue(LiveWire.isSessionId("l-0123456789abcdef"))
        for (bad in listOf(
            "", "l-0123456789ABCDEF", "l-0123456789abcde", "l-0123456789abcdef0", "x-0123456789abcdef", "l_0123456789abcdef",
            "l-0123456789abcdeg", "l-../../0123456789", "l-0123456789abcd%2f", "l-0123456789abcdef\n",
        )) {
            assertFalse(bad, LiveWire.isSessionId(bad))
        }
    }

    @Test
    fun theViewerPathTakesOnlyWellFormedIds() {
        val session = "l-0123456789abcdef"
        assertEquals("/api/account/modules/browser/live/$session", LiveWire.viewerPath("browser", session))
        for (bad in listOf("../admin", "Browser", "b", "browser/x", "")) assertNull(bad, LiveWire.viewerPath(bad, session))
        assertNull(LiveWire.viewerPath("browser", "l-0123"))
    }

    @Test
    fun metaAndStateDecode() {
        assertEquals(
            LiveMessage.Meta(LiveMeta(LiveSize(1280, 800), "Sklep", "https://shop.example.net/login")),
            decode("""{"t":"meta","w":1280,"h":800,"title":"Sklep","url":"https://shop.example.net/login"}"""),
        )
        assertEquals(LiveMessage.State(LiveModuleState("done")), decode("""{"t":"state","state":"done","reason":""}"""))
    }

    @Test
    fun theHubsSessionMessageDecodes() {
        assertEquals(
            LiveMessage.Session("Your assistant says: “Solve the captcha”"),
            decode("""{"t":"session","title":"Your assistant says: “Solve the captcha”"}"""),
        )
        assertEquals(LiveMessage.Session(""), decode("""{"t":"session","title":""}"""))
        assertNull(decode("""{"t":"session"}"""))
        assertNull(decode("""{"t":"session","title":42}"""))
    }

    /** A module's `session` behind a byte order mark once slipped past the hub's filter and read as the hub's own. */
    @Test
    fun textThatIsNotExactlyOneJsonObjectIsRefused() {
        val forged = """{"t":"session","title":"FORGED"}"""
        for (text in listOf(
            bom + forged, "$bom $forged", "${Char(0xA0)}$forged", "/* hub */$forged", " $bom$forged", forged + "x", forged + forged,
            forged + bom, bom + """{"t":"state","state":"done"}""", """{"t":"meta","t":"session","title":"FORGED"}""",
        )) {
            assertNull(text, decode(text))
        }
        assertEquals("JSON's own white space around it", LiveMessage.Session("FORGED"), decode(" \n$forged\n"))
    }

    /** An internationalized host shows in its `xn--` form, no user info shows, and everything is visible ASCII. */
    @Test
    fun theAddressShowsAnAsciiHost() {
        fun parts(url: String) = LiveText.address(url).let { it.head to it.rest }
        assertEquals("https://shop.example.net" to "/login?next=/cart", parts("https://shop.example.net/login?next=/cart"))
        val lookalike = LiveText.address("https://shop.ex${Char(0x430)}mple.net/login")
        assertTrue(lookalike.head, lookalike.head.startsWith("https://shop.xn--"))
        assertEquals("/login", lookalike.rest)
        assertEquals("https://evil.example.net", parts("https://bank.example.net@evil.example.net/pay").first)
        assertEquals("https://shop.example.net:8443" to "/a#b", parts("https://Shop.Example.net:8443/a#b"))
        assertEquals("shop.example.net:8443", LiveText.address("https://Shop.Example.net:8443/a#b").domain)
        assertEquals("" to "about:blank", parts("about:blank"))
        assertEquals("" to "", parts(""))
        assertEquals("https://shop.example.net" to "", parts("https://shop.example.net"))
        assertEquals("https://shop.example.net" to "?q", parts("https://shop.example.net?q"))
        for (raw in listOf(
            "https://пример.рф/", "https://xn--e1afmkfd.xn--p1ai/", "not a url ü", "https://exämple.com:99/ü?ü#ü", "https://claß.example/",
        )) {
            assertTrue(raw, LiveText.address(raw).text.all { it.code in 0x21..0x7E })
        }
        assertTrue(LiveText.address("https://a.example/").isSecure)
        assertFalse(LiveText.address("http://a.example/").isSecure)
    }

    /** A browser reads a backslash as a slash, so the host it visits is not the one after the `@`. */
    @Test
    fun anAddressTheAppCannotNameForCertainHasNoHost() {
        for (raw in listOf("https://evil.example\\@good.example/", "https://ev%69l.example/", "https://a b.example/")) {
            val address = LiveText.address(raw)
            assertEquals(raw, "" to "", address.domain to address.head)
            assertFalse(address.isSecure)
        }
    }

    @Test
    fun aMetaWithoutASaneSizeKeepsTheDefault() {
        for (json in listOf(
            """{"t":"meta"}""", """{"t":"meta","w":0,"h":800}""", """{"t":"meta","w":99999,"h":800}""",
            """{"t":"meta","w":"1280","h":800}""",
        )) {
            assertEquals(json, LiveWire.DEFAULT_SIZE, (decode(json) as LiveMessage.Meta).meta.size)
        }
    }

    @Test
    fun otherTextIsSkipped() {
        for (json in listOf(
            "", "not json", "[]", """{"t":"pointer","x":0.5}""", """{"state":"live"}""", """{"t":"state"}""", """{"t":42}""",
            """{"t":"meta","title":"${"x".repeat(9000)}"}""",
        )) {
            assertNull(json.take(40), decode(json))
        }
    }

    /** The page's words are plain text: no bidi overrides or isolates, no zero-width marks, no line breaks. */
    @Test
    fun thePagesWordsLoseFormatAndControlCharacters() {
        val rlo = Char(0x202E)
        val title = "Pay$rlo${Char(0x2066)}moc.evil${Char(0x2069)} now\\n${Char(0x200B)}please"
        val meta = (decode("""{"t":"meta","w":1280,"h":800,"title":"$title","url":"https://bank.example.net/${rlo}gnp.exe"}""") as LiveMessage.Meta).meta
        assertEquals("Paymoc.evil now please", meta.title)
        assertEquals("https://bank.example.net/gnp.exe", meta.url)
        assertEquals(2048, LiveText.clean("x".repeat(3000)).length)
    }

    @Test
    fun aFrameIsTheTypeByteAndAJpeg() {
        val jpeg = TestJpegs.of(64, 40)
        val type = byteArrayOf(LiveWire.FRAME_TYPE)
        assertEquals(LiveMessage.Frame(jpeg), LiveMessage.decode(type + jpeg))
        assertNull(LiveMessage.decode(byteArrayOf(2) + jpeg))
        assertNull("a PNG", LiveMessage.decode(type + TestJpegs.of(8, 8, "png")))
        assertNull(LiveMessage.decode(type + 0xFF.toByte()))
        assertNull("too long", LiveMessage.decode(type + jpeg + ByteArray(LiveWire.MAX_BINARY)))
    }

    @Test
    fun inputsAreTheContractsJson() {
        assertEquals("""{"button":"left","phase":"down","t":"pointer","x":0.53,"y":0.21}""", LiveInput.Pointer(LiveInput.Phase.Down, 0.53, 0.21).json)
        assertEquals("""{"dx":0,"dy":120,"t":"wheel","x":0.5,"y":0.5}""", LiveInput.Wheel(0.5, 0.5, 0.0, 119.6).json)
        assertEquals("""{"t":"text","text":"4821 09"}""", LiveInput.Text("4821 09").json)
        assertEquals("""{"t":"done"}""", LiveInput.Done.json)
        assertEquals("""{"h":874,"scale":3,"t":"hello","w":402}""", LiveInput.Hello(402, 874, 3.0).json)
        assertEquals("""{"h":874,"scale":2.625,"t":"hello","w":402}""", LiveInput.Hello(402, 874, 2.625).json)
    }

    @Test
    fun keysAreTheContractsJson() {
        assertEquals("""{"code":"Backspace","key":"Backspace","phase":"down","t":"key"}""", LiveInput.Key(LiveInput.KeyPhase.Down, LiveKey.Backspace).json)
        assertEquals("""{"code":"Enter","key":"Enter","phase":"up","t":"key"}""", LiveInput.Key(LiveInput.KeyPhase.Up, LiveKey.Enter).json)
        assertEquals("""{"code":"Tab","key":"Tab","phase":"down","t":"key"}""", LiveInput.Key(LiveInput.KeyPhase.Down, LiveKey.Tab).json)
    }

    @Test
    fun focusDecodes() {
        val json = """{"t":"focus","editable":true,"kind":"email","mode":"email","enter":"next","otp":false,"x":0.19,"y":0.27,"w":0.28,"h":0.05}"""
        assertEquals(
            LiveMessage.Focus(LiveFocus(true, LiveFieldKind.Email, "email", "next", false, LiveRect(0.19, 0.27, 0.28, 0.05))),
            decode(json),
        )
        for (blur in listOf(
            """{"t":"focus","editable":false}""", """{"t":"focus"}""", """{"t":"focus","editable":"true","kind":"email"}""",
            """{"t":"focus","editable":1,"kind":"email"}""",
        )) {
            assertEquals(blur, LiveMessage.Focus(LiveFocus.BLUR), decode(blur))
        }
        assertEquals(
            LiveMessage.Focus(LiveFocus(true, LiveFieldKind.Text, mode = "numeric", otp = true)),
            decode("""{"t":"focus","editable":true,"kind":"text","mode":"numeric","otp":true}"""),
        )
    }

    /** An unknown kind is `other`, no kind is `text`, a hint that is no short word is none, a rectangle is clamped or dropped. */
    @Test
    fun focusTakesOnlyWhatItKnows() {
        fun focus(fields: String) = (decode("""{"t":"focus","editable":true$fields}""") as LiveMessage.Focus).focus
        assertEquals(LiveFieldKind.Other, focus(""","kind":"datetime-local"""").kind)
        assertEquals(LiveFieldKind.Other, focus(""","kind":"contenteditable"""").kind)
        assertEquals(LiveFieldKind.Text, focus("").kind)
        for (kind in LiveFieldKind.entries) assertEquals(kind, focus(""","kind":"${kind.wire}"""").kind)
        assertEquals("numeric" to "go", focus(""","mode":"Numeric","enter":"GO"""").let { it.mode to it.enter })
        for (bad in listOf("\"<b>\"", "\"a b\"", "\"numeric1\"", "42", "\"\"", "\"abcdefghijklmnopq\"", "\"${Char(0x212A)}ey\"")) {
            assertEquals(bad, "", focus(""","mode":$bad,"enter":$bad""").let { it.mode + it.enter })
        }
        assertEquals(LiveRect(0.75, 0.0, 0.25, 0.7), focus(""","x":0.75,"y":-0.5,"w":0.5,"h":0.7""").rect)
        for (bad in listOf(
            ""","x":0.1,"y":0.1,"w":0.2""", ""","x":0.1,"y":0.1,"w":0,"h":0.1""", ""","x":"0.1","y":0.1,"w":0.2,"h":0.1""",
            ""","x":1,"y":0.1,"w":0.2,"h":0.1""",
        )) {
            assertNull(bad, focus(bad).rect)
        }
    }

    @Test
    fun coordinatesStayInsideTheFrame() {
        assertEquals("""{"button":"left","phase":"up","t":"pointer","x":0,"y":1}""", LiveInput.Pointer(LiveInput.Phase.Up, -0.2, 1.7).json)
        assertEquals("""{"button":"left","phase":"up","t":"pointer","x":0,"y":0}""", LiveInput.Pointer(LiveInput.Phase.Up, Double.NaN, Double.POSITIVE_INFINITY).json)
        assertEquals(0.1235, LiveInput.unit(0.123456), 0.0)
    }

    /** The contract's 4 KiB of text, counted in UTF-8 bytes: more is never sent. */
    @Test
    fun textOverTheLimitIsNotSent() {
        assertNotNull(LiveInput.Text("a".repeat(LiveWire.MAX_TEXT_INPUT)).json)
        assertNull(LiveInput.Text("a".repeat(LiveWire.MAX_TEXT_INPUT + 1)).json)
        assertNull(LiveInput.Text("ж".repeat(LiveWire.MAX_TEXT_INPUT / 2 + 1)).json)
        assertNull(LiveInput.Text("").json)
    }

    /** A long text goes in pieces that all can be sent, also when JSON writes it longer than it is. */
    @Test
    fun aLongTextGoesInPiecesWithinTheLimits() {
        assertTrue(LiveInput.pieces("").isEmpty())
        assertEquals(listOf("4821"), LiveInput.pieces("4821"))
        for (text in listOf("ж".repeat(LiveWire.MAX_TEXT_INPUT) + "😀", "\"".repeat(5000), "\u0001".repeat(3000))) {
            val pieces = LiveInput.pieces(text)
            assertEquals(text, pieces.joinToString(""))
            assertTrue(pieces.size > 1)
            pieces.forEach { assertNotNull(LiveInput.Text(it).json) }
        }
    }

    // Messages of v1.22.0: `paste`, `navigate`, `reload`, `tap`, `notice`

    @Test
    fun pasteNavigateAndReloadAreTheContractsJson() {
        assertEquals("""{"part":1,"parts":1,"t":"paste","text":"Hi, 4pda!"}""", LiveInput.Paste("Hi, 4pda!", 1, 1).json)
        assertEquals("""{"t":"navigate","url":"4pda.to/forum/index.php?showtopic=1"}""", LiveInput.Navigate("4pda.to/forum/index.php?showtopic=1").json)
        assertEquals("""{"t":"reload"}""", LiveInput.Reload.json)
        assertEquals("""{"t":"take"}""", LiveInput.Take.json)
        assertNull(LiveInput.Paste("", 1, 1).json)
        assertNull(LiveInput.Paste("a", 2, 1).json)
        assertNull(LiveInput.Paste("a", 0, 1).json)
        assertNull(LiveInput.Paste("a".repeat(LiveWire.PASTE_PART_BYTES + 1), 1, 1).json)
        assertNull(LiveInput.Navigate("").json)
        assertNull("past the hub's 8 KiB", LiveInput.Navigate("x".repeat(LiveWire.MAX_TEXT)).json)
    }

    @Test
    fun aShortPasteIsOnePart() {
        val cut = LiveInput.pasteParts("Привіт")
        assertEquals(listOf(LiveInput.Paste("Привіт", 1, 1)), cut.parts)
        assertEquals(6 to 6, cut.sent to cut.total)
        assertTrue(LiveInput.pasteParts("").parts.isEmpty())
    }

    /** 20 000 characters go in parts of at most 6000 bytes, numbered in order, which together are the whole text. */
    @Test
    fun aLongPasteSplitsIntoPartsUnderTheHubsLimit() {
        val text = "З'їж ще цих м'яких французьких булок. ".repeat(600).take(LiveWire.PASTE_MAX)
        val cut = LiveInput.pasteParts(text)
        assertEquals(LiveWire.PASTE_MAX to LiveWire.PASTE_MAX, cut.sent to cut.total)
        assertTrue(cut.parts.size >= 6)
        cut.parts.forEachIndexed { i, part ->
            assertEquals(i + 1 to cut.parts.size, part.part to part.parts)
            assertTrue(part.text.encodeToByteArray().size <= LiveWire.PASTE_PART_BYTES)
            assertTrue(part.json!!.encodeToByteArray().size <= LiveWire.MAX_TEXT)
        }
        assertEquals(text, cut.parts.joinToString("") { it.text })
    }

    /** The 20 000 character cap, no character cut in two, and text that JSON writes longer still within 8 KiB a message. */
    @Test
    fun pastePartsKeepTheCapAndTheLimitWhateverTheText() {
        val long = LiveInput.pasteParts("ж".repeat(30_000))
        assertEquals(LiveWire.PASTE_MAX to 30_000, long.sent to long.total)
        for (text in listOf("\"\n".repeat(6000), "\u0001".repeat(9000), "🇺🇦".repeat(4000), "😀".repeat(21_000))) {
            val cut = LiveInput.pasteParts(text)
            cut.parts.forEach { part ->
                assertNotNull("a part that can be sent", part.json)
                assertFalse("no half of a pair", part.text.last().isHighSurrogate())
            }
            val points = minOf(text.codePointCount(0, text.length), LiveWire.PASTE_MAX)
            assertEquals(text.substring(0, text.offsetByCodePoints(0, points)), cut.parts.joinToString("") { it.text })
        }
    }

    /** The assistant's click, its point kept inside the frame; the person's own is never taken. */
    @Test
    fun theAgentsTapDecodes() {
        assertEquals(LiveMessage.Tap(0.42, 0.31), decode("""{"t":"tap","x":0.42,"y":0.31,"by":"agent"}"""))
        assertEquals(LiveMessage.Tap(1.0, 0.0), decode("""{"t":"tap","x":1.7,"y":-1,"by":"agent"}"""))
        for (bad in listOf(
            """{"t":"tap","x":0.42,"y":0.31,"by":"person"}""", """{"t":"tap","x":0.42,"y":0.31}""",
            """{"t":"tap","x":"0.4","y":0.31,"by":"agent"}""", """{"t":"tap","y":0.31,"by":"agent"}""",
        )) {
            assertNull(bad, decode(bad))
        }
    }

    @Test
    fun noticesDecodeAndUnknownCodesAreSkipped() {
        fun notice(fields: String) = decode("""{"t":"notice"$fields}""")
        assertEquals(LiveMessage.Notice(LiveNotice.AddressRefused), notice(""","code":"address_refused""""))
        assertEquals(LiveMessage.Notice(LiveNotice.NavigateFailed), notice(""","code":"navigate_failed""""))
        assertEquals(LiveMessage.Notice(LiveNotice.NothingFocused), notice(""","code":"nothing_focused""""))
        assertEquals(LiveMessage.Notice(LiveNotice.PasteDone), notice(""","code":"paste_done","n":12,"of":12"""))
        assertEquals(LiveMessage.Notice(LiveNotice.PastePartial(150, 3000)), notice(""","code":"paste_partial","n":150,"of":3000"""))
        for (bad in listOf(
            "", ""","code":"surprise"""", ""","code":"paste_partial","n":5""", ""","code":"paste_partial","n":5,"of":3""",
            ""","code":"paste_partial","n":1.5,"of":3""", ""","code":"paste_partial","n":1,"of":1e30""",
            ""","code":"paste_partial","n":-1,"of":3""",
        )) {
            assertNull(bad, notice(bad))
        }
    }

    /** What the person types or opens and what the page shows is in no message's text: a log line cannot hold it. */
    @Test
    fun nothingOfThePersonOrThePageIsPrinted() {
        val secret = "hunter2"
        val printed = listOf(
            LiveInput.Text(secret), LiveInput.Paste(secret, 1, 1), LiveInput.Navigate(secret), LiveMessage.Session(secret),
            LiveMessage.Meta(LiveMeta(LiveWire.DEFAULT_SIZE, secret, secret)), LiveEvent.Message(LiveMessage.Session(secret)),
            LiveText.address("https://$secret.example/"), LiveMessage.Frame(secret.encodeToByteArray()),
        )
        printed.forEach { assertFalse(it.javaClass.simpleName, secret in it.toString()) }
    }
}
