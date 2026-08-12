# NETMAX — PHASE 2 READ-ONLY AUDIT REPORT

**Repository:** `https://github.com/devendrsinghchundawat78-ship-it/Netmax-pro`
**Baseline:** Untouched Cloudstream 3 source (confirmed by code inspection).
**Scope:** Trace exact flow from SortCode/Repository → Playable URL/Player; verify integration points for the four new layers (SourceQualityPresenter, ProviderCatalog, ProviderStoreViewModel, BuiltInSortCodes, netmax_strings); verify feasibility/risks WITHOUT modifying any production file.

---

## 0. GROUND RULE VERIFICATION (PROTECTED SURFACES)

The following files are confirmed present and **MUST NOT BE MODIFIED** per requirements. All hook points proposed below avoid touching them.

| File | Path | Role |
|---|---|---|
| RepositoryManager.kt | `app/.../plugins/RepositoryManager.kt` | Repo URL parsing, manifest fetch, plugin-list fetch, plugin download to file, repo persistence (`REPOSITORIES_KEY`), SHA-256 hash check. |
| PluginManager.kt | `app/.../plugins/PluginManager.kt` | Plugin dex loading (`PathClassLoader`), manifest.json parsing, `BasePlugin` instantiation, online/local plugin load/update/uninstall, `PluginData` persistence (`PLUGINS_KEY`, `PLUGINS_KEY_LOCAL`), `Plugin`/`BasePlugin.load()` invocation. |
| MainAPI.kt | `library/.../MainAPI.kt` | Provider abstract class (`MainAPI`), `APIHolder` (registry of providers: `allProviders`, `apis`, `apiMap`), Search/Load/Episode data classes, `LoadResponse`, `Episode`, `ExtractorLink` peers, `Qualities` enum, `loadLinks(...)` contract. |
| ExtractorApi.kt | `library/.../utils/ExtractorApi.kt` | `ExtractorApi` abstract class, `ExtractorLink`/`DrmExtractorLink`/`ExtractorLinkType`, built-in `extractorApis` registry, `loadExtractor(...)` dispatcher, `Qualities` (P144..P2160). |
| DataStore.kt | `app/.../utils/DataStore.kt` | SharedPreferences wrapper (`PREFERENCES_NAME = "rebuild_preference"`), `setKey`/`getKey`/`removeKey` JSON persistence. Used by plugin/repo keys. |

Phase-1 "new" files (SourceQualityPresenter.kt, ProviderCatalog.kt, ProviderStoreViewModel.kt, BuiltInSortCodes.kt, netmax_strings.kt) are **NOT present in this baseline** — they are planned new files. No existing production file needs to be edited to add them; they can be dropped into a new package (recommended: `com.lagradost.cloudstream3.netmax.*`).

---

## 1. END-TO-END FLOW TRACE (EXACT CLASSES / METHODS)

### 1.1 SortCode → Repository resolution
- **Entry point (today, user-driven):** `ExtensionsFragment.addRepositoryClick` → `RepositoryManager.parseRepoUrl(url)` (`RepositoryManager.kt:127`) accepts:
  - full http(s) URL
  - `cloudstreamrepo://...` or `https://cs.repo/?...`
  - short code via `cutt.ly/<code>` or `!<code>` → `py.md/<code>` (URL shortener redirect).
- **Built-in SortCodes hook (NETMAX):** Add `BuiltInSortCodes.kt` exposing a `List<BuiltInSortCode>` (code → real repo URL). On app startup (e.g., `MainActivity.onCreate` after the `afterPluginsLoadedEvent` is registered, or from an `Application`-style init) call `RepositoryManager.addRepository(RepositoryData(iconUrl, name, url))` for each SortCode URL — **BUT** guard with a "first-seen sentinel key" in SharedPreferences (a new NetMax-specific key, NOT reusing `DataStore` internals and NOT touching `REPOSITORIES_KEY` schema) so repos are added exactly once / idempotently.
  - ⚠️ Do **not** write real SortCodes now — just stub an empty list.

### 1.2 Repository metadata
- `RepositoryManager.parseRepository(url)` (`RepositoryManager.kt:153`) — GETs the repo root JSON and parses `Repository(iconUrl, name, description, manifestVersion, pluginLists: List<String>)`.
- Repo is persisted via `addRepository(repository: RepositoryData)` using `setKey(REPOSITORIES_KEY, …)` (SharedPreferences array, NOT DataStore-class API but `CloudStreamApp.setKey`).
- Prebuilt repos come from `PREBUILT_REPOSITORIES: Array<RepositoryData>` loaded from `"PREBUILT_REPOSITORIES"` key (empty by default; not auto-populated in code). NetMax SortCodes should populate via `addRepository`, not by overriding `PREBUILT_REPOSITORIES`.

### 1.3 Plugin discovery
- `RepositoryManager.getRepoPlugins(repositoryData)` (`RepositoryManager.kt:169`) — calls `parseRepository(...)`, then fans out over `repo.pluginLists` with `parsePlugins(pluginUrls)` (GET JSON array of `SitePlugin`) and wraps each as `PluginWrapper(Repository, RepositoryData, SitePlugin)`.
- `SitePlugin` fields available **directly from the repo JSON**:
  - `url` (.cs3/.zip download URL), `status` (0=Down/1=Ok/2=Slow/3=Beta), `version`, `apiVersion`, `name`, `internalName`, `authors`, `description`, `repositoryUrl`, `tvTypes`, `language`, `iconUrl`, `fileSize`, `fileHash`.
- This is already the source of metadata used by the existing Extensions UI. No new metadata channel needed.

