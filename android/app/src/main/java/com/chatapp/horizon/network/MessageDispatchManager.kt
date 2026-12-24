package com.chatapp.horizon.network

import com.chatapp.horizon.models.ChatMessage
import io.socket.client.IO
import io.socket.client.Socket
import kotlinx.coroutines.*
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.CopyOnWriteArrayList

object MessageDispatchManager {

    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val pendingQueue = CopyOnWriteArrayList<ChatMessage>()
    private val listeners = CopyOnWriteArrayList<MessageEventListener>()
    private val callListeners = CopyOnWriteArrayList<CallEventListener>()
    private var incomingCallLauncher: ((JSONObject) -> Unit)? = null
    @Volatile var isInActiveCall: Boolean = false
    @Volatile var isCallMinimized: Boolean = false
    @Volatile var activeCallPartnerName: String = ""
    @Volatile var activeCallIsVideo: Boolean = false
    @Volatile var activeCallConnectedAtMs: Long = 0L

    interface CallEventListener {
        fun onCallAccepted(data: JSONObject) {}
        fun onCallRejected(data: JSONObject) {}
        fun onCallOffer(data: JSONObject) {}
        fun onCallAnswer(data: JSONObject) {}
        fun onCallIceCandidate(data: JSONObject) {}
        fun onCallEnded(data: JSONObject) {}
        fun onCallBusy(data: JSONObject) {}
        fun onCallUnavailable(data: JSONObject) {}
        fun onCallVideoRequest(data: JSONObject) {}
        fun onCallVideoState(data: JSONObject) {}
    }

    fun addCallListener(listener: CallEventListener) {
        if (!callListeners.contains(listener)) callListeners.add(listener)
    }

    fun removeCallListener(listener: CallEventListener) {
        callListeners.remove(listener)
    }

    fun setIncomingCallLauncher(launcher: ((JSONObject) -> Unit)?) {
        incomingCallLauncher = launcher
    }

    fun emitCallEvent(event: String, payload: JSONObject) {
        globalSocket?.emit(event, payload)
    }

    private var globalSocket: Socket? = null
    private var appContext: android.content.Context? = null
    private var activeAuthToken: String = ""
    private var activeServerUrl: String = ApiClient.BASE_URL.trimEnd('/')
    private var currentUserId: Int = 0
    private var activePartnerId: Int = 0

    fun setCurrentUser(userId: Int) {
        currentUserId = userId
        if (userId > 0 && globalSocket?.connected() == true) {
            globalSocket?.emit("join_user", JSONObject().apply { put("userId", userId) })
            globalSocket?.emit("join", "user_$userId")
        }
    }

    fun setActivePartner(partnerId: Int) {
        activePartnerId = partnerId
        joinConversationRoom(partnerId)
    }

    private fun joinConversationRoom(partnerId: Int) {
        if (partnerId <= 0 || currentUserId <= 0) return
        val sock = globalSocket ?: return
        if (sock.connected()) {
            val convRoom = "chat_${Math.min(currentUserId, partnerId)}_${Math.max(currentUserId, partnerId)}"
            sock.emit("join_room", JSONObject().apply {
                put("partnerId", partnerId)
                put("roomId", convRoom)
            })
            sock.emit("join", convRoom)
        }
    }

    interface MessageEventListener {
        fun onNewMessage(message: ChatMessage) {}
        fun onMessageStatusUpdated(messageId: Long, localClientId: String?, status: String) {}
        fun onMessageReactionUpdated(messageId: Long, reactions: Map<String, List<Int>>) {}
        fun onMessageEdited(messageId: Long, newText: String, isEdited: Boolean) {}
        fun onMessagePinned(messageId: Long, isPinned: Boolean) {}
        fun onMessageDeleted(messageId: Long, deletedForEveryone: Boolean, deletedByUsers: List<Int>) {}
        fun onUserTyping(userId: Int, isTyping: Boolean) {}
        fun onUserStatusChanged(userId: Int, status: String, lastSeen: String?) {}
        fun onConversationRead(readerId: Int, partnerId: Int, readAt: String) {}
        fun onMediaViewed(messageId: Long) {}
    }

