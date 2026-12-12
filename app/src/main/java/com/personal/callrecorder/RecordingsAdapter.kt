package com.personal.callrecorder

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.personal.callrecorder.databinding.ItemRecordingBinding

class RecordingsAdapter(
    private var items: List<RecordingItem>,
    private val onPlay: (RecordingItem) -> Unit,
    private val onShare: (RecordingItem) -> Unit,
    private val onDelete: (RecordingItem) -> Unit
) : RecyclerView.Adapter<RecordingsAdapter.ViewHolder>() {

    inner class ViewHolder(val binding: ItemRecordingBinding) :
        RecyclerView.ViewHolder(binding.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemRecordingBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        holder.binding.tvTitle.text = item.displayName
        holder.binding.tvMeta.text = "${item.dateFormatted} • ${item.sizeFormatted}"
        holder.binding.btnPlay.setOnClickListener { onPlay(item) }
        holder.binding.btnShare.setOnClickListener { onShare(item) }
        holder.binding.btnDelete.setOnClickListener { onDelete(item) }
    }

    override fun getItemCount(): Int = items.size

    fun updateData(newItems: List<RecordingItem>) {
        items = newItems
        notifyDataSetChanged()
    }
}
