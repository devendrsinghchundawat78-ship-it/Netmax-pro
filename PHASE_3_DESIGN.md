# NETMAX — PHASE 3 DESIGN DOCUMENT

**Status:** DESIGN ONLY — no production source changes yet.
**Baseline:** Untouched Cloudstream 3 at commit cloned in Phase 2.
**Constraint recap:** The four blockers (`RepositoryManager.kt`, `PluginManager.kt`, `MainAPI.kt`/`APIHolder`, `ExtractorApi.kt`) and `DataStore.kt` remain **unmodified**. All protected IDs/URIs/names/keys remain untouched. No SortCodes are invented; `BuiltInSortCodes` ships empty.

---

## 1. EXACT NEW CLASSES / FILES TO CREATE

All new files live under a new package **`com.lagradost.cloudstream3.netmax`** (inside `app/src/main/java/com/lagradost/cloudstream3/netmax/`). Nothing goes under the existing `ui/settings/extensions/` tree and nothing is added to `library/` (so the shared-library ABI stays identical to Cloudstream).

| # | File | Purpose |
|---|---|---|
| 1 | `netmax/NetmaxStrings.kt` | Constant holder for user-facing NETMAX labels ("Provider Store", "Install", "Installed", "Update", "Search providers", "1080 HD", "720 HD", "4K UHD", "Other", etc.). No resource-file edits required; localized resources can be added later without affecting anything. |
| 2 | `netmax/BuiltInSortCodes.kt` | `object BuiltInSortCodes { val entries: List<BuiltInSortCode> = emptyList() }` plus a `data class BuiltInSortCode(val id: String, val label: String, val repoUrl: String)`. **Ships empty**; real codes added only after verification. |
| 3 | `netmax/NetmaxKeys.kt` | `internal const val NETMAX_SORTCODE_BOOTSTRAP_KEY = "NETMAX_SORTCODES_BOOTSTRAPPED_v1"` and `internal const val NETMAX_CATALOG_CACHE_KEY = "NETMAX_CATALOG_CACHE_v1"`. Strings only — no behaviour. |
| 4 | `netmax/NetmaxRepositoryBootstrap.kt` | `object NetmaxRepositoryBootstrap { suspend fun bootstrapOnce(context: Context) }` — one-shot, idempotent, retry-safe, failure-isolated coordinator that calls `RepositoryManager.addRepository(...)` for each `BuiltInSortCodes.entries` not yet registered. |
| 5 | `netmax/ProviderCatalog.kt` | `object ProviderCatalog` — read-only presentation/index layer over the existing repository/plugin system. Exposes `suspend fun loadCatalog(forceRefresh: Boolean = false): List<ProviderCatalogItem>` plus in-memory TTL cache and a single observer on `MainActivity.afterPluginsLoadedEvent` to refresh `isInstalled`/`isOutdated` after plugin lifecycle events. |
| 6 | `netmax/ProviderCatalogItem.kt` | Data classes: `ProviderCatalogItem(...)`, `ProviderInstallState { NotInstalled, Installed(isOutdated), Disabled }`. Catalog does NOT fabricate providers (Decision 1). |
| 7 | `netmax/ProviderStoreViewModel.kt` | `class ProviderStoreViewModel(application: Application) : AndroidViewModel(application)` — holds `LiveData<ProviderStoreState>`, dispatches `install(item)` / `uninstall(item)` through existing `PluginManager`, runs catalog load + search locally. |
| 8 | `netmax/ProviderStoreState.kt` | `data class ProviderStoreState(val items: List<ProviderCatalogItem>, val filtered: List<ProviderCatalogItem>, val query: String?, val loading: Boolean, val error: String?)`. |
| 9 | `netmax/SourceQualityPresenter.kt` | `object SourceQualityPresenter` — **pure presentation adapter** (no side effects, no I/O, no mutation). `fun group(links: Iterable<VideoLink>): List<QualityOption>` plus `fun labelFor(option: QualityOption): String`. |
| 10 | `netmax/QualityOption.kt` | `data class QualityOption(val bucket: QualityBucket, val indexInBucket: Int, val label: String, val sourceReference: VideoLink)` (no copies, holds a direct reference to the original `VideoLink = Pair<ExtractorLink?, ExtractorUri?>`). |
| 11 | `netmax/QualityBucket.kt` | `sealed class QualityBucket { data class Labeled(val pixels: Int, val label: String) : QualityBucket(); data class LocalFile(val name: String?) : QualityBucket(); object Other : QualityBucket(); }` and a companion mapper `fun fromQuality(q: Int): QualityBucket`. |
| 12 | `netmax/SourceLabelPolicy.kt` | `object SourceLabelPolicy { fun userLabelFor(option: QualityOption): String; fun userLabelFor(link: ExtractorLink, indexHint: Int? = null): String }` — the single point of truth for sanitizing raw source names (Decision RAW-SOURCE). Internal `ExtractorLink.name` stays untouched; this is called **only** at UI render sites. |
| 13 | `netmax/ProviderStoreFragment.kt` | `class ProviderStoreFragment : BaseFragment<FragmentProviderStoreBinding>` — the user-facing Provider Store screen (search + list + INSTALL button). |
| 14 | `netmax/ProviderStoreAdapter.kt` | RecyclerView adapter for Provider Store rows (icon, name, lang flag, description, INSTALL/INSTALLED/UPDATE button). |
| 15 | (res) `res/layout/fragment_provider_store.xml` | Provider Store screen layout (SearchView + RecyclerView + progress/error/empty). |
| 16 | (res) `res/layout/provider_store_item.xml` | Provider Store row layout. Mirrors the existing `repository_item.xml` visual patterns but branded for NETMAX. |
| 17 | (res/menu) `res/menu/provider_store_menu.xml` | Optional refresh item. |
| 18 | (nav) addition to `res/navigation/mobile_navigation.xml` | Adds new destination `navigation_netmax_provider_store` and a global action `action_navigation_global_to_netmax_provider_store`. Does NOT remove any existing destinations. |

**No modifications to:** existing `RepositoryManager.kt`, `PluginManager.kt`, `MainAPI.kt`, `ExtractorApi.kt`, `DataStore.kt`, existing `ui/settings/extensions/*`, existing player pipeline classes, existing provider/extractor registries, existing nav destinations.

---

## 2. EXACT EXISTING CLASSES / METHODS TO CALL (the public "API surface" NetMax depends on)

