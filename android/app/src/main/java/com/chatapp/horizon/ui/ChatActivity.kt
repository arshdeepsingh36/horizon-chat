package com.chatapp.horizon.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Dialog
import android.app.DownloadManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.drawable.ColorDrawable
import android.location.Location
import android.location.LocationManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.media.MediaPlayer
import android.media.MediaRecorder
import java.nio.ByteBuffer
import android.net.Uri
import android.os.*
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.view.*
import android.view.animation.OvershootInterpolator
import android.webkit.MimeTypeMap
import android.widget.*
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import com.chatapp.horizon.R
import com.chatapp.horizon.databinding.ActivityChatBinding
import com.chatapp.horizon.databinding.DialogAttachmentPickerBinding
import com.chatapp.horizon.databinding.DialogMessageContextMenuBinding
import com.chatapp.horizon.models.*
import com.chatapp.horizon.network.ApiClient
import com.chatapp.horizon.network.MessageDispatchManager
import com.chatapp.horizon.network.R2Uploader
import com.chatapp.horizon.utils.AppThemeHelper
import com.chatapp.horizon.utils.AvatarHelper
import com.chatapp.horizon.utils.HorizonNotificationManager
import com.chatapp.horizon.utils.TimeFormatHelper
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*

class ChatActivity : AppCompatActivity(), MessageDispatchManager.MessageEventListener {

    private lateinit var binding: ActivityChatBinding
    private lateinit var adapter: ChatAdapter

    private var currentUserId: Int = 1
    private var targetUserId: Int = 2
    private var targetUsername: String = "User"
    private var targetDisplayName: String = "User"
    private var targetAvatarUrl: String? = null
    private var targetBioStatus: String = ""
    private var targetLastSeen: String? = null
    private var isTargetOnline: Boolean = false
    private var authToken: String = ""
    private var serverUrl: String = ApiClient.BASE_URL.trimEnd('/')

    private var isLoadingOlder = false
    private var activeCallBannerHelper: com.chatapp.horizon.utils.ActiveCallBannerHelper? = null
    private var isViewOnceActive = false
    private val cachedMessageList = mutableListOf<ChatMessage>()
    private var activeQuotedMessage: ChatMessage? = null
    private var activeEditingMessage: ChatMessage? = null

    // Typing Debounce
    private val typingHandler = Handler(Looper.getMainLooper())
    private var isCurrentlyTyping = false
    private val stopTypingRunnable = Runnable { stopTyping() }

    // Audio Recording
    private var mediaRecorder: MediaRecorder? = null
    private var activeVoiceFile: File? = null
    private var voiceRecordingStartTime: Long = 0L
    private val recordingTimerHandler = Handler(Looper.getMainLooper())
    private var recordingTimerRunnable: Runnable? = null

    // Audio Preview
    private var previewMediaPlayer: MediaPlayer? = null
    private val previewProgressHandler = Handler(Looper.getMainLooper())
    private var previewProgressRunnable: Runnable? = null
    private var recordedAudioDurationMs: Long = 0L

    // Camera output URI
    private var cameraOutputUri: Uri? = null

