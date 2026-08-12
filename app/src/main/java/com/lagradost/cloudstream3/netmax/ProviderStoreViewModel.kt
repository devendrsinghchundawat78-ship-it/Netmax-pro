package com.lagradost.cloudstream3.netmax

import android.app.Activity
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.lagradost.cloudstream3.mvvm.launchSafe
import com.lagradost.cloudstream3.mvvm.logError
import com.lagradost.cloudstream3.utils.Coroutines.ioWork
import com.lagradost.cloudstream3.utils.Levenshtein
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay

/**
 * ViewModel for the NETMAX Provider Store.
 *
 * - Holds the full catalog list from [ProviderCatalog].
 * - Performs in-memory fuzzy search (debounced) over the LOCAL catalog —
 *   we never refetch a repo for every keystroke.
 * - Dispatches install/uninstall via [ProviderPackageInstaller].
 */
class ProviderStoreViewModel(app: Application) : AndroidViewModel(app) {

    data class UiState(
        val loading: Boolean = false,
        val items: List<ProviderCatalogItem> = emptyList(),
        val filtered: List<ProviderCatalogItem> = emptyList(),
        val query: String? = null,
        val error: String? = null,
        val installingKeys: Set<PluginPackageKey> = emptySet(),
    )

    private val _state = MutableLiveData(UiState(loading = true))
    val state: LiveData<UiState> = _state

    private var loadJob: Job? = null
    private var searchJob: Job? = null

    fun load(force: Boolean = false) {
        loadJob?.cancel()
        loadJob = viewModelScope.launchSafe {
            _state.postValue((_state.value ?: UiState()).copy(loading = true, error = null))
            try {
                val items = ioWork {
                    ProviderCatalog.loadCatalog(getApplication(), force = force)
                }
                val current = _state.value ?: UiState()
                val filtered = applyFilter(items, current.query)
                _state.postValue(
                    current.copy(
                        loading = false,
                        items = items,
                        filtered = filtered,
                        error = null,
                    )
                )
            } catch (t: Throwable) {
                logError(t)
                _state.postValue(
                    (_state.value ?: UiState()).copy(
                        loading = false,
                        error = t.message ?: "Error",
                    )
                )
            }
        }
    }

    fun search(query: String?) {
        val q = query?.trim()?.takeIf { it.isNotBlank() }
        _state.value = (_state.value ?: UiState()).copy(query = q)
        // Debounce 250ms to avoid re-filtering on every keystroke.
        searchJob?.cancel()
        searchJob = viewModelScope.launchSafe {
            delay(250)
            val current = _state.value ?: return@launchSafe
            _state.postValue(current.copy(filtered = applyFilter(current.items, q)))
        }
    }

    fun install(activity: Activity, item: ProviderCatalogItem) {
        val current = _state.value ?: return
        if (current.installingKeys.contains(item.key)) return

        _state.postValue(current.copy(installingKeys = current.installingKeys + item.key))

        ProviderPackageInstaller.install(activity, item) { result ->
            // After install, refresh catalog in place.
            load(force = true)
        }
    }

    private fun applyFilter(
        items: List<ProviderCatalogItem>,
        query: String?,
    ): List<ProviderCatalogItem> {
        if (query.isNullOrBlank()) return items
        val q = query.lowercase()
        return items.mapNotNull {
            val score = Levenshtein.partialRatio(it.displayName.lowercase(), q)
                .takeIf { s -> s > 70 }
                ?: if (!it.description.isNullOrBlank() &&
                    it.description.lowercase().contains(q)
                ) 70 else null
                ?: if (it.authors.any { a -> a.lowercase().contains(q) }) 70 else null
                ?: return@mapNotNull null
            it to score
        }.sortedByDescending { it.second }.map { it.first }
    }
}
