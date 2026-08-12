package com.lagradost.cloudstream3.netmax

import android.app.Activity
import android.widget.Toast
import com.lagradost.cloudstream3.CommonActivity.showToast
import com.lagradost.cloudstream3.PROVIDER_STATUS_DOWN
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.plugins.PluginManager
import com.lagradost.cloudstream3.plugins.RepositoryManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

/**
 * THIN adapter between the Provider Store UI and the existing
 * PluginManager installation pipeline.
 *
 * Responsibilities:
 *  - Serialize install/uninstall per package so double-tapping the
 *    INSTALL button cannot double-install (single-flight Mutex per key).
 *  - Invoke the unmodified existing PluginManager.downloadPlugin(...)
 *    with the exact parameters required by the existing system.
 *  - Invoke the unmodified existing PluginManager.deletePlugin(...) for
 *    uninstall.
 *  - Refresh ProviderCatalog after success/failure and report the
 *    result to a UI callback.
 *
 * ProviderPackageInstaller does NOT implement its own downloader,
 * parser, dex loader, or provider runtime.
 */
object ProviderPackageInstaller {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val perKeyMutexes = ConcurrentHashMap<PluginPackageKey, Mutex>()

    /** Result of an install attempt. */
    sealed class InstallResult {
        data object Success : InstallResult()
        data class Failure(val message: String?) : InstallResult()
    }

    /**
     * Install a plugin package.
     *
     * @param activity     hosting Activity (required by PluginManager for
     *                     toasts + file paths).
     * @param item         catalog item to install.
     * @param onResult     callback invoked on the MAIN thread with the
     *                     result. Called once.
     */
    fun install(
        activity: Activity,
        item: ProviderCatalogItem,
        onResult: (InstallResult) -> Unit = {},
    ) {
        val isEnabled = item.installState.let { state ->
            when (state) {
                is PackageInstallState.Installed -> !state.isDisabled
                PackageInstallState.NotInstalled -> true
            }
        }

        scope.launch {
            val mutex = perKeyMutexes.getOrPut(item.key) { Mutex() }
            try {
                mutex.withLock {
                    // Re-resolve the latest remote URL/version/hash via
                    // RepositoryManager to ensure we never install from
                    // stale cached metadata.
                    val resolved = resolveRemoteMeta(item)
                        ?: error("Unable to resolve plugin metadata for ${item.key.internalName}")

                    val success = PluginManager.downloadPlugin(
                        activity,
                        resolved.pluginUrl,
                        resolved.pluginHash,
                        resolved.internalName,
                        resolved.repositoryUrl,
                        loadPlugin = isEnabled && resolved.status != PROVIDER_STATUS_DOWN,
                    )

                    if (success) {
                        ProviderCatalog.refreshPackage(item.key)
                        com.lagradost.cloudstream3.utils.Coroutines.main {
                            showToast(R.string.plugin_loaded, Toast.LENGTH_SHORT)
                            onResult(InstallResult.Success)
                        }
                    } else {
                        com.lagradost.cloudstream3.utils.Coroutines.main {
                            showToast(R.string.download_failed, Toast.LENGTH_SHORT)
                            onResult(InstallResult.Failure(null))
                        }
                    }
                }
            } catch (t: Throwable) {
                logError(t)
                com.lagradost.cloudstream3.utils.Coroutines.main {
                    showToast(R.string.error, Toast.LENGTH_SHORT)
                    onResult(InstallResult.Failure(t.message))
                }
            }
        }
    }

    /**
     * Uninstall a plugin package. Uses existing PluginManager.deletePlugin.
     * Not wired into the primary Provider Store UI per Phase 4 spec
     * ("Do NOT implement a new uninstall system; legacy uninstall remains")
     * but exposed for future use / debug.
     */
    fun uninstall(
        activity: Activity,
        item: ProviderCatalogItem,
        onResult: (InstallResult) -> Unit = {},
    ) {
        scope.launch {
            val mutex = perKeyMutexes.getOrPut(item.key) { Mutex() }
            try {
                mutex.withLock {
                    val file = PluginManager.getPluginPath(
                        activity,
                        item.key.internalName,
                        item.key.repositoryUrl,
                    )
                    val ok = PluginManager.deletePlugin(file)
                    ProviderCatalog.refreshPackage(item.key)
                    com.lagradost.cloudstream3.utils.Coroutines.main {
                        onResult(if (ok) InstallResult.Success else InstallResult.Failure(null))
                    }
                }
            } catch (t: Throwable) {
                logError(t)
                com.lagradost.cloudstream3.utils.Coroutines.main {
                    onResult(InstallResult.Failure(t.message))
                }
            }
        }
    }

    private data class ResolvedMeta(
        val pluginUrl: String,
        val pluginHash: String?,
        val internalName: String,
        val repositoryUrl: String,
        val status: Int,
    )

    private suspend fun resolveRemoteMeta(item: ProviderCatalogItem): ResolvedMeta? {
        // Best-effort refetch so we never trust a stale cache when the
        // user explicitly clicks INSTALL.
        val repoData = com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData(
            null, item.repositoryName, item.key.repositoryUrl
        )
        val plugins = try {
            RepositoryManager.getRepoPlugins(repoData) ?: emptyList()
        } catch (_: Throwable) {
            emptyList()
        }
        val match = plugins.firstOrNull { w ->
            w.plugin.internalName == item.key.internalName
        }?.plugin
        val p = match
            // Fallback: cached metadata from the catalog item itself.
            ?: return ResolvedMeta(
                pluginUrl = item.remotePluginUrl,
                pluginHash = item.remoteFileHash,
                internalName = item.key.internalName,
                repositoryUrl = item.key.repositoryUrl,
                status = PROVIDER_STATUS_DOWN,
            ).let {
                // If even the cached url is missing return null.
                if (it.pluginUrl.isBlank()) null else it
            }

        return ResolvedMeta(
            pluginUrl = p.url,
            pluginHash = p.fileHash,
            internalName = p.internalName,
            repositoryUrl = item.key.repositoryUrl,
            status = p.status,
        )
    }
}