    // Unified Media Picker (Photo + Video)
    private val mediaPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val uri = result.data?.data
        if (result.resultCode == RESULT_OK && uri != null) {
            val mime = contentResolver.getType(uri) ?: ""
            if (mime.startsWith("video")) {
                showMediaPreview(uri, "VIDEO")
            } else {
                showMediaPreview(uri, "IMAGE")
            }
        }
    }

    private val documentPickerLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        uri?.let { showMediaPreview(it, "DOCUMENT") }
    }

    private val takePhotoLauncher = registerForActivityResult(
        ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = cameraOutputUri
        if (success && uri != null) {
            showMediaPreview(uri, "IMAGE")
        }
    }

    private val captureVideoLauncher = registerForActivityResult(
        ActivityResultContracts.CaptureVideo()
    ) { success ->
        val uri = cameraOutputUri
        if (success && uri != null) {
            showMediaPreview(uri, "VIDEO")
        }
    }

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            openCameraChoiceDialog()
        } else {
            Toast.makeText(this, "Camera permission is required to capture photos and videos", Toast.LENGTH_SHORT).show()
        }
    }

    private val locationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            fetchAndSendRealLocation()
        } else {
            Toast.makeText(this, "Location permission is required to share current location", Toast.LENGTH_SHORT).show()
        }
    }

    private val audioPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) {
            Toast.makeText(this, "Microphone permission is required to record voice notes", Toast.LENGTH_SHORT).show()
        }
    }

    private val profileLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            val cleared = result.data?.getBooleanExtra("ACTION_CLEARED", false) ?: false
            if (cleared) {
                adapter.setMessages(emptyList())
                cachedMessageList.clear()
                updatePinnedBannerUI()
            }
            val searchTriggered = result.data?.getBooleanExtra("ACTION_SEARCH", false) ?: false
            if (searchTriggered) {
                binding.layoutInChatSearch.visibility = View.VISIBLE
                binding.etSearchInChat.requestFocus()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityChatBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val prefs = getSharedPreferences("horizon_prefs", Context.MODE_PRIVATE)
        authToken = intent.getStringExtra("AUTH_TOKEN") ?: prefs.getString("horizon_token", null) ?: prefs.getString("token", "") ?: ""
        currentUserId = intent.getIntExtra("CURRENT_USER_ID", prefs.getInt("userId", 1))
        targetUserId = intent.getIntExtra("TARGET_USER_ID", 2)
        targetUsername = intent.getStringExtra("TARGET_USERNAME") ?: "User"
        targetDisplayName = intent.getStringExtra("TARGET_DISPLAY_NAME") ?: targetUsername
        targetAvatarUrl = intent.getStringExtra("TARGET_AVATAR_URL")
        targetBioStatus = intent.getStringExtra("TARGET_BIO_STATUS") ?: ""

        setupUI()
        setupMessageDispatcher()
        refreshTargetUserProfile()
        loadInitialMessages()
    }

    override fun onResume() {
        super.onResume()
        applySavedChatWallpaper()
        MessageDispatchManager.initialize(authToken, context = applicationContext)
        MessageDispatchManager.setCurrentUser(currentUserId)
        MessageDispatchManager.setActivePartner(targetUserId)
        MessageDispatchManager.setIncomingCallLauncher { invite ->
            runOnUiThread { CallActivity.launchIncoming(this, invite) }
        }
        if (activeCallBannerHelper == null) {
            activeCallBannerHelper = com.chatapp.horizon.utils.ActiveCallBannerHelper(
                this,
                binding.bannerActiveCall,
                binding.tvActiveCallBanner
            )
        }
        activeCallBannerHelper?.start()
        if (authToken.isNotEmpty()) {
            MessageDispatchManager.emitBatchRead(targetUserId)
            silentSyncRecentMessages()
        }
    }

    private fun applySavedChatWallpaper() {
        val theme = AppThemeHelper.getTheme(this)
        AppThemeHelper.applyWindowBars(window, theme)
        AppThemeHelper.applyBackground(binding.root, theme)
        binding.btnSend.backgroundTintList = android.content.res.ColorStateList.valueOf(theme.accentBg)
        binding.btnSend.setColorFilter(theme.accentText)
        adapter.updatePastelTheme(theme)

        val prefs = getSharedPreferences("horizon_prefs", Context.MODE_PRIVATE)
        val type = prefs.getString("chat_wallpaper_type", "default") ?: "default"
        val value = prefs.getString("chat_wallpaper", "default") ?: "default"

        if (type == "image") {
            val file = File(value)
            if (file.exists()) {
                val bmp = BitmapFactory.decodeFile(file.absolutePath)
                if (bmp != null) {
                    val drawable = android.graphics.drawable.BitmapDrawable(resources, bmp).apply {
                        alpha = 70
                    }
                    binding.rvChatMessages.background = drawable
                    return
                }
            }
        } else if (type == "color" && value.startsWith("#")) {
            try {
                binding.rvChatMessages.setBackgroundColor(android.graphics.Color.parseColor(value))
                return
            } catch (_: Exception) {}
        }

        binding.rvChatMessages.background = null
    }

    private fun silentSyncRecentMessages() {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val latestId = cachedMessageList
                    .filter { it.status != "PENDING" && it.id > 0L && it.id < 1000000000000L }
                    .maxOfOrNull { it.id } ?: 0L
                if (latestId <= 0L) {
                    // Do not sync if initial load has not completed yet, avoiding duplication
                    return@launch
                }
                val res = ApiClient.apiService.syncMessages(
                    token = "Bearer $authToken",
                    targetUserId = targetUserId,
                    sinceId = latestId
                )
                if (res.isSuccessful && res.body() != null) {
                    val newBatch = res.body()!!
                    if (newBatch.isNotEmpty()) {
                        withContext(Dispatchers.Main) {
                            val existingIds = cachedMessageList.map { it.id }.toSet()
                            val unadded = newBatch.filter { it.id !in existingIds }
                            if (unadded.isNotEmpty()) {
                                cachedMessageList.addAll(unadded)
                                unadded.forEach { adapter.appendMessage(it) }
                                binding.rvChatMessages.scrollToPosition(adapter.itemCount - 1)
                            }
                        }
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    override fun onPause() {
        super.onPause()
        activeCallBannerHelper?.stop()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupUI() {
        binding.tvRecipientName.text = targetDisplayName.ifEmpty { "@$targetUsername" }
        binding.btnBack.setOnClickListener { finish() }

        renderToolbarAvatar()

        // Tapping recipient header, avatar, name, or info icon opens dedicated UserProfileActivity
        val openProfileListener = View.OnClickListener {
            val intent = Intent(this, UserProfileActivity::class.java).apply {
                putExtra("CURRENT_USER_ID", currentUserId)
                putExtra("TARGET_USER_ID", targetUserId)
                putExtra("TARGET_USERNAME", targetUsername)
                putExtra("TARGET_DISPLAY_NAME", targetDisplayName)
                putExtra("TARGET_AVATAR_URL", targetAvatarUrl)
                putExtra("TARGET_BIO_STATUS", targetBioStatus)
                putExtra("TARGET_LAST_SEEN", targetLastSeen)
                putExtra("TARGET_ONLINE", isTargetOnline)
                putExtra("AUTH_TOKEN", authToken)
            }
            profileLauncher.launch(intent)
        }
        binding.layoutToolbarProfileHeader.setOnClickListener(openProfileListener)
        binding.ivRecipientAvatar.setOnClickListener(openProfileListener)
        binding.tvRecipientAvatarInitials.setOnClickListener(openProfileListener)
        binding.tvRecipientName.setOnClickListener(openProfileListener)
        binding.tvPresence.setOnClickListener(openProfileListener)
        binding.btnChatMore.setOnClickListener { anchor ->
            val popup = PopupMenu(this, anchor)
            popup.menu.add(0, 1, 0, "View Contact")
            popup.menu.add(0, 2, 1, "Search in Chat")
            popup.menu.add(0, 3, 2, "Themes & Wallpaper")
            popup.setOnMenuItemClickListener { item ->
                when (item.itemId) {
                    1 -> openProfileListener.onClick(anchor)
                    2 -> {
                        if (binding.layoutInChatSearch.visibility == View.VISIBLE) {
                            binding.layoutInChatSearch.visibility = View.GONE
                            binding.etSearchInChat.setText("")
                            adapter.setMessages(cachedMessageList)
                        } else {
                            binding.layoutInChatSearch.visibility = View.VISIBLE
                            binding.etSearchInChat.requestFocus()
                        }
                    }
                    3 -> startActivity(Intent(this, ThemePickerActivity::class.java))
                }
                true
            }
            popup.show()
        }

        binding.btnVoiceCall.setOnClickListener {
            CallActivity.launchOutgoing(
                context = this,
                targetUserId = targetUserId,
                targetName = targetDisplayName,
                targetAvatar = targetAvatarUrl,
                isVideo = false
            )
        }

        binding.btnVideoCall.setOnClickListener {
            CallActivity.launchOutgoing(
                context = this,
                targetUserId = targetUserId,
                targetName = targetDisplayName,
                targetAvatar = targetAvatarUrl,
                isVideo = true
            )
        }

        // Quoted Reply cancel button
        binding.btnCancelReply.setOnClickListener {
            clearActiveReply()
        }

        // Pinned message banner close button
        binding.btnClosePinned.setOnClickListener {
            binding.layoutPinnedBanner.visibility = View.GONE
        }

        // Pinned message banner click -> scroll to pinned message
        binding.layoutPinnedBanner.setOnClickListener {
            val pinnedMsg = cachedMessageList.find { it.isPinned }
            if (pinnedMsg != null) {
                val index = cachedMessageList.indexOfFirst { it.id == pinnedMsg.id }
                if (index != -1) {
                    binding.rvChatMessages.smoothScrollToPosition(index)
                }
            }
        }

        // In-Chat Search Listener
        binding.etSearchInChat.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                val query = s?.toString()?.trim()?.lowercase() ?: ""
                if (query.isEmpty()) {
                    adapter.setMessages(cachedMessageList)
                } else {
                    val filtered = cachedMessageList.filter {
                        (it.messageText ?: "").lowercase().contains(query)
                    }
                    adapter.setMessages(filtered)
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })

        binding.btnCloseInChatSearch.setOnClickListener {
            binding.etSearchInChat.setText("")
            binding.layoutInChatSearch.visibility = View.GONE
            adapter.setMessages(cachedMessageList)
        }

        val layoutManager = LinearLayoutManager(this).apply {
            stackFromEnd = true
        }
        binding.rvChatMessages.layoutManager = layoutManager

        adapter = ChatAdapter(
            currentUserId = currentUserId,
            onMediaDownloadClicked = { /* Handled in adapter */ },
            onViewOnceClicked = { viewOnceMsg -> showViewOnceModal(viewOnceMsg) },
            onImageClicked = { imgMsg -> openPhotoViewer(imgMsg) },
            onDocumentClicked = { docMsg -> openDocumentFile(docMsg) },
            onVideoClicked = { videoMsg -> launchVideoPlayer(videoMsg) },
            onReplyQuoteClicked = { quotedId -> handleJumpToMessage(quotedId) },
            onMessageLongClicked = { msg, anchorView -> showReactionsAndContextMenu(msg, anchorView) },
            onMessageDoubleTapped = { msg ->
                if (msg.senderId == currentUserId && !msg.deletedForEveryone && msg.attachmentType == "NONE" && !msg.messageText.isNullOrEmpty()) {
                    setEditMessage(msg)
                }
            },
            onCallClicked = { callMsg ->
                val isVid = callMsg.messageText?.contains("video", ignoreCase = true) == true
                CallActivity.launchOutgoing(
                    context = this,
                    targetUserId = targetUserId,
                    targetName = targetDisplayName,
                    targetAvatar = targetAvatarUrl,
                    isVideo = isVid
                )
            }
        )
        binding.rvChatMessages.adapter = adapter

        // Keyboard GIF & Sticker support (Android IME Rich Content)
        androidx.core.view.ViewCompat.setOnReceiveContentListener(
            binding.etMessage,
            arrayOf("image/*", "image/gif", "image/webp", "image/png", "image/jpeg")
        ) { _, payload ->
            val split = payload.partition { item -> item.uri != null }
            val uriContent = split.first
            val remaining = split.second
            if (uriContent != null) {
                val clip = uriContent.clip
                for (i in 0 until clip.itemCount) {
                    val itemUri = clip.getItemAt(i).uri
                    if (itemUri != null) {
                        handlePickedRichContent(itemUri, contentResolver.getType(itemUri))
                    }
                }
            }
            remaining
        }

        // Reverse Cursor Pagination Scroll Listener
        binding.rvChatMessages.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                super.onScrolled(recyclerView, dx, dy)
                val firstVisible = layoutManager.findFirstVisibleItemPosition()
                val oldestId = adapter.getOldestMessageId()
                if (!isLoadingOlder && firstVisible <= 3 && oldestId != null) {
                    loadOlderMessages(oldestId)
                }
            }
        })

        // Send Text Message Button
        binding.btnSend.setOnClickListener {
            val text = binding.etMessage.text.toString().trim()
            if (text.isNotEmpty()) {
                stopTyping()
                val editingMsg = activeEditingMessage
                if (editingMsg != null) {
                    clearActiveReply()
                    val idx = cachedMessageList.indexOfFirst { it.id == editingMsg.id }
                    if (idx != -1) {
                        cachedMessageList[idx].messageText = text
                        cachedMessageList[idx].isEdited = true
                    }
                    adapter.updateMessageEdited(editingMsg.id, text, true)
                    MessageDispatchManager.emitEdit(editingMsg.id, text, targetUserId)
                    binding.etMessage.setText("")
                } else {
                    val replyId = activeQuotedMessage?.id
                    clearActiveReply()
                    sendMessage(
                        text = text,
                        attachmentType = "NONE",
                        attachmentUrl = null,
                        thumbnailBlur = null,
                        fileSizeBytes = 0,
                        isViewOnce = false,
                        replyToId = replyId
                    )
                    binding.etMessage.setText("")
                }
            }
        }

        // Attachment Sheet Button
        binding.btnAttachment.setOnClickListener {
            showAttachmentBottomSheet()
        }

        // Camera Button (Photo & Video)
        binding.btnCamera.setOnClickListener {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            } else {
                openCameraChoiceDialog()
            }
        }

        // Hold-to-Record Microphone Button
        binding.btnMic.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        audioPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                        true
                    } else {
                        triggerHapticFeedback()
                        startVoiceRecording()
                        true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    stopVoiceRecording()
                    true
                }
                else -> false
            }
        }

        // Text Change Listener (Typing indicator & Mic/Send Button Toggle)
        binding.etMessage.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                if (!s.isNullOrEmpty()) {
                    binding.btnMic.visibility = View.GONE
                    binding.btnSend.visibility = View.VISIBLE
                    startTyping()
                } else {
                    binding.btnMic.visibility = View.VISIBLE
                    binding.btnSend.visibility = View.GONE
                    stopTyping()
                }
            }
            override fun afterTextChanged(s: Editable?) {}
        })
    }

    private fun setupMessageDispatcher() {
        MessageDispatchManager.initialize(authToken, serverUrl)
        MessageDispatchManager.addListener(this)
    }

    private fun triggerHapticFeedback() {
        try {
            window?.decorView?.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        } catch (e: Exception) {
            // ignore
        }
    }

    // ==========================================
    // REPLIES & PINNED BANNER HELPERS
    // ==========================================
    private fun setReplyMessage(msg: ChatMessage) {
        activeEditingMessage = null
        activeQuotedMessage = msg
        binding.layoutReplyPreview.visibility = View.VISIBLE
        val authorName = if (msg.senderId == currentUserId) "You" else (targetDisplayName.ifEmpty { "@$targetUsername" })
        binding.tvReplyAuthor.text = "Replying to $authorName"
        binding.tvReplySnippet.text = when {
            msg.attachmentType == "IMAGE" -> "Photo"
            msg.attachmentType == "VIDEO" -> "Video"
            msg.attachmentType == "AUDIO" -> "Voice Note"
            msg.attachmentType == "DOCUMENT" -> "Document"
            msg.attachmentType == "LOCATION" -> "Location"
            else -> msg.messageText ?: "Quoted message"
        }
        binding.etMessage.requestFocus()
    }

    private fun handleJumpToMessage(quotedId: Long) {
        val index = cachedMessageList.indexOfFirst { it.id == quotedId }
        if (index != -1) {
            binding.rvChatMessages.smoothScrollToPosition(index)
            binding.rvChatMessages.postDelayed({
                val holder = binding.rvChatMessages.findViewHolderForAdapterPosition(index)
                holder?.itemView?.let { itemView ->
                    itemView.animate()
                        .alpha(0.3f)
                        .setDuration(300)
                        .withEndAction {
                            itemView.animate().alpha(1.0f).setDuration(400).start()
                        }.start()
                }
            }, 300)
        }
    }

    private fun setEditMessage(msg: ChatMessage) {
        activeQuotedMessage = null
        activeEditingMessage = msg
        binding.layoutReplyPreview.visibility = View.VISIBLE
        binding.tvReplyAuthor.text = "Editing message"
        binding.tvReplySnippet.text = msg.messageText ?: ""
        binding.etMessage.setText(msg.messageText ?: "")
        binding.etMessage.setSelection(binding.etMessage.text?.length ?: 0)
        binding.etMessage.requestFocus()
    }

    private fun clearActiveReply() {
        activeQuotedMessage = null
        activeEditingMessage = null
        binding.layoutReplyPreview.visibility = View.GONE
    }

    private fun updatePinnedBannerUI() {
        val pinnedMsg = cachedMessageList.find { it.isPinned }
        if (pinnedMsg != null) {
            binding.layoutPinnedBanner.visibility = View.VISIBLE
            binding.tvPinnedSnippet.text = when {
                pinnedMsg.attachmentType == "IMAGE" -> "Photo"
                pinnedMsg.attachmentType == "VIDEO" -> "Video"
                pinnedMsg.attachmentType == "AUDIO" -> "Voice Note"
                pinnedMsg.attachmentType == "DOCUMENT" -> "Document"
                pinnedMsg.attachmentType == "LOCATION" -> "Location"
                else -> pinnedMsg.messageText ?: "Pinned message"
            }
        } else {
            binding.layoutPinnedBanner.visibility = View.GONE
        }
    }

    // ==========================================
    // LONG PRESS REACTION & CONTEXT MENU (HOLD-TO-REACT)
    // ==========================================
    private fun applyOptimisticReaction(messageId: Long, emoji: String) {
        val idx = cachedMessageList.indexOfFirst { it.id == messageId }
        if (idx == -1) return
        val currentMap = cachedMessageList[idx].reactions
        val nextMap = mutableMapOf<String, List<Int>>()

        for ((k, users) in currentMap) {
            if (users.isNotEmpty()) {
                nextMap[k] = users.toList()
            }
        }

        val currentUsers = nextMap[emoji]?.toMutableList() ?: mutableListOf()
        if (currentUsers.contains(currentUserId)) {
            currentUsers.removeAll { it == currentUserId }
            if (currentUsers.isEmpty()) {
                nextMap.remove(emoji)
            } else {
                nextMap[emoji] = currentUsers
            }
        } else {
            currentUsers.add(currentUserId)
            nextMap[emoji] = currentUsers
        }

        cachedMessageList[idx].reactions = nextMap
        adapter.updateMessageReaction(messageId, nextMap)
    }

    private fun showCustomEmojiReactionDialog(msg: ChatMessage) {
        val density = resources.displayMetrics.density
        val pad = (16 * density).toInt()
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, (8 * density).toInt())
        }

        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, (12 * density).toInt())
        }
        val extraEmojis = listOf("🔥", "🎉", "💯", "😍", "🤔", "👏", "✨", "🥳")
        val input = EditText(this).apply {
            hint = "Type or pick any emoji"
            textSize = 20f
            gravity = Gravity.CENTER
            maxLines = 1
        }

        var dlg: AlertDialog? = null
        extraEmojis.forEach { em ->
            val tv = TextView(this).apply {
                text = em
                textSize = 22f
                setPadding((6 * density).toInt(), (4 * density).toInt(), (6 * density).toInt(), (4 * density).toInt())
                setOnClickListener {
                    triggerHapticFeedback()
                    applyOptimisticReaction(msg.id, em)
                    MessageDispatchManager.emitReaction(msg.id, em, targetUserId)
                    dlg?.dismiss()
                }
            }
            quickRow.addView(tv)
        }
        container.addView(quickRow)
        container.addView(input)

        dlg = AlertDialog.Builder(this)
            .setTitle("Custom Reaction")
            .setView(container)
            .setPositiveButton("React") { _, _ ->
                val raw = input.text?.toString()?.trim().orEmpty()
                if (raw.isNotEmpty()) {
                    val emoji = raw.take(8)
                    triggerHapticFeedback()
                    applyOptimisticReaction(msg.id, emoji)
                    MessageDispatchManager.emitReaction(msg.id, emoji, targetUserId)
                }
            }
            .setNegativeButton("Cancel", null)
            .create()
        dlg.show()
        input.requestFocus()
    }

    private fun handlePickedRichContent(uri: Uri, mimeType: String?) {
        val resolvedMime = mimeType?.lowercase() ?: ""
        if (resolvedMime.contains("gif") || resolvedMime.contains("webp")) {
            val replyId = activeQuotedMessage?.id
            clearActiveReply()
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    val rawBytes = contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (rawBytes != null && rawBytes.isNotEmpty()) {
                        val isGif = resolvedMime.contains("gif")
                        val bytes = if (isGif) {
                            com.chatapp.horizon.utils.RichMediaCompressor.compressGif(rawBytes)
                        } else {
                            com.chatapp.horizon.utils.RichMediaCompressor.compressSticker(rawBytes)
                        }
                        val ext = if (isGif) "gif" else "webp"
                        val fileName = "rich_${System.currentTimeMillis()}.$ext"
                        val uploadResult = R2Uploader.uploadBinary(
                            context = this@ChatActivity,
                            bytes = bytes,
                            uploadType = "chat_media",
                            recipientUsername = targetUsername,
                            mediaType = "image",
                            fileName = fileName,
                            contentType = if (isGif) "image/gif" else "image/webp",
                            isViewOnce = false,
                            explicitToken = authToken
                        )
                        withContext(Dispatchers.Main) {
                            sendMessage(
                                text = if (isGif) "GIF" else "Sticker",
                                attachmentType = "IMAGE",
                                attachmentUrl = uploadResult.publicUrl,
                                thumbnailBlur = null,
                                fileSizeBytes = bytes.size.toLong(),
                                isViewOnce = false,
                                replyToId = replyId
                            )
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@ChatActivity, "Failed to send ${if (resolvedMime.contains("gif")) "GIF" else "sticker"}", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        } else {
            handlePickedImage(uri, viewOnce = false, caption = "")
        }
    }

    private fun showReactionsAndContextMenu(msg: ChatMessage, anchorView: View? = null) {
        triggerHapticFeedback()

        val dialog = Dialog(this, android.R.style.Theme_Translucent_NoTitleBar)
        val menuBinding = DialogMessageContextMenuBinding.inflate(layoutInflater)

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#99000000"))
            setOnClickListener { dialog.dismiss() }
        }

        val density = resources.displayMetrics.density
        val horizontalMargin = (16 * density).toInt()
        val cardParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            leftMargin = horizontalMargin
            rightMargin = horizontalMargin
        }

        if (anchorView != null) {
            val loc = IntArray(2)
            anchorView.getLocationOnScreen(loc)
            val screenHeight = resources.displayMetrics.heightPixels
            val estimatedMenuHeight = (360 * density).toInt()
            val preferredTop = (loc[1] - (72 * density).toInt())
                .coerceIn((48 * density).toInt(), (screenHeight - estimatedMenuHeight).coerceAtLeast((48 * density).toInt()))
            cardParams.gravity = Gravity.TOP
            cardParams.topMargin = preferredTop
        } else {
            cardParams.gravity = Gravity.CENTER
        }

        menuBinding.root.setOnClickListener { /* Consume clicks inside menu card */ }
        overlay.addView(menuBinding.root, cardParams)
        dialog.setContentView(overlay)
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        }

        // Setup reactions strictly for 👍, ❤️, 😂, 😮, 😢, 🙏
        if (msg.deletedForEveryone) {
            menuBinding.layoutReactionsBar.visibility = View.GONE
        } else {
            menuBinding.layoutReactionsBar.visibility = View.VISIBLE
            val emojis = mapOf(
                menuBinding.btnReactionThumbsUp to "👍",
                menuBinding.btnReactionHeart to "❤️",
                menuBinding.btnReactionJoy to "😂",
                menuBinding.btnReactionSurprised to "😮",
                menuBinding.btnReactionCry to "😢",
                menuBinding.btnReactionPray to "🙏"
            )

            emojis.forEach { (view, emoji) ->
                val isReactedByMe = msg.reactions[emoji]?.contains(currentUserId) == true
                if (isReactedByMe) {
                    view.setBackgroundResource(R.drawable.bg_reaction_active)
                    view.scaleX = 1.15f
                    view.scaleY = 1.15f
                }

                view.setOnClickListener {
                    triggerHapticFeedback()
                    applyOptimisticReaction(msg.id, emoji)
                    MessageDispatchManager.emitReaction(msg.id, emoji, targetUserId)
                    dialog.dismiss()
                }
            }

            menuBinding.btnReactionCustom.setOnClickListener {
                dialog.dismiss()
                showCustomEmojiReactionDialog(msg)
            }

            // WhatsApp/Telegram-style pop-in animation for the reaction pill
            menuBinding.layoutReactionsBar.scaleX = 0.85f
            menuBinding.layoutReactionsBar.scaleY = 0.85f
            menuBinding.layoutReactionsBar.alpha = 0f
            menuBinding.layoutReactionsBar.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(180)
                .setInterpolator(OvershootInterpolator(1.4f))
                .start()
        }

        // 1. Reply / Quote
        menuBinding.btnActionReply.setOnClickListener {
            dialog.dismiss()
            setReplyMessage(msg)
        }

        // 1b. Edit Message (Sender only, non-deleted text messages)
        if (msg.senderId == currentUserId && !msg.deletedForEveryone && msg.attachmentType == "NONE" && !msg.messageText.isNullOrEmpty()) {
            menuBinding.btnActionEdit.visibility = View.VISIBLE
            menuBinding.btnActionEdit.setOnClickListener {
                dialog.dismiss()
                setEditMessage(msg)
            }
        } else {
            menuBinding.btnActionEdit.visibility = View.GONE
        }

        // 2. Copy Text
        if (!msg.messageText.isNullOrEmpty() && msg.attachmentType == "NONE" && !msg.deletedForEveryone) {
            menuBinding.btnActionCopy.visibility = View.VISIBLE
            menuBinding.btnActionCopy.setOnClickListener {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                val clip = ClipData.newPlainText("Horizon Message", msg.messageText)
                clipboard.setPrimaryClip(clip)
                Toast.makeText(this, "Message copied to clipboard", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        } else {
            menuBinding.btnActionCopy.visibility = View.GONE
        }

        // 3. Pin / Unpin
        menuBinding.tvPinActionLabel.text = if (msg.isPinned) "Unpin Message" else "Pin Message"
        menuBinding.btnActionPin.setOnClickListener {
            MessageDispatchManager.emitPin(msg.id, !msg.isPinned)
            dialog.dismiss()
        }

        // 4. Forward
        menuBinding.btnActionForward.setOnClickListener {
            dialog.dismiss()
            showForwardDialog(msg)
        }

        // 5. Save to Downloads
        if (msg.attachmentType in listOf("IMAGE", "VIDEO", "DOCUMENT", "AUDIO") && !msg.attachmentUrl.isNullOrEmpty()) {
            menuBinding.btnActionSave.visibility = View.VISIBLE
            menuBinding.btnActionSave.setOnClickListener {
                dialog.dismiss()
                saveMediaToDownloads(msg)
            }
        } else {
            menuBinding.btnActionSave.visibility = View.GONE
        }

        // 6. Delete
        menuBinding.btnActionDelete.setOnClickListener {
            dialog.dismiss()
            showDeleteDialog(msg)
        }

        dialog.show()
    }

    private fun showDeleteDialog(msg: ChatMessage) {
        val isMe = msg.senderId == currentUserId
        var canDeleteForEveryone = false
        if (isMe && !msg.deletedForEveryone) {
            try {
                val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val createdDate = sdf.parse(msg.createdAt) ?: Date()
                val now = System.currentTimeMillis()
                val sentWithin60m = (now - createdDate.time) <= 60 * 60 * 1000
                canDeleteForEveryone = sentWithin60m
            } catch (e: Exception) {
                canDeleteForEveryone = false
            }
        }

        val options = if (canDeleteForEveryone) {
            arrayOf("Delete for me", "Delete for everyone")
        } else {
            arrayOf("Delete for me")
        }

        AlertDialog.Builder(this)
            .setTitle("Delete message?")
            .setItems(options) { _, which ->
                if (which == 0) {
                    MessageDispatchManager.emitDelete(msg.id, recipientId = targetUserId, deleteForEveryone = false)
                } else {
                    MessageDispatchManager.emitDelete(msg.id, recipientId = targetUserId, deleteForEveryone = true)
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showForwardDialog(msg: ChatMessage) {
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val res = ApiClient.apiService.getChats("Bearer $authToken")
                if (res.isSuccessful && res.body() != null) {
                    val convs = res.body()!!
                    withContext(Dispatchers.Main) {
                        val names = convs.map { it.partnerDisplayName ?: it.partnerUsername }.toTypedArray()
                        if (names.isEmpty()) {
                            Toast.makeText(this@ChatActivity, "No other chats to forward to", Toast.LENGTH_SHORT).show()
                            return@withContext
                        }

                        AlertDialog.Builder(this@ChatActivity)
                            .setTitle("Forward message to...")
                            .setItems(names) { _, which ->
                                val target = convs[which]
                                MessageDispatchManager.enqueueMessage(
                                    currentUserId = currentUserId,
                                    recipientId = target.partnerId,
                                    text = msg.messageText ?: "",
                                    attachmentType = msg.attachmentType,
                                    attachmentUrl = msg.attachmentUrl,
                                    thumbnailBlur = msg.thumbnailBlur,
                                    fileSizeBytes = msg.fileSizeBytes,
                                    isViewOnce = false,
                                    replyToId = null
                                )
                                Toast.makeText(this@ChatActivity, "Forwarded to ${names[which]}", Toast.LENGTH_SHORT).show()
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    private fun saveMediaToDownloads(msg: ChatMessage) {
        val url = msg.attachmentUrl ?: return
        val ext = when (msg.attachmentType) {
            "IMAGE" -> "jpg"
            "VIDEO" -> "mp4"
            "AUDIO" -> "m4a"
            "DOCUMENT" -> "pdf"
            else -> "bin"
        }
        val fileName = if (!msg.messageText.isNullOrEmpty() && msg.attachmentType == "DOCUMENT") {
            msg.messageText!!
        } else {
            "Horizon_${msg.attachmentType.lowercase()}_${System.currentTimeMillis()}.$ext"
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                val targetFile = File(downloadsDir, fileName)

                if (url.startsWith("data:")) {
                    val cleanBase64 = if (url.contains("base64,")) url.substringAfter("base64,") else url
                    val bytes = Base64.decode(cleanBase64, Base64.DEFAULT)
                    FileOutputStream(targetFile).use { it.write(bytes) }
                } else if (url.startsWith("http")) {
                    val client = OkHttpClient()
                    val req = Request.Builder().url(url).build()
                    val resp = client.newCall(req).execute()
                    if (resp.isSuccessful && resp.body != null) {
                        FileOutputStream(targetFile).use { it.write(resp.body!!.bytes()) }
                    }
                } else {
                    val src = File(url)
                    if (src.exists()) {
                        src.copyTo(targetFile, overwrite = true)
                    }
                }

                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ChatActivity, "Saved to Downloads: $fileName", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ChatActivity, "Failed to save: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // ==========================================
    // VOICE NOTE IMPLEMENTATION
    // ==========================================
    private fun startVoiceRecording() {
        try {
            val audioDir = File(cacheDir, "voice_notes").apply { mkdirs() }
            activeVoiceFile = File(audioDir, "voice_${System.currentTimeMillis()}.m4a")

            mediaRecorder = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()).apply {
                setAudioSource(MediaRecorder.AudioSource.MIC)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                setAudioEncodingBitRate(64000)
                setAudioSamplingRate(44100)
                setOutputFile(activeVoiceFile!!.absolutePath)
                prepare()
                start()
            }

            voiceRecordingStartTime = System.currentTimeMillis()
            binding.layoutNormalInput.visibility = View.GONE
            binding.layoutRecordingBar.visibility = View.VISIBLE
            binding.tvRecordingTimer.text = "0:00"

            binding.ivRecordingDot.animate().alpha(0.2f).setDuration(400).withEndAction {
                binding.ivRecordingDot.animate().alpha(1.0f).setDuration(400).start()
            }.start()

            recordingTimerRunnable = object : Runnable {
                override fun run() {
                    val elapsedSec = ((System.currentTimeMillis() - voiceRecordingStartTime) / 1000).toInt()
                    binding.tvRecordingTimer.text = String.format("%d:%02d", elapsedSec / 60, elapsedSec % 60)
                    recordingTimerHandler.postDelayed(this, 1000)
                }
            }
            recordingTimerHandler.post(recordingTimerRunnable!!)
        } catch (e: Exception) {
            e.printStackTrace()
            Toast.makeText(this, "Failed to start recording: ${e.message}", Toast.LENGTH_SHORT).show()
            restoreNormalInputDock()
        }
    }

    private fun stopVoiceRecording() {
        recordingTimerRunnable?.let { recordingTimerHandler.removeCallbacks(it) }

        try {
            mediaRecorder?.stop()
            mediaRecorder?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            mediaRecorder = null
        }

        val elapsedMs = System.currentTimeMillis() - voiceRecordingStartTime
        if (elapsedMs < 1000 || activeVoiceFile == null || !activeVoiceFile!!.exists()) {
            activeVoiceFile?.delete()
            activeVoiceFile = null
            restoreNormalInputDock()
            Toast.makeText(this, "Hold microphone to record voice note", Toast.LENGTH_SHORT).show()
            return
        }

        recordedAudioDurationMs = elapsedMs
        val totalSec = (elapsedMs / 1000).toInt()
        val durationFormatted = String.format("%d:%02d", totalSec / 60, totalSec % 60)

        binding.layoutRecordingBar.visibility = View.GONE
        binding.layoutVoicePreviewBar.visibility = View.VISIBLE
        binding.tvVoicePreviewDuration.text = durationFormatted
        binding.pbVoicePreview.progress = 0

        setupVoicePreviewUI(activeVoiceFile!!, elapsedMs)
    }

    private fun setupVoicePreviewUI(file: File, durationMs: Long) {
        cleanVoicePreviewState()
        binding.btnPlayVoicePreview.setImageResource(R.drawable.ic_play_arrow)

        binding.btnPlayVoicePreview.setOnClickListener {
            if (previewMediaPlayer == null) {
                previewMediaPlayer = MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                    setOnCompletionListener {
                        binding.btnPlayVoicePreview.setImageResource(R.drawable.ic_play_arrow)
                        binding.pbVoicePreview.progress = 0
                        previewProgressRunnable?.let { r -> previewProgressHandler.removeCallbacks(r) }
                    }
                    start()
                }
                binding.btnPlayVoicePreview.setImageResource(R.drawable.ic_pause_circle)
                startPreviewProgressUpdater()
            } else if (previewMediaPlayer!!.isPlaying) {
                previewMediaPlayer!!.pause()
                binding.btnPlayVoicePreview.setImageResource(R.drawable.ic_play_arrow)
                previewProgressRunnable?.let { r -> previewProgressHandler.removeCallbacks(r) }
            } else {
                previewMediaPlayer!!.start()
                binding.btnPlayVoicePreview.setImageResource(R.drawable.ic_pause_circle)
                startPreviewProgressUpdater()
            }
        }

        binding.btnCancelVoice.setOnClickListener {
            cleanVoicePreviewState()
            file.delete()
            activeVoiceFile = null
            restoreNormalInputDock()
            Toast.makeText(this, "Voice note discarded", Toast.LENGTH_SHORT).show()
        }

        binding.btnSendVoice.setOnClickListener {
            cleanVoicePreviewState()
            restoreNormalInputDock()
            val replyId = activeQuotedMessage?.id
            clearActiveReply()
            uploadAndSendVoiceNote(file, durationMs, replyId)
        }
    }

    private fun startPreviewProgressUpdater() {
        previewProgressRunnable = object : Runnable {
            override fun run() {
                val mp = previewMediaPlayer
                if (mp != null && mp.isPlaying && mp.duration > 0) {
                    val progress = ((mp.currentPosition.toDouble() / mp.duration) * 100).toInt()
                    binding.pbVoicePreview.progress = progress
                    previewProgressHandler.postDelayed(this, 100)
                }
            }
        }
        previewProgressHandler.post(previewProgressRunnable!!)
    }

    private fun cleanVoicePreviewState() {
        previewProgressRunnable?.let { previewProgressHandler.removeCallbacks(it) }
        try {
            previewMediaPlayer?.stop()
            previewMediaPlayer?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            previewMediaPlayer = null
        }
    }

    private fun restoreNormalInputDock() {
        binding.layoutRecordingBar.visibility = View.GONE
        binding.layoutVoicePreviewBar.visibility = View.GONE
        binding.layoutNormalInput.visibility = View.VISIBLE
    }

    private fun uploadAndSendVoiceNote(file: File, durationMs: Long, replyId: Long?) {
        val totalSec = (durationMs / 1000).toInt()
        val durationText = String.format("%d:%02d", totalSec / 60, totalSec % 60)

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val bytes = file.readBytes()
                val fileName = "voice_${System.currentTimeMillis()}.m4a"

                val uploadResult = R2Uploader.uploadBinary(
                    context = this@ChatActivity,
                    bytes = bytes,
                    uploadType = "chat_media",
                    recipientUsername = targetUsername,
                    mediaType = "voice",
                    fileName = fileName,
                    contentType = "audio/mp4",
                    isViewOnce = isViewOnceActive,
                    explicitToken = authToken
                )
                val finalUrl = uploadResult.publicUrl

                val viewOnce = isViewOnceActive
                withContext(Dispatchers.Main) {
                    isViewOnceActive = false
                    updateViewOnceToggleUI()
                    val tempId = System.currentTimeMillis()
                    try {
                        val voiceDir = File(cacheDir, "voice_cache").apply { mkdirs() }
                        file.copyTo(File(voiceDir, "voice_${tempId}.m4a"), overwrite = true)
                    } catch (e: Exception) {
                        e.printStackTrace()
                    }
                    sendMessage(
                        text = durationText,
                        attachmentType = "AUDIO",
                        attachmentUrl = finalUrl,
                        thumbnailBlur = null,
                        fileSizeBytes = bytes.size.toLong(),
                        isViewOnce = viewOnce,
                        preassignedTempId = tempId,
                        replyToId = replyId
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ChatActivity, "Failed to upload voice note: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                file.delete()
                activeVoiceFile = null
            }
        }
    }

    private fun renderToolbarAvatar() {
        AvatarHelper.setupAvatar(
            imageView = binding.ivRecipientAvatar,
            initialsView = binding.tvRecipientAvatarInitials,
            avatarUrl = targetAvatarUrl,
            name = if (targetDisplayName.isNotEmpty()) targetDisplayName else targetUsername
        )
        updatePresenceUI(isTargetOnline, false)
    }

    private fun updatePresenceUI(isOnline: Boolean, isTyping: Boolean) {
        if (isTyping) {
            binding.tvPresence.text = "typing..."
            binding.tvPresence.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
            binding.viewOnlineDot.visibility = View.VISIBLE
        } else if (isOnline) {
            binding.tvPresence.text = "online"
            binding.tvPresence.setTextColor(ContextCompat.getColor(this, R.color.ticks_sent))
            binding.viewOnlineDot.visibility = View.VISIBLE
        } else {
            binding.tvPresence.text = TimeFormatHelper.formatLastSeen(targetLastSeen, isOnline)
            binding.tvPresence.setTextColor(ContextCompat.getColor(this, R.color.text_muted))
            binding.viewOnlineDot.visibility = View.GONE
        }
    }

    private fun refreshTargetUserProfile() {
        if (authToken.isEmpty()) return
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val res = ApiClient.apiService.lookupUser("Bearer $authToken", targetUsername)
                if (res.isSuccessful && res.body() != null) {
                    val user = res.body()!!
                    withContext(Dispatchers.Main) {
                        targetDisplayName = user.displayName ?: user.username
                        targetBioStatus = user.bioStatus ?: ""
                        targetAvatarUrl = user.avatarUrl
                        targetLastSeen = user.lastSeen
                        isTargetOnline = user.online
                        binding.tvRecipientName.text = targetDisplayName.ifEmpty { "@$targetUsername" }
                        renderToolbarAvatar()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    // ==========================================
    // CAMERA & MEDIA PICKERS
    // ==========================================
    private fun openCameraChoiceDialog() {
        val options = arrayOf("Take Photo", "Record Video")
        AlertDialog.Builder(this)
            .setTitle("Camera")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> launchNativeCameraPhoto()
                    1 -> launchNativeCameraVideo()
                }
            }
            .show()
    }

    private fun launchNativeCameraPhoto() {
        val cameraDir = File(cacheDir, "camera").apply { mkdirs() }
        val photoFile = File(cameraDir, "photo_${System.currentTimeMillis()}.jpg")
        cameraOutputUri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", photoFile)
        takePhotoLauncher.launch(cameraOutputUri)
    }

    private fun launchNativeCameraVideo() {
        val cameraDir = File(cacheDir, "camera").apply { mkdirs() }
        val videoFile = File(cameraDir, "video_${System.currentTimeMillis()}.mp4")
        cameraOutputUri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", videoFile)
        captureVideoLauncher.launch(cameraOutputUri)
    }

    private fun handleCapturedVideo(uri: Uri, viewOnce: Boolean = false, caption: String = "") {
        val replyId = activeQuotedMessage?.id
        clearActiveReply()

        lifecycleScope.launch(Dispatchers.IO) {
            var currentTempId = System.currentTimeMillis()
            try {
                var durationMs = 0L
                var thumbBase64: String? = null

                try {
                    val retriever = MediaMetadataRetriever()
                    retriever.setDataSource(this@ChatActivity, uri)
                    val durStr = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                    durationMs = durStr?.toLongOrNull() ?: 0L
                    val frameBitmap = retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (frameBitmap != null) {
                        val scaled = Bitmap.createScaledBitmap(frameBitmap, 320, 240, true)
                        val baos = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 70, baos)
                        thumbBase64 = "data:image/jpeg;base64," + Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                    }
                    retriever.release()
                } catch (metaErr: Exception) {
                    metaErr.printStackTrace()
                }

                val durSec = (durationMs / 1000).toInt()
                val durationText = String.format("%d:%02d", durSec / 60, durSec % 60)

                val inputStream = contentResolver.openInputStream(uri)
                val bytes = inputStream?.readBytes() ?: ByteArray(0)
                inputStream?.close()

                if (bytes.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@ChatActivity, "Could not read video file", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                if (bytes.size > 50 * 1024 * 1024) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@ChatActivity, "Video exceeds 50MB limit", Toast.LENGTH_SHORT).show()
                    }
                    return@launch
                }

                currentTempId = System.currentTimeMillis()
                val videoDir = File(cacheDir, "video_cache").apply { mkdirs() }
                val localCopy = File(videoDir, "vid_${currentTempId}.mp4")
                try {
                    localCopy.writeBytes(bytes)
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                val metaThumb = (thumbBase64 ?: "") + ";dur:" + durationText
                val fileName = "video_${currentTempId}.mp4"

                val uploadResult = R2Uploader.uploadBinary(
                    context = this@ChatActivity,
                    bytes = bytes,
                    uploadType = "chat_media",
                    recipientUsername = targetUsername,
                    mediaType = "video",
                    fileName = fileName,
                    contentType = "video/mp4",
                    isViewOnce = viewOnce,
                    explicitToken = authToken
                )
                val finalUrl = uploadResult.publicUrl

                withContext(Dispatchers.Main) {
                    sendMessage(
                        text = caption.ifEmpty { durationText },
                        attachmentType = "VIDEO",
                        attachmentUrl = finalUrl,
                        thumbnailBlur = metaThumb,
                        fileSizeBytes = bytes.size.toLong(),
                        isViewOnce = viewOnce,
                        preassignedTempId = currentTempId,
                        replyToId = replyId
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ChatActivity, "Failed to upload video: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showAttachmentBottomSheet() {
        val bottomSheet = BottomSheetDialog(this)
        val sheetBinding = DialogAttachmentPickerBinding.inflate(layoutInflater)
        bottomSheet.setContentView(sheetBinding.root)

        sheetBinding.btnOptionGallery.setOnClickListener {
            bottomSheet.dismiss()
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "*/*"
                putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("image/*", "video/*"))
            }
            mediaPickerLauncher.launch(intent)
        }

        sheetBinding.btnOptionDocument.setOnClickListener {
            bottomSheet.dismiss()
            documentPickerLauncher.launch("*/*")
        }

        sheetBinding.btnOptionCamera.setOnClickListener {
            bottomSheet.dismiss()
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            } else {
                openCameraChoiceDialog()
            }
        }

        sheetBinding.btnOptionLocation.setOnClickListener {
            bottomSheet.dismiss()
            sendLocation()
        }

        bottomSheet.show()
    }

    private fun showMediaPreview(uri: Uri, type: String) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val pBinding = com.chatapp.horizon.databinding.DialogMediaPreviewBinding.inflate(layoutInflater)
        dialog.setContentView(pBinding.root)

        var viewOnceSelected = false
        var activeBitmap: Bitmap? = null
        var originalBitmap: Bitmap? = null
        var videoDurationMs = 0L
        var trimStartMs = 0L
        var trimEndMs = 0L

        fun updatePreviewViewOnceUI() {
            if (viewOnceSelected) {
                pBinding.btnPreviewViewOnce.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#86EFAC"))
                pBinding.ivPreviewViewOnce.setColorFilter(android.graphics.Color.parseColor("#111111"))
                pBinding.tvPreviewViewOnce.setTextColor(android.graphics.Color.parseColor("#111111"))
            } else {
                pBinding.btnPreviewViewOnce.backgroundTintList = android.content.res.ColorStateList.valueOf(android.graphics.Color.parseColor("#27272A"))
                pBinding.ivPreviewViewOnce.setColorFilter(android.graphics.Color.WHITE)
                pBinding.tvPreviewViewOnce.setTextColor(android.graphics.Color.WHITE)
            }
        }

        pBinding.btnPreviewClose.setOnClickListener { dialog.dismiss() }
        pBinding.btnPreviewViewOnce.setOnClickListener {
            viewOnceSelected = !viewOnceSelected
            updatePreviewViewOnceUI()
        }

        when (type) {
            "IMAGE" -> {
                pBinding.ivPreviewImage.visibility = View.VISIBLE
                pBinding.btnPreviewCrop.visibility = View.VISIBLE
                pBinding.btnPreviewViewOnce.visibility = View.VISIBLE

                lifecycleScope.launch(Dispatchers.IO) {
                    try {
                        val stream = contentResolver.openInputStream(uri)
                        val decoded = BitmapFactory.decodeStream(stream)
                        stream?.close()
                        if (decoded != null) {
                            val maxDim = 1280
                            val ratio = Math.min(1.0, maxDim.toDouble() / Math.max(decoded.width, decoded.height))
                            val scaled = if (ratio < 1.0) {
                                Bitmap.createScaledBitmap(decoded, (decoded.width * ratio).toInt(), (decoded.height * ratio).toInt(), true)
                            } else decoded
                            originalBitmap = scaled
                            activeBitmap = scaled
                            withContext(Dispatchers.Main) {
                                pBinding.ivPreviewImage.setImageBitmap(activeBitmap)
                            }
                        }
                    } catch (_: Exception) {}
                }

                pBinding.btnPreviewCrop.setOnClickListener {
                    if (!pBinding.ivPreviewImage.isCropEnabled) {
                        pBinding.ivPreviewImage.isCropEnabled = true
                        pBinding.btnPreviewCrop.text = "Apply Crop"
                        pBinding.btnPreviewCrop.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#86EFAC"))
                        pBinding.btnPreviewCrop.setTextColor(Color.parseColor("#111111"))
                        pBinding.btnPreviewCropReset.visibility = View.VISIBLE
                    } else {
                        val cropped = pBinding.ivPreviewImage.getCroppedBitmap()
                        if (cropped != null) {
                            activeBitmap = cropped
                            pBinding.ivPreviewImage.setImageBitmap(cropped)
                        }
                        pBinding.ivPreviewImage.isCropEnabled = false
                        pBinding.btnPreviewCrop.text = "Crop"
                        pBinding.btnPreviewCrop.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#27272A"))
                        pBinding.btnPreviewCrop.setTextColor(Color.WHITE)
                    }
                }

                pBinding.btnPreviewCropReset.setOnClickListener {
                    val orig = originalBitmap ?: return@setOnClickListener
                    activeBitmap = orig
                    pBinding.ivPreviewImage.setImageBitmap(orig)
                    pBinding.ivPreviewImage.isCropEnabled = false
                    pBinding.btnPreviewCrop.text = "Crop"
                    pBinding.btnPreviewCrop.backgroundTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#27272A"))
                    pBinding.btnPreviewCrop.setTextColor(Color.WHITE)
                    pBinding.btnPreviewCropReset.visibility = View.GONE
                }
            }

            "VIDEO" -> {
                pBinding.layoutVideoPreview.visibility = View.VISIBLE
                pBinding.layoutVideoTrim.visibility = View.VISIBLE
                pBinding.btnPreviewViewOnce.visibility = View.VISIBLE
                pBinding.vvPreviewVideo.setVideoURI(uri)

                pBinding.vvPreviewVideo.setOnPreparedListener { mp ->
                    videoDurationMs = mp.duration.toLong().coerceAtLeast(1000L)
                    trimStartMs = 0L
                    trimEndMs = videoDurationMs
                    pBinding.tvTrimRange.text = "${formatDurationMs(trimStartMs)} - ${formatDurationMs(trimEndMs)}"
                    pBinding.timelineTrimmer.setVideo(this, uri, videoDurationMs)
                    pBinding.vvPreviewVideo.seekTo(100)
                }

                pBinding.btnPreviewVideoPlay.setOnClickListener {
                    if (pBinding.vvPreviewVideo.isPlaying) {
                        pBinding.vvPreviewVideo.pause()
                        pBinding.btnPreviewVideoPlay.visibility = View.VISIBLE
                    } else {
                        pBinding.vvPreviewVideo.seekTo(trimStartMs.toInt())
                        pBinding.vvPreviewVideo.start()
                        pBinding.btnPreviewVideoPlay.visibility = View.GONE
                    }
                }
                pBinding.vvPreviewVideo.setOnCompletionListener {
                    pBinding.btnPreviewVideoPlay.visibility = View.VISIBLE
                }

                pBinding.timelineTrimmer.onRangeChanged = { sMs, eMs, isStart ->
                    trimStartMs = sMs
                    trimEndMs = eMs
                    pBinding.tvTrimRange.text = "${formatDurationMs(trimStartMs)} - ${formatDurationMs(trimEndMs)}"
                    if (isStart) {
                        pBinding.vvPreviewVideo.seekTo(trimStartMs.toInt())
                    } else {
                        pBinding.vvPreviewVideo.seekTo(trimEndMs.toInt())
                    }
                }
            }

            "DOCUMENT" -> {
                pBinding.layoutDocPreview.visibility = View.VISIBLE
                var docName = "Document"
                var docSize = 0L
                try {
                    contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (cursor.moveToFirst()) {
                            if (nameIndex != -1) docName = cursor.getString(nameIndex) ?: docName
                            if (sizeIndex != -1) docSize = cursor.getLong(sizeIndex)
                        }
                    }
                } catch (_: Exception) {}
                pBinding.tvPreviewDocName.text = docName
                val mb = docSize / (1024.0 * 1024.0)
                pBinding.tvPreviewDocSize.text = if (mb >= 1.0) String.format("%.1f MB", mb) else "${(docSize / 1024).coerceAtLeast(1)} KB"
            }
        }

        pBinding.btnPreviewSend.setOnClickListener {
            val caption = pBinding.etPreviewCaption.text?.toString()?.trim().orEmpty()
            dialog.dismiss()
            when (type) {
                "IMAGE" -> {
                    val finalBmp = if (pBinding.ivPreviewImage.isCropEnabled) {
                        pBinding.ivPreviewImage.getCroppedBitmap() ?: activeBitmap
                    } else activeBitmap
                    handlePickedImage(uri, viewOnceSelected, caption, finalBmp)
                }
                "VIDEO" -> {
                    if (videoDurationMs > 0 && (trimStartMs > 0L || trimEndMs < videoDurationMs)) {
                        lifecycleScope.launch(Dispatchers.IO) {
                            val trimmedFile = trimVideoToFile(uri, trimStartMs, trimEndMs)
                            val sendUri = if (trimmedFile != null) Uri.fromFile(trimmedFile) else uri
                            withContext(Dispatchers.Main) {
                                handleCapturedVideo(sendUri, viewOnceSelected, caption)
                            }
                        }
                    } else {
                        handleCapturedVideo(uri, viewOnceSelected, caption)
                    }
                }
                "DOCUMENT" -> handlePickedDocument(uri)
            }
        }

        dialog.show()
    }

    private fun cropToAspectRatio(src: Bitmap, ratioW: Float, ratioH: Float): Bitmap {
        val targetRatio = ratioW / ratioH
        val srcRatio = src.width.toFloat() / src.height.toFloat()
        return if (srcRatio > targetRatio) {
            val newWidth = (src.height * targetRatio).toInt().coerceAtLeast(1)
            val xOffset = ((src.width - newWidth) / 2).coerceAtLeast(0)
            Bitmap.createBitmap(src, xOffset, 0, newWidth, src.height)
        } else {
            val newHeight = (src.width / targetRatio).toInt().coerceAtLeast(1)
            val yOffset = ((src.height - newHeight) / 2).coerceAtLeast(0)
            Bitmap.createBitmap(src, 0, yOffset, src.width, newHeight)
        }
    }

    private fun formatDurationMs(ms: Long): String {
        val totalSec = (ms / 1000L).toInt().coerceAtLeast(0)
        return String.format("%d:%02d", totalSec / 60, totalSec % 60)
    }

    private fun trimVideoToFile(sourceUri: Uri, startMs: Long, endMs: Long): File? {
        val outFile = File(cacheDir, "trimmed_${System.currentTimeMillis()}.mp4")
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(this, sourceUri, null)
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackIndexMap = mutableMapOf<Int, Int>()
            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("video/") || mime.startsWith("audio/")) {
                    extractor.selectTrack(i)
                    trackIndexMap[i] = muxer.addTrack(format)
                }
            }
            muxer.start()
            val buffer = ByteBuffer.allocate(1024 * 1024)
            val bufferInfo = android.media.MediaCodec.BufferInfo()
            extractor.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
            val endUs = endMs * 1000L
            while (true) {
                bufferInfo.offset = 0
                bufferInfo.size = extractor.readSampleData(buffer, 0)
                if (bufferInfo.size < 0) break
                val sampleTime = extractor.sampleTime
                if (sampleTime > endUs) break
                bufferInfo.presentationTimeUs = sampleTime
                bufferInfo.flags = extractor.sampleFlags
                val trackIdx = trackIndexMap[extractor.sampleTrackIndex]
                if (trackIdx != null) {
                    muxer.writeSampleData(trackIdx, buffer, bufferInfo)
                }
                extractor.advance()
            }
            outFile
        } catch (e: Exception) {
            e.printStackTrace()
            null
        } finally {
            try { muxer?.stop(); muxer?.release() } catch (_: Exception) {}
            try { extractor.release() } catch (_: Exception) {}
        }
    }

    private fun handlePickedImage(uri: Uri, viewOnce: Boolean = false, caption: String = "", preCroppedBitmap: Bitmap? = null) {
        val replyId = activeQuotedMessage?.id
        clearActiveReply()

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val originalBitmap = preCroppedBitmap ?: run {
                    val inputStream = contentResolver.openInputStream(uri)
                    val decoded = BitmapFactory.decodeStream(inputStream)
                    inputStream?.close()
                    decoded
                }

                if (originalBitmap != null) {
                    val maxDim = 1280
                    val width = originalBitmap.width
                    val height = originalBitmap.height
                    val ratio = Math.min(1.0, maxDim.toDouble() / Math.max(width, height))
                    val scaledBitmap = if (ratio < 1.0) {
                        Bitmap.createScaledBitmap(originalBitmap, (width * ratio).toInt(), (height * ratio).toInt(), true)
                    } else {
                        originalBitmap
                    }

                    val microThumb = Bitmap.createScaledBitmap(scaledBitmap, 20, 20, true)
                    val thumbStream = ByteArrayOutputStream()
                    microThumb.compress(Bitmap.CompressFormat.JPEG, 60, thumbStream)
                    val thumbBase64 = "data:image/jpeg;base64," + Base64.encodeToString(thumbStream.toByteArray(), Base64.NO_WRAP)

                    val fullStream = ByteArrayOutputStream()
                    scaledBitmap.compress(Bitmap.CompressFormat.JPEG, 75, fullStream)
                    val imageBytes = fullStream.toByteArray()
                    val fullSize = imageBytes.size.toLong()

                    val fileName = "photo_${System.currentTimeMillis()}.jpg"
                    val uploadResult = R2Uploader.uploadBinary(
                        context = this@ChatActivity,
                        bytes = imageBytes,
                        uploadType = "chat_media",
                        recipientUsername = targetUsername,
                        mediaType = "image",
                        fileName = fileName,
                        contentType = "image/jpeg",
                        isViewOnce = viewOnce,
                        explicitToken = authToken
                    )
                    val finalUrl = uploadResult.publicUrl

                    withContext(Dispatchers.Main) {
                        sendMessage(
                            text = caption.ifEmpty { if (viewOnce) "View Once Photo" else "Photo" },
                            attachmentType = "IMAGE",
                            attachmentUrl = finalUrl,
                            thumbnailBlur = thumbBase64,
                            fileSizeBytes = fullSize,
                            isViewOnce = viewOnce,
                            replyToId = replyId
                        )
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ChatActivity, "Failed to upload image: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun handlePickedDocument(uri: Uri) {
        val replyId = activeQuotedMessage?.id
        clearActiveReply()

        var docName = "Document.pdf"
        var docSize = 0L

        try {
            contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIndex != -1) docName = cursor.getString(nameIndex) ?: docName
                    if (sizeIndex != -1) docSize = cursor.getLong(sizeIndex)
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val inputStream = contentResolver.openInputStream(uri)
                val bytes = inputStream?.readBytes() ?: ByteArray(0)
                inputStream?.close()

                if (docSize == 0L) docSize = bytes.size.toLong()

                try {
                    val docsDir = File(cacheDir, "documents").apply { mkdirs() }
                    File(docsDir, docName).writeBytes(bytes)
                } catch (e: Exception) {
                    e.printStackTrace()
                }

                val docContentType = R2Uploader.resolveContentType(this@ChatActivity, uri, "application/pdf")
                val uploadResult = R2Uploader.uploadBinary(
                    context = this@ChatActivity,
                    bytes = bytes,
                    uploadType = "chat_media",
                    recipientUsername = targetUsername,
                    mediaType = "file",
                    fileName = docName,
                    contentType = docContentType,
                    isViewOnce = false,
                    explicitToken = authToken
                )
                val finalUrl = uploadResult.publicUrl

                withContext(Dispatchers.Main) {
                    sendMessage(
                        text = docName,
                        attachmentType = "DOCUMENT",
                        attachmentUrl = finalUrl,
                        thumbnailBlur = null,
                        fileSizeBytes = docSize,
                        isViewOnce = false,
                        replyToId = replyId
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ChatActivity, "Failed to upload document: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun sendLocation() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            locationPermissionLauncher.launch(Manifest.permission.ACCESS_FINE_LOCATION)
        } else {
            fetchAndSendRealLocation()
        }
    }

    private fun fetchAndSendRealLocation() {
        val replyId = activeQuotedMessage?.id
        clearActiveReply()

        try {
            val locationManager = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
            val location: Location? = try {
                locationManager?.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?: locationManager?.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)
            } catch (e: SecurityException) {
                null
            }

            val lat = location?.latitude ?: 30.7333
            val lng = location?.longitude ?: 76.7794

            val coordsText = String.format(Locale.US, "%.4f° N, %.4f° E", lat, lng)
            val mapUrl = "https://maps.google.com/?q=$lat,$lng"

            sendMessage(
                text = coordsText,
                attachmentType = "LOCATION",
                attachmentUrl = mapUrl,
                thumbnailBlur = null,
                fileSizeBytes = 0,
                isViewOnce = false,
                replyToId = replyId
            )
        } catch (e: Exception) {
            e.printStackTrace()
            sendMessage(
                text = "30.7333° N, 76.7794° E",
                attachmentType = "LOCATION",
                attachmentUrl = "https://maps.google.com/?q=30.7333,76.7794",
                thumbnailBlur = null,
                fileSizeBytes = 0,
                isViewOnce = false,
                replyToId = replyId
            )
        }
    }

    private fun updateViewOnceToggleUI() {
        if (isViewOnceActive) {
            binding.btnViewOnceToggle.setColorFilter(
                ContextCompat.getColor(this, R.color.accent_amber)
            )
            Toast.makeText(this, "View Once: ON for next media", Toast.LENGTH_SHORT).show()
        } else {
            binding.btnViewOnceToggle.setColorFilter(
                ContextCompat.getColor(this, R.color.text_muted)
            )
        }
    }

    private fun showViewOnceModal(msg: ChatMessage) {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dialog.window?.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )

        val frameLayout = FrameLayout(this).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.bg_base))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val imageView = ImageView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            scaleType = ImageView.ScaleType.FIT_CENTER
        }
        frameLayout.addView(imageView)

        val topBar = FrameLayout(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = 40
                leftMargin = 20
                rightMargin = 20
            }
        }

        val tvTitle = TextView(this).apply {
            text = "View Once Photo • Disappears on close"
            setTextColor(ContextCompat.getColor(context, R.color.accent_amber))
            textSize = 14f
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        }
        topBar.addView(tvTitle)

        val btnClose = TextView(this).apply {
            text = "✕ CLOSE"
            setTextColor(ContextCompat.getColor(context, R.color.text_primary))
            textSize = 14f
            setPadding(16, 12, 16, 12)
            setBackgroundColor(ContextCompat.getColor(context, R.color.surface_elevated))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
            setOnClickListener { dialog.dismiss() }
        }
        topBar.addView(btnClose)
        frameLayout.addView(topBar)

        dialog.setContentView(frameLayout)

        val imageUrl = msg.attachmentUrl
        if (!imageUrl.isNullOrEmpty()) {
            if (imageUrl.startsWith("data:image/")) {
                try {
                    val cleanBase64 = imageUrl.substringAfter("base64,")
                    val decodedBytes = Base64.decode(cleanBase64, Base64.DEFAULT)
                    val bitmap = BitmapFactory.decodeByteArray(decodedBytes, 0, decodedBytes.size)
                    imageView.setImageBitmap(bitmap)
                } catch (e: Exception) {
                    Glide.with(this).load(imageUrl).into(imageView)
                }
            } else {
                Glide.with(this).load(imageUrl).into(imageView)
            }
        }

        dialog.setOnDismissListener {
            adapter.markMessageViewed(msg.id)
            lifecycleScope.launch(Dispatchers.IO) {
                try {
                    ApiClient.apiService.markViewOnceOpened("Bearer $authToken", msg.id)
                } catch (e: Exception) {
                    e.printStackTrace()
                }
            }
            MessageDispatchManager.emitMediaViewed(msg.id, targetUserId)
            Toast.makeText(this, "Photo closed and permanently expired.", Toast.LENGTH_SHORT).show()
        }

        dialog.show()
    }

    private fun startTyping() {
        if (!isCurrentlyTyping) {
            isCurrentlyTyping = true
            MessageDispatchManager.emitTypingStart(targetUserId)
        }
        typingHandler.removeCallbacks(stopTypingRunnable)
        typingHandler.postDelayed(stopTypingRunnable, 2500)
    }

    private fun stopTyping() {
        if (isCurrentlyTyping) {
            isCurrentlyTyping = false
            typingHandler.removeCallbacks(stopTypingRunnable)
            MessageDispatchManager.emitTypingStop(targetUserId)
        }
    }

    private fun loadInitialMessages() {
        if (authToken.isEmpty()) return
        lifecycleScope.launch(Dispatchers.IO) {
            var lastError: String? = null
            for (attempt in 1..2) {
                try {
                    val response = ApiClient.apiService.getMessages(
                        token = "Bearer $authToken",
                        targetUserId = targetUserId,
                        limit = 100
                    )
                    if (response.isSuccessful && response.body() != null) {
                        val list = response.body()!!.sortedBy { it.id }
                        withContext(Dispatchers.Main) {
                            cachedMessageList.clear()
                            cachedMessageList.addAll(list)
                            adapter.setMessages(list)
                            if (adapter.itemCount > 0) {
                                binding.rvChatMessages.scrollToPosition(adapter.itemCount - 1)
                            }
                            updatePinnedBannerUI()
                            MessageDispatchManager.emitBatchRead(targetUserId)
                        }
                        return@launch
                    } else {
                        val rawErr = response.errorBody()?.string()
                        lastError = com.chatapp.horizon.utils.NetworkErrorHelper.formatHttpError(response.code(), rawErr, "Could not load messages")
                        if (attempt == 1 && com.chatapp.horizon.utils.NetworkErrorHelper.isTransientColdStart(httpCode = response.code())) {
                            kotlinx.coroutines.delay(2000L)
                            continue
                        }
                        break
                    }
                } catch (e: Exception) {
                    lastError = com.chatapp.horizon.utils.NetworkErrorHelper.formatException(e)
                    if (attempt == 1 && com.chatapp.horizon.utils.NetworkErrorHelper.isTransientColdStart(error = e)) {
                        kotlinx.coroutines.delay(2000L)
                        continue
                    }
                    break
                }
            }
            if (lastError != null && cachedMessageList.isEmpty()) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ChatActivity, lastError, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun loadOlderMessages(cursorId: Long) {
        if (authToken.isEmpty() || isLoadingOlder) return
        isLoadingOlder = true
        lifecycleScope.launch(Dispatchers.IO) {
            try {
                val response = ApiClient.apiService.getMessages(
                    token = "Bearer $authToken",
                    targetUserId = targetUserId,
                    cursor = cursorId,
                    limit = 100
                )
                if (response.isSuccessful && response.body() != null) {
                    val olderBatch = response.body()!!.sortedBy { it.id }
                    withContext(Dispatchers.Main) {
                        cachedMessageList.addAll(0, olderBatch)
                        adapter.prependMessages(olderBatch)
                        updatePinnedBannerUI()
                        isLoadingOlder = false
                    }
                } else {
                    withContext(Dispatchers.Main) {
                        isLoadingOlder = false
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    isLoadingOlder = false
                }
            }
        }
    }

    private fun sendMessage(
        text: String,
        attachmentType: String,
        attachmentUrl: String?,
        thumbnailBlur: String?,
        fileSizeBytes: Long,
        isViewOnce: Boolean,
        preassignedTempId: Long? = null,
        replyToId: Long? = null
    ) {
        val optimisticMsg = MessageDispatchManager.enqueueMessage(
            currentUserId = currentUserId,
            recipientId = targetUserId,
            text = text,
            attachmentType = attachmentType,
            attachmentUrl = attachmentUrl,
            thumbnailBlur = thumbnailBlur,
            fileSizeBytes = fileSizeBytes,
            isViewOnce = isViewOnce,
            replyToId = replyToId
        )
        cachedMessageList.add(optimisticMsg)
        adapter.appendMessage(optimisticMsg)
        binding.rvChatMessages.smoothScrollToPosition(adapter.itemCount - 1)
    }

    // ==========================================
    // MESSAGE DISPATCH MANAGER LISTENER CALLBACKS
    // ==========================================
    override fun onNewMessage(message: ChatMessage) {
        runOnUiThread {
            if (message.senderId == targetUserId || message.recipientId == targetUserId) {
                val existingIdx = cachedMessageList.indexOfFirst {
                    it.id == message.id || (message.localClientId != null && it.localClientId == message.localClientId)
                }
                if (existingIdx != -1) {
                    val oldTempId = cachedMessageList[existingIdx].id
                    cachedMessageList[existingIdx] = message
                    adapter.updateOptimisticMessage(oldTempId, message)
                } else {
                    cachedMessageList.add(message)
                    adapter.appendMessage(message)
                    binding.rvChatMessages.smoothScrollToPosition(adapter.itemCount - 1)
                }
                if (message.senderId == targetUserId) {
                    MessageDispatchManager.emitBatchRead(targetUserId)
                }
                updatePinnedBannerUI()
            }
        }
    }

    override fun onMessageStatusUpdated(messageId: Long, localClientId: String?, status: String) {
        runOnUiThread {
            val idx = cachedMessageList.indexOfFirst { it.id == messageId || (localClientId != null && it.localClientId == localClientId) }
            if (idx != -1) {
                cachedMessageList[idx].status = status
            }
            if (status == "READ") {
                adapter.markMessageRead(messageId)
            } else if (status == "DELIVERED") {
                adapter.markMessageDelivered(messageId)
            } else {
                adapter.updateMessageStatus(messageId, status)
            }
        }
    }

    override fun onMessageReactionUpdated(messageId: Long, reactions: Map<String, List<Int>>) {
        runOnUiThread {
            val idx = cachedMessageList.indexOfFirst { it.id == messageId }
            if (idx != -1) {
                cachedMessageList[idx].reactions = reactions
            }
            adapter.updateMessageReaction(messageId, reactions)
        }
    }

    override fun onMessageEdited(messageId: Long, newText: String, isEdited: Boolean) {
        runOnUiThread {
            val idx = cachedMessageList.indexOfFirst { it.id == messageId }
            if (idx != -1) {
                cachedMessageList[idx].messageText = newText
                cachedMessageList[idx].isEdited = isEdited
            }
            adapter.updateMessageEdited(messageId, newText, isEdited)
        }
    }

    override fun onMessagePinned(messageId: Long, isPinned: Boolean) {
        runOnUiThread {
            val idx = cachedMessageList.indexOfFirst { it.id == messageId }
            if (idx != -1) {
                cachedMessageList[idx].isPinned = isPinned
            }
            adapter.updateMessagePinned(messageId, isPinned)
            updatePinnedBannerUI()
        }
    }

    override fun onMessageDeleted(messageId: Long, deletedForEveryone: Boolean, deletedByUsers: List<Int>) {
        runOnUiThread {
            val idx = cachedMessageList.indexOfFirst { it.id == messageId }
            if (idx != -1) {
                if (deletedForEveryone) {
                    cachedMessageList[idx].deletedForEveryone = true
                    cachedMessageList[idx].messageText = "This message was deleted"
                    cachedMessageList[idx].attachmentType = "NONE"
                    cachedMessageList[idx].attachmentUrl = null
                    cachedMessageList[idx].thumbnailBlur = null
                } else if (deletedByUsers.contains(currentUserId)) {
                    cachedMessageList.removeAt(idx)
                }
            }
            adapter.updateMessageDeleted(messageId, deletedForEveryone, "This message was deleted")
            updatePinnedBannerUI()
        }
    }

    override fun onUserTyping(userId: Int, isTyping: Boolean) {
        runOnUiThread {
            if (userId == targetUserId) {
                updatePresenceUI(isTargetOnline, isTyping)
            }
        }
    }

    override fun onUserStatusChanged(userId: Int, status: String, lastSeen: String?) {
        runOnUiThread {
            if (userId == targetUserId) {
                isTargetOnline = status == "online"
                if (!lastSeen.isNullOrEmpty()) {
                    targetLastSeen = lastSeen
                }
                updatePresenceUI(isTargetOnline, false)
            }
        }
    }

    override fun onConversationRead(readerId: Int, partnerId: Int, readAt: String) {
        runOnUiThread {
            if (readerId == targetUserId && partnerId == currentUserId) {
                cachedMessageList.forEach { msg ->
                    if (msg.senderId == currentUserId) {
                        msg.status = "READ"
                        adapter.markMessageRead(msg.id)
                    }
                }
            }
        }
    }

    override fun onMediaViewed(messageId: Long) {
        runOnUiThread {
            val idx = cachedMessageList.indexOfFirst { it.id == messageId }
            if (idx != -1) {
                cachedMessageList[idx].isViewed = true
            }
            adapter.markMessageViewed(messageId)
        }
    }

    private fun openPhotoViewer(msg: ChatMessage) {
        val url = msg.attachmentUrl ?: return
        val sender = if (msg.senderId == currentUserId) "You" else targetUsername
        val intent = Intent(this, PhotoViewerActivity::class.java).apply {
            putExtra("PHOTO_URL", url)
            putExtra("PHOTO_TITLE", "Photo")
            putExtra("SENDER_NAME", sender)
            putExtra("TIMESTAMP", msg.createdAt)
            putExtra("CAPTION", msg.messageText)
        }
        startActivity(intent)
    }

    private fun launchVideoPlayer(msg: ChatMessage) {
        val url = msg.attachmentUrl ?: return
        val sender = if (msg.senderId == currentUserId) "You" else targetUsername
        val intent = Intent(this, VideoPlayerActivity::class.java).apply {
            putExtra("VIDEO_URL", url)
            putExtra("VIDEO_TITLE", "Video")
            putExtra("SENDER_NAME", sender)
            putExtra("TIMESTAMP", msg.createdAt)
        }
        startActivity(intent)
    }

    private fun openDocumentFile(docMsg: ChatMessage) {
        val url = docMsg.attachmentUrl
        val docName = if (!docMsg.messageText.isNullOrEmpty()) docMsg.messageText!! else "document_${docMsg.id}.pdf"
        val docsDir = File(cacheDir, "documents").apply { mkdirs() }
        val localFile = File(docsDir, docName)

        if (url.isNullOrEmpty()) {
            Toast.makeText(this, "Document not available", Toast.LENGTH_SHORT).show()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            try {
                if (!localFile.exists() || localFile.length() == 0L) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@ChatActivity, "Downloading $docName...", Toast.LENGTH_SHORT).show()
                    }

                    if (url.startsWith("data:")) {
                        val cleanBase64 = if (url.contains("base64,")) url.substringAfter("base64,") else url
                        val bytes = Base64.decode(cleanBase64, Base64.DEFAULT)
                        FileOutputStream(localFile).use { it.write(bytes) }
                    } else if (url.startsWith("http")) {
                        val client = OkHttpClient()
                        val request = Request.Builder().url(url).build()
                        val response = client.newCall(request).execute()
                        if (response.isSuccessful && response.body != null) {
                            FileOutputStream(localFile).use { it.write(response.body!!.bytes()) }
                        }
                    } else if (url.startsWith("file://") || url.startsWith("/")) {
                        val srcFile = File(url.removePrefix("file://"))
                        if (srcFile.exists()) {
                            srcFile.copyTo(localFile, overwrite = true)
                        }
                    } else {
                        localFile.writeText("Horizon Chat Document: $docName\nTimestamp: ${docMsg.createdAt}")
                    }
                }

                withContext(Dispatchers.Main) {
                    if (localFile.exists() && localFile.length() > 0) {
                        try {
                            val contentUri = FileProvider.getUriForFile(
                                this@ChatActivity,
                                "${applicationContext.packageName}.fileprovider",
                                localFile
                            )
                            val ext = MimeTypeMap.getFileExtensionFromUrl(localFile.name).ifEmpty { localFile.extension }
                            val mimeType = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase()) ?: "*/*"

                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(contentUri, mimeType)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                            }
                            startActivity(Intent.createChooser(intent, "Open $docName"))
                        } catch (e: Exception) {
                            Toast.makeText(this@ChatActivity, "Saved document: ${localFile.name}", Toast.LENGTH_LONG).show()
                        }
                    } else {
                        Toast.makeText(this@ChatActivity, "Failed to load document", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@ChatActivity, "Error opening document: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        MessageDispatchManager.removeListener(this)
        stopTyping()
        cleanVoicePreviewState()
        try {
            mediaRecorder?.release()
        } catch (e: Exception) {
            e.printStackTrace()
        }
        mediaRecorder = null
        recordingTimerRunnable?.let { recordingTimerHandler.removeCallbacks(it) }
        adapter.releaseMediaPlayer()
    }
}