### 1.4 Plugin installation (INVARIANT: use existing mechanism)
- **Existing install path** (Extensions UI): `PluginsViewModel.handlePluginAction(...)` (`PluginsViewModel.kt:140`) → if file not exists → `PluginManager.downloadPlugin(activity, metadata.url, metadata.fileHash, metadata.internalName, repositoryData.url, isEnabled)` (`PluginManager.kt:645`).
- `PluginManager.downloadPlugin(...)`:
  1. Computes on-disk path via `getPluginPath(context, internalName, repositoryUrl)` → `filesDir/Extensions/<sanitized(repoUrl)>/<sanitized(internalName)>.cs3` (`PluginManager.kt:628`).
  2. Calls `RepositoryManager.downloadPluginToFile(...)` (atomic temp-file + SHA-256 hash verification if `fileHash` provided).
  3. Builds `PluginData(internalName, pluginUrl, isOnline=true, filePath, PLUGIN_VERSION_NOT_SET)`.
  4. `unloadPlugin(file.absolutePath)` (safe no-op if missing) then `loadPlugin(context, newFile, data)`.
- **`PluginManager.loadPlugin`** (`PluginManager.kt:496`): `PathClassLoader` → reads `manifest.json` from JAR → loads `manifest.pluginClassName` → instantiates `BasePlugin` → sets `filename` → registers in `plugins: Map<filePath, BasePlugin>`, `urlPlugins: Map<url, BasePlugin>`, `classLoaders` → calls `pluginInstance.load(context)` (for `Plugin`) or `pluginInstance.load()`.
- ✅ NetMax Provider Store "INSTALL" MUST call this exact function:
  ```
  PluginManager.downloadPlugin(activity,
      plugin.url, plugin.fileHash, plugin.internalName,
      pluginWrapper.repositoryData.url,
      plugin.status != PROVIDER_STATUS_DOWN)
  ```
  No new downloader, no new dex loader, no new manifest parser.

### 1.5 Installed provider → Loading
- Plugin authors, inside `Plugin.load(context)` (or `BasePlugin.load()`), call:
  - `registerMainAPI(instanceOfMainAPI)` → `BasePlugin.registerMainAPI` (`BasePlugin.kt:19`) sets `element.sourcePlugin = filename`, adds to `APIHolder.allProviders`, calls `APIHolder.addPluginMapping(element)` (which appends to `APIHolder.apis` and rebuilds `apiMap: Map<name, index>`).
  - `registerExtractorAPI(instanceOfExtractorApi)` → sets `element.sourcePlugin`, adds to the global `extractorApis` atomic list (ExtractorApi.kt).
- After all plugins load, `MainActivity.onAllPluginsLoaded` (line ~812) dedupes `allProviders` by `lang+name+mainUrl+class.qualifiedName` and assigns to `APIHolder.apis`, clearing `apiMap` (lazy rebuilt on next access).
- At runtime providers are resolved by name via `APIHolder.getApiFromNameNull(apiName)` (MainAPI.kt:152) → uses `apiMap[name]` index.

### 1.6 Source generation
- When a user taps an episode/movie, `RepoLinkGenerator.generateLinks(...)` (`RepoLinkGenerator.kt:42`) is called with the `ResultEpisode` (holds `apiName`, `data`).
- Resolves API via `getApiFromNameNull(current.apiName)`, constructs `APIRepository(api)` and invokes `APIRepository.loadLinks(data, isCasting, subtitleCallback, callback)` (`APIRepository.kt:204`).
- `APIRepository.loadLinks` calls `api.loadLinks(data, isCasting, subtitleCallback, callback)` inside a `withTimeout(api.loadLinksTimeoutMs)`.
- Inside the provider's `loadLinks(...)`, implementations:
  - Emit `SubtitleFile` objects through `subtitleCallback`.
  - Emit `ExtractorLink` objects through `callback` (using `newExtractorLink(source, name, url, type) { … }`), **OR** call `loadExtractor(embedUrl, referer, subtitleCallback, callback)` to delegate to a registered `ExtractorApi`.
- Each emitted `ExtractorLink` is deduplicated by URL in `RepoLinkGenerator` (`currentLinksUrls.add(link.url)`), cached in a per-episode `Cache(linkCache, subtitleCache, saturated)` for 20 minutes, and forwarded to the `PlayerGeneratorViewModel` via `callback(link to null)`.

### 1.7 Source quality / ExtractorLink structure
Every `ExtractorLink` has (ExtractorApi.kt):
- `source: String` — the extractor/source name (used for `getApiFromNameNull(link.source)` for `extractorVerifierJob` and for future re-extraction).
- `name: String` — user-visible label from the extractor/provider (e.g. `"HD"`, `"Server 1"`, `"1080p"`). This is what the current player dialog shows.
- `url: String` — final playable or embed URL.
- `referer: String`, `headers: Map<String,String>`.
- `quality: Int` — pixel height integer, drawn from `Qualities` enum: `Unknown=400, P144=144, P240=240, P360=360, P480=480, P720=720, P1080=1080, P1440=1440, P2160=2160`.
- `type: ExtractorLinkType` — VIDEO / M3U8 / DASH / TORRENT / MAGNET.
- `extractorData: String?` — passed back to `MainAPI.extractorVerifierJob(extractorData)` during playback.
- `isM3u8: Boolean`, `isDash: Boolean` (derived).

`Qualities.getStringByInt(qual)` returns `"4K"` for 2160, `"Auto"` for 0, `"${qual}p"` otherwise (e.g. `"1080p"`).

### 1.8 Extractor dispatch
- `loadExtractor(url, referer, subtitleCallback, callback)` (ExtractorApi.kt) iterates registered `extractorApis` in reverse (so newly registered wins) and dispatches by URL prefix match against `extractor.mainUrl` (with a Levenshtein-distance fallback at >80 for mirror domains).
- `ExtractorApi.getUrl(url, referer, subtitleCallback, callback)` is expected to emit more `ExtractorLink`s (direct playables) via `callback`.

