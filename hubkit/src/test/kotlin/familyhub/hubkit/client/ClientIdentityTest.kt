package familyhub.hubkit.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The User-Agent grammar: `ClientIdentityTests` (`fh:ios/HubKit/Tests/HubKitTests/Client/HubClientTests.swift`,
 * family-hub v1.11.0) and the values `Build.MODEL` and `Build.VERSION.RELEASE` take on Android.
 */
class ClientIdentityTest {
    /**
     * The server's pattern, copied here on its own from `gk:auth/sessions.go:28-29` (mcp-gatekeeper v0.9.0) and
     * `gk:docs/NATIVE.md` "Kind and label", so a change of [ClientIdentity.SERVER_PATTERN] cannot pass unseen.
     */
    private val server = Regex(
        "^([A-Za-z0-9][A-Za-z0-9._-]{0,39})/([0-9A-Za-z.+-]{1,20}) " +
            "\\(([A-Za-z0-9][A-Za-z0-9 .,_-]{0,39}); ([A-Za-z0-9][A-Za-z0-9 .,_-]{0,39})\\)",
    )

    private val safe = ('A'..'Z') + ('a'..'z') + ('0'..'9') + listOf(' ', '.', ',', '_', '-')

    private fun matches(ua: String) = server.containsMatchIn(ua)

    @Test
    fun theCopyIsTheConstant() {
        assertEquals(server.pattern, ClientIdentity.SERVER_PATTERN)
    }

    @Test
    fun theFamilyHubUserAgent() {
        val id = ClientIdentity(version = "1.0.0", model = "Pixel 9", systemVersion = "16")
        assertEquals("FamilyHub/1.0.0 (Pixel 9; Android 16)", id.userAgent)
        assertTrue(matches(id.userAgent))
        assertEquals(
            "FamilyHub/1.0.0 (iPhone; iOS 26.1)",
            ClientIdentity(version = "1.0.0", model = "iPhone", system = "iOS", systemVersion = "26.1").userAgent,
        )
    }

    /** Twenty and more models a device may report: every one gives a User-Agent the server parses. */
    @Test
    fun everyBuildModelGivesAUserAgentTheServerParses() {
        val models = listOf(
            "Pixel 9 Pro",
            "SM-S928B",
            "Galaxy S24 Ultra",
            "2201117TG",
            "ONEPLUS A6013",
            "moto g(60)",
            "Redmi Note 8 Pro",
            "HUAWEI P30 Pro",
            "Nokia 7.2",
            "sdk_gphone64_arm64",
            "XQ-DQ54",
            "Mi 9 SE",
            "\u534E\u4E3A Mate 60",
            "\u0413\u0430\u043B\u0430\u043A\u0442\u0438\u043A\u0430",
            "Pixel\u202E9 Pro",
            "Pixel\u200B9",
            "Phone \uD83D\uDE00",
            "",
            "  -_.,Pixel; (X) /\\ ",
            "A".repeat(60),
            "Tab\tNew\r\nLine",
            "\u00E9",
            "Pixel%209",
        )
        val releases = listOf("16", "15", "14", "11", "8.1.0", "Baklava", "", "16 \u03B2")
        for (model in models) {
            for (release in releases) {
                val id = ClientIdentity(version = "0.1.0", model = model, systemVersion = release)
                val ua = id.userAgent
                assertTrue("$model / $release: $ua", matches(ua))
                assertTrue(ua, ua.all { it.code in 0x20..0x7E })
                for (part in listOf(id.model, id.system, id.systemVersion)) {
                    assertTrue(ua, part.length in 1..40 && part.all { it in safe } && part[0].isLetterOrDigit())
                }
                // The model the server shows is the cleaned model, whole.
                assertEquals(id.model, server.find(ua)!!.groupValues[3])
            }
        }
    }

    @Test
    fun aModelWithoutOneSafeLetterFallsBackToAndroid() {
        assertEquals("Android", ClientIdentity(version = "1", model = "\u0413\u0430", systemVersion = "16").model)
        assertEquals("Android", ClientIdentity(version = "1", model = "", systemVersion = "16").model)
        assertEquals("Android", ClientIdentity(version = "1", model = " - ", systemVersion = "16").model)
    }

    /** Swift's `anyValuesStillParse`. */
    @Test
    fun anyValuesStillParse() {
        listOf(
            Triple("1.0 (build 7)", "iPhone; 17,1", "26.1"),
            Triple("", "", ""),
            Triple("9".repeat(50), "m".repeat(60), "1".repeat(60)),
            Triple("2.0.0-beta+3", "iPhone 18 Pro (Max)", "27.0 (b)"),
            Triple("1.0", "\u0410\u0439\u0444\u043E\u043D", "26"),
        ).forEach { (version, model, system) ->
            val ua = ClientIdentity(version = version, model = model, systemVersion = system).userAgent
            assertTrue(ua, matches(ua))
            assertTrue(ua, ua.all { it.code in 0x20..0x7E })
        }
    }

    /** Swift's `theFreePartsUseOnlyTheSafeCharacters`. */
    @Test
    fun theFreePartsUseOnlyTheSafeCharacters() {
        listOf(
            "iPhone; 17,1", "iPhone 18 Pro (Max)", "\u0410\u0439\u0444\u043E\u043D", "iPhone\tPro\r\nX",
            "a/b\\c:d*e?f\"g<h>i|j", "iPhone \uD83D\uDE00", "\u00E9", "iPhone%20Pro", "iPad_(7th gen), 10.2-inch",
        ).forEach { value ->
            val id = ClientIdentity(version = "1.0.0", model = value, system = value, systemVersion = value)
            for (part in listOf(id.model, id.system, id.systemVersion)) {
                assertTrue(part, part.isNotEmpty() && part.length <= 40 && part.all { it in safe })
            }
            assertTrue(id.userAgent, matches(id.userAgent))
            val inside = id.userAgent.substringAfter('(').dropLast(1)
            assertTrue(id.userAgent, inside.all { it in safe || it == ';' })
        }
    }

    @Test
    fun aSafeValueIsKeptAsItIs() {
        val id = ClientIdentity(version = "1.0.0", model = "iPad, 7th gen_2", system = "iPadOS", systemVersion = "26.1-beta.2")
        assertEquals("FamilyHub/1.0.0 (iPad, 7th gen_2; iPadOS 26.1-beta.2)", id.userAgent)
    }

    @Test
    fun aBadProductIsCleaned() {
        val id = ClientIdentity(product = "-Family Hub!", version = "1", model = "iPad", systemVersion = "26")
        assertTrue(matches(id.userAgent))
        assertTrue(id.product[0].isLetterOrDigit())
        assertEquals("A-Family_Hub_", id.product)
    }

    /** Swift lets a free part start with a mark; the server does not. */
    @Test
    fun aFreePartStartsWithALetterOrDigit() {
        val id = ClientIdentity(version = "1", model = "-Pixel", system = ".Android", systemVersion = "_16")
        assertEquals("Pixel; Android 16", id.userAgent.substringAfter('(').dropLast(1))
        assertTrue(matches(id.userAgent))
    }
}
