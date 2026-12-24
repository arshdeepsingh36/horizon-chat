package com.chatapp.horizon.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.chatapp.horizon.R
import com.chatapp.horizon.databinding.ActivityChatListBinding
import com.chatapp.horizon.models.ChatMessage
import com.chatapp.horizon.models.Conversation
import com.chatapp.horizon.network.ApiClient
import com.chatapp.horizon.network.MessageDispatchManager
import com.chatapp.horizon.utils.AppThemeHelper
import com.chatapp.horizon.utils.GreetingHelper
import com.chatapp.horizon.utils.NetworkErrorHelper
import com.chatapp.horizon.utils.HorizonNotificationManager
import kotlinx.coroutines.*

class ChatListActivity : AppCompatActivity(), MessageDispatchManager.MessageEventListener {

    private lateinit var binding: ActivityChatListBinding
    private lateinit var adapter: ChatListAdapter
    private lateinit var callLogsAdapter: HomeCallLogsAdapter
    private var activeCallBannerHelper: com.chatapp.horizon.utils.ActiveCallBannerHelper? = null

    private var authToken: String = ""
    private var currentUserId: Int = 1
    private var currentUsername: String = "User"

    private val cachedConversations = mutableListOf<Conversation>()
    private val cachedDirectory = mutableListOf<Conversation>()
    private var activeTab = "chats" // "chats" or "contacts"
    private var currentFilter = "all"
    private var searchJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityChatListBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val prefs = getSharedPreferences("horizon_prefs", Context.MODE_PRIVATE)
        authToken = intent.getStringExtra("AUTH_TOKEN") ?: prefs.getString("horizon_token", null) ?: prefs.getString("token", "") ?: ""
        currentUserId = intent.getIntExtra("CURRENT_USER_ID", prefs.getInt("user_id", 1))
        currentUsername = intent.getStringExtra("CURRENT_USERNAME") ?: prefs.getString("username", "User") ?: "User"

