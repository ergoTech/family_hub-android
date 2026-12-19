package familyhub.app.model

import android.graphics.BitmapFactory
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateSetOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import familyhub.hubkit.icons.IconCache
import familyhub.hubkit.icons.ModuleIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The module icons of one hub: the list of hashes (`GET /api/account/icons`), then each PNG, checked and cached by HubKit
 * ([ModuleIcons], [IconCache]), read through the hub's call helper. One store per active hub, shared by every tab
 * ([of]) (`ModuleIconStore` of `fh:ios/FamilyHub/UI/Services/ModuleTile.swift`, family-hub v1.11.0).
 */
@Stable
class ModuleIconStore(private val hub: ActiveHub, private val cache: IconCache) {
    /** What a tile shows. */
    sealed interface Tile {
        /** The list of icons is loading: a plain tile. */
        data object Loading : Tile

        /** The module's icon. */
        data class Icon(val image: ImageBitmap) : Tile

        /** No icon, a refused one, or one that failed to load: blocks on the module's colour. */
        data object Fallback : Tile
    }

    /** Module id → icon hash; null until the list is read (or while it can't be). */
    var hashes: Map<String, String>? by mutableStateOf(null)
        private set

    private val images = mutableStateMapOf<String, ImageBitmap>()
    private val failed = mutableStateSetOf<String>()
    private val fetching = mutableSetOf<String>()
    private var listFailed by mutableStateOf(false)
    private var listRead = false
    private val listLock = Mutex()
    private val iconLock = Mutex()

    /** What the tile of module [id] shows now. */
    fun tile(id: String): Tile {
        val hashes = hashes ?: return if (listFailed) Tile.Fallback else Tile.Loading
        val hash = hashes[id]
        if (hash == null || hash in failed) return Tile.Fallback
        // The icon is on its way: the plain tile, so the blocks do not flash before it.
        return images[hash]?.let(Tile::Icon) ?: Tile.Loading
    }

    /**
     * Reads the list of icons once (again with [force], e.g. on a pull to refresh); tiles asking at the same time share
     * one read.
     */
    suspend fun loadList(force: Boolean = false) {
        listLock.withLock {
            if (listRead && !force) return
            try {
                val fresh = hub.call { it.moduleIcons() }.filterValues(IconCache::isHash)
                if (fresh != hashes) hashes = fresh
                listRead = true
                listFailed = false
            } catch (e: CancellationException) {
                if (e !is ActionDroppedException) throw e
            } catch (_: Exception) {
                if (hashes == null) listFailed = true
            }
        }
    }

    /** Fetches module [id]'s icon when the list names one that is not here yet. */
    suspend fun loadIcon(id: String) {
        val hash = hashes?.get(id) ?: return
        iconLock.withLock {
            if (hash in images || hash in failed || !fetching.add(hash)) return
        }
        try {
            val data = try {
                hub.call { api -> ModuleIcons(api, cache).icon(id, hash) }
            } catch (e: CancellationException) {
                if (e !is ActionDroppedException) throw e
                null
            } catch (_: Exception) {
                null
            }
            val image = data?.let { withContext(Dispatchers.Default) { BitmapFactory.decodeByteArray(it, 0, it.size) } }
            if (image != null) images[hash] = image.asImageBitmap() else failed += hash
        } finally {
            iconLock.withLock { fetching -= hash }
        }
    }

    companion object {
        private const val KEY = "module-icons"

        /** The store of [hub]: made once, with the hub, and kept across the screens. */
        fun of(hub: ActiveHub): ModuleIconStore = hub.kept(KEY) { ModuleIconStore(hub, hub.iconCache ?: IconCache(null)) }
    }
}
