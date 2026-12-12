package familyhub.hubkit.android

import org.junit.Assert.assertEquals
import org.junit.Test

class AndroidClientTest {
    @Test
    fun theIdentityIsTheModelAndTheRelease() {
        assertEquals(
            "FamilyHub/0.1.0 (Pixel 9 Pro; Android 16)",
            AndroidClient.identity("0.1.0", model = "Pixel 9 Pro", release = "16").userAgent,
        )
    }

    /** `Build.MODEL` and `Build.VERSION.RELEASE` may be null on an odd build: the fallbacks stand in. */
    @Test
    fun aMissingValueFallsBack() {
        assertEquals("FamilyHub/0.1.0 (Android; Android 0)", AndroidClient.identity("0.1.0", model = null, release = null).userAgent)
    }
}
