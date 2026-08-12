package com.lagradost.cloudstream3.netmax

import android.content.Context
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.utils.ExtractorLink
import kotlin.math.min

/**
 * UI-only dialog that shows the real available sources grouped by
 * quality, using the SAME SourceQualityPresenter as the player.
 *
 * No new downloader. No HTTP logic. When the user taps an option, the
 * ORIGINAL [ExtractorLink] is handed back via [onPicked] so that the
 * caller can feed it straight into the existing download pipeline
 * (DownloadQueueManager -> DownloadQueueItem.links).
 */
object NetmaxDownloadSourcePicker {

    fun show(
        context: Context,
        links: List<ExtractorLink>,
        onPicked: (ExtractorLink) -> Unit,
        onCancelled: () -> Unit = {},
    ): AlertDialog? {
        if (links.isEmpty()) {
            onCancelled()
            return null
        }

        val options = SourceQualityPresenter.groupExtractorLinks(links)
            .mapNotNull { opt ->
                opt.asExtractorLink()?.let { el ->
                    DownloadSourceOption(
                        label = opt.label,
                        bucket = opt.bucket,
                        indexInBucket = opt.indexInBucket,
                        source = el,
                    )
                }
            }

        if (options.isEmpty()) {
            onCancelled()
            return null
        }

        // If there is EXACTLY one source, skip the dialog and pick it
        // automatically — matches the existing "just download" fast path.
        if (options.size == 1) {
            onPicked(options.first().source)
            return null
        }

        val rowPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 52f, context.resources.displayMetrics
        ).toInt()
        val maxHeightPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, 360f, context.resources.displayMetrics
        ).toInt()
        val listHeight = min(rowPx * options.size, maxHeightPx)

        val recycler = RecyclerView(context).apply {
            layoutManager = LinearLayoutManager(context)
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, 0, 0, 0)
            clipToPadding = false
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                listHeight
            )
        }

        val sidePadding = context.resources.getDimensionPixelSize(R.dimen.result_padding)
        val container = FrameLayout(context).apply {
            setPadding(sidePadding, 0, sidePadding, 0)
            addView(recycler)
        }

        val dialog = MaterialAlertDialogBuilder(context, R.style.AlertDialogCustom)
            .setTitle(R.string.netmax_download_quality_title)
            .setView(container)
            .setNegativeButton(R.string.netmax_cancel) { d, _ ->
                d.dismiss()
                onCancelled()
            }
            .setCancelable(true)
            .setOnCancelListener { onCancelled() }
            .create()

        recycler.adapter = DownloadSourceAdapter(options) { opt ->
            dialog.dismiss()
            onPicked(opt.source)
        }

        dialog.show()
        return dialog
    }

    private class DownloadSourceAdapter(
        private val items: List<DownloadSourceOption>,
        private val onClick: (DownloadSourceOption) -> Unit,
    ) : RecyclerView.Adapter<DownloadSourceAdapter.VH>() {

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(android.R.id.text1)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.netmax_download_source_item, parent, false)
            return VH(view)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.title.text = item.label
            holder.itemView.setOnClickListener { onClick(item) }
        }

        override fun getItemCount(): Int = items.size
    }
}
