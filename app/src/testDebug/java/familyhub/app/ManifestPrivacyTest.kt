package familyhub.app

import android.content.Context
import android.content.pm.PackageManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The parts of the Play answers about data (docs/RELEASE.md) that the merged manifest decides, where a library adds its
 * own components and permissions. It does not see what a library does in code: ML Kit still reports its calls to Google
 * Play services.
 */
@RunWith(RobolectricTestRunner::class)
class ManifestPrivacyTest {
    private val context: Context = RuntimeEnvironment.getApplication()

    /** The datatransport library (ML Kit, Firebase) finds where to send events in `backend:…` metadata of a service. */
    @Test
    fun noServiceNamesABackendForUsageEvents() {
        val services = context.packageManager
            .getPackageInfo(context.packageName, PackageManager.GET_SERVICES or PackageManager.GET_META_DATA)
            .services.orEmpty()
        val backends = services.flatMap { it.metaData?.keySet().orEmpty() }.filter { it.startsWith("backend:") }

        assertTrue("the manifest has the libraries' services", services.any { it.name.startsWith("com.google.") })
        assertEquals(emptyList<String>(), backends)
    }

    @Test
    fun theAppAsksForNoOtherPermissions() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)

        assertEquals(
            setOf(
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.CAMERA",
                "android.permission.INTERNET",
                "android.permission.USE_BIOMETRIC",
                "${context.packageName}.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            ),
            info.requestedPermissions.orEmpty().toSet(),
        )
    }
}
