package com.lagradost.cloudstream3.netmax

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.request.error
import com.lagradost.cloudstream3.R
import com.lagradost.cloudstream3.databinding.ProviderStoreItemBinding
import com.lagradost.cloudstream3.utils.ImageLoader.loadImage
import com.lagradost.cloudstream3.utils.SubtitleHelper
import com.lagradost.cloudstream3.utils.getImageFromDrawable

/**
 * RecyclerView adapter for the NETMAX Provider Store.
 *
 * Purpose-built, minimal. Reuses the existing `ImageLoader.loadImage`
 * helper for icons and otherwise only renders ProviderCatalogItem fields
 * that are actually available (no fabricated data).
 */
class ProviderStoreAdapter(
    private val onInstallClick: (ProviderCatalogItem) -> Unit,
) : ListAdapter<ProviderCatalogItem, ProviderStoreAdapter.VH>(DIFF) {

    class VH(val b: ProviderStoreItemBinding) : RecyclerView.ViewHolder(b.root)

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<ProviderCatalogItem>() {
            override fun areItemsTheSame(a: ProviderCatalogItem, b: ProviderCatalogItem): Boolean =
                a.key == b.key
            override fun areContentsTheSame(a: ProviderCatalogItem, b: ProviderCatalogItem): Boolean =
                a == b
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ProviderStoreItemBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return VH(b)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = getItem(position) ?: return
        val b = holder.b
        val ctx = b.root.context

        b.providerName.text = item.displayName

        // Description
        b.providerDescription.text = item.description
        b.providerDescription.isVisible = !item.description.isNullOrBlank()

        // Language flag
        val tag = item.languageTag
        if (!tag.isNullOrBlank()) {
            b.providerLang.text = SubtitleHelper.getNameNextToFlagEmoji(tag) ?: tag.uppercase()
            b.providerLang.isVisible = true
        } else {
            b.providerLang.isVisible = false
        }

        // Version
        b.providerVersion.text = "v${item.remoteVersion}"
        b.providerVersion.isVisible = true

        // NSFW
        b.providerNsfw.isVisible = item.isNsfw

        // Icon (same pattern as existing PluginAdapter)
        val fallback = getImageFromDrawable(ctx, R.drawable.ic_baseline_extension_24)
        if (item.iconUrl.isNullOrBlank()) {
            b.providerIcon.loadImage(R.drawable.ic_baseline_extension_24)
        } else {
            b.providerIcon.loadImage(item.iconUrl) {
                error(fallback)
            }
        }

        // Action button
        when (val state = item.installState) {
            is PackageInstallState.Installed -> {
                b.providerActionButton.text = if (state.isOutdated) {
                    ctx.getString(R.string.netmax_update)
                } else {
                    ctx.getString(R.string.netmax_installed)
                }
                b.providerActionButton.isEnabled = true
            }
            PackageInstallState.NotInstalled -> {
                b.providerActionButton.setText(R.string.netmax_install)
                b.providerActionButton.isEnabled = true
            }
        }

        b.providerActionButton.setOnClickListener { onInstallClick(item) }
    }
}
