package com.lagradost.cloudstream3.netmax

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * In-memory TTL cache for the Provider Catalog.
 *
 * This is intentionally simple and process-local — it mirrors the
 * pattern used by `PluginsViewModel.Companion.repositoryCache` in the
 * existing extensions UI.
 *
 * - Key:    repository URL (String)
 * - Value:  list of CachedPluginEntry parsed from that repo's plugin list
 *           metadata + the wall-clock time at which it was fetched.
 * - TTL:    entries are considered fresh for [TTL_MS] (5 minutes) after
 *           which callers are expected to re-fetch via RepositoryManager.
 *
 * Thread safety: guarded by a Mutex. Callers should not block long while
 * holding the mutex. On-disk cold-start cache lives separately in
 * [BootstrapRepositoryCache].
 */
internal class ProviderCatalogCache {

    private data class RepoEntries(
        val entries: List<CachedPluginEntry>,
        val fetchedAtMs: Long,
    )

    private val lock = Mutex()
    private val cache = mutableMapOf<String, RepoEntries>()
    private var fullCatalogFetchedAtMs: Long = 0L

    suspend fun getRepo(url: String): List<CachedPluginEntry>? = lock.withLock {
        cache[url]?.entries
    }

    suspend fun putRepo(url: String, entries: List<CachedPluginEntry>) {
        val now = System.currentTimeMillis()
        lock.withLock {
            cache[url] = RepoEntries(entries, now)
        }
    }

    suspend fun isFresh(url: String, ttlMs: Long): Boolean = lock.withLock {
        val fetched = cache[url]?.fetchedAtMs ?: return@withLock false
        System.currentTimeMillis() - fetched < ttlMs
    }

    suspend fun getAll(): List<CachedPluginEntry> = lock.withLock {
        cache.values.flatMap { it.entries }
    }

    suspend fun markDirty() {
        lock.withLock {
            // Emptying the cache is sufficient to force a refresh on the
            // next catalog read.
            cache.clear()
            fullCatalogFetchedAtMs = 0L
        }
    }
}
