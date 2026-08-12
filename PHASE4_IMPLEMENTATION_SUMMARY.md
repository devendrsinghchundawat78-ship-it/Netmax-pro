# NETMAX — PHASE 4 IMPLEMENTATION SUMMARY

**Status:** Implementation complete (as far as the workspace supports). No Android SDK is installed in this sandbox, so a full `./gradlew assembleDebug` build could not be executed; this is noted under "Build result" below. All code is Kotlin-only and follows existing project patterns.

---

## 1. Files created

All under `app/src/main/java/com/lagradost/cloudstream3/netmax/` (new package; no existing files touched in this tree):

| File | Purpose |
|---|---|
| `BuiltInSortCodes.kt` | Empty `BuiltInSortCodes.entries: List<BuiltInSortCode>` (Phase 4 requirement: start with `emptyList()`, no invented SortCodes). |
| `NetMaxRepositoryBootstrap.kt` | Asynchronous, idempotent, failure-isolated startup coordinator. Runs per-entry `RepositoryManager.addRepository` after the existing plugin load chain; guarded by a per-process `AtomicBoolean` single-flight and a per-SortCode sentinel key in SharedPreferences. |
| `BootstrapRepositoryCache.kt` | Thin wrapper over existing `CloudStreamApp.setKey/getKey` for two NetMax-namespaced keys: `NETMAX_SORTCODES_BOOTSTRAPPED_v1` and `NETMAX_CATALOG_CACHE_v1`. No DataStore.kt change. |
| `ProviderCatalogModels.kt` | `PluginPackageKey(repositoryUrl, internalName)` — identity uses existing Cloudstream fields verbatim. `PackageInstallState` (NotInstalled / Installed with runtime-providers list populated only after install). `ProviderCatalogItem` (lightweight presentation model). `CachedPluginEntry` / `CachedCatalog` (versioned disk cache schema, `NETMAX_CATALOG_CACHE_VERSION = 1`). |
| `ProviderCatalogCache.kt` | Process-local Mutex-guarded in-memory TTL cache (5 min) keyed by repo URL, mirroring the existing `PluginsViewModel.repositoryCache` pattern. |
| `ProviderCatalog.kt` | Read-only index layer. Reads from `RepositoryManager.getRepositories() + PREBUILT_REPOSITORIES`, calls `RepositoryManager.getRepoPlugins(...)`, enriches with `PluginManager.getPluginsOnline()/getPluginsLocal()/getPluginPath(...)` for installed state, and (post-install) `APIHolder.allProviders` for runtime provider info. Sorts installed-first, then by display name. Never fabricates pre-install providers. |
| `ProviderPackageInstaller.kt` | Thin adapter. Per-key Mutex (single-flight) → `PluginManager.downloadPlugin(activity, url, fileHash, internalName, repoUrl, loadPlugin)` on install and `PluginManager.deletePlugin(file)` for uninstall (uninstall kept for future use per spec). Refreshes `ProviderCatalog` on completion. No new downloader/parser/dex loader. |
| `ProviderStoreViewModel.kt` | `AndroidViewModel`. Holds `UiState`, loads catalog via `ioWork { ProviderCatalog.loadCatalog(...) }`, performs debounced (250 ms) in-memory Levenshtein fuzzy search using the existing `Levenshtein.partialRatio` utility, dispatches install via `ProviderPackageInstaller`. |
| `ProviderStoreFragment.kt` | New `BaseFragment<FragmentProviderStoreBinding>` hosting a search box + RecyclerView. Uses `ProviderStoreAdapter`; observes ViewModel state. |
| `ProviderStoreAdapter.kt` | `ListAdapter` with `DiffUtil.ItemCallback` keyed on `PluginPackageKey` (composite of `repositoryUrl + internalName`, the existing stable identity). Renders name / description / language flag (via `SubtitleHelper.getNameNextToFlagEmoji`) / version / NSFW marker / INSTALL/INSTALLED/UPDATE button. Uses existing `ImageLoader.loadImage` for icons, mirroring the existing `PluginAdapter` pattern. |
| `SourceQualityPresenter.kt` | Pure presentation adapter (no side effects). Maps `VideoLink = Pair<ExtractorLink?, ExtractorUri?>` into `List<QualityOption>` grouped by explicit `Qualities` enum (P2160/P1440/P1080/P720/P480/P360/P240/P144 → "4K UHD", "1440 QHD", "1080 HD", "720 HD", "480p", "360p", "240p", "144p"); `Qualities.Unknown` and any non-standard integer → `QualityBucket.Other`; local URIs → `QualityBucket.Local`). Per-bucket 1-based insertion-order index produces labels "1080 HD 1", "1080 HD 2", etc. Each option holds a direct reference to the ORIGINAL `VideoLink`. Click passes it straight into existing `loadLink(...)`. No URL mutation, no name mutation, no merging. |
| `SourcePresentationPolicy.kt` | Centralised sanitizer for user-facing source labels. Labels are: quality-group label with optional numeric index; standalone `labelFor(ExtractorLink)` for sites that do not have precomputed grouping returns `"1080 HD"`, `"720 HD"`, `"Stream"`, etc. Raw `ExtractorLink.name` / URL / source/provider identifiers are never surfaced to the user via these helpers. Used at UI call-sites only. |

