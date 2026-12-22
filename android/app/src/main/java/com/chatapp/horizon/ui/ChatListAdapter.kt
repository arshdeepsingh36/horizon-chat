package com.chatapp.horizon.ui

import android.graphics.Color
import android.graphics.Typeface
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.chatapp.horizon.R
import com.chatapp.horizon.databinding.ItemConversationBinding
import com.chatapp.horizon.models.Conversation
import com.chatapp.horizon.utils.AvatarHelper
import com.chatapp.horizon.utils.TimeFormatHelper

class ChatListAdapter(
    private val onChatClicked: (Conversation) -> Unit
) : RecyclerView.Adapter<ChatListAdapter.ChatViewHolder>() {

    private val chats = mutableListOf<Conversation>()

    fun setChats(newChats: List<Conversation>) {
        chats.clear()
        chats.addAll(newChats)
        notifyDataSetChanged()
    }

    fun setTyping(partnerId: Int, isTyping: Boolean) {
        val index = chats.indexOfFirst { it.partnerId == partnerId }
        if (index != -1) {
            chats[index].isTyping = isTyping
            notifyItemChanged(index)
        }
    }

    fun setUserOnline(partnerId: Int, online: Boolean) {
        val index = chats.indexOfFirst { it.partnerId == partnerId }
        if (index != -1) {
            chats[index].online = online
            notifyItemChanged(index)
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ChatViewHolder {
        val binding = ItemConversationBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return ChatViewHolder(binding)
    }

    override fun onBindViewHolder(holder: ChatViewHolder, position: Int) {
        holder.bind(chats[position])
    }

    override fun getItemCount(): Int = chats.size

    inner class ChatViewHolder(private val binding: ItemConversationBinding) :
        RecyclerView.ViewHolder(binding.root) {

        fun bind(chat: Conversation) {
            val username = chat.partnerUsername
            val displayName = chat.partnerDisplayName ?: "@$username"
            binding.tvUsername.text = displayName

            AvatarHelper.setupAvatar(
                binding.ivAvatar,
                binding.tvAvatarInitials,
                chat.partnerAvatarUrl,
                displayName
            )

            binding.viewOnlineDot.visibility = if (chat.online) View.VISIBLE else View.GONE

            // Bind exact localized timestamp (Fixing static 12:00 bug - Task 8)
            val timeStr = TimeFormatHelper.formatConversationTimestamp(chat.lastMessage?.createdAt)
            binding.tvTimestamp.text = timeStr
            binding.tvTimestamp.visibility = if (timeStr.isNotEmpty()) View.VISIBLE else View.GONE

            val ctx = binding.root.context
            if (chat.isTyping) {
                binding.tvLastSnippet.text = "typing..."
                binding.tvLastSnippet.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.text_primary))
                binding.tvLastSnippet.setTypeface(null, Typeface.ITALIC)
            } else {
                val snippet = when (chat.lastMessage?.attachmentType) {
                    "IMAGE" -> if (chat.lastMessage.isViewOnce) "View once photo" else "Photo"
                    "VIDEO" -> if (chat.lastMessage.isViewOnce) "View once video" else "Video"
                    "AUDIO" -> "Voice note"
                    "LOCATION" -> "Location"
                    "DOCUMENT" -> "Document"
                    else -> chat.lastMessage?.messageText ?: "No messages yet"
                }
                binding.tvLastSnippet.text = snippet
                binding.tvLastSnippet.setTextColor(
                    androidx.core.content.ContextCompat.getColor(ctx, if (chat.unreadCount > 0) R.color.text_primary else R.color.text_muted)
                )
                binding.tvLastSnippet.setTypeface(null, if (chat.unreadCount > 0) Typeface.BOLD else Typeface.NORMAL)
            }

            if (chat.unreadCount > 0) {
                val pastelRows = listOf(R.color.pastel_pink, R.color.pastel_mint, R.color.pastel_yellow)
                val pastelBadges = listOf(R.color.pastel_pink_badge, R.color.pastel_mint_badge, R.color.pastel_yellow_badge)
                val idx = kotlin.math.abs(chat.partnerId) % 3
                binding.root.backgroundTintList = androidx.core.content.ContextCompat.getColorStateList(ctx, pastelRows[idx])
                binding.tvUnreadBadge.visibility = View.VISIBLE
                binding.tvUnreadBadge.text = chat.unreadCount.toString()
                binding.tvUnreadBadge.backgroundTintList = androidx.core.content.ContextCompat.getColorStateList(ctx, pastelBadges[idx])
                binding.tvUnreadBadge.setTextColor(android.graphics.Color.parseColor("#111111"))
            } else {
                binding.root.backgroundTintList = androidx.core.content.ContextCompat.getColorStateList(ctx, R.color.surface)
                binding.tvUnreadBadge.visibility = View.GONE
            }

            binding.root.setOnClickListener {
                onChatClicked(chat)
            }
        }
    }
}
