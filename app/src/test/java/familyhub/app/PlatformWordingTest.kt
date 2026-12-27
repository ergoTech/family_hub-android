package familyhub.app

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * No string of the app names an iOS thing (the iPhone, Face ID, Safari, the App Store, iOS's name of the Settings
 * app...), in any language and in its localized forms: the Android wording comes from `tools/android-wording.json`
 * (and `strings_android.xml`). The keys left alone on purpose are [exceptions] and [otherDevice], each with its reason.
 */
class PlatformWordingTest {
    /**
     * Keys that keep their iOS words because they do not show on Android. None of them may be used by the app's
     * code: that is checked below.
     */
    private val exceptions = mapOf(
        "ios_attest_failed_text" to "Apple's App Attest service; Android's attestation (blocker B3) has no such service",
        "push_watch_off" to "Apple Watch: there is no Wear OS app (PLAN D3)",
        "push_watch_on" to "Apple Watch: there is no Wear OS app (PLAN D3)",
        "login_subtitle_faceid" to "iOS picks it by biometry type; Android shows login_subtitle_passkey",
        "login_subtitle_touchid" to "iOS picks it by biometry type; Android shows login_subtitle_passkey",
        "onboarding_passkey_title_faceid" to "iOS picks it by biometry type; Android shows onboarding_passkey_title_passkey",
        "onboarding_passkey_title_touchid" to "iOS picks it by biometry type; Android shows onboarding_passkey_title_passkey",
        "confirm_done_rules" to MINT,
        "confirm_mint_header" to MINT,
        "confirm_mint_made" to MINT,
        "ios_onboarding_passkey_text_app" to "the iCloud Keychain; Android shows android_passkey_text_app",
    )

    /** Keys the app does show that name the person's other device, a real iPhone, on purpose. */
    private val otherDevice = mapOf(
        "android_confirm_on_iphone" to "only an iPhone holds the key that approves a `requires: device` confirmation (blocker B2)",
        "android_form_iphone_title" to "a form with a field sealed to the device is filled on an iPhone (blocker B2)",
        "android_form_iphone_text" to "a form with a field sealed to the device is filled on an iPhone (blocker B2)",
    )

    /** iOS words in every language: the names stay Latin in all of them, and `iPhon` also matches Polish "iPhonie". */
    private val everywhere = Regex(
        """iPhon|iPad|Face ?ID|Touch ?ID|Safari|iCloud|Apple|App Store|\biOS\b|macOS|watchOS|VoiceOver|AirDrop|Secure Enclave""",
    )

    /**
     * Localized forms. iOS writes Face ID and Touch ID as 面容ID and 触控ID in Simplified Chinese. iOS's Settings app is
     * «Réglages» in French, «Ajustes» in Brazilian Portuguese and «Параметри» in Ukrainian, while Android's is
     * «Paramètres», «Configurações» and «Налаштування»; the same words in lower case or opening a text are the common
     * noun («Réglages enregistrés»), so only a capitalised one inside a sentence or after an opening quote counts. Spanish «Ajustes» is
     * Android's name too. iOS's Passwords app is checked in English alone: an override of the English text needs every
     * language's.
     */
    private val localized = mapOf(
        "values" to Regex("""(?<=\S[\s\u00A0\u202F])Passwords\b"""),
        "values-b+zh+Hans" to Regex("面容|触控|钥匙串|苹果"),
        "values-b+zh+Hant" to Regex("面容|觸控|鑰匙圈|蘋果"),
        "values-ar" to Regex("آيفون|آي فون|سفاري|آبل|أبل|آي كلاود"),
        "values-fr" to Regex("""(?:(?<=\S[\s\u00A0\u202F])|(?<=[«“„"(]))Réglages"""),
        "values-pt-rBR" to Regex("""(?:(?<=\S[\s\u00A0\u202F])|(?<=[«“„"(]))Ajustes"""),
        "values-uk" to Regex("""(?:(?<=\S[\s\u00A0\u202F])|(?<=[«“„"(]))Параметр"""),
    )

