package familyhub.app.calls

import android.content.Context
import android.media.AudioAttributes
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.MissingResourceException

/**
 * What reads a call aloud once it is answered (`fh:docs/PUSH.md`, "Calls"): the system's speech ([SystemSpeaker]) in the
 * app, a stand-in in tests.
 */
interface CallSpeaker {
    /** The call is answered: gets the voice ready while the call's audio comes on. */
    fun prepare()

    /** Speaks [text] and returns when it is said. False when this device cannot say it. */
    suspend fun speak(text: String): Boolean

    /** Stops at once (the person ended the call). */
    fun stop()
}

/**
 * The language a call's text is read in: the one the text is written in, among the voices the device has; else the app's
 * own; else English. Ported from `SpeechLanguage` in `fh:ios/Shared/CallSpeaker.swift` (family-hub v1.23.0).
 */
object SpeechLanguage {
    val FALLBACK: Locale = Locale.US

    /**
     * @param written the text's language as the system guesses it; null when it cannot tell.
     * @param available the voices' languages.
     * @param preferred the person's own languages, first first: a region of theirs wins over another of the same language.
     * @param app the app's language, for a text whose language cannot be told or has no voice.
     */
    fun choose(written: Locale?, available: Collection<Locale>, preferred: List<Locale>, app: Locale): Locale =
        written?.let { pick(it, available, preferred) }
            ?: pick(app, available, preferred) ?: pick(FALLBACK, available, preferred) ?: FALLBACK

    /** A voice's language for [language]: one of the person's of that language if a voice has it, else the first voice of it. */
    private fun pick(language: Locale, available: Collection<Locale>, preferred: List<Locale>): Locale? {
        val voices = available.filter { same(it, language) }
        return preferred.filter { same(it, language) }
            .firstNotNullOfOrNull { tag -> voices.firstOrNull { it.country.equals(tag.country, ignoreCase = true) } }
            ?: voices.firstOrNull { it == FALLBACK }
            ?: voices.minByOrNull(Locale::toLanguageTag)
    }

    /** Whether both are one language, of whatever region. */
    fun same(one: Locale, other: Locale): Boolean = base(one) == base(other)

    /** The language alone, the same for "uk" and "ukr": some voices name theirs by three letters. */
    private fun base(locale: Locale): String = try {
        locale.isO3Language
    } catch (_: MissingResourceException) {
        locale.language
    }
}

/**
 * The system's speech, on the audio of the call Telecom carries. Called on the main thread. The engine is another app: it
 * is bound for one call only.
 *
 * @param appLanguage the app's own language, asked at each call.
 */
class SystemSpeaker(private val context: Context, private val appLanguage: () -> Locale) : CallSpeaker {
    private class Engine(context: Context) {
        val ready = CompletableDeferred<Boolean>()

        /** True once the text was said, false when it failed or was stopped. */
        val said = CompletableDeferred<Boolean>()
        val speech = TextToSpeech(context) { status -> ready.complete(status == TextToSpeech.SUCCESS) }
    }

    private var engine: Engine? = null

    override fun prepare() {
        stop()
        engine = Engine(context)
    }

    override suspend fun speak(text: String): Boolean {
        val engine = engine ?: return false
        try {
            if (withTimeoutOrNull(ENGINE_MS) { engine.ready.await() } != true) {
                Log.w(TAG, "no speech engine")
                return false
            }
            // The engine and the language model answer over Binder, from other processes.
            val started = withContext(Dispatchers.IO) { start(engine, text) }
            return started && withTimeoutOrNull(LONGEST_MS) { engine.said.await() } == true
        } finally {
            close(engine)
        }
    }

    override fun stop() {
        engine?.let(::close)
    }

    private fun close(engine: Engine) {
        if (this.engine === engine) this.engine = null
        engine.said.complete(false)
        engine.speech.stop()
        engine.speech.shutdown()
    }

    private fun start(engine: Engine, text: String): Boolean {
        val speech = engine.speech
        speech.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String) = Unit

            override fun onDone(utteranceId: String) {
                engine.said.complete(true)
            }

            @Deprecated("The engine calls it on old versions")
            override fun onError(utteranceId: String) {
                engine.said.complete(false)
            }

            override fun onError(utteranceId: String, errorCode: Int) {
                Log.w(TAG, "the speech failed: $errorCode")
                engine.said.complete(false)
            }

            override fun onStop(utteranceId: String, interrupted: Boolean) {
                engine.said.complete(false)
            }
        })
        speech.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        val locales = context.resources.configuration.locales
        val voices = voices(speech)
        val language = SpeechLanguage.choose(
            written = TextLanguages.of(context, text),
            available = voices.map(Voice::getLocale),
            preferred = List(locales.size(), locales::get),
            app = appLanguage(),
        )
        // An engine with no voice of the language reads with the one it has by itself, as well as it can.
        if (speech.setLanguage(language) < TextToSpeech.LANG_AVAILABLE) Log.w(TAG, "no voice of ${language.language}")
        offline(speech.voice, voices)?.let(speech::setVoice)
        return speech.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle(), UTTERANCE) == TextToSpeech.SUCCESS
    }

    /** The voices that are on the device; an engine may fail to list them. */
    private fun voices(speech: TextToSpeech): List<Voice> = try {
        speech.voices.orEmpty().filter { TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty() }
    } catch (_: RuntimeException) {
        emptyList()
    }

    companion object {
        /**
         * The voice to read with in place of [chosen], the engine's own for the language: one of that language, best of its
         * region, that works on the device, so that the text does not leave the phone and needs no network. Null when the
         * engine's own does, or there is none.
         */
        internal fun offline(chosen: Voice?, voices: List<Voice>): Voice? {
            if (chosen?.isNetworkConnectionRequired != true) return null
            return voices.filter { !it.isNetworkConnectionRequired && SpeechLanguage.same(it.locale, chosen.locale) }
                .maxWithOrNull(compareBy({ it.locale == chosen.locale }, Voice::getQuality))
        }

        private const val TAG = "CallSpeaker"
        private const val UTTERANCE = "call"

        /** How long the engine may take to start. */
        private const val ENGINE_MS = 8_000L

        /** An engine that died says nothing more; the longest text a push holds is read in less. */
        private const val LONGEST_MS = 5 * 60_000L
    }
}

/** The language a text is written in, by the system's own model, on the device. */
object TextLanguages {
    /** Null when the system cannot tell. Not on the main thread. */
    fun of(context: Context, text: String): Locale? {
        val classifier = context.getSystemService(TextClassificationManager::class.java).textClassifier
        val guess = try {
            classifier.detectLanguage(TextLanguage.Request.Builder(text).build())
        } catch (_: RuntimeException) {
            return null
        }
        if (guess.localeHypothesisCount == 0) return null
        val best = guess.getLocale(0)
        return Locale.forLanguageTag(best.toLanguageTag()).takeIf { it.language != "und" && guess.getConfidenceScore(best) >= SURE }
    }

    private const val SURE = 0.5f
}
