package familyhub.app

import android.content.Context
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The parts of the Play answers about data (docs/RELEASE.md) that the merged manifest decides, where a library adds its
 * own components and permissions. It does not see what a library does in code.
 */
@RunWith(RobolectricTestRunner::class)
class ManifestPrivacyTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    /** The datatransport library (Firebase Messaging) finds where to send events in `backend:…` metadata of a service. */
    @Test
    fun noServiceNamesABackendForUsageEvents() {
        val services = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_SERVICES or PackageManager.GET_META_DATA)
            .services.orEmpty()
        val backends = services.flatMap { it.metaData?.keySet().orEmpty() }.filter { it.startsWith("backend:") }

        assertTrue("the manifest has the libraries' services", services.any { it.name.startsWith("com.google.") })
        assertEquals(emptyList<String>(), backends)
    }

    /** Firebase Messaging: no analytics, no delivery metrics, and no token before a hub takes one. */
    @Test
    fun firebaseCollectsNothing() {
        val app = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        val switches = listOf(
            "firebase_analytics_collection_enabled", "delivery_metrics_exported_to_big_query_enabled",
            "firebase_messaging_auto_init_enabled",
        )
        for (name in switches) {
            assertTrue(name, app.metaData.containsKey(name))
            assertFalse(name, app.metaData.getBoolean(name, true))
        }
    }

    @Test
    fun theAppAsksForNoOtherPermissions() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)

        assertEquals(
            setOf(
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.CAMERA",
                // A call: its service, Telecom's side of it and its screen over the locked one.
                "android.permission.FOREGROUND_SERVICE",
                "android.permission.FOREGROUND_SERVICE_PHONE_CALL",
                "android.permission.INTERNET",
                "android.permission.MANAGE_OWN_CALLS",
                "android.permission.POST_NOTIFICATIONS",
                "android.permission.USE_BIOMETRIC",
                "android.permission.USE_FULL_SCREEN_INTENT",
                // Firebase Messaging's: it takes a push from Google Play services and stays awake while it does. A call's service too, until
                // the call is over.
                "android.permission.WAKE_LOCK",
                "com.google.android.c2dm.permission.RECEIVE",
                "${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            ),
            info.requestedPermissions.orEmpty().toSet(),
        )
    }
}