    /**
     * Apple's word for a passkey in the languages where Google's differs: the app names a passkey as Android's
     * Credential Manager does (AOSP `frameworks/base/packages/CredentialManager/res`, «passkey» and «passkeys»).
     * Polish is checked the other way round, in [everyPolishPasskeyIsAKluczDostepu]: Apple's word there is the bare
     * «klucz», which other keys use too.
     */
    private val applePasskey = mapOf(
        "values-uk" to Regex("""ключ\p{L}*\s+допуску""", RegexOption.IGNORE_CASE),
        "values-nl" to Regex("""passkeys?""", RegexOption.IGNORE_CASE),
        "values-pt-rBR" to Regex("""chaves?\p{Pd}senha""", RegexOption.IGNORE_CASE),
        "values-b+zh+Hant" to Regex("通行密鑰"),
    )

    /**
     * The hub website's own name of its passkeys page (mcp-gatekeeper v0.11.0, `ui/src/i18n/<language>.json`,
     * `passkeys.title`). A path on the website, «Family → <name>», keeps it, so that the person finds the page.
     */
    private val websitePasskeys = mapOf(
        "values" to "Passkeys",
        "values-uk" to "Ключі допуску",
        "values-nl" to "Passkeys",
        "values-pl" to "Klucze",
        "values-pt-rBR" to """Chaves\p{Pd}senha""",
        "values-b+zh+Hant" to "通行密鑰",
    ).mapValues { (_, name) -> Regex("""→ ?[「“‘«„]?$name""") }

    /** A text without the website paths of its folder. */
    private fun outsideWebsitePaths(folder: String, text: String): String =
        unescape(text).let { plain -> websitePasskeys[folder]?.replace(plain, "→") ?: plain }

    /** Apple's passkey words in one text of a `values*` folder. */
    private fun applePasskeyWords(folder: String, text: String): List<String> =
        applePasskey[folder]?.findAll(outsideWebsitePaths(folder, text))?.map { it.value }?.toList().orEmpty()

    private val resources = File("src/main/res")

    /** The iOS words in one text of a `values*` folder. */
    private fun iosWords(folder: String, text: String): List<String> {
        val plain = unescape(text)
        return (everywhere.findAll(plain) + localized[folder]?.findAll(plain).orEmpty()).map { it.value }.toList()
    }

    /** The resource escapes the generator writes (`\'`, `\u00a0`, `\n`), so a word after a no-break space counts. */
    private fun unescape(text: String): String =
        Regex("""\\u([0-9a-fA-F]{4})|\\(.)""").replace(text) { match ->
            match.groupValues[1].takeIf { it.isNotEmpty() }?.toInt(16)?.toChar()?.toString()
                ?: when (match.groupValues[2]) {
                    "n" -> "\n"
                    "t" -> "\t"
                    else -> match.groupValues[2]
                }
        }

    /** name → its texts (one, or one per plural form), from every XML file of a folder. */
    private fun texts(folder: File): Map<String, List<String>> {
        val texts = mutableMapOf<String, List<String>>()
        for (file in folder.listFiles { file -> file.extension == "xml" }.orEmpty()) {
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            for (element in root.elements().filter { it.tagName == "string" || it.tagName == "plurals" }) {
                val forms = if (element.tagName == "plurals") element.elements().map { it.textContent } else listOf(element.textContent)
                texts[element.getAttribute("name")] = forms
            }
        }
        return texts
    }

    private fun Element.elements(): List<Element> =
        (0 until childNodes.length).mapNotNull { childNodes.item(it) as? Element }

    private val folders: List<File>
        get() = resources.listFiles { folder -> folder.isDirectory && folder.name.startsWith("values") }.orEmpty()
            .filter { texts(it).isNotEmpty() }
            .sortedBy { it.name }

