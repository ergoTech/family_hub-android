package familyhub.hubkit.icons

import familyhub.hubkit.client.HubApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Collections

/**
 * The module icons of one hub, as the web's `ModuleTile` gets them: the list of hashes (`GET /api/account/icons`),
 * then each PNG by its versioned URL, checked and cached. A module without an icon, or whose icon fails the check,
 * gets null: the app draws the tile in [TilePalette.color]
 * (`ModuleIcons` in `fh:ios/HubKit/Sources/HubKit/Icons/ModuleIcons.swift`, family-hub v1.11.0).
 */
class ModuleIcons(private val api: HubApi, private val cache: IconCache) {
    private val refused: MutableSet<String> = Collections.synchronizedSet(HashSet())

    /** Module id → icon hash, for the modules with an icon the viewer sees; malformed hashes are left out. */
    suspend fun hashes(): Map<String, String> = api.moduleIcons().filterValues(IconCache::isHash)

    /**
     * The PNG of module [moduleId] whose hash is [hash]: from the cache, else fetched, checked against the hash and
     * [PngCheck], and cached. Null when the icon is refused (the app shows the colour tile); a refused hash is not
     * asked for again. Throws the fetch's `HubError` (offline, unreachable, not found), which the app also answers
     * with the colour tile.
     */
    suspend fun icon(moduleId: String, hash: String): ByteArray? {
        if (!IconCache.isHash(hash) || hash in refused) return null
        withContext(Dispatchers.IO) { cache.icon(hash) }?.let { return it }
        val data = api.moduleIcon(moduleId, hash)
        if (PngCheck.hash(data) != hash || !withContext(Dispatchers.IO) { cache.store(data) }) {
            refused += hash
            return null
        }
        return data
    }
}
