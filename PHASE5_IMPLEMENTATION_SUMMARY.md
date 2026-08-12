# NETMAX Phase 5 — Branding, Floating Nav, Download Quality Picker & Live SortCodes

## Scope (Hinglish)
Is phase mein 4 cheezein deliver ki gayi:

1. **Branding pass** — app name → `NETMAX`, launcher icon → NETMAX "N" monogram, primary/accent → cinematic red `#E50914`, home/cards dark premium look.
2. **iOS-style floating bottom navigation** — rounded pill container, active-indicator pill, scale-bounce animation, system-bar insets holder pe. **Navigation IDs / menu / nav controller / setupWithNavController sab unchanged.**
3. **Real download quality picker** — `SourceQualityPresenter` ko extend karke `groupExtractorLinks()` add kiya (player aur download DONO same parser / same labels use karte hain → "1080 HD 2" player mein == download mein b). Download tap pe grouped dialog dikhta hai; user jo choose kare USI original `ExtractorLink` ko `DownloadQueueItem.links = listOf(chosen)` mein daal ke existing download engine ko deta hai. Koi naya downloader nahi, koi HTTP logic nahi, koi URL/header mutation nahi.
4. **Verified BuiltInSortCodes** — read-only audit ke baad 4 curated repos populate kiye (`864`, `3670`, `cncv`, `redowan` — Hindi/English/Tamil/Bengali focused, ~135 active plugins, live tested 26 Aug 2026). Bootstrap sentinel-key guarded, per-code failure isolated, kuch auto-install nahi hota.

## Files Created
```
app/src/main/java/com/lagradost/cloudstream3/netmax/
├── BuiltInSortCodes.kt           ← curated starter set (4 codes)
├── DownloadSourceOption.kt       ← picker UI model (label + original ExtractorLink)
├── NetmaxDownloadSourcePicker.kt ← grouped download-quality dialog
app/src/main/res/
├── color/netmax_nav_color.xml
├── color/netmax_nav_ripple.xml
├── drawable/ic_launcher_foreground.xml   (replaced, NETMAX "N" monogram)
├── drawable/ic_launcher_background.xml   (replaced, black)
├── drawable/ic_netmax_wordmark.xml
├── drawable/netmax_nav_active_indicator.xml
├── drawable/netmax_nav_bar_bg.xml
├── drawable/netmax_logo_hero.png         (AI-generated hero for marketing/splash)
└── layout/netmax_download_source_item.xml
```
(Plus Phase-4 netmax package & resources already in-place.)

## Files Modified (minimal / additive)
- `app/src/main/java/com/lagradost/cloudstream3/...`
  - `MainActivity.kt` — nav inset target changed to `netmaxNavHolder`; nav item scale animation; holder visibility synced.
  - `ui/result/ResultViewModel2.kt` — download actions now route through `enqueueDownloadWithSourcePicker` (uses `NetmaxDownloadSourcePicker` with SourceQualityPresenter), `acquireSingleLink` (mirror/cast) now also uses SourceQualityPresenter labels so raw source filenames never leak.
  - `ui/result/ResultFragmentPhone.kt`, `ResultFragmentTv.kt` — `resultMetaSite` (raw provider name) hidden from normal UI.
  - Player/Cast/Ext-intent/M3U sanitizations from Phase 4 preserved.
- `app/src/main/res/`
  - `values/strings.xml` — app_name & play_with_app_name → "NETMAX".
  - `values/colors.xml` — colorPrimary/colorAccent → `#E50914`.
  - `values/styles.xml` — added `NetmaxActiveNavIndicator`.
  - `values/ic_launcher_background.xml` → `#0A0A0A`.
  - `layout/activity_main.xml` — nav_view wrapped in floating pill container (`netmax_nav_holder`).
  - `layout/fragment_home.xml`, `fragment_home_tv.xml` — black bg + top padding.
  - `layout/home_result_grid.xml`, `home_result_big_grid.xml` — 12dp rounded cards, black bg, spacing.
  - `values/netmax_strings.xml` — download/brand strings.

## Protected Files Confirmed Untouched
Empty `git diff` against:
- `plugins/RepositoryManager.kt`
- `plugins/PluginManager.kt`
- `MainAPI.kt` (APIHolder)
- `utils/ExtractorApi.kt`
- `utils/DataStore.kt`
- `ui/player/RepoLinkGenerator.kt`

Koi existing provider/extractor/player-core modify nahi hua. Internal IDs (package, plugin, repo, serialization) sab preserved. Koi DB reset/migration nahi.

## Exact Existing Download Flow Discovered
1. User taps download (episode list / result page) → `EpisodeClickEvent(ACTION_DOWNLOAD_EPISODE, ep)` OR `(ACTION_DOWNLOAD_MIRROR, ep)`.
2. `ResultViewModel2.handleEpisodeClickEvent` receives action.
3. `ACTION_DOWNLOAD_EPISODE` previously queued `DownloadQueueItem(..., links=null)` → `DownloadQueueManager.addToQueue()` → `DownloadManager.startDownload()` → `downloadEpisodeWithoutLinks()` → `RepoLinkGenerator.generateLinks(...)` → sorted by `getLinkPriority(profile, link)` → `downloadEpisodeWithLinks(sortedLinks, subs)`.
4. `ACTION_DOWNLOAD_MIRROR` previously called `acquireSingleLink` → raw `name+quality` popup → queued with `links=listOf(result.links[index])`.

