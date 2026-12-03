package com.obsidian.carlauncher.music

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.obsidian.carlauncher.R

/** Renders synced lyrics, highlighting the line that matches playback. */
class LyricsAdapter : RecyclerView.Adapter<LyricsAdapter.VH>() {
    private var lines: List<Lyrics.Line> = emptyList()
    private var current: Int = -1

    fun setLines(newLines: List<Lyrics.Line>) {
        lines = newLines
        current = -1
        notifyDataSetChanged()
    }

    fun setCurrentIndex(index: Int) {
        if (index == current) return
        val old = current
        current = index
        if (old in lines.indices) notifyItemChanged(old)
        if (index in lines.indices) notifyItemChanged(index)
    }

    fun currentIndex(): Int = current

    override fun getItemCount(): Int = lines.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_lyric_line, parent, false)
        return VH(view)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val line = lines[position]
        holder.text.text = line.text
        val active = position == current
        holder.text.textSize = if (active) 22f else 17f
        holder.text.alpha = if (active) 1f else 0.45f
        holder.text.setTextColor(if (active) com.obsidian.carlauncher.Accent.color(holder.itemView.context) else holder.secondary)
    }

    class VH(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(R.id.lyric_text)
        val secondary: Int = view.context.getColor(R.color.text_secondary)
    }
}
