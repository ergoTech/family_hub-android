package familyhub.hubkit.android

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import familyhub.hubkit.client.ClientIdentity

/** What `HubClient` takes from the device: the User-Agent's model and system, and whether there is a network. */
object AndroidClient {
    /**
     * The app's [ClientIdentity]: `FamilyHub/<appVersion> (<Build.MODEL>; Android <Build.VERSION.RELEASE>)`, cleaned
     * to the server's grammar by [ClientIdentity].
     */
    fun identity(
        appVersion: String,
        model: String? = Build.MODEL,
        release: String? = Build.VERSION.RELEASE,
    ): ClientIdentity = ClientIdentity(version = appVersion, model = model.orEmpty(), systemVersion = release.orEmpty())

    /**
     * Whether the device has a network that reaches the internet, asked when a request fails (the `isOnline` of
     * `HubClient` and `Discovery.fetch`): without one the failure is `offline` (the device), with one `unreachable`
     * (the hub). The counterpart of iOS's `URLError.notConnectedToInternet`.
     */
    fun isOnline(context: Context): () -> Boolean {
        val manager = context.applicationContext.getSystemService(ConnectivityManager::class.java)
        return {
            val network = manager?.activeNetwork
            network != null &&
                manager.getNetworkCapabilities(network)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        }
    }
}
