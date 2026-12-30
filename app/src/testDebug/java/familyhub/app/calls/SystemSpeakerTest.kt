package familyhub.app.calls

import android.speech.tts.Voice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/** The voice a call is read with: one that works on the device wherever there is one. */
@RunWith(RobolectricTestRunner::class)
class SystemSpeakerTest {
    private fun voice(name: String, network: Boolean, language: String = "uk-UA", quality: Int = Voice.QUALITY_NORMAL) =
        Voice(name, Locale.forLanguageTag(language), quality, Voice.LATENCY_NORMAL, network, emptySet())

    private val network = voice("network", network = true, quality = Voice.QUALITY_VERY_HIGH)

    @Test
    fun aNetworkVoiceGivesWayToTheBestOneOnTheDevice() {
        val plain = voice("plain", network = false)
        val good = voice("good", network = false, quality = Voice.QUALITY_HIGH)
        val other = voice("other", network = false, language = "en-US", quality = Voice.QUALITY_VERY_HIGH)
        assertEquals(good, SystemSpeaker.offline(network, listOf(network, plain, good, other)))
    }

    @Test
    fun anotherRegionOnTheDeviceIsBetterThanTheNetwork() {
        val american = voice("american", network = true, language = "en-US")
        val british = voice("british", network = false, language = "en-GB", quality = Voice.QUALITY_VERY_HIGH)
        assertEquals(british, SystemSpeaker.offline(american, listOf(american, british)))
        val local = voice("local", network = false, language = "en-US", quality = Voice.QUALITY_LOW)
        assertEquals("the region first", local, SystemSpeaker.offline(american, listOf(american, british, local)))
    }

    @Test
    fun theEnginesOwnVoiceStaysOtherwise() {
        assertNull("it works on the device", SystemSpeaker.offline(voice("own", network = false), listOf(voice("b", network = false))))
        assertNull("no other of the language", SystemSpeaker.offline(network, listOf(network, voice("en", false, "en-US"))))
        assertNull("an engine that names none", SystemSpeaker.offline(null, emptyList()))
    }
}
