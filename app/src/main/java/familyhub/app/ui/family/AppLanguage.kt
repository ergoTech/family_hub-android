package familyhub.app.ui.family

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import familyhub.app.R
import java.util.Locale
import org.xmlpull.v1.XmlPullParser

/**
 * The app's language (F1's «Language», `FamilyTab.languageName`). The system picks the language per app from Android 13
 * on (Settings → Apps → Family Hub → Language); before that there is no such screen, so the app lists its languages
 * itself and keeps the choice with AppCompat (`autoStoreLocales` in the manifest).
 */
object AppLanguage {
    /** The language of the unqualified `values` folder (`res/resources.properties`). */
    private const val DEFAULT_TAG = "en"

    /** The system has a per-app language screen (`Settings.ACTION_APP_LOCALE_SETTINGS`). */
    val systemChoosesLanguage: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    /** The language in its own name, first letter in capitals: «Українська». */
    fun name(locale: Locale): String =
        locale.getDisplayName(locale).replaceFirstChar { it.titlecase(locale) }

    /**
     * The language the app is shown in now: the first of the system's [locales] that one of the app's [tags] covers, else
     * the default language (`resources.properties`: English), as the resources resolve it. A system language the app has
     * no folder for (Russian, Czech) is never the answer: the texts are in another language.
     */
    fun resolve(tags: List<String>, locales: android.os.LocaleList): Locale {
        val own = tags.map(Locale::forLanguageTag)
        for (index in 0 until locales.size()) {
            own.firstOrNull { sameLanguage(locales[index], it) }?.let { return it }
        }
        return Locale.forLanguageTag(DEFAULT_TAG)
    }

    /** Two locales name the same language: `uk` and `uk-UA`, but not `zh-Hans` and `zh-Hant`. */
    fun sameLanguage(a: Locale, b: Locale): Boolean =
        a.language == b.language &&
            (a.script.isEmpty() || b.script.isEmpty() || a.script == b.script) &&
            (a.country.isEmpty() || b.country.isEmpty() || a.country == b.country)

    /**
     * Opens the system's language screen for this app; false when this device has none (Android 12 and older, and a
     * maker's build that left it out): the caller then shows the app's own list.
     */
    fun openSystemSettings(context: Context): Boolean {
        if (!systemChoosesLanguage) return false
        val intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return try {
            context.startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    /**
     * The languages of the app, as the `values-*` folders of the resources have them (the build writes them into
     * `locales_config.xml`: `generateLocaleConfig`), the default language included. The tags, `uk`, `pt-BR`,
     * `zh-Hans`, in the folders' order.
     */
    fun tags(context: Context): List<String> {
        val parser = context.resources.getXml(R.xml._generated_res_locale_config)
        val tags = mutableListOf<String>()
        parser.use {
            while (it.next() != XmlPullParser.END_DOCUMENT) {
                if (it.eventType == XmlPullParser.START_TAG && it.name == "locale") {
                    it.getAttributeValue("http://schemas.android.com/apk/res/android", "name")?.let(tags::add)
                }
            }
        }
        return tags
    }

    /** The language the person chose for the app, as a tag; null while it follows the system. */
    fun chosen(): String? = AppCompatDelegate.getApplicationLocales().takeIf { !it.isEmpty }?.toLanguageTags()

    /** Applies [tag] to the app at once (the activity is made again), or the system's language for null. */
    fun choose(tag: String?) {
        AppCompatDelegate.setApplicationLocales(
            if (tag == null) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(tag),
        )
    }
}