### Repository / Plugin
- `RepositoryManager.getRepositories(): Array<RepositoryData>`
- `RepositoryManager.PREBUILT_REPOSITORIES: Array<RepositoryData>`
- `RepositoryManager.parseRepoUrl(url: String): String?`
- `RepositoryManager.parseRepository(url: String): Repository?`
- `RepositoryManager.getRepoPlugins(repositoryData: RepositoryData): List<PluginWrapper>?`
- `RepositoryManager.addRepository(repository: RepositoryData)` (bootstrap only)
- `RepositoryManager.downloadPluginToFile(context, pluginUrl, file, expectedHash): File?` (indirectly via PluginManager.downloadPlugin)
- `PluginManager.downloadPlugin(activity, pluginUrl, pluginHash, internalName, repositoryUrl, loadPlugin): Boolean` — **the** install call
- `PluginManager.deletePlugin(file: File): Boolean` — uninstall
- `PluginManager.getPluginsOnline(): Array<PluginData>`
- `PluginManager.getPluginsLocal(): Array<PluginData>`
- `PluginManager.getPluginPath(context, internalName, repositoryUrl): File` (for installed-state detection)
- `PluginData.internalName`, `PluginData.url`, `PluginData.version`, `PluginData.filePath`
- `PluginWrapper(repository: Repository, repositoryData: RepositoryData, plugin: SitePlugin)`
- `PluginWrapper.getLocalPluginWrapper(plugin: SitePlugin): PluginWrapper` (for local-plugin entries)
- `SitePlugin.url`, `SitePlugin.status`, `SitePlugin.version`, `SitePlugin.apiVersion`, `SitePlugin.name`, `SitePlugin.internalName`, `SitePlugin.authors`, `SitePlugin.description`, `SitePlugin.repositoryUrl`, `SitePlugin.tvTypes`, `SitePlugin.language`, `SitePlugin.iconUrl`, `SitePlugin.fileSize`, `SitePlugin.fileHash`
- `Repository(name, iconUrl, description, manifestVersion, pluginLists)`
- `RepositoryData(iconUrl, name, url)` (defined in `ExtensionsViewModel.kt`)
- `PluginManager.OnlinePluginData(savedData, onlineData).isOutdated`, `.isDisabled`, `.validOnlineData(context)` (for update-state computation — reuse the existing logic pattern)

### Constants
- `PROVIDER_STATUS_DOWN` (0), `PROVIDER_STATUS_OK` (1), etc.
- `TvType.NSFW` (for NSFW marker)

### Provider registry (read-only)
- `APIHolder.apis: AtomicList<MainAPI>` — active de-duplicated providers after `onAllPluginsLoaded`
- `APIHolder.allProviders: AtomicList<MainAPI>` — full list (incl. duplicates pre-dedup)
- `APIHolder.getApiFromNameNull(apiName: String?): MainAPI?`
- `MainAPI.name`, `MainAPI.lang`, `MainAPI.mainUrl`, `MainAPI.sourcePlugin` (file path, used to cross-walk back to `PluginData.filePath` for the installed-runtime refinement pass)

### Source/Quality/Presenter
- `ExtractorLink(source, name, url, referer, quality, headers, extractorData, type, audioTracks)` (read-only access to all properties)
- `ExtractorLinkType` (VIDEO/M3U8/DASH/TORRENT/MAGNET)
- `Qualities.Unknown.value` (400), `Qualities.P2160.value` (2160), `Qualities.P1440.value` (1440), `Qualities.P1080.value` (1080), `Qualities.P720.value` (720), `Qualities.P480.value` (480), `Qualities.P360.value` (360), `Qualities.P240.value` (240), `Qualities.P144.value` (144)
- `Qualities.getStringByInt(qual: Int?): String` (kept for non-quality UI surfaces, e.g. CastHelper-style display — see §8)
- `VideoLink = Pair<ExtractorLink?, ExtractorUri?>` (typealias in `PlayerGeneratorViewModel.kt`)
- `PlayerGeneratorViewModel.state: VideoState` (read-only access from the fragment/player)
- `VideoState.links: PersistentSet<VideoLink>` — the final deduplicated source set from the existing pipeline
- `SubtitleHelper.getNameNextToFlagEmoji(langTag)` (language flag rendering)
- `ImageLoader.loadImage(...)` (icon loading — same as `PluginAdapter`)

### Events (for cache/state refresh)
- `MainActivity.afterPluginsLoadedEvent: Event<Boolean>` — fired whenever the plugin set changes (install/uninstall/update/load). NetMax observes this to refresh catalog installed/update state.
- `MainActivity.afterRepositoryLoadedEvent: Event<Boolean>` — fired after a repo is added (used by existing Extensions UI). NetMax observes to refresh the catalog from network.

### Persistence primitives (DataStore.kt and CloudStreamApp are NOT modified)
- `CloudStreamApp.Companion.setKey<T>(path, value)` / `getKey<T>(path)` (the same top-level JSON-key helpers already used by `RepositoryManager` for `REPOSITORIES_KEY`). NetMax uses its own namespaced keys `"NETMAX_…_v1"` (see §9).

### Coroutine / threading primitives
- `Coroutines.ioSafe { … }` (existing)
- `ViewModel.viewModelScope.launchSafe { … }` (existing)
- `Coroutines.main { … }`
- `amap` (existing parallel map)

---

## 3. EXACT UI ENTRY POINTS TO REPLACE/HIDE

Per Decision 3, the existing extension/plugin/repository system remains **fully intact**; NetMax just changes *where normal users land*.

### 3.1 Navigation graph changes (additions only)
Add to `app/src/main/res/navigation/mobile_navigation.xml`:

- New `<fragment>` destination:
  ```xml
  <fragment
      android:id="@+id/navigation_netmax_provider_store"
      android:name="com.lagradost.cloudstream3.netmax.ProviderStoreFragment"
      android:label="Provider Store"
      tools:layout="@layout/fragment_provider_store" />
  ```
- New global action:
  ```xml
  <action
      android:id="@+id/action_navigation_global_to_netmax_provider_store"
      app:destination="@id/navigation_netmax_provider_store" />
  ```
- Existing destinations `navigation_settings_extensions`, `navigation_settings_plugins`, and all existing actions are **left untouched**.

### 3.2 Where the "Extensions" nav item goes (normal user navigation)
Today the bottom/nav rail `navigation_settings` opens Settings, and inside Settings there is an entry that opens `navigation_settings_extensions`.
- **Design:** Keep the Settings item as-in for now, but add a prominent NETMAX entry "Provider Store" on the Home screen and/or a top-level shortcut that points to `navigation_netmax_provider_store`. (Phase 4 can redirect the settings-plugins shortcut; Phase 3 only adds the new destination.)
- **Legacy UI exposure:** The existing Extensions screen remains reachable via Settings → Extensions (so debug/fallback works). It is not removed; it is simply not advertised in the primary NetMax navigation. SortCode-added repos behave identically to user-added repos from the legacy UI's point of view — **we do not hide them from the legacy UI by editing core classes** (Decision 3).
- Home: the Provider-name dropdown on Home is hidden/presented as "All Providers" in Phase 4; in Phase 3 it is left untouched because this is design-only. A note is added to §12 (compatibility risks).

### 3.3 Player UI entry point for SourceQualityPresenter
The only UI callsite where NetMax replaces raw-string source labeling is inside:
- `GeneratorPlayer.showMirrorsDialogue()` — replace the string-building block at current line ~1138–1143:
  ```kotlin
  val name = link?.name ?: uri?.name ?: "NULL"
  "$name ${Qualities.getStringByInt(link?.quality)}"
  ```
  with a call to `SourceQualityPresenter.group(filteredLinks.map { it.link })` and then read `QualityOption.label` (from `SourceLabelPolicy`) for each row. The **row click** still feeds the row's `QualityOption.sourceReference` (the original `VideoLink`) into the existing `loadLink(it, true)` — exactly as today.

  ⚠️ Note: `showMirrorsDialogue()` currently constructs its own filtered list using `viewModel.state.sortLinks(qualityProfile)`. Phase 3 implementation will swap *only* the label strings and *not* touch priority/sorting/filtering logic from `QualityDataHelper` / `VideoState.sortLinks`.

### 3.4 Other user-visible source label call sites — covered by `SourceLabelPolicy`
These are the places Phase 3 (design) has identified that render raw `ExtractorLink.name` to end users. They are **not** edited in Phase 3 (this is design-only), but the design document records them for the implementation phase:

