package com.offpost.mesh.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.offpost.mesh.databinding.ItemPeerBinding

class PeerAdapter(private val onSelect: (Peer) -> Unit) :
    ListAdapter<PeerItem, PeerAdapter.VH>(DIFF) {

    companion object {
        private val DIFF = object : DiffUtil.ItemCallback<PeerItem>() {
            override fun areItemsTheSame(a: PeerItem, b: PeerItem) = a.peer.nodeId == b.peer.nodeId
            override fun areContentsTheSame(a: PeerItem, b: PeerItem) = a == b
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        VH(ItemPeerBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun onBindViewHolder(holder: VH, position: Int) = holder.bind(getItem(position))

    inner class VH(private val b: ItemPeerBinding) : RecyclerView.ViewHolder(b.root) {
        init {
            b.root.setOnClickListener {
                val pos = bindingAdapterPosition
                if (pos != RecyclerView.NO_ID.toInt()) onSelect(getItem(pos).peer)
            }
        }

        fun bind(item: PeerItem) {
            b.tvPeerName.text = if (item.peer == Peer.BROADCAST) "Everyone" else item.peer.shortId

            val dotColor = if (item.hasSession) Color.parseColor("#4CAF50")
                           else Color.parseColor("#555555")
            b.viewStatusDot.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(dotColor)
            }

            // Verification badge: only show for connected non-broadcast peers
            if (item.hasSession && item.peer != Peer.BROADCAST) {
                b.tvVerifyBadge.visibility = View.VISIBLE
                if (item.isVerified) {
                    b.tvVerifyBadge.text = "✓"
                    b.tvVerifyBadge.setTextColor(Color.parseColor("#4CAF50"))
                } else {
                    b.tvVerifyBadge.text = "⚠"
                    b.tvVerifyBadge.setTextColor(Color.parseColor("#FFA726"))
                }
            } else {
                b.tvVerifyBadge.visibility = View.GONE
            }

            b.root.setBackgroundColor(
                if (item.isSelected) 0x1A7B61FF.toInt() else Color.TRANSPARENT
            )
        }
    }
}
