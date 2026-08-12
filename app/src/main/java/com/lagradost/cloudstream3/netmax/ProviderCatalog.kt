package com.lagradost.cloudstream3.netmax

import android.content.Context
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.TvType
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.plugins.PluginManager.getPluginPath
import com.lagradost.cloudstream3.plugins.PluginManager.getPluginsLocal
import com.lagradost.cloudstream3.plugins.PluginManager.getPluginsOnline
import com.lagradost.cloudstream3.plugins.RepositoryManager
import com.lagradost.cloudstream3.plugins.RepositoryManager.PREBUILT_REPOSITORIES
import java.io.File

/**
 * Read-only presentation/index layer that sits on top of the existing
 * repository/plugin system.
 *
 * ProviderCatalog does NOT:
 *  - implement its own repository resolver
 *  - download or install plugins
 *  - fabricate provider metadata before install
 *  - modify DataStore, RepositoryManager or PluginManager
 *
 * It only reads from the existing public APIs:
 *  - RepositoryManager.getRepositories() / PREBUILT_REPOSITORIES
 *  - RepositoryManager.getRepoPlugins(...)
 *  - PluginManager.getPluginsOnline() / getPluginsLocal() / getPluginPath(...)
 *  - APIHolder.allProviders (post-install runtime enrichment)
 *
 * Results are cached in-memory (TTL 5 min) and optionally on-disk (cold
 * start) via [BootstrapRepositoryCache] using NetMax-namespaced keys.
 */
object ProviderCatalog {

    private const val TTL_MS = 5L * 60L * 1000L // 5 minutes, matches existing HTTP cache
    private val memCache = ProviderCatalogCache()
    private val builtInSortCodeUrls: Set<String> by lazy {
        // We compare against the resolved URLs that NetMaxRepositoryBootstrap
        // registered at startup (only URLs are actually persisted in
        // RepositoryManager). Since shortcodes resolve on a background
        // thread and we do not want to block the catalog, we instead
        // mark all repos that came from a shortcode by their URL in
        // BootstrapRepositoryCache if/when that is exposed; for now
        // leave the set empty — this flag is purely decorative.
        emptySet()
    }

    /** Mark in-memory cache dirty — called after install/uninstall. */
    suspend fun refreshPackage(key: PluginPackageKey? = null) {
        // For simplicity we invalidate the entire cache; catalog loads
        // are cheap (cached HTTP responses) and install/uninstall are
        // rare events.
        memCache.markDirty()
    }

    /**
     * Load the catalog.
     *
     * @param context  application context used for file-path lookups.
     * @param force    if true, bypass in-memory TTL and refetch.
     * @return        list of [ProviderCatalogItem] in display order.
     */
    suspend fun loadCatalog(
        context: Context,
        force: Boolean = false,
    ): List<ProviderCatalogItem> {
        val appCtx = context.applicationContext
        val repos = (RepositoryManager.getRepositories().toList() + PREBUILT_REPOSITORIES.toList())
            .distinctBy { it.url }

        val result = ArrayList<ProviderCatalogItem>(repos.size * 8)

        for (repo in repos) {
            try {
                val entries: List<CachedPluginEntry> = if (!force && memCache.isFresh(repo.url, TTL_MS)) {
                    memCache.getRepo(repo.url) ?: fetchRepo(repo)
                } else {
                    fetchRepo(repo)
                }

                for (e in entries) {
                    val key = PluginPackageKey(e.repositoryUrl, e.internalName)
                    result += buildItem(appCtx, e, key, repo.name)
                }
            } catch (t: Throwable) {
                // One bad repo must never break the catalog.
                logError(t)
            }
        }

        // Also surface locally side-loaded plugins (not attached to a repo)
        try {
            val locals = getPluginsLocal()
            for (local in locals) {
                val sitePlugin = local.toSitePlugin()
                val key = PluginPackageKey(
                    repositoryUrl = "local://${local.filePath}",
                    internalName = local.internalName,
                )
                val file = File(local.filePath)
                val runtime = runtimeProvidersFor(file.absolutePath)
                val installed = PackageInstallState.Installed(
                    filePath = local.filePath,
                    installedVersion = local.version,
                    isOutdated = false,
                    isDisabled = false,
                    runtimeProviders = runtime,
                )
                val item = ProviderCatalogItem(
                    key = key,
                    displayName = sitePlugin.name,
                    iconUrl = sitePlugin.iconUrl,
                    description = sitePlugin.description,
                    authors = sitePlugin.authors,
                    languageTag = sitePlugin.language,
                    tvTypes = sitePlugin.tvTypes,
                    fileSizeBytes = sitePlugin.fileSize,
                    repositoryName = "Local",
                    remoteVersion = local.version,
                    remotePluginUrl = local.filePath,
                    remoteFileHash = null,
                    installState = installed,
                    isNsfw = sitePlugin.tvTypes?.contains(TvType.NSFW.name) == true,
                    isSortCodeProvided = false,
                )
                result += item
            }
        } catch (t: Throwable) {
            logError(t)
        }

        return result.sortedWith(
            compareBy<ProviderCatalogItem> {
                when (it.installState) {
                    is PackageInstallState.Installed -> 0
                    PackageInstallState.NotInstalled -> 1
                }
            }.thenBy { it.displayName.lowercase() }
        )
    }

