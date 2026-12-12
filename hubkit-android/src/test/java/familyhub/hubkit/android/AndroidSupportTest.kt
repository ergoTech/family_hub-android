package familyhub.hubkit.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AndroidSupportTest {
    @Test
    fun deviceKeysNeedApi31() {
        assertFalse(AndroidSupport.supportsDeviceKeys(sdk = 30))
        assertTrue(AndroidSupport.supportsDeviceKeys(sdk = 31))
    }
}
