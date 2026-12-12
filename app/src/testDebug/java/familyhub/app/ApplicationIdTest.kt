package familyhub.app

import org.junit.Assert.assertTrue
import org.junit.Test

class ApplicationIdTest {
    @Test
    fun debugBuildHasDebugSuffix() {
        assertTrue(BuildConfig.APPLICATION_ID.endsWith(".debug"))
    }
}