    @Test
    fun noStringNamesAnIosThing() {
        val found = folders.flatMap { folder ->
            texts(folder).filterKeys { it !in exceptions && it !in otherDevice }.flatMap { (name, forms) ->
                forms.flatMap { iosWords(folder.name, it) }.distinct().map { "${folder.name}: $name says «$it»" }
            }
        }
        assertTrue("${found.size} strings name an iOS thing:\n${found.joinToString("\n")}", found.isEmpty())
    }

    /**
     * The sample family's words (`demo_content.json` of each language): what is shown, not the English key. Only the Latin
     * names count here: the shopping list has real apples, «苹果».
     */
    @Test
    fun noWordOfTheDemoNamesAnIosThing() {
        val files = resources.listFiles { folder -> folder.isDirectory && folder.name.startsWith("raw") }.orEmpty()
            .flatMap { listOf(File(it, "demo_content.json"), File(it, "demo_browser.json")) }
            .filter { it.isFile }
            .sorted()
        assertEquals("both files for each language of the strings", 2 * folders.size, files.size)
        val found = files.flatMap { file ->
            Json.parseToJsonElement(file.readText()).jsonObject.values.map { it.jsonPrimitive.content }
                .filter { everywhere.containsMatchIn(it) }
                .map { "${file.parentFile.name}: $it" }
        }
        assertTrue("${found.size} words name an iOS thing:\n${found.joinToString("\n")}", found.isEmpty())
    }

    /** The words of the demo's browser, which this app writes itself, are all in every language but English. */
    @Test
    fun theDemosOwnWordsAreInEveryLanguage() {
        fun words(folder: String) =
            Json.parseToJsonElement(File(resources, "$folder/demo_browser.json").readText()).jsonObject.mapValues { it.value.jsonPrimitive.content }
        val raws = folders.map { it.name.replace("values", "raw") }.filter { it != "raw" }
        val keys = words("raw-uk").keys
        for (folder in raws) {
            val own = words(folder)
            assertEquals(folder, keys, own.keys)
            for ((english, shown) in own) {
                assertEquals("$folder: $english", english.contains("%@"), shown.contains("%@"))
                assertTrue("$folder: $english", shown.isNotBlank())
            }
        }
        assertTrue("English is the key itself", keys.containsAll(words("raw").keys))
    }

    @Test
    fun everyExceptionStillNamesAnIosThing() {
        val stale = (exceptions.keys + otherDevice.keys).filter { name ->
            folders.none { folder -> texts(folder)[name].orEmpty().any { iosWords(folder.name, it).isNotEmpty() } }
        }
        assertEquals("exceptions with nothing to except", emptyList<String>(), stale)
    }

    @Test
    fun noStringUsesApplesPasskeyWord() {
        val found = folders.flatMap { folder ->
            texts(folder).flatMap { (name, forms) ->
                forms.flatMap { applePasskeyWords(folder.name, it) }.distinct().map { "${folder.name}: $name says «$it»" }
            }
        }
        assertTrue("${found.size} strings use Apple's passkey word:\n${found.joinToString("\n")}", found.isEmpty())
    }

    /** Every Polish string whose English names a passkey, outside a website path, says «klucz dostępu». */
    @Test
    fun everyPolishPasskeyIsAKluczDostepu() {
        val polish = texts(File(resources, "values-pl"))
        val kluczDostepu = Regex("""klucz\p{L}*\s+dostępu""", RegexOption.IGNORE_CASE)
        val passkey = Regex("passkey", RegexOption.IGNORE_CASE)
        val named = texts(File(resources, "values"))
            .filterValues { forms -> forms.any { passkey.containsMatchIn(outsideWebsitePaths("values", it)) } }.keys
        assertTrue("no English string names a passkey", named.isNotEmpty())
        val missing = named.filter { name -> polish[name].orEmpty().none { kluczDostepu.containsMatchIn(unescape(it)) } }
        assertEquals("Polish strings without «klucz dostępu»", emptyList<String>(), missing.sorted())
    }