    fun addListener(listener: MessageEventListener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: MessageEventListener) {
        listeners.remove(listener)
    }

    fun initialize(
        authToken: String,
        serverUrl: String = ApiClient.BASE_URL.trimEnd('/'),
        context: android.content.Context? = null
    ) {
        if (context != null) appContext = context.applicationContext
        if (authToken.isEmpty()) return
        activeAuthToken = authToken
        activeServerUrl = serverUrl

        if (globalSocket != null && globalSocket!!.connected()) {
            return
        }

        try {
            val options = IO.Options().apply {
                auth = mapOf("token" to authToken)
                transports = arrayOf("websocket", "polling")
                reconnection = true
                reconnectionDelay = 1000
                reconnectionDelayMax = 5000
                reconnectionAttempts = Int.MAX_VALUE
            }

            globalSocket = IO.socket(serverUrl, options).apply {
                val handleRejoin = {
                    if (currentUserId > 0) {
                        emit("join_user", JSONObject().apply { put("userId", currentUserId) })
                        emit("join", "user_$currentUserId")
                    }
                    if (activePartnerId > 0) {
                        joinConversationRoom(activePartnerId)
                    }
                    scope.launch {
                        processPendingQueue()
                    }
                }

                on("connect") { handleRejoin() }
                on("reconnect") { handleRejoin() }

                on("new_message") { args ->
                    if (args.isNotEmpty()) {
                        val json = args[0] as? JSONObject ?: return@on
                        val msg = parseJsonMessage(json)
                        if (currentUserId > 0 && msg.recipientId == currentUserId) {
                            emit("mark_delivered", JSONObject().apply {
                                put("messageId", msg.id)
                                put("senderId", msg.senderId)
                            })
                            emit("message_delivered", JSONObject().apply {
                                put("messageId", msg.id)
                                put("senderId", msg.senderId)
                            })
                        }
                        listeners.forEach { it.onNewMessage(msg) }
                    }
                }

                val handleDelivered = { args: Array<Any> ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject
                        val mId = data?.optLong("messageId", -1L) ?: (data?.optLong("id", -1L) ?: -1L)
                        if (mId > 0) {
                            listeners.forEach { it.onMessageStatusUpdated(mId, null, "DELIVERED") }
                        }
                    }
                }
                on("message_delivered_ack", handleDelivered)
                on("message_delivered", handleDelivered)

                on("message_status_update") { args ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject
                        val mId = data?.optLong("messageId", -1L) ?: (data?.optLong("id", -1L) ?: -1L)
                        val status = data?.optString("status", "") ?: ""
                        if (mId > 0 && status.isNotEmpty()) {
                            listeners.forEach { it.onMessageStatusUpdated(mId, null, status) }
                        }
                    }
                }

                val handleRead = { args: Array<Any> ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject
                        val isAll = data?.optBoolean("all", false) ?: false
                        val mId = data?.optLong("messageId", -1L) ?: (data?.optLong("id", -1L) ?: -1L)
                        val readerId = data?.optInt("readBy", data.optInt("seenBy", 0)) ?: 0
                        if (isAll) {
                            listeners.forEach { it.onConversationRead(readerId, activePartnerId, "") }
                        } else if (mId > 0) {
                            listeners.forEach { it.onMessageStatusUpdated(mId, null, "READ") }
                        }
                    }
                }
                on("message_read_ack", handleRead)
                on("message_read", handleRead)
                on("message_seen_ack", handleRead)
                on("message_seen", handleRead)

