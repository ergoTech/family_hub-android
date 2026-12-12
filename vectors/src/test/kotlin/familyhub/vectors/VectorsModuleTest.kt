package familyhub.vectors

import familyhub.hubkit.HubKit
import org.junit.Assert.assertTrue
import org.junit.Test

class VectorsModuleTest {
    @Test
    fun seesHubkit() {
        assertTrue(HubKit.REFERENCE_VERSION.isNotEmpty())
    }
}