    /**
     * The strings the app fills with a name in the language's own quotes (`quoted`, `ServicesFormat.quote`). A translation
     * with quotes of its own around that name showed them twice: «Сім’ю ««Коваленки»» створено».
     */
    private val quotedByTheApp = listOf(
        "admin_family_created", "admin_family_deleted", "admin_family_share_text", "admin_kept_wipe_text",
        "admin_kept_wipe_title", "admin_kept_wiped", "connect_revoke_confirm", "connect_site_revoke_confirm",
        "connect_site_revoked", "deploy_install_button", "deploy_job_installed", "deploy_job_installing",
        "deploy_job_updated", "deploy_job_updating", "deploy_update_button", "deploy_update_title",
        "ios_bundle_chatgpt_step2", "ios_bundle_duplicates", "ios_bundle_header", "ios_bundle_name_line",
        "job_done_deploy", "job_done_remove", "job_done_rollback", "job_done_start", "job_done_stop", "job_done_wipe",
        "job_title_deploy", "job_title_remove", "job_title_rollback", "job_title_start", "job_title_stop",
        "job_title_wipe", "module_failed_title", "module_remove_text", "module_removed", "module_rollback_confirm",
        "module_start_confirm", "module_stop_confirm", "secrets_text", "setup_reset_confirm", "setup_reset_done",
        "setup_signout_confirm", "setup_signout_done", "stepup_action_access", "stepup_action_bundle_add",
        "stepup_action_disable", "stepup_action_enable", "stepup_action_family_delete", "stepup_action_install",
        "stepup_action_remove", "stepup_action_reset", "stepup_action_rollback", "stepup_action_secrets",
        "stepup_action_setup", "stepup_action_signout", "stepup_action_start", "stepup_action_start_over",
        "stepup_action_stop", "stepup_action_unwatch", "stepup_action_update", "stepup_action_visibility",
        "stepup_action_watch", "stepup_action_wipe",
    )

    /** Marks between the quotes, such as no-break spaces and the direction marks of Arabic, do not hide them. */
    private val quotedPlaceholder =
        Regex("[«“”„‟\"「『‘‚'][\\s\\u00A0\\u202F\\u2066-\\u2069]*%(?:\\d\\$)?s[\\s\\u00A0\\u202F\\u2066-\\u2069]*[»“”\"」』’‘']")

    @Test
    fun noTranslationQuotesANameTheAppQuotes() {
        assertEquals("«%1\$s»", quotedPlaceholder.find("Сім’ю «%1\$s» створено.")?.value)
        val found = folders.filter { folder -> "admin_family_created" in texts(folder) }.flatMap { folder ->
            quotedByTheApp.mapNotNull { name ->
                val text = unescape(texts(folder).getValue(name).single())
                quotedPlaceholder.find(text)?.let { "${folder.name}: $name says $text" }
            }
        }
        assertTrue("${found.size} names would be in quotes twice:\n${found.joinToString("\n")}", found.isEmpty())
    }

    @Test
    fun thePasskeyCheckSeesApplesWord() {
        // Caught: every case and capital, and a page name inside the app.
        assertEquals(listOf("ключем допуску"), applePasskeyWords("values-uk", "Увійдіть ключем допуску."))
        assertEquals(listOf("Ключі допуску"), applePasskeyWords("values-uk", "де ви ввійшли: Ключі допуску → Підключити"))
        assertEquals(listOf("Passkeys"), applePasskeyWords("values-nl", "op de pagina ‘Passkeys’."))
        assertEquals(listOf("Chaves‑senha"), applePasskeyWords("values-pt-rBR", "Chaves‑senha"))
        assertEquals(listOf("chave-senha"), applePasskeyWords("values-pt-rBR", "uma chave-senha"))
        assertEquals(listOf("通行密鑰"), applePasskeyWords("values-b+zh+Hant", "新增通行密鑰"))
        // Not caught: Google's words, other keys, and a path on the hub's website.
        assertEquals(emptyList<String>(), applePasskeyWords("values-uk", "Додати ключ доступу. Ключ шифрування."))
        assertEquals(emptyList<String>(), applePasskeyWords("values-uk", "На вебсайті відкрийте Сім’я → Ключі допуску → Підключити"))
        assertEquals(emptyList<String>(), applePasskeyWords("values-pt-rBR", "Família → Chaves‑senha → Conectar"))
        assertEquals(emptyList<String>(), applePasskeyWords("values-b+zh+Hant", "「家庭」→「通行密鑰」→「連接裝置」"))
        assertEquals(emptyList<String>(), applePasskeyWords("values-de", "Passkey hinzufügen"))
    }

