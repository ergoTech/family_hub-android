package familyhub.app.ui.tunnel

import android.content.Context
import android.os.Bundle
import android.os.Parcel
import android.os.Looper
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.printToString
import familyhub.app.ui.onboarding.QrCamera
import familyhub.fakehub.FakeHub
import org.robolectric.Shadows.shadowOf

/** A camera that sees what a test says ([feed]); it draws nothing. */
internal class FeedCamera(private val available: Boolean = true) : QrCamera {
    var feed: ((String) -> Unit)? = null

    override fun isAvailable(context: Context) = available

    @Composable
    override fun Preview(modifier: Modifier, onUnavailable: () -> Unit, onCode: (String) -> Unit) {
        SideEffect { feed = onCode }
        Box(modifier)
    }
}

/** What of [FakeHub.GOOD_TUNNEL_CONF] and [FakeHub.BAD_TUNNEL_CONF] must be nowhere: the keys, and the profile's own words. */
internal val PROFILE_SECRETS: List<String> =
    (FakeHub.GOOD_TUNNEL_CONF + "\n" + FakeHub.BAD_TUNNEL_CONF).lines()
        .filter { it.substringBefore('=').trim() in setOf("PrivateKey", "PresharedKey") }
        .map { it.substringAfter('=').trim() }.distinct() + listOf("PrivateKey", "[Interface]", "PostUp")

/** A good profile but for its AllowedIPs (line 10); its DNS (line 4) is only noted. */
internal val NARROW_TUNNEL_CONF: String = FakeHub.GOOD_TUNNEL_CONF.replace("0.0.0.0/0", "10.0.0.0/8")

/** Every byte the system would keep of this state, as text in both ways a parcel writes strings. */
internal fun Bundle.keptText(): String {
    val parcel = Parcel.obtain()
    try {
        parcel.writeBundle(this)
        val bytes = parcel.marshall()
        // A UTF-16 string starts at an even or an odd byte of the whole.
        return bytes.toString(Charsets.UTF_8) + bytes.toString(Charsets.UTF_16LE) + bytes.drop(1).toByteArray().toString(Charsets.UTF_16LE)
    } finally {
        parcel.recycle()
    }
}

/**
 * Runs the app until [condition] holds: files and icons are read off the main thread.
 *
 * It tells Compose of the changed state itself. On a device `GlobalSnapshotManager` does, through the process's one
 * `AndroidUiDispatcher`; Robolectric empties the main looper between tests, and a dispatch lost there leaves that
 * dispatcher waiting for the rest of the JVM. A [condition] that reads only a model would then never see a recomposition.
 */
internal fun ComposeTestRule.settleUntil(what: String, condition: () -> Boolean) {
    val end = System.currentTimeMillis() + 10_000
    while (System.currentTimeMillis() < end) {
        Snapshot.sendApplyNotifications()
        mainClock.advanceTimeByFrame()
        shadowOf(Looper.getMainLooper()).idle()
        if (condition()) return waitForIdle()
        Thread.sleep(10)
    }
    throw AssertionError("$what never came:\n" + onAllNodes(isRoot()).onFirst().printToString(maxDepth = 14))
}

internal fun ComposeTestRule.shows(tag: String): Boolean =
    onAllNodes(hasTestTag(tag)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

internal fun ComposeTestRule.showsText(text: String, substring: Boolean = false): Boolean =
    onAllNodes(hasText(text, substring = substring)).fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()