| File | Line(s) (current code) | Surface | How NetMax will format it |
|---|---|---|---|
| `ui/player/GeneratorPlayer.kt` | 1141–1142 | Source-select dialog list rows | `QualityOption.label` via `SourceQualityPresenter` + `SourceLabelPolicy` |
| `ui/player/GeneratorPlayer.kt` | 1946 | Overlay "currently playing" source name (when `show_name_key = true`) | `SourceLabelPolicy.userLabelFor(currentSelectedLink.first)` (falls back to group+index; uses cached mapping produced at source-list build time) |
| `utils/CastHelper.kt` | 33, 35 | Chromecast metadata subtitle | `SourceLabelPolicy.userLabelFor(link)` (fallback to `"${quality}p"` if not in a grouped list) |
| `actions/OpenInAppAction.kt` | 54 | M3U/"open in external" playlist line | `SourceLabelPolicy.userLabelFor(link)` — external apps still get a human-readable EXTINF title |
| `actions/temp/CopyClipboardAction.kt` | 25 | "Copy link" toast/clipboard label | Keep original `link.name` in clipboard text is fine; this is debug-adjacent. Policy applies to UI toast only. |
| `actions/temp/CloudStreamPackage.kt` | 72 | Minimal-video-link package for external players | Use `SourceLabelPolicy.userLabelFor(link)` for package title. |
| `ui/player/LinkGenerator.kt` | 64 | Fallback `newExtractorLink(... name = link.name ?: link.url)` when no registered extractor matches a raw URL | **Do not change** — this constructs a new `ExtractorLink`, not a UI label. The policy will apply to it downstream in the player dialog like every other link. |
| `ui/player/source_priority/SourcePriorityDialog.kt` | 43 | Per-source priority item name | Leave as raw `link.source` (this is the extractor *id*, used to identify priorities — changing it would break saved settings). This is a debug/settings surface, not normal streaming UI. |
| `ui/player/source_priority/QualityProfileDialog.kt` | 24 | Constructing `LinkSource(extractorLink)` for priority editing | Same as above — leave untouched. |
| `ui/player/GeneratorPlayer.kt` | 644 | Online subtitle picker " · source" suffix | This is subtitle-source, not video-source; leave untouched. |

**Logging/debugging paths** (e.g. `Log.d(TAG, "Loaded ExtractorLink: $link")` in `RepoLinkGenerator.kt`) are **explicitly out of scope** — `SourceLabelPolicy` is never called from log statements, and `ExtractorLink.toString()` is not overridden.

### 3.5 Provider-name UI call sites (Home/Result)
Flagged in Phase 2 audit. For Phase 3 (design), recorded but not edited; Phase 4 will address them via label overrides:
- `HomeFragment.kt:616, 692, 794-797, 848` — API switcher popup + chips
- `HomeParentItemAdapterPreview.kt:592, 781`
- `HomeViewModel.kt:326,543,547` (posts `apiName` LiveData)
- `ResultFragmentPhone.kt:941, 1482-1493`
- `ResultFragmentTv.kt:158-165`

---

## 4. EXACT STARTUP / BOOTSTRAP INTEGRATION POINT

The bootstrap must run **asynchronously, non-blocking, retry-safe, failure-isolated, after the plugin system is up**.

### Integration point
- File: `app/src/main/java/com/lagradost/cloudstream3/MainActivity.kt`
- Exact block: inside the existing `ioSafe { … }` in `onCreate` (current lines ~1352–1393) that already sequences:
  1. `DataStoreHelper.currentHomePage` → `loadSinglePlugin` → `mainPluginsLoadedEvent`
  2. `___DO_NOT_CALL_FROM_A_PLUGIN_updateAllOnlinePluginsAndLoadThem(this)` (or `loadAllOnlinePlugins` if auto-update off)
  3. `___DO_NOT_CALL_FROM_A_PLUGIN_downloadNotExistingPluginsAndLoad(...)` (if enabled)
  4. `___DO_NOT_CALL_FROM_A_PLUGIN_loadAllLocalPlugins(...)`

**Design:** insert a single new call at the **end** of that `ioSafe { … }` block (after step 4), wrapped in its own `ioSafe { runCatching { … } }` so any failure is isolated and cannot break the existing plugin pipeline:

```kotlin
ioSafe {
    runCatching {
        com.lagradost.cloudstream3.netmax.NetmaxRepositoryBootstrap.bootstrapOnce(this@MainActivity)
    }.onFailure { logError(it) }
}
```

This is the **only** call site in existing production code that NetMax touches in the implementation phase. It is a one-line add at the end of a block, no control-flow changes to anything above it.

### `NetmaxRepositoryBootstrap.bootstrapOnce(context)` behaviour (pseudocode)
```
suspend fun bootstrapOnce(context: Context) {
    if (BuiltInSortCodes.entries.isEmpty()) return                       // nothing to do — no codes invented
    val done: Set<String> = getKey<Set<String>>(NETMAX_SORTCODE_BOOTSTRAP_KEY) ?: emptySet()
    val alreadyRegistered: Set<String> =
        (RepositoryManager.getRepositories().map { it.url } + PREBUILT_REPOSITORIES.map { it.url }).toSet()

    supervisorScope {                                          // failure-isolated per-entry
        BuiltInSortCodes.entries
            .filter { it.id !in done && it.repoUrl !in alreadyRegistered }
            .map { code ->
                async {
                    val fixedUrl = RepositoryManager.parseRepoUrl(code.repoUrl) ?: return@async
                    val repo = RepositoryManager.parseRepository(fixedUrl) ?: return@async
                    RepositoryManager.addRepository(
                        RepositoryData(repo.iconUrl, code.label.ifBlank { repo.name }, fixedUrl)
                    )
                    // mark done even if parse fails on next launch to avoid hammering — but only after successful add
                    val updatedDone = done + code.id
                    setKey(NETMAX_SORTCODE_BOOTSTRAP_KEY, updatedDone)
                }
            }.joinAll()
    }
    afterRepositoryLoadedEvent.invoke(true)                     // nudge existing observers
}
```

Properties (Decision 4):
- **Asynchronous / non-blocking:** runs inside `ioSafe` (background dispatcher) after the existing plugin-load chain; no UI thread waits.
- **Retry-safe:** tracks completed ids in `NETMAX_SORTCODE_BOOTSTRAP_KEY`; per-entry skip if already registered OR already bootstrapped.
- **Failure-isolated:** each repo is `async` inside `supervisorScope`; one bad SortCode never breaks others; top-level `runCatching` guards the whole call.
- **No duplicates:** guards against both `NETMAX_SORTCODE_BOOTSTRAP_KEY` and the live `getRepositories()` + `PREBUILT_REPOSITORIES` set, so calling `bootstrapOnce` repeatedly (every app start) is safe.
- **No crashes if a repo is unavailable:** `parseRepository` returns `null` (it is wrapped in `safeAsync` in RepositoryManager), we simply skip. File/network exceptions are caught by `runCatching`.
- **No SortCodes invented:** `BuiltInSortCodes.entries` is an empty list; the function returns immediately.
- **No DataStore.kt modification:** uses the same `getKey/setKey` primitives RepositoryManager uses (via `CloudStreamApp.Companion`), under NetMax-owned keys.
- **No database reset, no existing repo deletions, no existing plugin unloads:** only `addRepository` is called (which itself is mutex-protected inside RepositoryManager).

### Observer for post-install state refresh
- `NetmaxRepositoryBootstrap` also exposes a method `fun attachCatalogRefresh()` that subscribes to `MainActivity.afterPluginsLoadedEvent` with a weak/flagged observer to invalidate the `ProviderCatalog` in-memory cache (sets a dirty flag, next catalog read refetches). This is attached lazily the first time `ProviderCatalog.loadCatalog()` is called, not on app start, to avoid startup cost.