    /** `R.string.<name>` in code or `@string/<name>` in XML; the boundary sits after the dot, not before the `@`. */
    private fun reference(name: String) = Regex("""(?:\bR\.string\.|@string/)$name\b""")

    @Test
    fun theReferenceCheckSeesCodeAndXml() {
        assertTrue(reference("push_watch_on").containsMatchIn("stringResource(R.string.push_watch_on)"))
        assertTrue(reference("push_watch_on").containsMatchIn("android:label=\"@string/push_watch_on\""))
        assertTrue(!reference("push_watch_on").containsMatchIn("R.string.push_watch_on_footer"))
    }

    @Test
    fun theAppUsesNoException() {
        val sources = listOf(File("src"), File("../hubkit-android/src"), File("../fakehub/src"))
            .flatMap { root -> root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "xml") }.toList() }
            .filterNot { it.path.contains("${File.separator}res${File.separator}values") || it.name == "PlatformWordingTest.kt" }
        assertTrue("no sources found", sources.isNotEmpty())
        val used = sources.flatMap { file ->
            val text = file.readText()
            exceptions.keys.filter { reference(it).containsMatchIn(text) }.map { "$it in ${file.path}" }
        }
        assertEquals("iOS-only strings used by the app", emptyList<String>(), used)
    }

    @Test
    fun theCheckSeesLocalizedForms() {
        // Caught: inflected, transliterated and iOS's own names, also behind a typed no-break space.
        assertEquals(listOf("iPhon"), iosWords("values-pl", "Nastąpi wylogowanie na tym iPhonie."))
        assertEquals(listOf("面容", "触控"), iosWords("values-b+zh+Hans", "只需 面容ID 或触控ID。"))
        assertEquals(listOf("Réglages"), iosWords("values-fr", "activez-les dans Réglages."))
        assertEquals(listOf("Réglages"), iosWords("values-fr", "Ouvrir les\\u00a0Réglages"))
        assertEquals(listOf("Ajustes"), iosWords("values-pt-rBR", "ative-as nos Ajustes."))
        assertEquals(listOf("Параметр"), iosWords("values-uk", "увімкніть їх у Параметрах."))
        assertEquals(listOf("Face ID"), iosWords("values-ar", "فقط Face ID"))
        assertEquals(listOf("Ajustes"), iosWords("values-pt-rBR", "Abra “Ajustes”."))
        assertEquals(listOf("Passwords"), iosWords("values", "Enter or pick from Passwords"))
        // Not caught: the common noun, Android's own names, and words that only look alike.
        assertEquals(emptyList<String>(), iosWords("values-fr", "Réglages enregistrés"))
        assertEquals(emptyList<String>(), iosWords("values-pt-rBR", "Ajustes do Telegram salvos"))
        assertEquals(emptyList<String>(), iosWords("values-es", "Permite la cámara en Ajustes."))
        assertEquals(emptyList<String>(), iosWords("values-uk", "Відкрити Налаштування"))
        assertEquals(emptyList<String>(), iosWords("values", "Update Family Hub in Google Play. Watched modules."))
        assertEquals(emptyList<String>(), iosWords("values", "Passwords are stored only on a real phone."))
    }

    private companion object {
        const val MINT = "a password the phone makes for a site: no such confirmation here yet (T8.4), which gives it Android's words"
    }
}
