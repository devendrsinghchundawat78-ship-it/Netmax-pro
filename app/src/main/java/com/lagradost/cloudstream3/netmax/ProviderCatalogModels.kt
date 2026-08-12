package com.lagradost.cloudstream3.netmax

/**
 * Stable identity for a plugin package in the NETMAX catalog.
 *
 * Uses the exact existing Cloudstream identity fields:
 * - [repositoryUrl]: the repository root URL (`RepositoryData.url`)
 * - [internalName]: the plugin's internal name (`SitePlugin.internalName`)
 *
 * This is a logical key derived from existing fields — NetMax never
 * invents, renames, or rewrites these values. It also never stores
 * these as new persistent IDs; PluginManager/RepositoryManager remain
 * the source of truth.
 */
data class PluginPackageKey(
    val repositoryUrl: String,
    val internalName: String,
)

/** Runtime reference to a provider registered by an installed plugin.
 *
 * Populated only after installation, by reading what is actually
 * registered in `APIHolder`. Never fabricated before install. */
data class RuntimeProviderRef(
    val apiName: String,
    val lang: String,
    val mainUrl: String,
    val sourcePluginPath: String,
)

/** Install state for a catalog item — derived from existing PluginManager
 *  data only; never persisted independently. */
sealed class PackageInstallState {
    object NotInstalled : PackageInstallState()

    data class Installed(
        val filePath: String,
        val installedVersion: Int,
        val isOutdated: Boolean,
        val isDisabled: Boolean,
        val runtimeProviders: List<RuntimeProviderRef>,
    ) : PackageInstallState()
}

/** Lightweight presentation model used by the Provider Store UI.
 *
 *  Only holds fields that are actually available:
 *  - Before install:  repository + SitePlugin metadata.
 *  - After install:  PluginData + runtime provider info (from APIHolder).
 *
 *  It never holds full PluginWrapper objects in long-lived UI state —
 *  those are re-resolved from RepositoryManager / PluginManager when an
 *  action (install/uninstall) is performed. */
data class ProviderCatalogItem(
    val key: PluginPackageKey,

    val displayName: String,
    val iconUrl: String?,
    val description: String?,
    val authors: List<String>,
    val languageTag: String?,
    val tvTypes: List<String>?,
    val fileSizeBytes: Long?,
    val repositoryName: String,
    val remoteVersion: Int,
    val remotePluginUrl: String,
    val remoteFileHash: String?,
    val installState: PackageInstallState,
    val isNsfw: Boolean,
    /** True if the repository was registered automatically via a built-in
     *  SortCode. NetMax UI uses this to hide repository URLs/names in
     *  normal flows. */
    val isSortCodeProvided: Boolean,
)

/** On-disk cache entry schema.
 *
 *  Versioned so we can discard stale caches without migrating anything.
 *  Only user-visible metadata is cached; plugin binaries are never
 *  cached by NetMax (PluginManager already does that).
 *
 *  These types are plain Kotlin data classes (Jackson-serializable via
 *  DataStore.setKey). */
internal data class CachedPluginEntry(
    val repositoryUrl: String,
    val internalName: String,
    val displayName: String,
    val iconUrl: String? = null,
    val description: String? = null,
    val authors: List<String> = emptyList(),
    val languageTag: String? = null,
    val tvTypes: List<String>? = null,
    val fileSizeBytes: Long? = null,
    val repositoryName: String,
    val remoteVersion: Int,
    val remotePluginUrl: String,
    val remoteFileHash: String? = null,
    val isNsfw: Boolean = false,
    val fetchedAtMs: Long,
)

internal data class CachedCatalog(
    val version: Int = NETMAX_CATALOG_CACHE_VERSION,
    val entries: List<CachedPluginEntry> = emptyList(),
    val fetchedAtMs: Long = 0L,
)

internal const val NETMAX_CATALOG_CACHE_VERSION = 1
