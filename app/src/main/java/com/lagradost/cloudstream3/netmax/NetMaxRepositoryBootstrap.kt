package com.lagradost.cloudstream3.netmax

import android.content.Context
import com.lagradost.cloudstream3.MainActivity.Companion.afterRepositoryLoadedEvent
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.plugins.RepositoryManager
import com.lagradost.cloudstream3.plugins.RepositoryManager.PREBUILT_REPOSITORIES
import com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData
import com.lagradost.cloudstream3.utils.Coroutines.ioSafe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Startup coordinator for NETMAX built-in SortCodes.
 *
 * Responsibilities:
 *  - Idempotently register any BuiltInSortCodes as repositories via
 *    the existing `RepositoryManager.addRepository` API.
 *  - Stay asynchronous / non-blocking on the main thread.
 *  - Be retry-safe, failure-isolated, and defensive against repeated
 *    invocation (per-process single-flight mutex).
 *  - Cache the set of successfully bootstrapped SortCode IDs in a
 *    NetMax-owned SharedPreferences key (no DataStore.kt change, no
 *    existing key collisions).
 *  - Be a complete no-op when BuiltInSortCodes.entries is empty.
 *
 * Bootstrap never downloads plugins, never blocks the existing plugin
 * loading pipeline, never touches protected core files, and never
 * auto-installs anything — it only makes curated repositories
 * discoverable so the user can see them in NETMAX PROVIDERS.
 */
object NetMaxRepositoryBootstrap {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val startMutex = Mutex()
    private val started = AtomicBoolean(false)

    private var bootstrapJob: Job? = null

    /**
     * Start the bootstrap process if it hasn't started yet.
     * Safe to call from any thread; subsequent invocations are no-ops.
     */
    @JvmStatic
    fun start(context: Context) {
        if (started.getAndSet(true)) return
        if (BuiltInSortCodes.entries.isEmpty()) return

        val appContext = context.applicationContext
        bootstrapJob = scope.launch {
            runCatching {
                startMutex.withLock {
                    bootstrapOnceSuspend(appContext)
                }
            }.onFailure { logError(it) }
        }
    }

    /**
     * Suspendable bootstrap implementation. Each repository is resolved
     * independently so one bad SortCode cannot break others.
     */
    private suspend fun bootstrapOnceSuspend(context: Context) {
        // Snapshot URLs the user (or a previous install) already has so
        // we don't duplicate anything.
        val alreadyRegistered: Set<String> =
            (RepositoryManager.getRepositories().asSequence() + PREBUILT_REPOSITORIES.asSequence())
                .map { it.url }
                .toSet()

        for (entry in BuiltInSortCodes.entries) {
            val code = entry.code
            try {
                // Already bootstrapped on a previous launch? → skip.
                if (BootstrapRepositoryCache.isSortCodeBootstrapped(code)) continue

                val resolvedUrl = RepositoryManager.parseRepoUrl(code)
                if (resolvedUrl.isNullOrBlank()) {
                    logError(
                        IllegalStateException(
                            "NetMax bootstrap: cannot resolve SortCode '$code' (${entry.displayName})"
                        )
                    )
                    continue
                }

                if (resolvedUrl in alreadyRegistered) {
                    // User already has this repo manually — remember it
                    // so we don't re-check on every launch.
                    BootstrapRepositoryCache.markSortCodeBootstrapped(code)
                    continue
                }

                val repo = RepositoryManager.parseRepository(resolvedUrl)
                if (repo == null) {
                    logError(
                        IllegalStateException(
                            "NetMax bootstrap: cannot parse manifest for SortCode '$code' (${entry.displayName})"
                        )
                    )
                    continue
                }

                // Use the repo's OWN name from its manifest as the
                // user-visible name — our BuiltInSortCodes.displayName
                // is only a fallback used if the manifest comes back
                // with a blank name, so we never show stale info.
                val displayName = repo.name.ifBlank { entry.displayName }
                RepositoryManager.addRepository(
                    RepositoryData(repo.iconUrl, displayName, resolvedUrl)
                )
                BootstrapRepositoryCache.markSortCodeBootstrapped(code)
            } catch (t: Throwable) {
                // Per-entry failure isolation — one bad code doesn't
                // block the rest.
                logError(t)
            }
        }

        // Notify any existing observers (e.g. Extensions UI) that repos
        // have changed. Uses the existing public Event on MainActivity
        // so we don't touch navigation code.
        try {
            afterRepositoryLoadedEvent.invoke(true)
        } catch (_: Throwable) {
            // Defensive: never fail bootstrap because of observers.
        }
    }
}
