package familyhub.app.model

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import familyhub.hubkit.android.KeystoreSessionStore
import familyhub.hubkit.android.KeystoreSnapshotStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/**
 * Where the live app keeps its snapshots: the counterpart of `snapshotsStayInTheAppsOwnContainerOutOfBackups`,
 * `filesAreNeverBackedUp` and `aFolderMadeEarlierIsExcludedFromBackupOnTheNextWrite`
 * (`fh:ios/FamilyHubTests/Snapshot/SnapshotLaunchTests.swift`, `SnapshotStoreTests.swift`, `SnapshotHardeningTests.swift`,
 * family-hub v1.11.0). On Android the folder is in `noBackupFilesDir`, which no backup or device transfer carries, in the
 * app's own storage; the files are sealed by a key of their own, not the sessions'.
 */
@RunWith(RobolectricTestRunner::class)
class SnapshotPlaceTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun theSnapshotsLiveInTheAppsNoBackupFolder() {
        val store = LiveAppEnvironment(context).snapshots
        assertEquals(File(context.noBackupFilesDir, KeystoreSnapshotStore.DIRECTORY), store.directory)
        assertNotEquals(KeystoreSessionStore.KEY_ALIAS, KeystoreSnapshotStore.KEY_ALIAS)
        // The fake hubs of the debug launch keep theirs apart.
        val fake = KeystoreSnapshotStore.of(context, "snapshots-fake", "fh.snapshot.fake.v1", "fh.snapshot.names.fake.v1")
        assertEquals(File(context.noBackupFilesDir, "snapshots-fake"), fake.directory)
    }
}
