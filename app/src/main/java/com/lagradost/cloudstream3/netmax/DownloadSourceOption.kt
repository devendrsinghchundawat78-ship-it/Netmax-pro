package com.lagradost.cloudstream3.netmax

import com.lagradost.cloudstream3.utils.ExtractorLink

/**
 * UI model for the DOWNLOAD QUALITY picker.
 *
 * Wraps a [SourceQualityPresenter.QualityOption] but exposes the
 * underlying [ExtractorLink] directly since the Cloudstream download
 * pipeline (DownloadQueueItem.links) consumes a List<ExtractorLink>.
 *
 * [source] is always the ORIGINAL [ExtractorLink] returned by the
 * existing provider / extractor pipeline — never a copy, never mutated,
 * never fabricated.
 */
data class DownloadSourceOption(
    val label: String,
    val bucket: SourceQualityPresenter.QualityBucket,
    val indexInBucket: Int,
    val source: ExtractorLink,
)