---

## 5. EXACT PROVIDER CATALOG DATA MODEL

The catalog is a presentation/index layer, not a second plugin system. It only holds metadata it can actually observe (Decision 1).

```kotlin
package com.lagradost.cloudstream3.netmax

/** Identifier stable across app restarts. */
data class CatalogPluginId(
    val internalName: String,     // from SitePlugin.internalName (MUST be preserved)
    val repositoryUrl: String     // from RepositoryData.url (MUST be preserved)
)

enum class CatalogLanguage(val flagEmoji: String?, val display: String) {
    // marker only; rendering uses SubtitleHelper.getNameNextToFlagEmoji when possible
    Tagged(tag = "..."), Unknown
}

sealed class ProviderInstallState {
    object NotInstalled : ProviderInstallState()
    data class Installed(
        val filePath: String,
        val installedVersion: Int,
        val isOutdated: Boolean,
        val isDisabled: Boolean,
        val runtimeProviders: List<RuntimeProviderRef>   // populated AFTER install only
    ) : ProviderInstallState()
}

/** Only populated after install when MainAPI instances are actually registered. */
data class RuntimeProviderRef(
    val apiName: String,            // MainAPI.name (runtime — may differ from SitePlugin.name)
    val lang: String,
    val mainUrl: String,
    val sourcePluginPath: String    // MainAPI.sourcePlugin (file path)
)

data class ProviderCatalogItem(
    val id: CatalogPluginId,
    val displayName: String,            // SitePlugin.name (pre-install); post-install can be supplemented by runtime apiName
    val iconUrl: String?,
    val description: String?,
    val authors: List<String>,
    val languageTag: String?,           // SitePlugin.language (BCP-47)
    val tvTypes: List<String>?,
    val fileSizeBytes: Long?,
    val repositoryName: String,         // RepositoryData.name (NetMax UI hides this unless debug)
    val repositoryUrl: String,          // kept internally but never rendered
    val remoteVersion: Int,             // SitePlugin.version
    val remoteUrl: String,              // SitePlugin.url (cs3/zip download)
    val remoteFileHash: String?,
    val installState: ProviderInstallState,
    val isNsfw: Boolean,
    val isSortCodeProvided: Boolean     // true if repo came from BuiltInSortCodes (used to hide repo details in UI)
)
```

### How items are built (`ProviderCatalog.buildItem(wrap, onlinePluginsByUrl, runtimeApisByPath)`)

1. Start from `PluginWrapper` (repo metadata). This is the **pre-install** source of truth for displayName/icon/description/language/authors/tvTypes/fileSize/fileHash/version/url/internalName.
2. Compute installed state by checking `PluginManager.getPluginPath(ctx, internalName, repoUrl).exists()`.
3. If installed, cross-reference with `PluginManager.getPluginsOnline()` (and `getPluginsLocal()`) to retrieve `PluginData.filePath` and `PluginData.version`, then build `ProviderInstallState.Installed(...)` and compute `isOutdated` using `onlineData.plugin.version > saved.version` (same rule as `OnlinePluginData.isOutdated`).
4. If installed, additionally enrich `runtimeProviders` by scanning `APIHolder.allProviders` for `api.sourcePlugin == filePath` (safe, since `sourcePlugin` is already set by `BasePlugin.registerMainAPI`). This gives runtime names/languages/mainUrls **only after** installation. Pre-install the list is empty (Decision 1: no fake enumeration).
5. `isSortCodeProvided = (repoUrl in BuiltInSortCodes.entries.map { it.repoUrl }.toSet())` — NetMax UI uses this to hide repository details (repo URL, repo name, "Add repository" mechanics). Legacy UI remains unchanged.

### Repositories enumerated
Union of:
- `RepositoryManager.getRepositories().toList()`
- `RepositoryManager.PREBUILT_REPOSITORIES.toList()`
(precisely the same set the existing Extensions UI and `PluginManager` startup flows use.)

Catalog items from local file-installed plugins (not attached to a repo) are included too, built via `PluginWrapper.getLocalPluginWrapper(pluginData.toSitePlugin())` + `PluginData` from `PluginManager.getPluginsLocal()`, so uninstall of side-loaded plugins still works. They are marked `isSortCodeProvided = false` and hidden from the default Provider Store view (shown under "Installed" if desired in Phase 4).

---

## 6. EXACT PROVIDER STORE INSTALL FLOW

```
User taps INSTALL on ProviderCatalogItem
        │
        ▼
ProviderStoreViewModel.install(item)
        │  (viewModelScope.launchSafe { … } on IO)
        │
        ├─►  Post UI state: installing = true for this item
        │
        ├─►  PluginManager.downloadPlugin(
        │        activity,
        │        item.remoteUrl,                // SitePlugin.url
        │        item.remoteFileHash,           // SitePlugin.fileHash (for SHA-256 validation, already implemented in RepositoryManager.downloadPluginToFile)
        │        item.id.internalName,          // SitePlugin.internalName
        │        item.repositoryUrl,            // RepositoryData.url
        │        loadPlugin = (item.installState !is Installed || !item.installState.isDisabled)
        │     ) : Boolean
        │
        │     – PluginManager internally:
        │         • computes on-disk path via getPluginPath (filesDir/Extensions/<repoHash>/<pluginHash>.cs3)
        │         • atomic temp-file download via RepositoryManager.downloadPluginToFile (with hash check)
        │         • unloadPlugin(oldPath)
        │         • loadPlugin(...) → PathClassLoader → manifest.json → plugin instance → plugin.load(context)
        │         • during load, plugin calls registerMainAPI / registerExtractorAPI
        │         • PluginManager fires afterPluginsLoadedEvent(false)
        │
        ├─►  On afterPluginsLoadedEvent observed: ProviderCatalog dirty flag set → viewModel refreshes list
        │
        ├─►  Post UI state: installing = false, installState = Installed(...) (re-read from disk + runtime)
        │
        └─►  Show success toast (existing plugin_loaded/plugin_downloaded strings) or failure toast (R.string.error / R.string.download_failed)
```

Uninstall:
```
ProviderStoreViewModel.uninstall(item)
        │
        ├─► val file = PluginManager.getPluginPath(app, item.id.internalName, item.repositoryUrl)
        ├─► PluginManager.deletePlugin(file)
        │       – unloadPlugin(absPath) → removes from APIHolder.apis/allProviders, extractorApis, VideoClickActionHolder, classLoaders, plugins, urlPlugins
        │       – file.delete() → deletePluginData(...)
        │       – afterPluginsLoadedEvent(false)
        └─► Refresh catalog via event observer.
```

Note: `PluginManager.downloadPlugin(...)` takes an `Activity` for `Context.filesDir`, toasts, and to resolve `getPluginPath`. The ViewModel uses `AndroidViewModel(application)` and the Fragment passes a `FragmentActivity` reference via a lambda argument when invoking install (same pattern as existing `PluginsViewModel.handlePluginAction(activity, ...)` that accepts nullable `Activity`).

---

## 7. EXACT SOURCE QUALITY PRESENTER MAPPING FLOW

This is a **pure function** from the final existing source set to UI models. It does not touch providers/extractors/RepoLinkGenerator/PlayerGeneratorViewModel logic.

