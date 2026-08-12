package com.lagradost.cloudstream3.netmax

import com.lagradost.cloudstream3.ui.player.ExtractorUri
import com.lagradost.cloudstream3.ui.player.VideoLink
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.Qualities

/**
 * Centralized presentation policy for user-facing SOURCE labels.
 *
 * Single source of truth used by BOTH the player source dialog and the
 * download quality picker so a given source has the same label in both
 * places ("1080 HD 2" == "1080 HD 2" everywhere).
 *
 * The internal data on ExtractorLink (name, url, source, referer, headers,
 * extractorData, etc.) is NEVER mutated. This policy is invoked ONLY at
 * UI render sites.
 */
object SourcePresentationPolicy {

    fun labelFor(
        bucket: SourceQualityPresenter.QualityBucket,
        indexInBucket: Int,
        totalInBucket: Int,
        source: Any,
    ): String = when (bucket) {
        is SourceQualityPresenter.QualityBucket.Labeled -> {
            if (totalInBucket <= 1) bucket.display else "${bucket.display} $indexInBucket"
        }
        is SourceQualityPresenter.QualityBucket.Other -> {
            if (totalInBucket <= 1) "Stream" else "Stream $indexInBucket"
        }
        is SourceQualityPresenter.QualityBucket.Local -> {
            bucket.name ?: "Local File"
        }
    }

    /**
     * Produce a user-facing label for a single [ExtractorLink] when a
     * precomputed grouping is NOT available (e.g. cast metadata, external
     * intents).
     */
    fun labelFor(link: ExtractorLink): String {
        val bucket = SourceQualityPresenter.bucketOf(link)
        return labelFor(bucket, 1, 1, link)
    }
}