### 1.9 Playable URL → Player
- `PlayerGeneratorViewModel.loadLinks(...)` (PlayerGeneratorViewModel.kt:336) resets immutable `VideoState(links=[], subtitles=[], loading=Loading, generatorState=...)` and launches a job on `generator.generateLinks(...)`. Every emitted `VideoLink = Pair<ExtractorLink?, ExtractorUri?>` is appended via `modifyState { add(link) }`.
- The UI player (`GeneratorPlayer`) calls `viewModel.state.sortLinks(qualityProfile)` (VideoState.sortLinks at line 99 in PlayerGeneratorViewModel.kt) to order by priority (from `QualityDataHelper.getLinkPriority`) and filter negative/hidden/errored.
- When a link is chosen (auto or user tap), `GeneratorPlayer.loadLink(link, sameEpisode)` (line 499):
  - Sets `currentSelectedLink = link`.
  - Runs `loadExtractorJob(link.first)` which invokes `getApiFromNameNull(link.source)?.extractorVerifierJob(link.extractorData)` for polling/keepalive (e.g. sflix).
  - Calls `player.loadPlayer(context, sameEpisode, url=null?:link, uri=null?:uri, startPosition, subtitles, autoSelectedSubtitle, preview=true)` (`CS3IPlayer.loadPlayer`, line 271) → for `link != null` calls `loadOnlinePlayer(context, link)` which builds an ExoPlayer `MediaItem` from `link.url`, attaches headers/referer via `link.getAllHeaders()`, sets the correct MIME type from `link.type.getMimeType()`, wires DRM (if `DrmExtractorLink`).
- The existing ExoPlayer-based playback pipeline (CS3IPlayer, IPlayer, subtitle helper, download helper, chromecast path) is fully untouched.

---

## 2. PLAYER SOURCE DIALOG — CURRENT DISPLAY (to be re-skinned)

In `GeneratorPlayer.showMirrorsDialogue()` (line ~1013), the source list is built as:
```kotlin
sourcesArrayAdapter.addAll(filteredLinks.map { displayLink ->
    val (link, uri) = displayLink.link
    val name = link?.name ?: uri?.name ?: "NULL"
    "$name ${Qualities.getStringByInt(link?.quality)}"
})
```
So each row is currently **`${ExtractorLink.name} ${quality}p`** (e.g. `"Server 1 1080p"`). The selected row (by index) feeds `filteredLinks[sourceIndex].link` straight into `loadLink(...)`.

This confirms the existing dialog is a *single flat list of ExtractorLink instances*. The NetMax "1080 HD 1/2/3, 720 HD 1/2" requirement is a **presentational grouping** of the exact same `ExtractorLink` objects — see §3.D.

---

## 3. INTEGRATION VERIFICATION (A–H)

### A. ProviderCatalog — how it reads metadata from existing repo/plugin system

**Recommendation:** Make `ProviderCatalog` a READ-ONLY facade over the existing repository+plugin loading APIs. It does NOT touch persistence, does NOT bypass `RepositoryManager`.

Concrete read points it should use:

| Need | Source |
|---|---|
| List of repositories (including SortCode-added ones) | `RepositoryManager.getRepositories()` + `RepositoryManager.PREBUILT_REPOSITORIES` (same list `ExtensionsViewModel` uses). |
| Plugins for a repo | `RepositoryManager.getRepoPlugins(repositoryData): List<PluginWrapper>?` — already networked & cached via HTTP 5-min cache. Wrap in an in-memory catalog cache (see H). |
| Display name | `PluginWrapper.plugin.name` (user-visible name set by plugin author). |
| Internal / plugin ID (immutable, MUST NOT be renamed) | `PluginWrapper.plugin.internalName` + `PluginWrapper.repositoryData.url` — composite unique key (the existing `PluginAdapter` diff uses exactly this pair; see `PluginAdapter` diffCallback line 49). |
| Icon | `PluginWrapper.plugin.iconUrl` (load with existing `ImageLoader.loadImage(...)` utility, same as `PluginAdapter`). |
| Language | `PluginWrapper.plugin.language` (BCP-47 tag). Map via `SubtitleHelper.getNameNextToFlagEmoji(language)` or `fromCodeToLangName` — same helpers used by the existing plugin UI. |
| Description / authors / version / size / NSFW status | `description`, `authors`, `version`, `fileSize`, `tvTypes?.contains(TvType.NSFW.name)`. |
| Installed state | Same helper used by `PluginsViewModel.Companion.isDownloaded(context, internalName, repositoryUrl)` → `PluginManager.getPluginPath(context, internalName, repositoryUrl).exists()`. Do NOT recompute via file scanning. |
| Enabled/disabled | `plugin.status == PROVIDER_STATUS_DOWN` (mirrors existing behavior). |
| Outdated state | Build a `PluginManager.OnlinePluginData(PluginData, PluginWrapper)` for installed plugins exactly as `ExtensionsViewModel.loadStats()` does; compare `online.plugin.version > saved.version`. |

**No new fields, no new serialization, no edits to `PluginWrapper`/`SitePlugin`/`RepositoryData`.**

### B. Provider Store INSTALL — how it invokes the existing install mechanism

Single call site, exactly as used by `PluginsViewModel.handlePluginAction` (PluginsViewModel.kt lines 140–170):
```kotlin
val success = PluginManager.downloadPlugin(
    activity,
    pluginWrapper.plugin.url,
    pluginWrapper.plugin.fileHash,
    pluginWrapper.plugin.internalName,
    pluginWrapper.repositoryData.url,
    pluginWrapper.plugin.status != PROVIDER_STATUS_DOWN
)
```
For uninstall (if UI later needs it): `PluginManager.deletePlugin(file)` where `file = PluginManager.getPluginPath(context, plugin.internalName, pluginWrapper.repositoryData.url)`.