    private suspend fun fetchRepo(repo: com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData): List<CachedPluginEntry> {
        val now = System.currentTimeMillis()
        val wrappers = try {
            RepositoryManager.getRepoPlugins(repo) ?: emptyList()
        } catch (t: Throwable) {
            logError(t)
            // On failure, fall back to stale cache if any; then disk cache.
            memCache.getRepo(repo.url)?.let { return it }
            return BootstrappedDiskForRepo(repo.url) ?: emptyList()
        }

        val entries = wrappers.map { w ->
            val p = w.plugin
            CachedPluginEntry(
                repositoryUrl = w.repositoryData.url,
                internalName = p.internalName,
                displayName = p.name,
                iconUrl = p.iconUrl,
                description = p.description,
                authors = p.authors,
                languageTag = p.language,
                tvTypes = p.tvTypes,
                fileSizeBytes = p.fileSize,
                repositoryName = w.repositoryData.name,
                remoteVersion = p.version,
                remotePluginUrl = p.url,
                remoteFileHash = p.fileHash,
                isNsfw = p.tvTypes?.contains(TvType.NSFW.name) == true,
                fetchedAtMs = now,
            )
        }

        memCache.putRepo(repo.url, entries)
        // Opportunistically persist to disk in the background.
        persistDiskCache()
        return entries
    }

    private suspend fun BootstrappedDiskForRepo(repoUrl: String): List<CachedPluginEntry>? {
        val disk = BootstrapRepositoryCache.loadCachedCatalog() ?: return null
        return disk.entries.filter { it.repositoryUrl == repoUrl }
    }

    private suspend fun persistDiskCache() {
        try {
            val all = memCache.getAll()
            val catalog = CachedCatalog(
                version = NETMAX_CATALOG_CACHE_VERSION,
                entries = all,
                fetchedAtMs = System.currentTimeMillis(),
            )
            BootstrapRepositoryCache.saveCachedCatalog(catalog)
        } catch (_: Throwable) {
            // Never fail startup because of disk cache.
        }
    }

    private fun buildItem(
        context: Context,
        entry: CachedPluginEntry,
        key: PluginPackageKey,
        fallbackRepoName: String,
    ): ProviderCatalogItem {
        // Determine install state from disk + runtime API registry.
        val file = getPluginPath(context, key.internalName, key.repositoryUrl)
        val onlinePlugin = getPluginsOnline().firstOrNull {
            it.internalName == key.internalName && file.absolutePath == it.filePath
        }
        return if (file.exists() && onlinePlugin != null) {
            val runtime = runtimeProvidersFor(file.absolutePath)
            // Treat "version not set" (placeholder from fresh download) as not
            // outdated; PluginManager will rewrite the version after the plugin
            // is actually loaded. Never fabricate version comparisons with
            // Int.MIN_VALUE.
            val isOutdated = onlinePlugin.version > 0 &&
                entry.remoteVersion > 0 &&
                onlinePlugin.version < entry.remoteVersion
            val isDisabled = false
            ProviderCatalogItem(
                key = key,
                displayName = entry.displayName,
                iconUrl = entry.iconUrl,
                description = entry.description,
                authors = entry.authors,
                languageTag = entry.languageTag,
                tvTypes = entry.tvTypes,
                fileSizeBytes = entry.fileSizeBytes,
                repositoryName = entry.repositoryName.ifBlank { fallbackRepoName },
                remoteVersion = entry.remoteVersion,
                remotePluginUrl = entry.remotePluginUrl,
                remoteFileHash = entry.remoteFileHash,
                installState = PackageInstallState.Installed(
                    filePath = file.absolutePath,
                    installedVersion = onlinePlugin.version,
                    isOutdated = isOutdated,
                    isDisabled = isDisabled,
                    runtimeProviders = runtime,
                ),
                isNsfw = entry.isNsfw,
                isSortCodeProvided = key.repositoryUrl in builtInSortCodeUrls,
            )
        } else {
            ProviderCatalogItem(
                key = key,
                displayName = entry.displayName,
                iconUrl = entry.iconUrl,
                description = entry.description,
                authors = entry.authors,
                languageTag = entry.languageTag,
                tvTypes = entry.tvTypes,
                fileSizeBytes = entry.fileSizeBytes,
                repositoryName = entry.repositoryName.ifBlank { fallbackRepoName },
                remoteVersion = entry.remoteVersion,
                remotePluginUrl = entry.remotePluginUrl,
                remoteFileHash = entry.remoteFileHash,
                installState = PackageInstallState.NotInstalled,
                isNsfw = entry.isNsfw,
                isSortCodeProvided = key.repositoryUrl in builtInSortCodeUrls,
            )
        }
    }

    private fun runtimeProvidersFor(sourcePluginPath: String): List<RuntimeProviderRef> {
        // Snapshot the list under the AtomicList lock, then map outside to
        // avoid holding the lock while we construct the result objects.
        val snapshot = try {
            APIHolder.allProviders.withLock { APIHolder.allProviders.toList() }
        } catch (_: Throwable) {
            return emptyList()
        }
        return snapshot
            .filter { it.sourcePlugin == sourcePluginPath }
            .map { api ->
                RuntimeProviderRef(
                    apiName = api.name,
                    lang = api.lang,
                    mainUrl = api.mainUrl,
                    sourcePluginPath = sourcePluginPath,
                )
            }
    }
}
