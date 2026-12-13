package familyhub.app.model

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetwork

/** `liveNetworkMonitor`: the system's default-network callback becomes the monitor's flag. */
@RunWith(RobolectricTestRunner::class)
class LiveNetworkMonitorTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val shadow = shadowOf(manager)

    /** A network with its own id: `Network`s are equal when their ids are. */
    private fun network(id: Int): Network = ShadowNetwork.newInstance(id)

    private fun callback(): ConnectivityManager.NetworkCallback = shadow.networkCallbacks.single()

    private fun capabilities(internet: Boolean): NetworkCapabilities = NetworkCapabilities::class.java
        .getDeclaredConstructor().also { it.isAccessible = true }.newInstance().also {
            if (internet) shadowOf(it).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        }

    @Test
    fun followsTheDefaultNetworkAndStopsListeningOnStop() {
        val monitor = liveNetworkMonitor(context)
        val callback = callback()
        val wifi = network(1)

        callback.onAvailable(wifi)
        assertTrue(monitor.isOnline)

        callback.onLost(wifi)
        assertFalse(monitor.isOnline)

        monitor.stop()
        assertTrue(shadow.networkCallbacks.isEmpty())
    }

    @Test
    fun theLossOfAnOldNetworkAfterASwitchSaysNothing() {
        val monitor = liveNetworkMonitor(context)
        val callback = callback()
        val wifi = network(1)
        val cell = network(2)

        callback.onAvailable(wifi)
        callback.onAvailable(cell)
        callback.onLost(wifi)

        assertTrue("the default network is the cellular one now", monitor.isOnline)
        callback.onLost(cell)
        assertFalse(monitor.isOnline)
        monitor.stop()
    }

    @Test
    fun aNetworkWithoutTheInternetCapabilityIsNotOnline() {
        val monitor = liveNetworkMonitor(context)
        val callback = callback()
        val wifi = network(1)

        callback.onAvailable(wifi)
        callback.onCapabilitiesChanged(wifi, capabilities(internet = false))
        assertFalse(monitor.isOnline)
        callback.onCapabilitiesChanged(wifi, capabilities(internet = true))
        assertTrue(monitor.isOnline)
        monitor.stop()
    }
}