### Types (reprise)
```kotlin
sealed class QualityBucket {
    data class Labeled(val pixels: Int, val label: String) : QualityBucket()
    data class LocalFile(val name: String?) : QualityBucket()
    object Other : QualityBucket()
}

data class QualityOption(
    val bucket: QualityBucket,
    val indexInBucket: Int,         // 1-based, stable with respect to encounter order within group
    val label: String,              // e.g. "1080 HD 2"
    val sourceReference: VideoLink  // direct reference, never null
)
```

### Bucket mapping (Decision: NO quality guessing)
Only exact `Qualities` enum integers map to labeled buckets:

| `ExtractorLink.quality` | Bucket label |
|---|---|
| 2160 | `"4K UHD"` |
| 1440 | `"1440 QHD"` |
| 1080 | `"1080 HD"` |
| 720 | `"720 HD"` |
| 480 | `"480p"` |
| 360 | `"360p"` |
| 240 | `"240p"` |
| 144 | `"144p"` |
| 400 (`Qualities.Unknown.value`) | `Other` |
| any other integer | `Other` (do not bucket, do not guess) |

If `link == null` (i.e. it is an `ExtractorUri`, local file), it goes into `QualityBucket.LocalFile(name=uri.name)` and is labeled by the file name.

### Algorithm (`SourceQualityPresenter.group`)
```
fun group(links: Iterable<VideoLink>): List<QualityOption> {
    val grouped = linkedMapOf<QualityBucket, MutableList<VideoLink>>()  // preserves insertion order
    for (vl in links) {
        val (link, uri) = vl
        val bucket = when {
            uri != null              -> QualityBucket.LocalFile(uri.name)
            link == null             -> QualityBucket.Other            // defensive
            else                     -> QualityBucket.fromQuality(link.quality)
        }
        grouped.getOrPut(bucket) { mutableListOf() }.add(vl)
    }

    // Emit groups in priority order (highest pixels first; Other last; LocalFile separate)
    val result = mutableListOf<QualityOption>()
    for ((bucket, items) in grouped.entries.sortedWith(bucketOrderThenInsertion)) {
        items.forEachIndexed { i, vl ->
            val idx = i + 1
            val label = buildLabel(bucket, idx, items.size, vl)
            result += QualityOption(bucket, idx, label, vl)
        }
    }
    return result
}
```

### Label construction (`SourceLabelPolicy`)
- For `Labeled(pixels, bucketLabel)` with more than one source in the bucket: `"<bucketLabel> <idx>"` (e.g. `"1080 HD 1"`, `"1080 HD 2"`, `"720 HD 1"`).
- For `Labeled` with exactly one source: `"<bucketLabel>"` (no numeric suffix; cleaner UX when there is only one 1080p).
- For `Other` bucket: `"Other <idx>"` if multiple, `"Other"` if one. (Phase 4 can optionally show `link.name` parenthetically as a debug option if needed; for MVP the internal raw name is hidden per requirements.)
- For `LocalFile`: show the URI name as-is (local file names are user-visible by nature).

### Selection (click → playback)
- When the user taps a `QualityOption`, the player calls `loadLink(option.sourceReference, sameEpisode = true)` — exactly the existing method. No new overload, no new path through ExoPlayer.
- `option.sourceReference.first` is the original `ExtractorLink` with original `url`, `referer`, `headers`, `type`, `extractorData`, `source`, `name`, `quality` — all untouched.
- The verifier job (`loadExtractorJob(link.first)`) is unchanged.
- The auto-quality/source-priority system (`QualityDataHelper`, `QualityProfileDialog`, `ProfileSettings`) continues to operate on the underlying `ExtractorLink.quality`/`ExtractorLink.source` values — NetMax only changes **labels shown in the manual-select list**, not priority scoring.

### Source-order preservation
- Input ordering is the iteration order of `VideoState.links`, which is a `PersistentSet` (kotlinx-collections-immutable) fed by `RepoLinkGenerator`'s `callback(link to null)` in arrival order (deduped by URL). That order is preserved by the presenter per bucket.
- Re-opening the dialog for the same cached link set (within the 20-minute `RepoLinkGenerator.Cache` window) produces identical numbering because the underlying `Set` is stable.
- After cache expiry, links are re-generated, potentially in a different order — this is acceptable; the numbering is a presentation artefact, not an identifier.

### Deduplication (Decision 2)
- The presenter consumes the **final** `VideoState.links` (already de-duplicated by URL by existing code in `RepoLinkGenerator.generateLinks`: `if (link.url.isBlank() || !currentLinksUrls.add(link.url)) return@loadLinks`). We do NOT modify that pipeline in Phase 3. If later evidence proves same-URL sources with different headers/referer need separate selection, Phase 5+ will propose the **smallest isolated change** (likely scoped to a single `if` condition in `RepoLinkGenerator` keyed on a NetMax flag) with a compatibility-impact note, and will never mutate `ExtractorLink.url` or create fake URLs.

---

## 8. EXACT RAW-SOURCE PRESENTATION SURFACES TO APPLY `SourceLabelPolicy`

`SourceLabelPolicy` is called ONLY at render-time in these UI surfaces (this is a declaration of where the implementation will touch; Phase 3 only designs, does not edit):

| # | Surface | File:call-site | What changes |
|---|---|---|---|
| 1 | Player manual source dialog rows | `GeneratorPlayer.showMirrorsDialogue()`: string-building for `sourcesArrayAdapter` (lines ~1138–1143) | Replace `$name ${Qualities.getStringByInt(...)}` with `option.label` from `SourceQualityPresenter.group(...)`; retain `setOnItemClickListener` to feed `option.sourceReference` to `loadLink`. |
| 2 | Player overlay current-source label | `GeneratorPlayer.kt:1946` (`currentSelectedLink?.first?.name`) | Replace with `SourceLabelPolicy.userLabelFor(currentSelectedLink.first, mapping)` — uses the same `QualityOption.label` computed when building the dialog, cached in a `Map<ExtractorLink, String>` inside `GeneratorPlayer` (added field only; no change to `ExtractorLink`). |
| 3 | Chromecast metadata subtitle | `CastHelper.getMediaInfo(...)` (lines 33, 35) | Replace `"${link.name} ${Qualities.getStringByInt(link.quality)}"` with `SourceLabelPolicy.userLabelFor(link)` (free function — recomputes a bucket+index label from the passed list of current links, or falls back to `"${quality}p"` when no grouping context exists). |
| 4 | "Open in external app" M3U playlist | `OpenInAppAction.kt:54` | Replace `link.name` in EXTINF with `SourceLabelPolicy.userLabelFor(link)`. Clipboard/copy logs are left as raw `link.url` (line 25 of CopyClipboardAction stays using `link.name` for the toast because that action is debug-adjacent; can revisit). |
| 5 | CloudStreamPackage minimal video link | `CloudStreamPackage.kt:72` | Replace `name = link.name` with `name = SourceLabelPolicy.userLabelFor(link)`. |
| 6 | Torrent/filename edge | `Torrent.kt:227-228` (if applicable — inspected; it forwards `link.source`/`link.name` for torrent metadata, not user-visible quality) | Leave as-is; torrent names are file names, not quality labels. |
| 7 | Subtitle source suffix | `GeneratorPlayer.kt:644` | Untouched (subtitle source, not video source). |
| 8 | Source-priority dialog | `SourcePriorityDialog.kt:43`, `QualityProfileDialog.kt:24` | **Untouched** — these use `link.source` (extractor id) for user priority settings; rewriting would invalidate saved preferences. |
| 9 | All Log/debug calls | `Log.d(TAG, "Loaded ExtractorLink: $link")` etc. | **Untouched.** `SourceLabelPolicy` is never called from logging. `ExtractorLink.toString()` is not overridden. |