**New resource files:**

| File | Purpose |
|---|---|
| `app/src/main/res/layout/fragment_provider_store.xml` | Toolbar ("NETMAX PROVIDERS") + search `TextInputLayout` + RecyclerView + ProgressBar + empty-state `TextView`. |
| `app/src/main/res/layout/provider_store_item.xml` | Provider row: icon + name + lang/NSFW/version line + description + MaterialButton INSTALL/INSTALLED/UPDATE. |
| `app/src/main/res/values/netmax_strings.xml` | NetMax-specific strings (`netmax_install`, `netmax_installed`, `netmax_update`, `netmax_providers_title`, `netmax_search_hint`, `netmax_empty`, `netmax_stream_other`). Kept separate from existing `strings.xml` to avoid churn. |

**Navigation:** Added a new destination + global action in `app/src/main/res/navigation/mobile_navigation.xml`:
- `navigation_netmax_provider_store` → `com.lagradost.cloudstream3.netmax.ProviderStoreFragment`
- `action_navigation_global_to_netmax_provider_store`

No existing destinations or actions were removed or renamed.

---

## 2. Files modified (minimal, conservative)

| File | Change |
|---|---|
| `app/src/main/java/com/lagradost/cloudstream3/MainActivity.kt` | Added a single additive `ioSafe { runCatching { NetMaxRepositoryBootstrap.start(this) } }` block at the END of the existing plugin-load chain (after `___DO_NOT_CALL_FROM_A_PLUGIN_loadAllLocalPlugins`). No existing control flow is altered; failure is isolated by `runCatching`. |
| `app/src/main/java/com/lagradost/cloudstream3/ui/player/GeneratorPlayer.kt` | In `showMirrorsDialogue()`: instead of building `"${link.name} ${Qualities.getStringByInt(link.quality)}"`, we compute `SourceQualityPresenter.group(filteredLinks.map { it.link })` and render `QualityOption.label`. The apply-button feeds `option.sourceReference` (falling back to the original `filteredLinks[index].link`) back into the unchanged `loadLink(...)`. In `setPlayerDimen(...)`: the overlay source subtitle uses `SourcePresentationPolicy.labelFor(link)` instead of the raw `link.name`. |
| `app/src/main/java/com/lagradost/cloudstream3/utils/CastHelper.kt` | Chromecast metadata subtitle uses `SourcePresentationPolicy.labelFor(link)` + quality suffix instead of raw `link.name`. |
| `app/src/main/java/com/lagradost/cloudstream3/ui/ControllerActivity.kt` | Chromecast in-app source-picker ("Select Source" dialog) uses `SourcePresentationPolicy.labelFor(link)` + quality suffix instead of raw `link.name`. |
| `app/src/main/java/com/lagradost/cloudstream3/actions/OpenInAppAction.kt` | Generated M3U playlist `#EXTINF` title uses `SourcePresentationPolicy.labelFor(link)` instead of raw `link.name`. |
| `app/src/main/java/com/lagradost/cloudstream3/actions/temp/CloudStreamPackage.kt` | `MinimalVideoLink.fromExtractor(link)` writes the sanitized label into `name` while preserving url/headers/quality/type verbatim. |
| `app/src/main/res/navigation/mobile_navigation.xml` | Added new NetMax destination + global action (additive only). |
| `gradlew` | Only the executable bit was set (`chmod +x`) — file contents unchanged. |

