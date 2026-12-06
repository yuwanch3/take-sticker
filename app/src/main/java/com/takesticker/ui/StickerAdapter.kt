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

class StickerAdapter : ListAdapter<Sticker, StickerAdapter.StickerViewHolder>(Diff) {

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StickerViewHolder {
        val binding = ItemStickerBinding.inflate(
            LayoutInflater.from(parent.context),
            parent,
            false
        )
        return StickerViewHolder(binding)
    }

    override fun onBindViewHolder(holder: StickerViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    class StickerViewHolder(
        private val binding: ItemStickerBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(sticker: Sticker) {
            binding.thumbnail.load(sticker.file) {
                crossfade(true)
            }
            binding.badge.isVisible = sticker.animated
            binding.badge.text = binding.root.context.getString(R.string.anim_badge)
            binding.dimensions.text = "${sticker.width}×${sticker.height}"
        }
    }

    private object Diff : DiffUtil.ItemCallback<Sticker>() {
        override fun areItemsTheSame(oldItem: Sticker, newItem: Sticker): Boolean =
            oldItem.hash == newItem.hash

        override fun areContentsTheSame(oldItem: Sticker, newItem: Sticker): Boolean =
            oldItem == newItem
    }
}
