package familyhub.app.model

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper

/**
 * The monitor of the real device (`NetworkMonitor.live()` on iOS): online while the system's default network reaches
 * the internet, the same test as [familyhub.hubkit.android.AndroidClient.isOnline]. Its callback runs on the main
 * thread. Call [NetworkMonitor.stop] when the app's state goes away.
 */
fun liveNetworkMonitor(context: Context): NetworkMonitor {
    val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        ?: return NetworkMonitor()
    val start = manager.activeNetwork?.let { manager.getNetworkCapabilities(it)?.reaches() } ?: false
    lateinit var monitor: NetworkMonitor
    val callback = object : ConnectivityManager.NetworkCallback() {
        /** The default network now; a loss of another one (the old one, after a switch) says nothing. */
        private var current: Network? = null

        override fun onAvailable(network: Network) {
            current = network
            monitor.set(true)
        }

        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (network == current) monitor.set(capabilities.reaches())
        }

        override fun onLost(network: Network) {
            if (network != current) return
            current = null
            monitor.set(false)
        }
    }
    monitor = NetworkMonitor(initiallyOnline = start, onStop = { manager.unregisterNetworkCallback(callback) })
    try {
        manager.registerDefaultNetworkCallback(callback, Handler(Looper.getMainLooper()))
    } catch (_: RuntimeException) {
        // No permission or too many callbacks: the flag stays where it began, and failed calls still say offline.
        return NetworkMonitor(initiallyOnline = start)
    }
    return monitor
}

private fun NetworkCapabilities.reaches(): Boolean = hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
