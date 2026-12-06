package com.takesticker.ui

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil.load
import com.takesticker.R
import com.takesticker.data.Sticker
import com.takesticker.databinding.ItemStickerBinding

class StickerAdapter(
    private val onClick: (Sticker) -> Unit
) : ListAdapter<Sticker, StickerAdapter.StickerViewHolder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StickerViewHolder {
        val binding = ItemStickerBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return StickerViewHolder(binding, onClick)
    }

    override fun onBindViewHolder(holder: StickerViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class StickerViewHolder(
        private val binding: ItemStickerBinding,
        private val onClick: (Sticker) -> Unit
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(sticker: Sticker) {
            binding.thumbnail.load(sticker.uri) {
                crossfade(true)
            }
            binding.badge.isVisible = sticker.animated
            binding.badge.text = binding.root.context.getString(R.string.anim_badge)
            binding.favBadge.isVisible = sticker.saved
            binding.favBadge.text = binding.root.context.getString(R.string.favorite_badge)
            binding.dimensions.text = if (sticker.width > 0 && sticker.height > 0) {
                "${sticker.width}×${sticker.height}"
            } else {
                binding.root.context.getString(R.string.dimensions_unknown)
            }
            binding.root.setOnClickListener { onClick(sticker) }
        }
    }

    private object Diff : DiffUtil.ItemCallback<Sticker>() {
        override fun areItemsTheSame(oldItem: Sticker, newItem: Sticker): Boolean =
            oldItem.key == newItem.key

        override fun areContentsTheSame(oldItem: Sticker, newItem: Sticker): Boolean =
            oldItem == newItem
    }
}