        setupUI()
        activeCallBannerHelper = com.chatapp.horizon.utils.ActiveCallBannerHelper(
            this,
            binding.bannerActiveCall,
            binding.tvActiveCallBanner
        )
        setupSearch()
        initSocketAndQueue()
        loadChats()
    }

    override fun onResume() {
        super.onResume()
        val theme = AppThemeHelper.getTheme(this)
        AppThemeHelper.applyWindowBars(window, theme)
        AppThemeHelper.applyBackground(binding.root, theme)
        binding.fabNewChat.backgroundTintList = android.content.res.ColorStateList.valueOf(theme.accentBg)
        binding.fabNewChat.setColorFilter(theme.accentText)
        binding.tvAppTitle.text = GreetingHelper.getGreeting(currentUsername)
        binding.tvAppTitle.setTextColor(theme.textPrimary)
        styleFilterPills(currentFilter)
        if (currentFilter == "calls") {
            showCallsTab()
        }
        HorizonNotificationManager.activeChatPartnerId = null
        MessageDispatchManager.setCurrentUser(currentUserId)
        MessageDispatchManager.addListener(this)
        MessageDispatchManager.setIncomingCallLauncher { invite ->
            runOnUiThread { CallActivity.launchIncoming(this, invite) }
        }
        activeCallBannerHelper?.start()
        loadChats()
    }

    override fun onPause() {
        super.onPause()
        activeCallBannerHelper?.stop()
        MessageDispatchManager.removeListener(this)
    }

    private fun styleFilterPills(filter: String) {
        val theme = AppThemeHelper.getTheme(this)
        val density = resources.displayMetrics.density
        val pills = listOf(
            "all" to binding.pillFilterAll,
            "unread" to binding.pillFilterUnread,
            "online" to binding.pillFilterOnline,
            "calls" to binding.pillFilterCalls
        )
        pills.forEach { (key, pill) ->
            if (key == filter) {
                pill.background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(theme.accentBg)
                    cornerRadius = 999f
                }
                pill.setTextColor(theme.accentText)
            } else {
                pill.background = AppThemeHelper.makeCardDrawable(theme, density, 999f)
                pill.setTextColor(theme.textPrimary)
            }
        }
    }

    private fun setupUI() {
        binding.tvAppTitle.text = GreetingHelper.getGreeting(currentUsername)

        adapter = ChatListAdapter { conversation ->
            val intent = Intent(this, ChatActivity::class.java).apply {
                putExtra("CURRENT_USER_ID", currentUserId)
                putExtra("TARGET_USER_ID", conversation.partnerId)
                putExtra("TARGET_USERNAME", conversation.partnerUsername)
                putExtra("TARGET_DISPLAY_NAME", conversation.partnerDisplayName ?: conversation.partnerUsername)
                putExtra("TARGET_AVATAR_URL", conversation.partnerAvatarUrl)
                putExtra("AUTH_TOKEN", authToken)
            }
            startActivity(intent)
        }

        binding.rvConversationList.layoutManager = LinearLayoutManager(this)
        binding.rvConversationList.adapter = adapter

        callLogsAdapter = HomeCallLogsAdapter { entry, isVideo ->
            CallActivity.launchOutgoing(
                context = this,
                targetUserId = entry.partnerId,
                targetName = entry.partnerName,
                targetAvatar = entry.partnerAvatar,
                isVideo = isVideo
            )
        }
        binding.rvCallLogs.layoutManager = LinearLayoutManager(this)
        binding.rvCallLogs.adapter = callLogsAdapter

        val prefs = getSharedPreferences("horizon_prefs", Context.MODE_PRIVATE)
        val isAdmin = intent.getBooleanExtra("IS_ADMIN", false) || prefs.getBoolean("is_admin", false)
        if (isAdmin) {
            binding.btnAdminDashboard.visibility = View.VISIBLE
            binding.btnAdminDashboard.setOnClickListener {
                val adminIntent = Intent(this, AdminDashboardActivity::class.java).apply {
                    putExtra("AUTH_TOKEN", authToken)
                    putExtra("CURRENT_USER_ID", currentUserId)
                }
                startActivity(adminIntent)
            }
        } else {
            binding.btnAdminDashboard.visibility = View.GONE
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, ProfileActivity::class.java))
        }

        fun applyFilter(filter: String) {
            currentFilter = filter
            styleFilterPills(filter)

            if (filter == "calls") {
                showCallsTab()
                return
            }

            binding.rvCallLogs.visibility = View.GONE
            binding.rvConversationList.visibility = View.VISIBLE
            binding.tvEmptySearch.text = "No conversations or users found"

            val filtered = when (filter) {
                "unread" -> cachedConversations.filter { it.unreadCount > 0 }
                "online" -> cachedConversations.filter { it.online }
                else -> cachedConversations
            }
            adapter.setChats(filtered)
            binding.tvEmptySearch.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
        }

        binding.fabNewChat.setOnClickListener {
            showNewChatSheet()
        }

        binding.pillFilterAll.setOnClickListener { applyFilter("all") }
        binding.pillFilterUnread.setOnClickListener { applyFilter("unread") }
        binding.pillFilterOnline.setOnClickListener { applyFilter("online") }
        binding.pillFilterCalls.setOnClickListener { applyFilter("calls") }
        binding.btnRetryConnection.setOnClickListener { loadChats() }
    }

    private fun openChatWith(conversation: Conversation) {
        val intent = Intent(this, ChatActivity::class.java).apply {
            putExtra("CURRENT_USER_ID", currentUserId)
            putExtra("TARGET_USER_ID", conversation.partnerId)
            putExtra("TARGET_USERNAME", conversation.partnerUsername)
            putExtra("TARGET_DISPLAY_NAME", conversation.partnerDisplayName ?: conversation.partnerUsername)
            putExtra("TARGET_AVATAR_URL", conversation.partnerAvatarUrl)
            putExtra("AUTH_TOKEN", authToken)
        }
        startActivity(intent)
    }

    private fun loadContactsDirectory() {
        if (authToken.isEmpty()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val res = ApiClient.apiService.searchUsers("Bearer $authToken", "")
                if (res.isSuccessful && res.body() != null) {
                    val mapped = res.body()!!.map { u ->
                        Conversation(
                            partnerId = u.id,
                            partnerUsername = u.username,
                            partnerDisplayName = u.displayName ?: u.username,
                            partnerAvatarUrl = u.avatarUrl,
                            partnerBioStatus = u.bioStatus,
                            lastMessage = null,
                            unreadCount = 0,
                            online = u.online
                        )
                    }
                    cachedDirectory.clear()
                    cachedDirectory.addAll(mapped)
                    withContext(Dispatchers.Main) {
                        if (activeTab == "contacts") {
                            adapter.setChats(mapped)
                            binding.tvEmptySearch.visibility = if (mapped.isEmpty()) View.VISIBLE else View.GONE
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun showNewChatSheet() {
        val sheet = com.google.android.material.bottomsheet.BottomSheetDialog(this)
        val sheetBinding = com.chatapp.horizon.databinding.DialogNewChatBinding.inflate(layoutInflater)
        sheet.setContentView(sheetBinding.root)

        val sheetAdapter = ChatListAdapter { conv ->
            sheet.dismiss()
            openChatWith(conv)
        }
        sheetBinding.rvNewChatContacts.layoutManager = LinearLayoutManager(this)
        sheetBinding.rvNewChatContacts.adapter = sheetAdapter

        fun fetchForSheet(q: String) {
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val res = ApiClient.apiService.searchUsers("Bearer $authToken", q)
                    if (res.isSuccessful && res.body() != null) {
                        val list = res.body()!!.map { u ->
                            Conversation(
                                partnerId = u.id,
                                partnerUsername = u.username,
                                partnerDisplayName = u.displayName ?: u.username,
                                partnerAvatarUrl = u.avatarUrl,
                                partnerBioStatus = u.bioStatus,
                                lastMessage = null,
                                unreadCount = 0,
                                online = u.online
                            )
                        }
                        withContext(Dispatchers.Main) {
                            sheetAdapter.setChats(list)
                            sheetBinding.btnNewChatNext.setOnClickListener {
                                if (list.isNotEmpty()) {
                                    sheet.dismiss()
                                    openChatWith(list[0])
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }

        sheetBinding.btnCloseNewChat.setOnClickListener { sheet.dismiss() }
        sheetBinding.etNewChatSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                fetchForSheet(s?.toString()?.trim() ?: "")
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        fetchForSheet("")
        sheet.show()
    }

    private fun setupSearch() {
        binding.btnClearSearch.setOnClickListener {
            binding.etSearchUsers.setText("")
        }

        binding.etSearchUsers.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim() ?: ""
                binding.btnClearSearch.visibility = if (query.isNotEmpty()) View.VISIBLE else View.GONE
                performDynamicSearch(query)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun performDynamicSearch(query: String) {
        searchJob?.cancel()
        if (query.isEmpty()) {
            binding.tvEmptySearch.visibility = View.GONE
            adapter.setChats(cachedConversations)
            return
        }

        searchJob = lifecycleScope.launch(Dispatchers.IO) {
            delay(250) // Debounce 250ms

            // 1. Filter local cached chats by username or display name
            val localMatches = cachedConversations.filter {
                it.partnerUsername.contains(query, ignoreCase = true) ||
                        (it.partnerDisplayName?.contains(query, ignoreCase = true) == true)
            }.toMutableList()

            // 2. Query remote directory search for prefix / substring match across username and display_name (Task 5.1 & 5.2)
            try {
                val res = ApiClient.apiService.searchUsers("Bearer $authToken", query)
                if (res.isSuccessful && res.body() != null) {
                    val remoteUsers = res.body()!!
                    for (u in remoteUsers) {
                        if (localMatches.none { it.partnerId == u.id }) {
                            localMatches.add(
                                Conversation(
                                    partnerId = u.id,
                                    partnerUsername = u.username,
                                    partnerDisplayName = u.displayName ?: u.username,
                                    partnerAvatarUrl = u.avatarUrl,
                                    partnerBioStatus = u.bioStatus,
                                    lastMessage = null,
                                    unreadCount = 0,
                                    online = u.online
                                )
                            )
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }

            withContext(Dispatchers.Main) {
                adapter.setChats(localMatches)
                binding.tvEmptySearch.visibility = if (localMatches.isEmpty()) View.VISIBLE else View.GONE
            }
        }
    }

    private fun initSocketAndQueue() {
        if (authToken.isEmpty()) return
        MessageDispatchManager.initialize(authToken, context = applicationContext)
    }

    private fun loadChats() {
        if (authToken.isEmpty()) return

        if (cachedConversations.isEmpty()) {
            binding.layoutConnectionBanner.visibility = View.VISIBLE
            binding.tvConnectionStatus.text = "Connecting to server..."
            binding.tvConnectionStatus.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            binding.btnRetryConnection.visibility = View.GONE
        }

        lifecycleScope.launch(Dispatchers.IO) {
            var lastError: String? = null
            var unauthorized = false

            for (attempt in 1..3) {
                try {
                    val response = ApiClient.apiService.getChats("Bearer $authToken")
                    if (response.isSuccessful && response.body() != null) {
                        val chats = response.body()!!
                        cachedConversations.clear()
                        cachedConversations.addAll(chats)
                        withContext(Dispatchers.Main) {
                            binding.layoutConnectionBanner.visibility = View.GONE
                            if (binding.etSearchUsers.text.isNullOrEmpty()) {
                                adapter.setChats(chats)
                                binding.tvEmptySearch.visibility = if (chats.isEmpty()) View.VISIBLE else View.GONE
                            }
                        }
                        return@launch
                    } else {
                        if (response.code() == 401) {
                            unauthorized = true
                            lastError = "Session expired. Please sign in again."
                            break
                        }
                        val rawErr = response.errorBody()?.string()
                        lastError = NetworkErrorHelper.formatHttpError(response.code(), rawErr, "Could not load chats")
                        if (attempt < 3 && NetworkErrorHelper.isTransientColdStart(httpCode = response.code())) {
                            withContext(Dispatchers.Main) {
                                binding.layoutConnectionBanner.visibility = View.VISIBLE
                                binding.tvConnectionStatus.text = "Waking up server (attempt $attempt/3)..."
                                binding.btnRetryConnection.visibility = View.GONE
                            }
                            delay(2500L)
                            continue
                        }
                        break
                    }
                } catch (e: Exception) {
                    lastError = NetworkErrorHelper.formatException(e)
                    if (attempt < 3 && NetworkErrorHelper.isTransientColdStart(error = e)) {
                        withContext(Dispatchers.Main) {
                            binding.layoutConnectionBanner.visibility = View.VISIBLE
                            binding.tvConnectionStatus.text = "Waking up server (attempt $attempt/3)..."
                            binding.btnRetryConnection.visibility = View.GONE
                        }
                        delay(2500L)
                        continue
                    }
                    break
                }
            }

            withContext(Dispatchers.Main) {
                if (unauthorized) {
                    getSharedPreferences("horizon_prefs", Context.MODE_PRIVATE).edit().clear().apply()
                    android.widget.Toast.makeText(this@ChatListActivity, lastError, android.widget.Toast.LENGTH_LONG).show()
                    startActivity(Intent(this@ChatListActivity, AuthActivity::class.java))
                    finish()
                    return@withContext
                }
                binding.layoutConnectionBanner.visibility = View.VISIBLE
                binding.tvConnectionStatus.text = lastError ?: "Failed to load conversations."
                binding.tvConnectionStatus.setTextColor(ContextCompat.getColor(this@ChatListActivity, R.color.error_red))
                binding.btnRetryConnection.visibility = View.VISIBLE
            }
        }
    }

    // MessageEventListener Implementations
    override fun onNewMessage(message: ChatMessage) {
        runOnUiThread {
            loadChats()
        }
    }

    override fun onMessageStatusUpdated(messageId: Long, localClientId: String?, status: String) {
        runOnUiThread { loadChats() }
    }

    override fun onUserTyping(userId: Int, isTyping: Boolean) {
        runOnUiThread { adapter.setTyping(userId, isTyping) }
    }

    override fun onUserStatusChanged(userId: Int, status: String, lastSeen: String?) {
        runOnUiThread { adapter.setUserOnline(userId, status == "online") }
    }

    override fun onConversationRead(readerId: Int, partnerId: Int, readAt: String) {
        runOnUiThread { loadChats() }
    }

    override fun onMessageDeleted(messageId: Long, deletedForEveryone: Boolean, deletedByUsers: List<Int>) {
        runOnUiThread { loadChats() }
    }

    override fun onDestroy() {
        super.onDestroy()
        MessageDispatchManager.removeListener(this)
    }

    private fun showCallsTab() {
        binding.rvConversationList.visibility = View.GONE
        binding.rvCallLogs.visibility = View.VISIBLE
        val logs = com.chatapp.horizon.utils.CallLogHelper.getLogs(this)
        callLogsAdapter.theme = AppThemeHelper.getTheme(this)
        callLogsAdapter.submitList(logs)
        binding.tvEmptySearch.text = "No recent calls yet"
        binding.tvEmptySearch.visibility = if (logs.isEmpty()) View.VISIBLE else View.GONE
    }

    private class HomeCallLogsAdapter(
        private val onCallBack: (com.chatapp.horizon.utils.CallLogEntry, Boolean) -> Unit
    ) : RecyclerView.Adapter<HomeCallLogsAdapter.VH>() {

        private val items = mutableListOf<com.chatapp.horizon.utils.CallLogEntry>()
        var theme: com.chatapp.horizon.utils.PastelTheme? = null
        private val dateFmt = java.text.SimpleDateFormat("MMM d, hh:mm a", java.util.Locale.getDefault())

        fun submitList(list: List<com.chatapp.horizon.utils.CallLogEntry>) {
            items.clear()
            items.addAll(list)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val b = com.chatapp.horizon.databinding.ItemCallLogBinding.inflate(
                android.view.LayoutInflater.from(parent.context), parent, false
            )
            return VH(b)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: VH, position: Int) {
            holder.bind(items[position], theme, dateFmt, onCallBack)
        }

        class VH(private val b: com.chatapp.horizon.databinding.ItemCallLogBinding) : RecyclerView.ViewHolder(b.root) {
            fun bind(
                entry: com.chatapp.horizon.utils.CallLogEntry,
                theme: com.chatapp.horizon.utils.PastelTheme?,
                dateFmt: java.text.SimpleDateFormat,
                onCallBack: (com.chatapp.horizon.utils.CallLogEntry, Boolean) -> Unit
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
                    com.bumptech.glide.Glide.with(itemView.context).load(url).into(b.ivLogAvatar)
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
                val durLabel = if (entry.durationSec > 0) " • ${com.chatapp.horizon.utils.CallLogHelper.formatDuration(entry.durationSec)}" else ""
                val timeLabel = if (entry.timestampMs > 0) " • ${dateFmt.format(java.util.Date(entry.timestampMs))}" else ""
                b.tvLogDetails.text = "$dirLabel $kindLabel$durLabel$timeLabel"
                val isMissed = entry.direction == "MISSED" || entry.direction == "DECLINED"
                b.tvLogDetails.setTextColor(
                    if (isMissed) android.graphics.Color.parseColor("#F87171")
                    else (theme?.textMuted ?: android.graphics.Color.parseColor("#8E95A8"))
                )
                b.btnCallbackVoice.setOnClickListener { onCallBack(entry, false) }
                b.btnCallbackVideo.setOnClickListener { onCallBack(entry, true) }
            }
        }
    }
}
