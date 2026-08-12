package com.lagradost.cloudstream3.netmax

/**
 * Curated, verified set of built-in repository shortcodes that NETMAX
 * bootstraps on first launch.
 *
 * Selection criteria (read-only audit performed 2026-08-12):
 *  - Shortcode resolves via the existing `RepositoryManager.parseRepoUrl`
 *    mechanism (cutt.ly redirect → raw JSON URL).
 *  - Repo manifest parses against the current `Repository` data class
 *    (manifestVersion 1 or 2, pluginLists present).
 *  - Each plugin URL returns a valid PKZIP (.cs3) with one or more
 *    .dex files inside (actual loadable Cloudstream plugins).
 *  - Plugin metadata (name, description, version, iconUrl, fileHash,
 *    language, status) is present for the active (status=1) entries.
 *  - Curated for the NETMAX target audience (India; Hindi + English +
 *    Tamil + Bengali) without pulling in the mega "add all repos"
 *    meta-plugin, dead shortcodes, pastebin-fragile single plugins,
 *    copyright-hot single-plugin repos, or repos requiring insecure
 *    http:// cleartext.
 *
 * Adding a shortcode here does NOT install any plugin, does NOT reset
 * user data, and does NOT download anything until the user explicitly
 * opens NETMAX PROVIDERS and taps Install. It only ensures the
 * repository URL is registered with the existing RepositoryManager
 * (guarded by the NETMAX_SORTCODES_BOOTSTRAPPED_v1 sentinel and a
 * per-sortcode record so new additions in updates apply cleanly).
 */
object BuiltInSortCodes {

    /**
     * Single starter-set entry.
     *
     * @param code        The shortcode passed to `RepositoryManager.parseRepoUrl`.
     * @param displayName Human-readable repo name used ONLY for sentinel
     *                    tracking / logs — the user-facing UI always uses
     *                    the name returned by the repo's own manifest so
     *                    our copy never goes stale.
     */
    data class Entry(val code: String, val displayName: String)

    /**
     * Curated starter set — verified live 2026-08-26.
     *
     * Totals at time of audit: ~135 active plugins.
     *  - 864  Phisher         — multi-lang workhorse (en/hi/de/id/mx)
     *  - 3670 Megix/CSX       — Hindi + English focused
     *  - cncv CNC             — Tamil heavy + en/bn/hi
     *  - redowan Redowan BDIX — Bengali + Hindi BDIX (fast in India)
     */
    val entries: List<Entry> = listOf(
        Entry("864",     "Phisher Repo"),
        Entry("3670",    "Megix Repo (Hindi & English)"),
        Entry("cncv",    "CNC Repo"),
        Entry("redowan", "Redowan BDIX"),
    )
}