Both calls are `suspend`, must be called from a coroutine scope (`ioSafe { … }` or `viewModelScope.launchSafe { … }`). After install, `afterPluginsLoadedEvent` fires automatically from inside PluginManager flows (via `loadPlugin` success path → existing UI observers pick up new providers). NetMax UI should observe `afterPluginsLoadedEvent` to refresh installed-state badges.

**Important:** Do NOT call any of the `___DO_NOT_CALL_FROM_A_PLUGIN_*` "internal API" methods directly for per-item install; those are bulk update/load-all helpers used at startup in `MainActivity` lines 1352–1391. Per-item install is exactly `downloadPlugin(...)`.

### C. SourceQualityPresenter — how it consumes existing source objects

`SourceQualityPresenter` should be a pure **presentation-layer adapter** that takes a `List<ExtractorLink>` (plus `ExtractorUri?` set) and produces a grouped view-model tree for the player quality dialog, WITHOUT modifying `ExtractorLink`, `ExtractorApi`, `PlayerGeneratorViewModel`, or `GeneratorPlayer` internals at the data level.

Inputs (from existing state):
- `viewModel.state.links: PersistentSet<VideoLink>` where `VideoLink = Pair<ExtractorLink?, ExtractorUri?>` — this is the exact collection the current dialog reads from (`PlayerGeneratorViewModel.VideoState`).

Processing (in a new presenter, no mutation):
1. Filter out links where `link == null` (URI-only local files are unaffected; pass them through in a separate "Local" group if non-empty).
2. For each `ExtractorLink`, derive a **display group key** from `link.quality`:
   - Map known `Qualities` integers (and close-but-unset values via bucketed ranges) → logical buckets: `2160→"4K UHD"`, `1440→"1440p QHD"`, `1080→"1080 HD"`, `720→"720 HD"`, `480→"480p"`, `360→"360p"`, `240→"240p"`, `Unknown→"Other"`.
   - Do NOT guess/override the numeric `quality` field. If a link has `quality = Qualities.Unknown.value (400)` leave it in "Other" (see §3.D for why).
3. Within each bucket, preserve encounter order (insertion order from `LinkedHashSet`-backed persistent set, which mirrors emission order from the provider/extractor → stable 1/2/3 numbering).
4. Assign per-bucket running index: `1, 2, 3, …` → display label `"1080 HD 1"`, `"1080 HD 2"`, `"1080 HD 3"`, `"720 HD 1"`, `"720 HD 2"`.
5. Output data class holds a **direct reference** to the original `ExtractorLink` (no copy, no URL mutation, no merging of links).

Selection: when user taps a row, pass the held `ExtractorLink` back through the existing `loadLink(VideoLink, sameEpisode)` code path (the equivalent of `filteredLinks[index].link` in current code).

This is a DROPDOWN / DIALOG REPLACEMENT, not a pipeline change: the presenter replaces the String-building logic at GeneratorPlayer lines 1138–1143, not the link object or its URL.

### D. 1080 HD 1/2/3 — exact mapping to original source objects

Rules that MUST hold, derived from (C):