### Important invariant
`SourceLabelPolicy.userLabelFor(link)` does not mutate anything; it reads `link.quality` and, when available, an optional precomputed index (e.g. from a `Map<ExtractorLink, QualityOption>` built once per dialog). It never reads/writes plugin state, never hits network, never acquires locks.

---

## 9. CACHE STRATEGY

| Cache | Layer | TTL | Storage | Invalidation | Rationale |
|---|---|---|---|---|---|
| HTTP manifest/plugin-lists | Existing (`RepositoryManager.parseRepository`/`parsePlugins` uses `app.get(..., cacheTime = 5, cacheUnit = TimeUnit.MINUTES)`) | 5 min | OkHttp cache | Network responses | Re-used unchanged. |
| In-memory catalog | `ProviderCatalog` companion object: `data class CachedCatalog(val items: List<ProviderCatalogItem>, val fetchedAt: Long)` | 5 min | Kotlin `MutableMap<String, CachedCatalog>` keyed by a process-lifetime generation token | (a) TTL expiry; (b) `afterPluginsLoadedEvent` observer sets `dirty = true`; (c) `afterRepositoryLoadedEvent` sets `dirty = true`; (d) user Pull-to-Refresh passes `forceRefresh = true` | Mirrors `PluginsViewModel.repositoryCache` pattern. |
| Optional on-disk catalog cache | NetMax-owned SharedPreferences key `NETMAX_CATALOG_CACHE_v1` holding a versioned JSON snapshot | 1 hour | `CloudStreamApp.setKey/getKey` — NETMAX-key only, **never touches DataStore.kt or existing keys** | On-disk cache is a "cold start" accelerator; load always returns in-memory first then refreshes in background; version field (`version = 1`) forces future reshape without migrating | Optional for Phase 3. Easy to defer. |
| SortCode bootstrap sentinel | `NETMAX_SORTCODE_BOOTSTRAP_KEY: Set<String>` in SharedPreferences (NetMax key) | Forever (until app data clear) | `CloudStreamApp.setKey/getKey` | Written only on successful `addRepository`; never cleared by NetMax | Guarantees idempotency, prevents duplicate registration across launches. |
| Link→label mapping (player) | `GeneratorPlayer` field `MutableMap<ExtractorLink, QualityOption>` (new, UI-layer only) | Lifetime of the player fragment | In-memory | Rebuilt each time `showMirrorsDialogue` builds its list | Lets overlay label (surface #2) show the same "1080 HD 2" label as the dialog. |

NetMax **does not**:
- Edit `DataStore.kt`
- Add new tables/classes to DataStore
- Migrate, reset, or delete any existing key (`REPOSITORIES_KEY`, `PLUGINS_KEY`, `PLUGINS_KEY_LOCAL`, `PREBUILT_REPOSITORIES`, `USER_PROVIDER_API`, `PREFERENCES_NAME`, any download/watch-history keys)
- Use SQL/Room
- Add long-running disk caches for catalog content beyond a short TTL.

---

## 10. THREADING / COROUTINE STRATEGY

| Concern | Mechanism | Rationale |
|---|---|---|
| Startup bootstrap | Existing `ioSafe { }` block in `MainActivity.onCreate` → `supervisorScope` inside bootstrap | Does not block main thread; failure isolated per-repo; matches existing plugin-load cadence. |
| Catalog loads | `ProviderStoreViewModel.viewModelScope.launchSafe { }` (same dispatcher existing ViewModels use) | Properly cancels when the Fragment is destroyed; survives rotation. |
| Parallel repo fetches | `amap { … }` over repos (same primitive `PluginsViewModel` uses for parallel `getRepoPlugins`) | Bounded parallelism consistent with the rest of the app; no new dispatcher/executor. |
| Install/uninstall dispatch | `viewModelScope.launchSafe { … }` on IO; results posted via `MutableLiveData.postValue` | Toasts on main via `main { … }`/`runOnMainThread` (existing helpers). |
| Event observation (`afterPluginsLoadedEvent`, `afterRepositoryLoadedEvent`) | `main { }` (or coroutine on `Dispatchers.Main`) observer that flips `ProviderCatalog.dirty` and posts a refresh to the ViewModel | Events are fired from various points; always re-synchronize to main when updating LiveData. |
| UI search/filter | In-memory filter on the ViewModel's collected list (no I/O). Fuzzy match uses existing `Levenshtein.partialRatio` (same algorithm `PluginsViewModel.sortByQuery` uses) applied to `displayName` only (no `description` in MVP to stay fast). | Preserves the existing performance characteristics; reuses proven utility. |
| Thread-safety of caches | `ProviderCatalog` uses a `Mutex` (same pattern as `RepositoryManager.repoLock`) around cache read/write; `PluginManager.lock` and RepositoryManager locks are NOT touched. | Prevents redundant concurrent fetches while not meddling with existing locks. |

NetMax does NOT introduce new thread pools, new `HandlerThread`s, or new `WorkManager` jobs for the MVP. (Background periodic catalog refresh is explicitly out of scope for Phase 3; auto-update of plugins is already handled by the existing `___DO_NOT_CALL_FROM_A_PLUGIN_updateAllOnlinePluginsAndLoadThem` flow.)

---

## 11. ERROR HANDLING

| Failure | Behaviour |
|---|---|
| Single SortCode repo URL unparseable / unreachable | That entry is skipped; other SortCodes proceed; top-level `runCatching` prevents cascade; a log entry via `logError(t)`. No user-visible error for background bootstrap (silent failure, as the repo simply won't appear until next launch). |
| Repository manifest returns malformed JSON during catalog load | `RepositoryManager.parseRepository` / `parsePlugins` already return `null`/emptyList with `logError`; catalog item for that repo is omitted; other repos load; UI shows partial list; a gentle "some sources unavailable" subtitle can be added (Phase 4) — for Phase 3 just fail silent per-repo. |
| Plugin download fails (network/hash mismatch) | `PluginManager.downloadPlugin` returns `false`; ViewModel surfaces a short toast using existing `R.string.download_failed` / `R.string.error` string; list refreshes and the item returns to "INSTALL" state. |
| Plugin load fails (bad dex/manifest/class) | Existing code already logs and toasts `R.string.plugin_load_fail`; NetMax catches the `false` return and refreshes state. File is left in place? existing behaviour — NetMax does not change it. |
| Plugin hash mismatch | `RepositoryManager.downloadPluginToFile` throws `IllegalStateException` inside `safeAsync`, resulting in `downloadPlugin` returning `false`; handled above. |
| Uninstall fails (file locked etc.) | `PluginManager.deletePlugin` returns `false`; toast error. |
| Runtime API lookup (post-install) yields no MainAPI instances | `runtimeProviders` is an empty list; `installState.isOutdated` is still computed from `PluginData.version` vs `SitePlugin.version`; the item is shown as "Installed" (same behaviour as existing Extensions UI when a plugin fails to register any provider). |
| Catalog cache deserialization failure (corrupt JSON) | `getKey<T>` returns null on parse error (existing behaviour); NetMax treats it as cold-start and refetches. |
| `PluginManager.downloadPlugin` requires Activity but Fragment is not attached | Install calls are guarded by `activity == null` checks (same as existing `PluginsViewModel.handlePluginAction`); if null the call is ignored and the user sees a toast. |
| Existing Extension UI throws / is broken by NetMax addition | It cannot be — NetMax only adds a new destination; existing nav targets/adapters/fragments are untouched. |

All caught exceptions are reported via existing `logError(t)` — no new logging framework is introduced.

---

## 12. COMPATIBILITY RISKS

| Risk | Likelihood | Impact | Mitigation |
|---|---|---|---|
| Existing repo list starts containing NetMax's SortCode repos; legacy Extensions UI lists them and exposes their URLs. | Certain (by design of Decision 3). | Low — we are NOT allowed to edit RepositoryManager/PluginManager to hide them. The primary user-facing navigation opens Provider Store, not the legacy Extensions screen. | Legacy Extensions UI is not advertised in primary NETMAX navigation (Phase 4 can hide the Settings→Extensions menu item via resource overrides without touching the fragments themselves). URLs are visible only to users who dig into Settings→Extensions, which is acceptable per the decision. |
| `SourceQualityPresenter` is fed an unexpected `quality` integer from a third-party extension. | Possible | Low — such links fall into "Other" bucket; they remain playable via `sourceReference`, they just get generic labels. This is the conservative "never fabricate quality" behaviour. | Phase 4 can add a hidden "Show raw source names" debug toggle for QA that bypasses the presenter. |
| Same-URL sources with differing headers (Decision 2). | Rare (existing code already dedups by URL). | Medium — only one of the headers/referer variants survives to `VideoState.links`; user cannot choose the others. | Documented limitation accepted for Phase 3. If/when real-world examples appear, propose an isolated change to `RepoLinkGenerator` to change dedup key from `url` to `url+sorted(headers)+referer` guarded by a feature flag; compatibility impact: minor memory increase for link cache, no API changes, no database migration required. |
| New nav destination conflicts with OEM/skin nav. | Low | Low | New id is namespaced (`navigation_netmax_provider_store`). No existing ids are reused/renumbered. |
| `afterPluginsLoadedEvent` fires very frequently causing catalog churn. | Medium | Low | Cache with dirty-flag + 5-second debounce in the observer (simple `timestamp` check) to avoid redundant refetches. |
| Post-install `runtimeProviders` cross-walk via `sourcePlugin == filePath` fails on some plugins that don't set `sourcePlugin` (shouldn't happen because `registerMainAPI` always sets it, but reflection/broken plugins exist). | Rare | Low | Graceful degradation: catalog shows pre-install `SitePlugin.name` only. |
| Branding string mismatch ("CloudStream" still appears in some toasts/menus). | Certain | Low for Phase 3. | Phase 4 branding pass overrides `R.string.app_name` and `R.string.play_with_app_name` and other user-facing strings via resource overlay (no code changes). |
| `PluginManager.downloadPlugin` showing Cloudstream-branded toasts (`plugin_loaded`, `plugin_downloaded`). | Certain | Very Low for Phase 3. | Acceptable — the toasts use existing resources. Phase 4 can introduce NetMax-specific strings and optionally replace via a small wrapper; not required for design. |
| Concurrent install and bootstrap racing to add the same repo. | Low | None | `RepositoryManager.addRepository` is mutex-protected and uses `distinctBy { it.url }`; `PluginManager.getPluginPath` is idempotent. |
| SortCode IDs change later and re-bootstrap as new. | Low (controlled by us) | Low | Bootstrap key stores IDs, not URLs; if IDs are preserved across updates, re-registration does not occur even if URLs change. If URL changes, remove the old repo manually (future maintenance script). |

---

## 13. ROLLBACK STRATEGY

Because NetMax is implemented as **additive files + one additive call site in MainActivity**, rollback is trivial and safe:

1. **One-line remove** from `MainActivity.onCreate`'s `ioSafe` block — delete the `NetmaxRepositoryBootstrap.bootstrapOnce(this)` call. No other code in that block changes.
2. **Remove/delete** the new package `com.lagradost.cloudstream3.netmax.*` (12 Kotlin files) and the new res/nav entries.
3. The new nav destination/action id can be left orphaned in XML with no effect (safer than editing nav XML post-rollback) or removed; either is fine.
4. **No database migration, no SharedPreferences key migration, no file-system change to undo.** The NETMAX_* SharedPreferences keys are inert if no code reads them. Existing plugins in `filesDir/Extensions/` are untouched, existing repositories remain exactly as they were after bootstrap (they are valid Cloudstream repositories). If desired, a future cleanup can remove SortCode-added repos on next launch, but rollback does not require it because they are harmless and the existing Extension UI handles them normally.
5. **Player UI changes** (GeneratorPlayer label swap) are isolated to label-text construction. Rolling back that single hunk restores the original `"$name ${quality}p"` strings immediately.
6. **No persisted schema change**: no Room, no SQL, no DataStore refactor.

This means Phase 3 implementation can ship behind a boolean flag (`NetmaxConfig.NETMAX_ENABLED = true`) with a single gating `if (NetmaxConfig.NETMAX_ENABLED) { … }` around the bootstrap call and the Player UI swap, giving us a runtime kill-switch without re-release risk if ever needed.

---

## 14. FILES THAT MUST REMAIN UNTOUCHED

The following are hard blockers; Phase 3 (and all future phases) must not modify them unless the requirements document explicitly relaxes a constraint.

| File (absolute path relative to repo root) | Reason |
|---|---|
| `app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt` | Core repository resolution, plugin-list fetch, plugin-file download, repo persistence. Protected. |
| `app/src/main/java/com/lagradost/cloudstream3/plugins/PluginManager.kt` | Core dex loading, manifest parsing, plugin lifecycle, install/uninstall/update, online/local plugin registries. Protected. |
| `library/src/commonMain/kotlin/com/lagradost/cloudstream3/MainAPI.kt` | `MainAPI` abstract class, `APIHolder`, Load/Search/Episode data classes, `Qualities` enum, many extension helpers. Protected. |
| `library/src/commonMain/kotlin/com/lagradost/cloudstream3/utils/ExtractorApi.kt` | `ExtractorApi`, `ExtractorLink`, `DrmExtractorLink`, `ExtractorLinkType`, built-in `extractorApis` list, `loadExtractor` dispatcher. Protected. |
| `app/src/main/java/com/lagradost/cloudstream3/utils/DataStore.kt` | SharedPreferences wrapper; protected. (NetMax uses the lower-level `CloudStreamApp.setKey/getKey` primitives with NETMAX_ keys, which already exist and are used by RepositoryManager.) |

Additionally protected by project requirements (not necessarily because they are "core", but because the requirements forbid breaking them):
- Existing provider/plugin IDs (`SitePlugin.internalName`, `MainAPI.name`, any plugin-registered IDs) — not renamed.
- Existing extractor system — `extractorApis` list and registration flow not modified.
- Existing player/playback pipeline — `CS3IPlayer`, `IPlayer`, `PlayerGeneratorViewModel`, `VideoState`, `RepoLinkGenerator` (only label-text rendering at one callsite is adjusted in implementation; no data-flow changes).
- Existing user data (database, download cache, watch history, settings) — no reset/migration/deletion.
- LICENSE, README.md, copyright headers, third-party notices — preserved verbatim.

---

## 15. DEPENDENCY DIAGRAM

```
┌────────────────────────────────────────────────────────────────────────────────┐
│                          EXISTING CLOUDSTREAM CORE                            │
│  (All boxes below UNMODIFIED — Phase 3 only reads from / calls into them)      │
└────────────────────────────────────────────────────────────────────────────────┘
  │              │                    │                  │                │
  │ uses         │ uses               │ uses             │ uses           │ events
  ▼              ▼                    ▼                  ▼                ▼
┌───────────┐ ┌────────────────┐ ┌──────────────┐ ┌──────────────┐  ┌──────────────┐
│Repository │ │  PluginManager │ │  APIHolder   │ │ ExtractorApi │  │ afterPlugins │
│ Manager   │ │ (download/load │ │ (allProviders│ │ (Extractor-  │  │ LoadedEvent  │
│ (parse/   │ │  /unload/delete│ │  /apis, get- │ │  Link, load- │  │ afterRepo... │
│  add/     │ │  /getPluginPath│ │  ApiFromName)│ │  Extractor,  │  │              │
│  getRepo- │ │  /getPlugins-  │ │              │ │  extractor-  │  └──────┬───────┘
│  Plugins) │ │   Online/Local)│ │              │ │  Apis list)  │         │ observes
└─────┬─────┘ └──────┬─────────┘ └──────┬───────┘ └──────┬───────┘         │
      │              │                  │                │                 │
      │              │ reads (runtime)  │ reads (runtime)│ produces        │
      │              ▼                  ▼                ▼                 │
      │      ┌───────────────────────────────────────────────────────┐      │
      │      │ RepoLinkGenerator → PlayerGeneratorViewModel.VideoState│      │
      │      │   .links: PersistentSet<VideoLink>                    │      │
      │      └───────────────────────────┬───────────────────────────┘      │
      │                                  │ reads (final source objects)     │
      │                                  ▼                                 │
      │                    ┌───────────────────────────┐                   │
      │                    │ SourceQualityPresenter    │                   │
      │                    │  (pure, stateless)        │                   │
      │                    │  └─► QualityOption[]      │                   │
      │                    └─────────────┬─────────────┘                   │
      │                                  │ labels (no mutation)            │
      │                                  ▼                                 │
      │                    ┌───────────────────────────┐                   │
      │                    │ SourceLabelPolicy         │                   │
      │                    │  (pure renderer helper)   │                   │
      │                    └─────────────┬─────────────┘                   │
      │                                  │ used at UI render sites only    │
      │                                  ▼                                 │
      │            ┌────────────────────────────────────────┐              │
      │            │ Player UI (GeneratorPlayer)            │              │
      │            │ CastHelper / OpenInApp / CloudStream-  │              │
      │            │ Package / overlay label                │              │
      │            └────────────────────────────────────────┘              │
      │                                                                   │
      │  (bootstrap registers repos; catalog fetches metadata; install    │
      │   calls PluginManager.downloadPlugin)                             │
      ▼                                                                   │
┌────────────────────────────────────────────────────────────────────────┐  │
│                       NETMAX PRESENTATION LAYER (NEW)                   │  │
├────────────────────────────────────────────────────────────────────────┤  │
│                                                                        │  │
│  ┌────────────────────────┐                                            │  │
│  │ BuiltInSortCodes       │  (empty list)                              │  │
│  │  → NetmaxRepository-   │  ──calls──► RepositoryManager.addRepository│  │
│  │    Bootstrap           │                                            │  │
│  └────────────┬───────────┘                                            │  │
│               │ (fires after repo add)                                 │  │
│               ▼                                                        │  │
│  ┌────────────────────────┐      reads from       ┌──────────────────┐  │  │
│  │ ProviderCatalog        │ ─────────────────────►│RepositoryManager │  │  │
│  │  (in-memory TTL cache) │                       │PluginManager     │  │  │
│  │                        │ ──runtime enrich────►│APIHolder         │  │  │
│  └────────────┬───────────┘                       └──────────────────┘  │  │
│               │ exposes List<ProviderCatalogItem>                       │  │
│               ▼                                                        │  │
│  ┌────────────────────────┐      dispatches install → PluginManager.    │  │
│  │ ProviderStoreViewModel │                                              │  │
│  │  (AndroidViewModel)    │                                              │  │
│  └────────────┬───────────┘                                              │  │
│               │ LiveData<ProviderStoreState>                             │  │
│               ▼                                                          │  │
│  ┌────────────────────────┐                                              │  │
│  │ ProviderStoreFragment  │ ──search──► filter (Levenshtein, in-memory)  │  │
│  │  + ProviderStoreAdapter│ ──INSTALL──► ViewModel.install(item)         │  │
│  └────────────────────────┘                                              │  │
│                                                                          │  │
│  NetmaxKeys: NETMAX_SORTCODE_BOOTSTRAP_KEY, NETMAX_CATALOG_CACHE_v1      │  │
│  (SharedPreferences via CloudStreamApp.setKey/getKey only; DataStore.kt   │  │
│   not modified)                                                          │  │
│                                                                          │  │
└────────────────────────────────────────────────────────────────────────┘  │
                                                                           │
   Event subscription (afterPluginsLoadedEvent, afterRepositoryLoadedEvent) │
   ─────────────────────────────────────────────────────────────────────────┘

Legend:
  ──►  method call / data flow
  ···►  event subscription
  All NetMax boxes are NEW FILES in com.lagradost.cloudstream3.netmax.
  All existing boxes are UNTOUCHED except for a single bootstrap call added at the
  end of an existing ioSafe { } block in MainActivity.onCreate and a label-text
  substitution at one location in GeneratorPlayer.showMirrorsDialogue()
  (both additions, no logic removal).
```

---

## 16. OPEN DECISIONS DEFERRED TO PHASE 4+

These are explicitly **not** part of Phase 3 design or implementation:

1. Whether "Other" bucket displays raw `ExtractorLink.name` parenthetically (QA toggle).
2. Whether the existing Settings → Extensions menu item is hidden from the main Settings screen via resource/menu override (Decision 3 says it must remain *functional*; visibility is UX).
3. Whether to ship a persistent on-disk catalog cache (in-memory is sufficient for MVP).
4. Whether to hide the Home API switcher (`HomeFragment` chips/popup) behind a NetMax "All Providers" facade.
5. Whether to rename the launcher label `app_name` to "NETMAX" now (branding pass).
6. Whether to add background periodic catalog refresh outside existing plugin-update flows.
7. How to treat local side-loaded plugins in the Provider Store (hidden or filtered under "Installed").
8. Whether to introduce a feature-flag (`NetmaxConfig.NETMAX_ENABLED`) around the bootstrap and player label swap for kill-switch safety (recommended; listed in rollback).
9. The actual content of `BuiltInSortCodes.entries` (remains empty until real verified codes are supplied by stakeholders).

---

## 17. PHASE 3 IMPLEMENTATION CHECKLIST (for approval)

Will proceed only after explicit approval. Each step keeps all protected files untouched:

- [ ] Create new package `com.lagradost.cloudstream3.netmax` with files 1–12 (Kotlin).
- [ ] Add layouts 15–17 and nav entry 18.
- [ ] Add single bootstrap call at the end of MainActivity's plugin-load `ioSafe` block.
- [ ] Add the SourceQualityPresenter + SourceLabelPolicy label swap at the GeneratorPlayer source-dialog labels (and nowhere else in the player for Phase 3-MVP; surfaces in §8 table rows 2–5 follow in Phase 4 if MVP proves solid).
- [ ] Manual smoke tests: (a) cold start with empty `BuiltInSortCodes` → behaves exactly as current Cloudstream; (b) install plugin via new Provider Store → plugin loads and plays; (c) uninstall → plugin removed; (d) source dialog shows "1080 HD 1/2/..." labels when multiple sources exist; (e) clicking a labelled option plays the correct underlying link; (f) existing Extensions UI still works; (g) cast/external-open labels use sanitized names.
- [ ] No new SortCodes added.

*End of Phase 3 design document. Awaiting approval before any production file is modified.*
