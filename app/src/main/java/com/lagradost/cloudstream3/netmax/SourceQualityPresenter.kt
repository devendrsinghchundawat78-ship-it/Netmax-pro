package com.lagradost.cloudstream3.netmax

import com.lagradost.cloudstream3.ui.player.ExtractorUri
import com.lagradost.cloudstream3.ui.player.VideoLink
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities

/**
 * Pure presentation adapter.
 *
 * Input:   the final [VideoLink] objects as exposed by the existing
 *          Cloudstream pipeline (`VideoState.links`), OR the final
 *          [ExtractorLink] objects returned by the existing
 *          provider / extractor pipeline (used for downloads).
 *
 * Output:  Immutable [QualityOption] UI models grouped by quality bucket,
 *          preserving encounter order within each bucket and holding a
 *          direct reference to the ORIGINAL source object so that
 *          clicking an option can feed the exact original source into
 *          the existing playback / download pipeline.
 *
 * This class never mutates the input objects, never changes URLs, never
 * merges sources, never generates fake URLs, never guesses quality from
 * source names, and never bypasses the existing URL de-duplication in
 * `RepoLinkGenerator`.
 *
 * Both player AND download use the EXACT SAME grouping / labeling logic
 * so a given source (e.g. "1080 HD 2") represents the same underlying
 * source in both UI surfaces (rule 7).
 */
object SourceQualityPresenter {

    /**
     * A single UI-facing option in a quality selection dialog (player OR download).
     *
     * @param bucket          The quality bucket this option belongs to.
     * @param indexInBucket   1-based index within the bucket (e.g. "2" in "1080 HD 2").
     * @param label          Display label computed by [SourcePresentationPolicy].
     * @param sourceReference Direct reference to the original final source.
     */
    data class QualityOption(
        val bucket: QualityBucket,
        val indexInBucket: Int,
        val label: String,
        val sourceReference: Any,
    ) {
        /** Convenience — returns the original ExtractorLink if this option wraps one. */
        fun asExtractorLink(): ExtractorLink? = sourceReference as? ExtractorLink

        /** Convenience — returns the original VideoLink if this option wraps one. */
        fun asVideoLink(): VideoLink? = sourceReference as? VideoLink
    }

    /**
     * Buckets used for grouping. Unknown / non-standard quality integers
     * (including [Qualities.Unknown.value] and any integer not in the
     * explicit Qualities enum) are placed into [Other] — we never fabricate
     * a quality guess from source names.
     */
    sealed class QualityBucket : Comparable<QualityBucket> {
        /** Known pixel height bucket, e.g. 1080, 720. */
        data class Labeled(val pixels: Int, val display: String) : QualityBucket()

        /** Local file / URI source. */
        data class Local(val name: String?) : QualityBucket()

        /** Unknown / non-standard quality. */
        object Other : QualityBucket()

        /** Sort order: higher pixel height first, Other last, Local grouped after video. */
        private fun sortKey(): Int = when (this) {
            is Labeled -> -pixels
            Other -> Int.MAX_VALUE - 1
            is Local -> Int.MAX_VALUE
        }

        override fun compareTo(other: QualityBucket): Int =
            this.sortKey().compareTo(other.sortKey())
    }

    /**
     * Transform the final [VideoLink] list (used by the player) into a
     * flat, UI-ready list of [QualityOption]s.
     */
    fun group(links: Iterable<VideoLink>): List<QualityOption> {
        val grouped = linkedMapOf<QualityBucket, MutableList<Any>>()
        for (vl in links) {
            val bucket = bucketOf(vl)
            grouped.getOrPut(bucket) { mutableListOf() }.add(vl)
        }
        return materialize(grouped)
    }

    /**
     * Transform the final [ExtractorLink] list (used by the downloader)
     * into a flat, UI-ready list of [QualityOption]s.  Bucketing and
     * labeling logic is IDENTICAL to [group] so player and download UIs
     * stay in sync.
     */
    fun groupExtractorLinks(links: Iterable<ExtractorLink>): List<QualityOption> {
        val grouped = linkedMapOf<QualityBucket, MutableList<Any>>()
        for (el in links) {
            val bucket = bucketOf(el)
            grouped.getOrPut(bucket) { mutableListOf() }.add(el)
        }
        return materialize(grouped)
    }

    private fun materialize(grouped: LinkedHashMap<QualityBucket, MutableList<Any>>): List<QualityOption> {
        val result = ArrayList<QualityOption>()
        for ((bucket, items) in grouped.entries.sortedBy { it.key }) {
            items.forEachIndexed { i, src ->
                val idx = i + 1
                val label = SourcePresentationPolicy.labelFor(bucket, idx, items.size, src)
                result += QualityOption(bucket, idx, label, src)
            }
        }
        return result
    }

    private fun bucketOf(vl: VideoLink): QualityBucket {
        val (link, uri) = vl
        if (uri != null) return QualityBucket.Local(uri.name)
        if (link == null) return QualityBucket.Other
        return bucketOf(link)
    }

    @JvmStatic
    fun bucketOf(link: ExtractorLink): QualityBucket = when (link.quality) {
        Qualities.P2160.value -> QualityBucket.Labeled(2160, "4K UHD")
        Qualities.P1440.value -> QualityBucket.Labeled(1440, "1440 QHD")
        Qualities.P1080.value -> QualityBucket.Labeled(1080, "1080 HD")
        Qualities.P720.value -> QualityBucket.Labeled(720, "720 HD")
        Qualities.P480.value -> QualityBucket.Labeled(480, "480p")
        Qualities.P360.value -> QualityBucket.Labeled(360, "360p")
        Qualities.P240.value -> QualityBucket.Labeled(240, "240p")
        Qualities.P144.value -> QualityBucket.Labeled(144, "144p")
        // Explicitly do NOT interpret Qualities.Unknown or any other
        // integer — never fabricate quality from source names.
        else -> QualityBucket.Other
    }
}
