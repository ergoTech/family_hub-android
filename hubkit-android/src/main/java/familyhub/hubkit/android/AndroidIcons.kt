package familyhub.hubkit.android

import android.content.Context
import familyhub.hubkit.icons.IconCache
import java.io.File

/**
 * Where module icons live on the device (`IconCache.defaultDirectory()` of `fh:ios/HubKit`, which is
 * `<Caches>/HubKit/icons`): a folder in the app's cache directory. The system may empty it when space runs short,
 * which costs only a download: every icon in it is checked against its hash and the PNG check before it is used.
 */
object AndroidIcons {
    /** `<cacheDir>/HubKit/icons`. */
    fun directory(cacheDir: File): File = File(File(cacheDir, "HubKit"), "icons")

    /** The icon cache of this app: on disk under [Context.getCacheDir], and in memory. */
    fun cache(context: Context, memoryLimit: Int = IconCache.DEFAULT_MEMORY_LIMIT): IconCache =
        IconCache(directory(context.applicationContext.cacheDir), memoryLimit)
}
