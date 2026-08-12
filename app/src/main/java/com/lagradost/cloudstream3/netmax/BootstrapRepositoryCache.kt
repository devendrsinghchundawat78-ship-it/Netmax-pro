package com.lagradost.cloudstream3.netmax

import com.fasterxml.jackson.annotation.JsonProperty
import com.lagradost.cloudstream3.CloudStreamApp.Companion.getKey
import com.lagradost.cloudstream3.CloudStreamApp.Companion.setKey
import kotlinx.serialization.SerialName

/**
 * Thin wrapper over the existing SharedPreferences-backed JSON key/value
 * primitives (CloudStreamApp.setKey/getKey) used to persist:
 *
 *  1. The bootstrap sentinel list (so we don't re-register SortCode repos
 *     every launch) — see [markSortCodeBootstrapped]/[isSortCodeBootstrapped].
 *  2. A cold-start catalog cache so the Provider Store can render
 *     instantly before the network refreshes — see [loadCachedCatalog]/
 *     [saveCachedCatalog].
 *
 * This class does NOT modify DataStore.kt and does NOT touch any existing
 * Cloudstream key. It reads/writes only NetMax-owned keys prefixed with
 * `NETMAX_`.
 */
internal object BootstrapRepositoryCache {

    private const val SORTCODE_BOOTSTRAP_KEY = "NETMAX_SORTCODES_BOOTSTRAPPED_v1"
    private const val CATALOG_CACHE_KEY = "NETMAX_CATALOG_CACHE_v1"

    fun isSortCodeBootstrapped(id: String): Boolean {
        val done = getKey<List<String>>(SORTCODE_BOOTSTRAP_KEY, emptyList()) ?: emptyList()
        return id in done
    }

    fun markSortCodeBootstrapped(id: String) {
        val done = (getKey<List<String>>(SORTCODE_BOOTSTRAP_KEY, emptyList()) ?: emptyList()).toMutableList()
        if (id !in done) {
            done.add(id)
            setKey(SORTCODE_BOOTSTRAP_KEY, done)
        }
    }

    fun loadCachedCatalog(): CachedCatalog? {
        return try {
            getKey<CachedCatalog>(CATALOG_CACHE_KEY)
                ?.takeIf { it.version == NETMAX_CATALOG_CACHE_VERSION }
        } catch (_: Exception) {
            // Corrupted cache is never fatal.
            null
        }
    }

    fun saveCachedCatalog(catalog: CachedCatalog) {
        try {
            setKey(CATALOG_CACHE_KEY, catalog)
        } catch (_: Exception) {
            // Never fail startup because of a cache write.
        }
    }
}