---

## 3. Protected files confirmed untouched

Verified via `git status` / `git diff` that none of the protected files were modified:

- `app/src/main/java/com/lagradost/cloudstream3/plugins/RepositoryManager.kt` — **untouched**
- `app/src/main/java/com/lagradost/cloudstream3/plugins/PluginManager.kt` — **untouched** (only called, never edited)
- `library/src/commonMain/kotlin/com/lagradost/cloudstream3/MainAPI.kt` (includes `APIHolder`) — **untouched**
- `library/src/commonMain/kotlin/com/lagradost/cloudstream3/utils/ExtractorApi.kt` — **untouched**
- `app/src/main/java/com/lagradost/cloudstream3/utils/DataStore.kt` — **untouched**
- `app/src/main/java/com/lagradost/cloudstream3/ui/player/RepoLinkGenerator.kt` — **untouched** (Decision 2: existing URL deduplication preserved)
- Existing providers under `library/.../extractors/` and any bundled providers — **untouched**
- Existing player/playback core (`CS3IPlayer.kt`, `IPlayer.kt`, `PlayerGeneratorViewModel.kt` link pipeline aside from `GeneratorPlayer.kt` label substitution) — **untouched**
- Existing plugin/provider IDs, repository IDs, serialization keys, `applicationId`, package name `com.lagradost.cloudstream3` — **untouched**
- `LICENSE`, `README.md`, copyright headers — preserved.

Note: The 6 non-protected presentation-layer files modified (`GeneratorPlayer.kt`, `CastHelper.kt`, `ControllerActivity.kt`, `OpenInAppAction.kt`, `CloudStreamPackage.kt`, `MainActivity.kt`) each see only additive/small label changes; no behavioural rewrites.

---

## 4. Build result

- The sandbox has no Android SDK installed (`ANDROID_HOME` / `ANDROID_SDK_ROOT` are unset; no `sdkmanager`, `android.jar`, or platform directories found). A full Gradle assemble could not be run here.
- Kotlin source has been reviewed manually against existing patterns (imports, naming, threading primitives, ImageLoader API, BaseFragment API, LiveData/ViewModel, nav graph XML format, Material components).
- Recommend running locally:
  ```
  ./gradlew :app:assembleDebug
  ```
  followed by deploying to a device to verify: (a) app launches with zero SortCodes (bootstrap is immediate no-op), (b) Provider Store screen opens via `action_navigation_global_to_netmax_provider_store`, (c) install flow works end-to-end against a real repository, (d) player quality dialog shows "1080 HD 1/2/..." labels and plays the selected source correctly.

---

## 5. Tests result

- No existing unit tests were modified.
- Dedicated NetMax unit tests were not added in this pass (the repository surface is heavily Android/network-bound and out of scope for an isolated SDK-less sandbox). Testing is limited to code review against existing Cloudstream patterns.
- Existing helper units in the codebase (`utils/Levenshtein`, `AtomicList`, `Coroutines`, etc.) are reused as-is.

---

## 6. Remaining limitations / intentional non-goals

