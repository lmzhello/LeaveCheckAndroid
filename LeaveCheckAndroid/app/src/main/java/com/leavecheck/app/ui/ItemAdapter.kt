package com.leavecheck.app.ui

import android.graphics.Paint
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.leavecheck.app.databinding.ItemCheckRowBinding
import com.leavecheck.app.model.CheckItem

class ItemAdapter(
    private val onTogglePacked: (CheckItem, Boolean) -> Unit,
    private val onDeleteItem: (CheckItem) -> Unit
) : RecyclerView.Adapter<ItemAdapter.ViewHolder>() {

    private val items = mutableListOf<CheckItem>()

    fun submitList(newItems: List<CheckItem>) {
        items.clear()
        items.addAll(newItems)
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val binding = ItemCheckRowBinding.inflate(
            LayoutInflater.from(parent.context), parent, false
        )
        return ViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    inner class ViewHolder(private val binding: ItemCheckRowBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(item: CheckItem) {
            binding.cbItemPacked.setOnCheckedChangeListener(null)
            binding.cbItemPacked.isChecked = item.packed
            binding.tvItemName.text = item.name
            binding.tvImportantTag.visibility = if (item.important) View.VISIBLE else View.GONE

            binding.tvItemName.paintFlags = if (item.packed) {
                binding.tvItemName.paintFlags or Paint.STRIKE_THRU_TEXT_FLAG
            } else {
                binding.tvItemName.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG.inv()
            }
            binding.root.alpha = if (item.packed) 0.65f else 1.0f

            binding.cbItemPacked.setOnCheckedChangeListener { _, isChecked ->
                onTogglePacked(item, isChecked)
            }
            binding.btnDeleteItem.setOnClickListener {
                onDeleteItem(item)
            }
        }
    }
}