## Exact Source Object Type Used
- Pipeline output: `ExtractorLink` (in `library/.../ExtractorApi.kt` — name, url, referer, headers, quality, type, extractorData).
- Download queue input: `List<ExtractorLink>?` on `DownloadObjects.DownloadQueueItem.links`.
- Player: `VideoLink = Pair<ExtractorLink?, ExtractorUri?>` (in `PlayerGeneratorViewModel.kt`).

## Quality Option → Original Source Mapping
- `SourceQualityPresenter.group(links: Iterable<VideoLink>): List<QualityOption>` (player) — preserves original `VideoLink` in `sourceReference`.
- `SourceQualityPresenter.groupExtractorLinks(links: Iterable<ExtractorLink>): List<QualityOption>` (download/mirror/cast) — preserves original `ExtractorLink` in `sourceReference`.
- `QualityOption.sourceReference: Any` — returned AS-IS (no copy, no mutation) to the playback or download pipeline.
- Click → load: player passes `option.asVideoLink()!!` to `loadLink(vl, autostart)`; download passes `option.asExtractorLink()!!` to `DownloadQueueItem(links=listOf(el), subs=...)` → existing engine.

## How Player & Download Share SourceQualityPresenter
- Single class `SourceQualityPresenter` (in `netmax/`) with two entry points (`group` for VideoLink, `groupExtractorLinks` for ExtractorLink) that both flow through the SAME `bucketOf(ExtractorLink)` and `SourcePresentationPolicy.labelFor(bucket, idx, total, source)` → bucketing, ordering, numbering, and labels IDENTICAL across player dialog, download dialog, cast popup, mirror popup, M3U EXTINF titles, and player overlay subtitle.
- Unknown quality (including `Qualities.Unknown.value = 400` and non-standard ints) → "Stream" bucket, never guessed from source name.
- Same-quality multiple sources numbered 1/2/3 in encounter order.

## No Fake Links/Data Confirmation
- `SourceQualityPresenter` kabhi bhi `ExtractorLink`/`ExtractorUri` ko mutate nahi karta (no url/header/name/referer/extractorData changes).
- `NetmaxDownloadSourcePicker` kabhi naya URL/Extraction nahi karta — existing pipeline se aaye links ko hi display karta hai.
- BuiltInSortCodes only register repo URLs returned by the live-tested `cutt.ly` redirect → manifest parse; plugin files are NOT downloaded until user taps Install in Provider Store.
- Koi hardcoded movie/show data nahi; UI uses existing `HomeViewModel` / `RepoLinkGenerator` / `APIHolder` pipeline.

## Shortcode Verification Results (live, 2026-08-26)
| Code | Name | m/v | Plugins(active) | Live .cs3 download? |
|---|---|---|---|---|
| **864** | Phisher Repo | 1 | 79 (78) | ✅ ZIP + dex (AllMovieLand 57KB, AllWish 42KB, ...) |
| **3670** | Megix (Hindi+English) | 2 | 7 (7) | ✅ ZIP + dex (Bollyflix 38KB, CineStream 730KB) |
| **cncv** | CNC (Tamil+multi) | 1 | 36 (33) | ✅ ZIP + dex (AniKoto, AnimeSuge, CastleTv...) — URL spaces handled by OkHttp |
| **redowan** | Redowan BDIX | 1 | 17 (17) | ✅ ZIP + dex (9kMovies, BdixBdipTV...) |
| 3737 | Mega | 1 | 1 (1) | ⚠️ Not bootstrapped — meta-plugin that installs all repos at runtime (uncontrolled bloat) |
| gpr | German | 1 | 21 (21) | ✅ Valid (deferred, not in starter set) |

Invalid/dead/unsafe: `13370401` (404), `lawlietrepo` (404), `cloudx` (http cleartext), pastebin-fragile (kingl, diegon7), copyright-hot single plugins (Netmirror), small duplicates (ipr, CuxPlug, sarapcanagii, gramflix, luna712) — all excluded from `BuiltInSortCodes.entries`.

## Bootstrap Safety
- Sentinel key `NETMAX_SORTCODES_BOOTSTRAPPED_v1: List<String>` persists per-code success → launch per code re-runs only on new codes added in future app updates.
- Per-code try/catch; one failure does not block others.
- Runs on `Dispatchers.IO` via `SupervisorJob`; MainActivity.onCreate calls it fire-and-forget at end of existing `ioSafe {}` plugin-load block.
- Duplicate-safe against `RepositoryManager.getRepositories()` + `PREBUILT_REPOSITORIES`.
- Never auto-installs plugins; never navigates automatically; user must open NETMAX PROVIDERS and tap Install.

## Remaining Limitations / Next Steps
- Android SDK sandbox mein nahi hai → full `./gradlew :app:assembleDebug` user ko local pe run karna padega.
- Home pe NETMAX wordmark toolbar replacement / splash screen abhi pending (logo resources create ho gaye, wiring next step).
- Setup/no-plugins flow ko Provider Store pe redirect karna baaki (SetupFragmentExtensions still uses legacy RepoAdapter).
- Bottom-nav item icons still existing Material icons; custom NETMAX-styled icon swap future polish.
- Dark/AMOLED theme accent toggle bahut simple hai (future pass).
- SortCodes future mein stakeholder approval ke baad hi add honge (starter set is conservative IN-focused).
- Same-URL dedup limitation in RepoLinkGenerator accepted (Phase 4 Decision 2) — is phase mein touch nahi kiya.

## Git diff summary
- 14 new netmax source/resource files (this phase + phase 4 assets)
- 21 modified files (mostly resource/presentation; 4 kt changes: MainActivity, ResultViewModel2, ResultFragmentPhone, ResultFragmentTv)
- 0 protected files touched
- BuiltInSortCodes.entries now 4 verified entries (was empty)
