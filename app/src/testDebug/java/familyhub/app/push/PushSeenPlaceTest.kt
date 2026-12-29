package familyhub.app.push

import android.content.Context
import familyhub.hubkit.push.PushSeen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.time.Instant

/** Where the app keeps what it has seen: out of backups, as iOS keeps its lists on the device. */
@RunWith(RobolectricTestRunner::class)
class PushSeenPlaceTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    @Test
    fun theTapsListIsAFileThatIsNotBackedUp() {
        val now = Instant.ofEpochSecond(1_800_000_000)
        assertTrue(AppPushes.taps(context).seen.markFirst("key", now.plus(PushSeen.ALERT_WINDOW), now))
        assertEquals(listOf("taps-seen.json"), File(context.noBackupFilesDir, "push").list()!!.toList())
    }
}
