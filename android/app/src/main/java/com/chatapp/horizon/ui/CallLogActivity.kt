package com.chatapp.horizon.ui

import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.chatapp.horizon.databinding.ActivityCallLogBinding
import com.chatapp.horizon.databinding.ItemCallLogBinding
import com.chatapp.horizon.network.ApiClient
import com.chatapp.horizon.utils.AppThemeHelper
import com.chatapp.horizon.utils.CallLogEntry
import com.chatapp.horizon.utils.CallLogHelper
import com.chatapp.horizon.utils.PastelTheme
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CallLogActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCallLogBinding
    private lateinit var adapter: CallLogsAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCallLogBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBack.setOnClickListener { finish() }
        binding.btnClearLogs.setOnClickListener {
            CallLogHelper.clearLogs(this)
            loadLogs()
        }

        adapter = CallLogsAdapter { entry, isVideo ->
            CallActivity.launchOutgoing(
                context = this,
                targetUserId = entry.partnerId,
                targetName = entry.partnerName,
                targetAvatar = entry.partnerAvatar,
                isVideo = isVideo
            )
        }
        binding.rvCallLogs.layoutManager = LinearLayoutManager(this)
        binding.rvCallLogs.adapter = adapter
    }

    override fun onResume() {
        super.onResume()
        val theme = AppThemeHelper.getTheme(this)
        AppThemeHelper.applyWindowBars(window, theme)
        AppThemeHelper.applyBackground(binding.rootCallLog, theme)
        binding.tvCallLogTitle.setTextColor(theme.textPrimary)
        binding.btnClearLogs.background = AppThemeHelper.makeCardDrawable(theme, resources.displayMetrics.density, 999f)
        binding.btnClearLogs.setTextColor(theme.textPrimary)
        adapter.theme = theme
        loadLogs()
    }

    private fun loadLogs() {
        val logs = CallLogHelper.getLogs(this)
        adapter.submitList(logs)
        binding.tvEmptyCallLogs.visibility = if (logs.isEmpty()) View.VISIBLE else View.GONE
    }

    private class CallLogsAdapter(
        private val onCallBack: (CallLogEntry, Boolean) -> Unit
    ) : RecyclerView.Adapter<CallLogsAdapter.VH>() {

        private val items = mutableListOf<CallLogEntry>()
        var theme: PastelTheme? = null
        private val dateFmt = SimpleDateFormat("MMM d, hh:mm a", Locale.getDefault())

        fun submitList(list: List<CallLogEntry>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = ItemCallLogBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            return VH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.bind(items[position], theme, dateFmt, onCallBack)
        }

        class VH(private val b: ItemCallLogBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(
                entry: CallLogEntry,
                theme: PastelTheme?,
                dateFmt: SimpleDateFormat,
                onCallBack: (CallLogEntry, Boolean) -> Unit
            ) {
                val density = itemView.resources.displayMetrics.density
                theme?.let {
                    b.cardCallLogRow.background = AppThemeHelper.makeCardDrawable(it, density, 16f)
                    b.tvLogName.setTextColor(it.textPrimary)
                }

                b.tvLogName.text = entry.partnerName
                b.tvLogInitials.text = entry.partnerName.take(1).uppercase()
                if (!entry.partnerAvatar.isNullOrEmpty()) {
                    val url = if (entry.partnerAvatar.startsWith("http")) entry.partnerAvatar
                    else "${ApiClient.BASE_URL.trimEnd('/')}/${entry.partnerAvatar.trimStart('/')}"
                    b.ivLogAvatar.visibility = View.VISIBLE
                    b.tvLogInitials.visibility = View.GONE
                    Glide.with(itemView.context).load(url).into(b.ivLogAvatar)
                } else {
                    b.ivLogAvatar.visibility = View.GONE
                    b.tvLogInitials.visibility = View.VISIBLE
                }

                val dirLabel = when (entry.direction) {
                    "INCOMING" -> "Incoming"
                    "MISSED" -> "Missed"
                    "DECLINED" -> "Declined"
                    else -> "Outgoing"
                }
                val kindLabel = if (entry.isVideo) "Video" else "Voice"
                val durLabel = if (entry.durationSec > 0) " • ${CallLogHelper.formatDuration(entry.durationSec)}" else ""
                val timeLabel = if (entry.timestampMs > 0) " • ${dateFmt.format(Date(entry.timestampMs))}" else ""
                b.tvLogDetails.text = "$dirLabel $kindLabel$durLabel$timeLabel"

                val isMissed = entry.direction == "MISSED" || entry.direction == "DECLINED"
                b.tvLogDetails.setTextColor(
                    if (isMissed) Color.parseColor("#F87171")
                    else (theme?.textMuted ?: Color.parseColor("#8E95A8"))
                )

                b.btnCallbackVoice.setOnClickListener { onCallBack(entry, false) }
                b.btnCallbackVideo.setOnClickListener { onCallBack(entry, true) }
            }
        }
    }
}
