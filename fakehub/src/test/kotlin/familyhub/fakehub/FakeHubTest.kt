package familyhub.fakehub

import familyhub.hubkit.HubKit
import org.junit.Assert.assertEquals
import org.junit.Test

class FakeHubTest {
    @Test
    fun reportsTheReferenceVersion() {
        assertEquals(HubKit.REFERENCE_VERSION, FakeHub().version)
    }
}
