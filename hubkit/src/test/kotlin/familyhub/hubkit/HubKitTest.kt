package familyhub.hubkit

import org.junit.Assert.assertEquals
import org.junit.Test

class HubKitTest {
    @Test
    fun referenceVersionIsPinned() {
        assertEquals("1.11.0", HubKit.REFERENCE_VERSION)
    }
}
