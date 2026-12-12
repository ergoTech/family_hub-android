package familyhub.hubkit.android

import org.junit.Assert.assertEquals
import org.junit.Test

/** Which Android versions make the session key need an unlocked device. */
class KeystoreSessionKeyTest {
    @Test
    fun onlyAndroid11AndAndroid15AndLaterNeedAnUnlockedDevice() {
        val needs = (30..37).filter { KeystoreSessionKey.requiresUnlockedDevice(it) }
        assertEquals(listOf(30, 35, 36, 37), needs)
    }
}