                on("conversation_read") { args ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject
                        val readerId = data?.optInt("readerId", 0) ?: 0
                        val partnerId = data?.optInt("partnerId", 0) ?: 0
                        val readAt = data?.optString("readAt", "") ?: ""
                        listeners.forEach { it.onConversationRead(readerId, partnerId, readAt) }
                    }
                }

                val handleReactionEvent = { args: Array<Any> ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject
                        if (data != null) {
                            val mId = data.optLong("messageId", data.optLong("message_id", -1L))
                            val rxJson = data.optJSONObject("reactions")
                            val reactionsMap = mutableMapOf<String, List<Int>>()
                            rxJson?.keys()?.forEach { emoji ->
                                val arr = rxJson.optJSONArray(emoji)
                                val userIds = mutableListOf<Int>()
                                if (arr != null) {
                                    for (i in 0 until arr.length()) {
                                        userIds.add(arr.optInt(i))
                                    }
                                }
                                reactionsMap[emoji] = userIds
                            }
                            if (mId > 0) {
                                listeners.forEach { it.onMessageReactionUpdated(mId, reactionsMap) }
                            }
                        }
                    }
                }
                on("message_reaction", handleReactionEvent)
                on("message_reacted", handleReactionEvent)
                on("message_reaction_updated", handleReactionEvent)

                val handleDeleteEvent = { args: Array<Any> ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject
                        if (data != null) {
                            val mId = data.optLong("messageId", data.optLong("id", -1L))
                            val isExpired = data.optBoolean("expired", false)
                            val deletedForEveryone = data.optBoolean("deletedForEveryone", isExpired)
                            val deletedArr = data.optJSONArray("deletedByUsers")
                            val deletedUsers = mutableListOf<Int>()
                            if (deletedArr != null) {
                                for (i in 0 until deletedArr.length()) {
                                    deletedUsers.add(deletedArr.optInt(i))
                                }
                            }
                            if (mId > 0) {
                                listeners.forEach { it.onMessageDeleted(mId, deletedForEveryone, deletedUsers) }
                            }
                        }
                    }
                }
                on("message_deleted", handleDeleteEvent)
                on("message_expired", handleDeleteEvent)

                on("message_pinned") { args ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject ?: return@on
                        val mId = data.optLong("messageId")
                        val isPinned = data.optBoolean("isPinned", false)
                        listeners.forEach { it.onMessagePinned(mId, isPinned) }
                    }
                }

                on("message_edited") { args ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject ?: return@on
                        val mId = data.optLong("messageId", data.optLong("id", -1L))
                        val newText = data.optString("messageText", data.optString("text", ""))
                        val isEdited = data.optBoolean("isEdited", data.optBoolean("is_edited", true))
                        if (mId > 0 && newText.isNotEmpty()) {
                            listeners.forEach { it.onMessageEdited(mId, newText, isEdited) }
                        }
                    }
                }

                on("call_invite") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    android.util.Log.d("PChatCall", "call_invite received: $data")
                    if (isInActiveCall) {
                        val fromId = data.optInt("fromUserId", 0)
                        if (fromId > 0) {
                            emit("call_busy", JSONObject().apply { put("targetUserId", fromId) })
                        }
                    } else {
                        val launcher = incomingCallLauncher
                        if (launcher != null) {
                            launcher.invoke(data)
                        } else {
                            appContext?.let { ctx ->
                                com.chatapp.horizon.ui.CallActivity.launchIncoming(ctx, data)
                            }
                        }
                    }
                }
                on("call_accept") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    callListeners.forEach { it.onCallAccepted(data) }
                }
                on("call_reject") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    callListeners.forEach { it.onCallRejected(data) }
                }
                on("call_offer") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    callListeners.forEach { it.onCallOffer(data) }
                }
                on("call_answer") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    callListeners.forEach { it.onCallAnswer(data) }
                }
                on("call_ice") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    callListeners.forEach { it.onCallIceCandidate(data) }
                }
                on("call_end") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    callListeners.forEach { it.onCallEnded(data) }
                }
                on("call_busy") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    callListeners.forEach { it.onCallBusy(data) }
                }
                on("call_unavailable") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    callListeners.forEach { it.onCallUnavailable(data) }
                }
                on("call_video_request") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    callListeners.forEach { it.onCallVideoRequest(data) }
                }
                on("call_video_state") { args ->
                    val data = args.firstOrNull() as? JSONObject ?: return@on
                    callListeners.forEach { it.onCallVideoState(data) }
                }

                on("user_typing") { args ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject ?: return@on
                        val uId = data.optInt("userId", data.optInt("senderId", 0))
                        val isTyping = data.optBoolean("isTyping", false)
                        listeners.forEach { it.onUserTyping(uId, isTyping) }
                    }
                }

                on("user_status_changed") { args ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject ?: return@on
                        val uId = data.optInt("userId")
                        val status = data.optString("status")
                        val lastSeen = data.optString("lastSeen")
                        listeners.forEach { it.onUserStatusChanged(uId, status, lastSeen) }
                    }
                }

                on("media_viewed") { args ->
                    if (args.isNotEmpty()) {
                        val data = args[0] as? JSONObject ?: return@on
                        val mId = data.optLong("messageId", -1L)
                        if (mId > 0) {
                            listeners.forEach { it.onMediaViewed(mId) }
                        }
                    }
                }

                connect()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    fun enqueueMessage(
        currentUserId: Int,
        recipientId: Int,
        text: String,
        attachmentType: String,
        attachmentUrl: String?,
        thumbnailBlur: String?,
        fileSizeBytes: Long,
        isViewOnce: Boolean,
        replyToId: Long?
    ): ChatMessage {
        val tempId = System.currentTimeMillis()
        val clientUid = UUID.randomUUID().toString()

        val optimisticMsg = ChatMessage(
            id = tempId,
            senderId = currentUserId,
            recipientId = recipientId,
            messageText = text,
            attachmentType = attachmentType,
            attachmentUrl = attachmentUrl,
            thumbnailBlur = thumbnailBlur,
            fileSizeBytes = fileSizeBytes,
            status = "PENDING",
            isViewOnce = isViewOnce,
            isViewed = false,
            replyToId = replyToId,
            localClientId = clientUid,
            createdAt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date())
        )

        pendingQueue.add(optimisticMsg)

        scope.launch {
            processPendingQueue()
        }

        return optimisticMsg
    }

    private suspend fun processPendingQueue() {
        if (pendingQueue.isEmpty()) return
        val sock = globalSocket

        val iterator = pendingQueue.iterator()
        while (iterator.hasNext()) {
            val pending = iterator.next()
            val localId = pending.localClientId ?: continue

            val payload = JSONObject().apply {
                put("recipientId", pending.recipientId)
                put("text", pending.messageText ?: "")
                put("attachmentType", pending.attachmentType)
                if (pending.attachmentUrl != null) put("attachmentUrl", pending.attachmentUrl)
                if (pending.thumbnailBlur != null) put("thumbnailBlur", pending.thumbnailBlur)
                if (pending.fileSizeBytes > 0) put("fileSizeBytes", pending.fileSizeBytes)
                put("isViewOnce", pending.isViewOnce)
                if (pending.replyToId != null) put("replyToId", pending.replyToId)
                put("localClientId", localId)
                put("tempId", pending.id)
            }

            if (sock != null && sock.connected()) {
                sock.emit("send_message", payload, io.socket.client.Ack { args ->
                    if (args.isNotEmpty()) {
                        val res = args[0] as? JSONObject
                        val savedObj = res?.optJSONObject("message")
                        if (savedObj != null) {
                            val serverMsg = parseJsonMessage(savedObj).copy(localClientId = localId)
                            pendingQueue.remove(pending)
                            listeners.forEach {
                                it.onNewMessage(serverMsg)
                                it.onMessageStatusUpdated(serverMsg.id, localId, "SENT")
                            }
                        }
                    }
                })
            }
        }
    }

    fun emitReaction(messageId: Long, emoji: String, recipientId: Int = 0) {
        val payload = JSONObject().apply {
            put("messageId", messageId)
            put("message_id", messageId)
            put("emoji", emoji)
            put("reaction", emoji)
            if (recipientId > 0) {
                put("recipientId", recipientId)
                put("recipient_id", recipientId)
            }
        }
        globalSocket?.emit("message_reaction", payload)
    }

    fun emitDelete(messageId: Long, recipientId: Int = 0, deleteForEveryone: Boolean = false) {
        globalSocket?.emit("delete_message", JSONObject().apply {
            put("messageId", messageId)
            if (recipientId > 0) put("recipientId", recipientId)
            put("mode", if (deleteForEveryone) "everyone" else "me")
            put("deleteForEveryone", deleteForEveryone)
        })
    }

    fun emitPin(messageId: Long, isPinned: Boolean) {
        globalSocket?.emit("pin_message", JSONObject().apply {
            put("messageId", messageId)
            put("isPinned", isPinned)
        })
    }

    fun emitEdit(messageId: Long, newText: String, recipientId: Int = 0) {
        globalSocket?.emit("edit_message", JSONObject().apply {
            put("messageId", messageId)
            put("text", newText)
            put("messageText", newText)
            if (recipientId > 0) put("recipientId", recipientId)
        })
    }

    fun emitBatchRead(partnerId: Int) {
        globalSocket?.emit("mark_conversation_read", JSONObject().apply {
            put("partnerId", partnerId)
        })
        scope.launch {
            try {
                if (activeAuthToken.isNotEmpty()) {
                    ApiClient.apiService.batchMarkRead(
                        token = "Bearer $activeAuthToken",
                        request = mapOf("partnerId" to partnerId)
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun emitTypingStart(targetUserId: Int) {
        globalSocket?.emit("typing_start", JSONObject().apply {
            put("recipientId", targetUserId)
        })
    }

    fun emitTypingStop(targetUserId: Int) {
        globalSocket?.emit("typing_stop", JSONObject().apply {
            put("recipientId", targetUserId)
        })
    }

    fun emitMediaViewed(messageId: Long, recipientId: Int) {
        globalSocket?.emit("mark_media_viewed", JSONObject().apply {
            put("messageId", messageId)
            put("recipientId", recipientId)
        })
    }

    private fun parseJsonMessage(json: JSONObject): ChatMessage {
        val id = json.optLong("id")
        val senderId = json.optInt("sender_id", json.optInt("senderId"))
        val recipientId = json.optInt("recipient_id", json.optInt("recipientId"))
        val messageText = json.optString("message_text", json.optString("text", ""))
        val attachmentType = json.optString("attachment_type", json.optString("attachmentType", "NONE"))
        val attachmentUrl = if (json.has("attachment_url") && !json.isNull("attachment_url")) json.optString("attachment_url") else null
        val thumbnailBlur = if (json.has("thumbnail_blur") && !json.isNull("thumbnail_blur")) json.optString("thumbnail_blur") else null
        val fileSizeBytes = json.optLong("file_size_bytes", 0L)
        val status = json.optString("status", "SENT")
        val isViewOnce = json.optBoolean("is_view_once", false)
        val isViewed = json.optBoolean("is_viewed", false)
        val isPinned = json.optBoolean("is_pinned", false)
        val deletedForEveryone = json.optBoolean("deleted_for_everyone", false)
        val localClientId = if (json.has("localClientId") && !json.isNull("localClientId")) {
            json.optString("localClientId")
        } else if (json.has("local_client_id") && !json.isNull("local_client_id")) {
            json.optString("local_client_id")
        } else if (json.has("tempId") && !json.isNull("tempId")) {
            json.optString("tempId")
        } else {
            null
        }
        val replyToId = if (json.has("reply_to_id") && !json.isNull("reply_to_id")) json.optLong("reply_to_id") else (if (json.has("replyToId") && !json.isNull("replyToId")) json.optLong("replyToId") else null)
        val createdAt = json.optString("created_at", json.optString("createdAt", ""))
        val isEdited = json.optBoolean("isEdited", json.optBoolean("is_edited", false))

        val reactions = mutableMapOf<String, List<Int>>()
        val rxJson = json.optJSONObject("reactions")
        rxJson?.keys()?.forEach { emoji ->
            val arr = rxJson.optJSONArray(emoji)
            val userIds = mutableListOf<Int>()
            if (arr != null) {
                for (i in 0 until arr.length()) userIds.add(arr.optInt(i))
            }
            reactions[emoji] = userIds
        }

        return ChatMessage(
            id = id,
            senderId = senderId,
            recipientId = recipientId,
            messageText = messageText,
            attachmentType = attachmentType,
            attachmentUrl = attachmentUrl,
            thumbnailBlur = thumbnailBlur,
            fileSizeBytes = fileSizeBytes,
            status = status,
            isViewOnce = isViewOnce,
            isViewed = isViewed,
            replyToId = replyToId,
            reactions = reactions,
            isPinned = isPinned,
            isEdited = isEdited,
            deletedForEveryone = deletedForEveryone,
            localClientId = localClientId,
            createdAt = createdAt
        )
    }
}