1. **No merge:** Every row in the quality UI corresponds to exactly one `ExtractorLink` instance in `viewModel.state.links`. If a provider/extractor emits three distinct 1080p links, they become three rows `1080 HD 1`, `1080 HD 2`, `1080 HD 3`.
2. **No fake URLs:** The row's backing object is the original `ExtractorLink` — `url`, `referer`, `headers`, `type`, `extractorData`, `source` are untouched.
3. **No quality guessing:** Grouping uses ONLY `link.quality` as set by the provider/extractor via the `quality = Qualities.P1080.value` (or integer 1080) when constructing the `ExtractorLink`. We do NOT parse `link.name` strings like `"1080p"`/`"HD"` to infer quality; that violates the user's explicit "Quality guess nahi karni" rule. Links whose `quality` is not a known value (or `Unknown`) go under "Other" and are labeled by their original `name` only (or `"Other 1"`, `"Other 2"`), preserving order.
4. **Stable ordering:** Use collection iteration order from `VideoState.links` (insertion order from the `RepoLinkGenerator` callback, which dedupes by URL). This keeps 1/2/3 deterministic across reopens of the dialog for the same cached link set, because the cache (`RepoLinkGenerator.Cache.linkCache`) is a `MutableSet` populated in arrival order. (Internally it's a `LinkedHashSet` through `mutableSetOf()`; confirm during implementation with a unit test, and if any edge case surfaces, the presenter should sort within a bucket by the `(link.source, link.name)` tuple ONLY to keep determinism, never to merge.)
5. **Selection passes through:** On row tap, invoke the existing flow — conceptually:
   ```kotlin
   loadLink(chosenItem.originalLink to null, sameEpisode = true)
   ```
   The existing `loadOnlinePlayer`/ExoPlayer stack, verifier job, subtitle merge, headers/referer, DRM handling all run exactly as before.
6. **URIs (local files):** kept outside the quality grouping (a separate "Offline" section if needed) because they have no `quality` int.
7. **Quality int contract:** The NetMax presenter must NOT remap `link.quality`. If an extractor reports a non-standard integer (e.g. 800), it is shown under "Other" with index, not coerced to 720 or 1080.

### E. Provider metadata availability (name/icon/language/plugin ID/installed state)

All fields are ALREADY available in the existing structures — no new metadata endpoint, no manifest changes needed:

| UI need | Field | Availability |
|---|---|---|
| Display name | `SitePlugin.name` | ✅ From plugin list JSON |
| Icon | `SitePlugin.iconUrl` | ✅ From plugin list JSON; loaded with existing `ImageLoader` |
| Language | `SitePlugin.language` (BCP-47) | ✅ From plugin list JSON |
| Stable plugin/install ID | `SitePlugin.internalName` **+** `RepositoryData.url` composite | ✅ `PluginData.internalName` is the existing primary key; composite with repo URL is what `PluginManager.getPluginPath` and the `PluginAdapter` diff already use |
| Installed state | `PluginManager.getPluginPath(ctx, internalName, repoUrl).exists()` | ✅ Existing helper pattern (PluginsViewModel.isDownloaded) |
| Version (for "Update" badge) | `PluginData.version` vs `SitePlugin.version` | ✅ via existing `OnlinePluginData.isOutdated` logic |
| Disabled | `SitePlugin.status == PROVIDER_STATUS_DOWN` | ✅ |
| NSFW marker | `SitePlugin.tvTypes` contains `TvType.NSFW.name` | ✅ |
| Author/description | `authors`, `description`, `repositoryUrl` | ✅ |
| File size | `fileSize` | ✅ |

⚠️ **Gotcha:** `MainAPI.name` (runtime loaded-provider name) is set by the plugin code itself after loading and can differ from `SitePlugin.name`. For the NOT-yet-installed Provider Store view, the only available name is `SitePlugin.name`. For the installed-state badge/refinement after load, `APIHolder.allProviders` gives runtime `MainAPI` instances with `api.name`, `api.lang`, `api.mainUrl`, `api.sourcePlugin` (file path). A join key: `sourcePlugin` (file path on `MainAPI`) → reverse-lookup to `PluginData.filePath` → PluginData.`url`/`internalName` → match to `SitePlugin` (this is how PluginManager maps loaded apis back to files during `unloadPlugin`). For the Provider Store list we only need the repo-metadata name, which is sufficient.

### F. Existing Extension/Plugin UI — exact files/classes

The existing extensions UI lives in:

| File | Class | Role |
|---|---|---|
| `app/.../ui/settings/extensions/ExtensionsFragment.kt` | `ExtensionsFragment` | Top-level Extensions screen: repo list (`RepoAdapter`), plugin-storage stats bar, global plugin search across repos, add-repo dialog (`addRepositoryClick`), delete-repo confirmation, observes `ExtensionsViewModel`. |
| `app/.../ui/settings/extensions/ExtensionsViewModel.kt` | `ExtensionsViewModel`, `RepositoryData`, `PluginStats`, `REPOSITORIES_KEY` | Holds repos list and aggregate plugin stats. Companion object of `RepositoryData` lives here (⚠️ note: `RepositoryData` is defined in this file, NOT in RepositoryManager.kt — imports pull it in). |
| `app/.../ui/settings/extensions/PluginsFragment.kt` | `PluginsFragment` | Per-repo plugin list, "Download all" button, language filter, TV-type filter, search; observes `PluginsViewModel.filteredPlugins`. Has `PLUGINS_BUNDLE_DATA` / `PLUGINS_BUNDLE_LOCAL` args. |
| `app/.../ui/settings/extensions/PluginsViewModel.kt` | `PluginsViewModel`, `PluginViewDataUpdate`, companion `repositoryCache`, `downloadAll(...)`, `handlePluginAction(...)` | Fetches plugins from repos, filters by NSFW/language/type/search, dispatches install/delete via PluginManager. |
| `app/.../ui/settings/extensions/PluginAdapter.kt` | `PluginAdapter`, `PluginViewData`, `RepositoryViewHolderState` | RecyclerView renderer for a plugin row (icon, name, lang flag, NSFW marker, install/delete icon, repo-name label). |
| `app/.../ui/settings/extensions/PluginDetailsFragment.kt` | `PluginDetailsFragment` | Bottom sheet shown on plugin row tap (not for local plugins) with metadata, action button. |
| `app/.../ui/settings/extensions/RepoAdapter.kt` | `RepoAdapter` | RecyclerView renderer for a repository row. |

Navigation graph entries (do NOT modify existing ids; add new destinations for NetMax):
- `app/src/main/res/navigation/mobile_navigation.xml`:
  - `navigation_settings_extensions` (destination id)
  - `navigation_settings_plugins` (destination id)
  - `navigation_settings_extensions_to_navigation_settings_plugins` (action)
  - `global_to_navigation_settings_plugins` (global action)

Setup wizard extension screen also exists (`SetupFragmentExtensions.kt` in `ui/setup/`) but is not in scope.

### G. Feasibility: Add Provider Store as a NEW UI while preserving existing extension functionality

**VERDICT: Yes, fully feasible without removing or breaking existing Extensions.**

Reasoning:
1. The existing Extensions UI is a normal navigation destination (`navigation_settings_extensions`) in `mobile_navigation.xml`. Adding a new destination (`navigation_netmax_provider_store`) does not interact with it.
2. Plugin metadata is read from public/surface-level APIs:
   - `RepositoryManager.getRepositories()`, `RepositoryManager.getRepoPlugins(...)`, `RepositoryManager.PREBUILT_REPOSITORIES`
   - `PluginManager.getPluginsOnline()`, `PluginManager.getPluginsLocal()`, `PluginManager.getPluginPath(...)`, `PluginManager.downloadPlugin(...)`, `PluginManager.deletePlugin(...)`
   - `APIHolder.allProviders` (for runtime state after install)
   - None of these require modifying RepositoryManager/PluginManager.
3. Install action is routed through `PluginManager.downloadPlugin(...)`, which is the same code the existing UI calls — same dex loading, same `registerMainAPI` callback, same `afterPluginsLoadedEvent` firing. NetMax UI does not duplicate plugin management.
4. Recommended approach:
   - Add new package `com.lagradost.cloudstream3.netmax.*` with:
     - `BuiltInSortCodes.kt` (object exposing `val sortCodes: List<BuiltInSortCode>` — initially empty list; real codes added later).
     - `NetmaxRepositoryBootstrapper.kt` — one-shot `suspend fun bootstrap(context)` that reads a sentinel key (see H) and calls `RepositoryManager.addRepository(...)` for each built-in SortCode that isn't already in `getRepositories()`. Called from `MainActivity` after plugin system is initialized (e.g., same `ioSafe { }` block where `___DO_NOT_CALL_FROM_A_PLUGIN_updateAllOnlinePluginsAndLoadThem` runs, before local-plugin load — or gated behind a one-time flag).
     - `ProviderCatalog.kt` — object/singleton with `suspend fun loadCatalog(): List<CatalogProvider>` using in-memory cache; calls `RepositoryManager.getRepoPlugins(...)` over repos from `RepositoryManager.getRepositories() + PREBUILT_REPOSITORIES` and maps `PluginWrapper` → `CatalogProvider(name, iconUrl, language, description, internalName, repoUrl, tvTypes, version, isInstalled, isOutdated, isDisabled, authors, fileSize)`. Install check uses `PluginManager.getPluginPath(...).exists()`. Optionally hides "SortCode-added" repos from the built-in Extensions UI by toggling their visibility via an existing supported mechanism, OR simply by not surfacing repo metadata in the NetMax UI (requirement #4) — but **DO NOT** hide repos from the Extensions UI by removing them from `REPOSITORIES_KEY`, because the existing screen would then break invariants. Hide at the *NetMax UI layer only*.
     - `ProviderStoreViewModel.kt` — AndroidX `ViewModel` that holds `LiveData<CatalogState>(list, loading, query)`, exposes `search(q)`, `install(item)`, `uninstall(item)`; install = `PluginManager.downloadPlugin(...)`, uninstall = `PluginManager.deletePlugin(...)`.
     - `ProviderStoreFragment.kt` + `R.layout.fragment_provider_store` — new UI: search bar + list with rows `[Provider Name] [INSTALL/INSTALLED/UPDATE]`. Use existing `ImageLoader.loadImage`, existing `PluginAdapter`-style patterns, but a new layout (`provider_store_item.xml`) to match NETMAX branding.
     - `netmax_strings.kt` (or `NetmaxStrings.kt`) — a simple string-constant holder for NETMAX-internal labels ("Provider Store", "Install", "Installed", "Search providers", "1080 HD", "720 HD", etc.) so we don't touch the existing `strings.xml` more than necessary. User-visible localized strings can go in a new `values/netmax_strings.xml` if desired, but keeping them as Kotlin constants satisfies the requirement without affecting existing resources.
   - Hook the Provider Store into navigation as a new top-level destination (or a Home-screen entry). The existing Home `apiName` dropdown (HomeFragment line 616 shows `api.name` in a popup) will keep working for users who still access it; NETMAX can **hide** the Home API switcher UI and use a default or "all providers aggregated" approach — but that is a presentation-layer concern for later (Phase 3+). It does not require changing `HomeViewModel` or `APIRepository`.
5. **Do NOT delete or deprecate `ExtensionsFragment`/`PluginsFragment`** — leave them reachable (e.g., from Settings → Advanced → Extensions (legacy)) or just keep them functional. They remain a safe fallback and guarantee no existing functionality breaks.
6. Tests: confirm install/uninstall from Provider Store triggers identical `PluginManager` paths by logging (same `PLUGINS_KEY` entries, same `APIHolder.allProviders` entries, same `sourcePlugin` filename association).

### H. ProviderCatalog caching WITHOUT modifying DataStore

**VERDICT: Yes — use in-memory cache (process lifetime) plus a separate SharedPreferences-backed cache under a NETMAX-owned key (NOT touching DataStore class and NOT reusing any Cloudstream key).**

Options, in order of preference:

1. **In-memory LRU/TTL cache (preferred for Phase 3):**
   - A `companion object { private val cache: MutableMap<String, List<PluginWrapper>> = mutableMapOf() }` inside `ProviderCatalog`, same pattern as `PluginsViewModel.Companion.repositoryCache`.
   - TTL: cache for 5 minutes (matches `RepositoryManager.parseRepository`/`parsePlugins` HTTP cache which is already 5 MINUTES via `app.get(..., cacheTime = 5, cacheUnit = TimeUnit.MINUTES)`). So repeated opens of the Provider Store do not refetch.
   - Cache keyed by repository URL; invalidated on install/uninstall/install failure and on `afterRepositoryLoadedEvent` (existing event in `MainActivity`).
   - This is exactly how the current plugin UI works — proven in production.

2. **Optional persistent cache (only if startup performance demands):**
   - Use the same primitive the rest of the app uses: `CloudStreamApp.setKey("NETMAX_CATALOG_CACHE_v1", json)` / `getKey<...>(...)`.
   - Key name is NETMAX-namespaced (prefix `NETMAX_`) to avoid collisions; never writes to `REPOSITORIES_KEY`, `PLUGINS_KEY`, `PLUGINS_KEY_LOCAL`, `PREBUILT_REPOSITORIES`, `USER_PROVIDER_API`, or any existing key.
   - Schema versioned (`_v1`), and on catalog load we refresh in background and replace.
   - **Do NOT edit `DataStore.kt`** to add this — use the existing top-level `setKey/getKey` on `CloudStreamApp.Companion` which `RepositoryManager` itself uses.
   - This cache is purely an accelerator; correctness must survive cache wipe (fallback = refetch from repos).

Under NO circumstances:
- Do not add new fields/tables to DataStore.
- Do not run migrations on any existing `SharedPreferences` key.
- Do not change existing key names or JSON shapes.
- Do not delete/reset any existing user data (downloaded plugins, settings, watched history, bookmarks).

The "built-in SortCode" bootstrap sentinel can be a single key, e.g. `"NETMAX_SORTCODES_BOOTSTRAPPED_v1": Set<String>` (set of SortCode IDs already registered), so re-running bootstrap is idempotent across app updates and never duplicates repos.

---

## 4. UI SURFACES WHERE CLOUDSTREAM/PROVIDER NAMES LEAK TODAY

These are the concrete spots we need to re-skin in later phases (listing them now so the integration points are unambiguous). No files need to be edited in Phase 2 — these are just the call sites where Phase 3 will inject NetMax labels.

**Home (provider name visible):**
- `HomeFragment.kt:616` — `view.popupMenuNoIconsAndNoStringRes(validAPIs.mapIndexed { index, api -> Pair(index, api.name) })` (API switcher popup; per requirement "Provider names user ko nahi dikhne chahiye").
- `HomeFragment.kt:692,794-797` — `homeApiFab.text = apiName`, `homeChangeApi.text = apiName`.
- `HomeFragment.kt:848` — renders `api.name` on preview reload.
- `HomeParentItemAdapterPreview.kt:592,781` — observes `viewModel.apiName` / sets name.
- `HomeViewModel.kt:326,543,547` — posts `_apiName.postValue(repo?.name)` and persists to `DataStoreHelper.currentHomePage`.

**Result page (source provider name on meta chip):**
- `ResultFragmentPhone.kt:941` — `resultMetaSite.setText(d.apiName)`.
- `ResultFragmentPhone.kt:1482-1493` + `ResultFragmentTv.kt:158-165` — recommendation provider filter chips (visible when >1 api provides the title).

**Player source dialog (raw source names):**
- `GeneratorPlayer.kt:1141-1142` — `"$name ${Qualities.getStringByInt(link?.quality)}"` — to be replaced by `SourceQualityPresenter` grouping output.
- `GeneratorPlayer.kt:1946-1951` — `currentSelectedLink?.first?.name` shown on player top/bottom overlay when `show_name_key` is on. (Phase 3: replace with grouped label like `"1080 HD 2"` or hide.)

**Settings/Extensions (repo and plugin names):**
- `ExtensionsFragment` / `PluginsFragment` / `PluginAdapter` — left intact per (G), but NetMax can hide navigation entry to them from the main user-facing Settings if desired; do NOT remove the fragments or their nav graph nodes.

---

## 5. RISKS / GOTCHAS TO WATCH IN IMPLEMENTATION

1. **`RepositoryData` is defined in `ExtensionsViewModel.kt`, not in `RepositoryManager.kt`.** New NetMax files importing it should use `com.lagradost.cloudstream3.ui.settings.extensions.RepositoryData` (same as existing cross-file uses).
2. **`PluginManager.downloadPlugin(...)` requires an `Activity`** (for `Context.filesDir` and for toasts). `ProviderStoreViewModel` must hold an `Application` context and only use the activity from the fragment when calling install, or use `activity` passed to the ViewModel via `AndroidViewModel` — pattern used by existing ViewModels.
3. **`getPluginPath` is a sanitized hash of repo URL + internal name.** Do NOT guess file paths; always ask `PluginManager.getPluginPath(context, internalName, repoUrl)`.
4. **Race with plugin loading at startup:** SortCode bootstrap + Provider Catalog refresh should be scheduled *after* the initial plugin load pass completes, e.g. by waiting on `MainActivity.afterPluginsLoadedEvent`, to avoid concurrent writes to `PLUGINS_KEY`. The existing startup flow already serializes online updates → auto-download → local loads (`MainActivity.kt:1352-1393`); hook NetMax bootstrap at the end of that block.
5. **`APIHolder.apis` vs `APIHolder.allProviders`:** After loading, `onAllPluginsLoaded` dedupes `allProviders` into `apis`. NetMax code that reads installed providers at runtime should iterate `APIHolder.apis` (the de-duplicated active set) and use `APIHolder.getApiFromNameNull(name)` to resolve by name. For full enumeration (including clones) use `allProviders`.
6. **`ExtractorLink.quality` is an Int, not a `Qualities` enum.** Unknown/non-standard values must not be bucketed; leave them in "Other".
7. **The link cache in `RepoLinkGenerator` is process-global (`companion object cache: HashMap<Pair<String,Int>, Cache>`).** If the user backs out and replays the same episode, the cached `ExtractorLink` instances returned are the same objects — so our presenter's ordering is stable within an app process. A cold start rebuilds links; the presenter must not assume indices persist across process death.
8. **Do NOT call any `___DO_NOT_CALL_FROM_A_PLUGIN_*` methods from NetMax UI.** They contain `assertNonRecursiveCallstack()` guards that crash if called inside an already-loading-plugin callstack. Per-item install is just `PluginManager.downloadPlugin`.
9. **Do not rename package `com.lagradost.cloudstream3`.** Per requirement "Internal Cloudstream package names, IDs, plugin IDs, provider IDs, repository identifiers ko blindly rename nahi karna." New NetMax files live under the same package namespace (e.g. `com.lagradost.cloudstream3.netmax`).
10. **Branding user-visible strings:** App name is currently `R.string.app_name = "CloudStream"` and `play_with_app_name = "Play with CloudStream"` (in `app/src/main/res/values/strings.xml`). Branding to "NETMAX" for user-visible surfaces should use new string resources (or override in a new `netmax_strings.xml`) to avoid mass-editing; however `app_name` changing is explicitly allowed because it's user-facing branding. Confirm with stakeholders before changing.
11. **LICENSE / attribution:** `LICENSE` (GPLv3, 35KB) is present at repo root. `README.md` present. Keep both. Third-party notices — there is no consolidated NOTICE file in the baseline; preserve all existing license headers (every source file retains its original copyright header) and retain `LICENSE` unchanged in any redistribution.
12. **Player quality auto-selection:** The existing quality-profile system (`QualityDataHelper`, `ProfileSettings`, `QualityProfileDialog`, source priority) uses `LinkSource(ExtractorLink)` priority scoring. When we replace the dialog's displayed labels via SourceQualityPresenter, we must NOT alter `ExtractorLink.quality` or `ExtractorLink.source`/`name` so the priority scorer continues to work unchanged.

---

## 6. RECOMMENDED PHASE-3 IMPLEMENTATION SEQUENCE (no work done here)

For planning only — no production changes in this phase:

1. Create package `com.lagradost.cloudstream3.netmax`.
2. Add `netmax_strings.kt` (constants) and `BuiltInSortCodes.kt` (empty list).
3. Add `NetmaxRepositoryBootstrapper.kt` + sentinel-key logic; hook into `MainActivity` startup.
4. Add `ProviderCatalog.kt` (read-only facade with in-memory cache).
5. Add `ProviderStoreViewModel.kt` (catalog LiveData + install/uninstall via PluginManager).
6. Add `ProviderStoreFragment` + layouts + navigation destination (new, not replacing extensions).
7. Add `SourceQualityPresenter.kt` + a small adapter/wrapper in the player UI layer (**only** in `GeneratorPlayer.showMirrorsDialogue()` at the label-building line 1141 — replace the `sourcesArrayAdapter.addAll(...)` String generation, keep `filteredLinks` semantics and the `loadLink(it.link, true)` callback intact).
8. Hide provider-name UI on Home and Result pages via simple `isGone = true` / label override at the call sites identified in §4, or by providing NetMax-specific layouts.
9. Branding pass: app_name launcher label, launcher icon (later), NETMAX-themed colors.
10. Smoke-test: install plugin from Provider Store → loads on Home → plays → quality dialog shows "1080 HD 1/2/3", "720 HD 1/2" → selecting each plays the correct exact source URL; uninstall works; existing Extensions UI still works; existing plugins (if any bundled/preset) still load.

---

## 7. SUMMARY ANSWERS TO (A–H)

| Question | Answer |
|---|---|
| **A.** ProviderCatalog metadata source | Reads directly from `RepositoryManager.getRepositories()` + `getRepoPlugins()` → `PluginWrapper.plugin` (SitePlugin). Installed state via `PluginManager.getPluginPath(...).exists()`. No new metadata channel. |
| **B.** Provider Store INSTALL invokes existing mechanism | Calls `PluginManager.downloadPlugin(activity, url, fileHash, internalName, repoUrl, isEnabled)` — exactly as `PluginsViewModel.handlePluginAction` does. Uninstall via `PluginManager.deletePlugin(file)`. |
| **C.** SourceQualityPresenter consumes existing source objects | Takes `VideoState.links` (`Set<Pair<ExtractorLink?,ExtractorUri?>>`) as input; groups by `ExtractorLink.quality`; preserves `ExtractorLink` instance reference; emits grouped rows; selection invokes existing `loadLink(VideoLink, sameEpisode)`. |
| **D.** 1080 HD 1/2/3 mapping to exact source objects | Within each quality bucket (derived solely from `link.quality`, no guessing), iterate in insertion order and assign running index 1..N. Each row holds the original `ExtractorLink`; URL/headers/type/referer untouched; no merging, no fake URLs. |
| **E.** Provider metadata availability (name/icon/lang/ID/installed) | All available: `SitePlugin.name`, `iconUrl`, `language`, `internalName` + composite key with `RepositoryData.url`, installed via `getPluginPath(...).exists()`. Version/disabled/NSFW/authors/description/fileSize also present. |
| **F.** Existing Extension/Plugin UI files | `ExtensionsFragment.kt`, `ExtensionsViewModel.kt`, `PluginsFragment.kt`, `PluginsViewModel.kt`, `PluginAdapter.kt` (`PluginViewData`), `PluginDetailsFragment.kt`, `RepoAdapter.kt` in `app/.../ui/settings/extensions/`. Nav entries in `mobile_navigation.xml` under `navigation_settings_extensions` / `navigation_settings_plugins`. |
| **G.** Can Provider Store coexist with existing extensions UI? | Yes. Add as new navigation destination; reuse only public APIs and PluginManager.downloadPlugin; leave existing fragments intact (optionally hide entry from user-facing settings). |
| **H.** ProviderCatalog caching without modifying DataStore? | Yes. Use an in-memory TTL cache (pattern already used by `PluginsViewModel.repositoryCache`) and optionally persist under a NETMAX-namespaced SharedPreferences key via existing `CloudStreamApp.setKey/getKey` (no changes to `DataStore.kt`). Bootstrap sentinel uses same approach, never touching existing keys. |

---

## 8. PHASE 2 CONCLUSION

- The untouched Cloudstream baseline is consistent. All protected surfaces (RepositoryManager, PluginManager, MainAPI/APIHolder, ExtractorApi, DataStore) are well-encapsulated and expose sufficient public/hook-level surface for NetMax's four new layers to be added as pure additions.
- The end-to-end flow (SortCode → repo → plugin manifest → dex load → `registerMainAPI` → `APIHolder` → `APIRepository.loadLinks` → `ExtractorLink` → `loadExtractor(...)` → `PlayerGeneratorViewModel.VideoState.links` → `GeneratorPlayer.loadLink` → `CS3IPlayer.loadPlayer` → ExoPlayer) is clean and every hop exposes a seam where NetMax can plug in without rewriting anything.
- **No production files were modified during this audit.** Implementation decisions (actual SortCode list, UI look-and-feel of Provider Store, whether the legacy Extensions UI is hidden from the main nav, how aggressively to hide provider names on Home/Result) are deferred to Phase 3 per your instruction.

*End of Phase 2 report.*