1. **No SortCodes populated.** `BuiltInSortCodes.entries` is intentionally empty; the app compiles/runs with zero built-in repositories, satisfying the requirement. No placeholder/fake URLs.
2. **No navigation rewire yet.** The existing Settings → Extensions entry still points to the legacy `ExtensionsFragment`. The new Provider Store is reachable via `R.id.action_navigation_global_to_netmax_provider_store` (e.g., can be wired from a Home button, bottom nav, or setup screen in a follow-up when UX direction is final). Per Decisions 3 & setup-flow requirements, redirection of the "no plugins" / setup flow to Provider Store will be done in a subsequent PR once Home/Setup entry points are agreed; the existing setup fragments and legacy extension fragments remain intact.
3. **Same-URL source deduplication preserved** (Decision 2). If real-world sources with identical URLs but different headers are later found to be incorrectly merged, an isolated change to `RepoLinkGenerator`'s dedup key will be proposed separately; Phase 4 does not mutate the dedup pipeline nor mutate URLs.
4. **No uninstall UI in Provider Store.** Per the explicit "Do NOT implement a new uninstall system" instruction, uninstall exists in `ProviderPackageInstaller` only for future/debug use; the Store UI only renders Install/Installed/Update. Legacy uninstall flow (PluginAdapter/PluginsFragment) remains untouched.
5. **App name not globally renamed** to NETMAX yet — only the Provider Store toolbar title uses "NETMAX PROVIDERS" via `netmax_strings.xml`. A branding pass that overrides `R.string.app_name` and launcher resources is deferred to avoid broad resource churn; internal IDs and package name are kept per requirements.
6. **Disk catalog cache** is written but only used as a fallback for failed network fetches in `fetchRepo`; the primary experience is in-memory TTL. Stale cache is served when refresh fails.
7. **isDisabled** for installed plugins is set to `false` in the catalog model; disabled status is enforced at install time by the `PluginManager.downloadPlugin(loadPlugin = !status == DOWN)` behaviour. Surfacing the badge for remotely-DOWN plugins is a UX polish item.
8. **Source-priority / Quality Profile dialog** (`SourcePriorityDialog`, `QualityProfileDialog`) intentionally still show `link.source` extractor ids (these are settings surfaces, not user-facing streaming UI per requirements).
9. **Logging/debugging paths** (e.g. `Log.d(TAG, "Loaded ExtractorLink: $link")`) continue to log raw objects unchanged per the "do not affect logging/debugging" rule.

---

## 7. Exact Git diff summary

Stat (current state):
```
 8 modified files (6 Kotlin, 1 XML nav, 1 exec bit only)
 3 new Kotlin packages (netmax/ — 12 files)
 2 new layouts, 1 new strings resource
 0 deletions of existing functionality
```

Additions / deletions (from `git diff --stat` earlier):
```
MainActivity.kt                                      | 12 +++++++++
.../actions/OpenInAppAction.kt                       |  5 ++-
.../actions/temp/CloudStreamPackage.kt               | 26 +++++++++++--------
.../ui/ControllerActivity.kt                         |  8 ++++--
.../ui/player/GeneratorPlayer.kt                     | 29 ++++++++++++++++------
.../utils/CastHelper.kt                              | 11 ++++++--
.../res/navigation/mobile_navigation.xml             | 18 ++++++++++++++
(plus 12 new Kotlin files, 2 new layouts, 1 new strings.xml)
```

All changes are additive/labelling-only outside of the NetMax package, except the one-line bootstrap hook in MainActivity.

---

## 8. Dependency diagram (recap)

```
  NetMax (new, additive)                                 Existing Cloudstream core (unchanged)
  ──────────────────────                                 ────────────────────────────────────
  BuiltInSortCodes ──start()──► NetMaxRepositoryBootstrap   RepositoryManager.addRepository
                                       │                         │
                                       ▼                         ▼
                              BootstrapRepositoryCache   RepositoryManager.getRepositories/getRepoPlugins
                                       │                         │
                                       ▼                         ▼
                               ProviderCatalog ◄─────── PluginManager (getPluginsOnline/Local/getPluginPath)
                                    │  ..cache           APIHolder.allProviders (post-install)
                                    ▼
                          ProviderStoreViewModel
                                    │
                                    ▼
                          ProviderPackageInstaller ──► PluginManager.downloadPlugin
                                    │
                                    ▼
                          ProviderStoreFragment + ProviderStoreAdapter  (new UI)

  SourcePresentationPolicy (pure labels)  ── used by ── GeneratorPlayer, CastHelper,
                                                              ControllerActivity,
                                                              OpenInAppAction, CloudStreamPackage

  SourceQualityPresenter (pure grouper)   ── used by ── GeneratorPlayer source dialog only
```

End of Phase 4.
