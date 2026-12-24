package com.chatapp.horizon.ui

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Rational
import android.view.View
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.bumptech.glide.Glide
import com.chatapp.horizon.R
import com.chatapp.horizon.databinding.ActivityCallBinding
import com.chatapp.horizon.network.ApiClient
import com.chatapp.horizon.network.MessageDispatchManager
import com.chatapp.horizon.utils.AppThemeHelper
import com.chatapp.horizon.utils.CallLogHelper
import org.json.JSONObject
import org.webrtc.*
import java.util.Locale

class CallActivity : AppCompatActivity(), MessageDispatchManager.CallEventListener {

    companion object {
        const val EXTRA_TARGET_USER_ID = "TARGET_USER_ID"
        const val EXTRA_TARGET_NAME = "TARGET_NAME"
        const val EXTRA_TARGET_AVATAR = "TARGET_AVATAR"
        const val EXTRA_IS_VIDEO = "IS_VIDEO"
        const val EXTRA_IS_INCOMING = "IS_INCOMING"
        private const val ONGOING_CALL_CHANNEL_ID = "pchat_ongoing_call"
        private const val ONGOING_CALL_NOTIF_ID = 4401

        fun launchOutgoing(
            context: Context,
            targetUserId: Int,
            targetName: String,
            targetAvatar: String?,
            isVideo: Boolean
        ) {
            val intent = Intent(context, CallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                putExtra(EXTRA_TARGET_USER_ID, targetUserId)
                putExtra(EXTRA_TARGET_NAME, targetName)
                putExtra(EXTRA_TARGET_AVATAR, targetAvatar)
                putExtra(EXTRA_IS_VIDEO, isVideo)
                putExtra(EXTRA_IS_INCOMING, false)
            }
            context.startActivity(intent)
        }

        fun launchIncoming(context: Context, invitePayload: JSONObject) {
            val fromId = invitePayload.optInt("fromUserId", 0)
            if (fromId <= 0) return
            val callerName = invitePayload.optString("callerName", "User")
            val callerAvatar = invitePayload.optString("callerAvatar", "")
            val isVideo = invitePayload.optBoolean("isVideo", false)
            val intent = Intent(context, CallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                putExtra(EXTRA_TARGET_USER_ID, fromId)
                putExtra(EXTRA_TARGET_NAME, callerName)
                putExtra(EXTRA_TARGET_AVATAR, callerAvatar)
                putExtra(EXTRA_IS_VIDEO, isVideo)
                putExtra(EXTRA_IS_INCOMING, true)
            }
            context.startActivity(intent)
        }
    }

    private lateinit var binding: ActivityCallBinding
    private var targetUserId: Int = 0
    private var targetName: String = "User"
    private var targetAvatar: String? = null
    private var isVideoCall: Boolean = false
    private var isIncoming: Boolean = false

    private var isMuted = false
    private var isSpeakerOn = false
    private var isVideoEnabled = false
    private var isRemoteVideoEnabled = false
    private var isCallConnected = false
    private var isSwappedViews = false
    private var isFrontCamera = true
    private var hasLoggedCall = false
    private var callOutcomeDirection: String? = null
    private var pendingCameraSwitchNotify = false

    private var eglBase: EglBase? = null
    private var factory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var localAudioTrack: AudioTrack? = null
    private var localVideoTrack: VideoTrack? = null
    private var remoteVideoTrack: VideoTrack? = null
    private var videoCapturer: CameraVideoCapturer? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null

    private val pendingRemoteIce = mutableListOf<IceCandidate>()
    private var isRemoteDescriptionSet = false

    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private lateinit var audioManager: AudioManager

    private val timerHandler = Handler(Looper.getMainLooper())
    private var callSeconds = 0
    private val timerRunnable = object : Runnable {
        override fun run() {
            callSeconds++
            val mins = callSeconds / 60
            val secs = callSeconds % 60
            binding.tvCallStatus.text = String.format(Locale.US, "%02d:%02d", mins, secs)
            timerHandler.postDelayed(this, 1000L)
        }
    }

    private val cameraSwitchPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            enableLocalVideoMidCall(sendRequestToPeer = pendingCameraSwitchNotify)
        } else {
            Toast.makeText(this, "Camera permission is required for video", Toast.LENGTH_SHORT).show()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val audioGranted = grants[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (!audioGranted) {
            Toast.makeText(this, "Microphone permission is required for calls", Toast.LENGTH_SHORT).show()
            endAndClose(notifyPeer = true, outcome = "MISSED")
            return@registerForActivityResult
        }
        startCallFlow()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCallBinding.inflate(layoutInflater)
        setContentView(binding.root)

        MessageDispatchManager.isInActiveCall = true
        MessageDispatchManager.addCallListener(this)

        targetUserId = intent.getIntExtra(EXTRA_TARGET_USER_ID, 0)
        targetName = intent.getStringExtra(EXTRA_TARGET_NAME) ?: "User"
        targetAvatar = intent.getStringExtra(EXTRA_TARGET_AVATAR)
        isVideoCall = intent.getBooleanExtra(EXTRA_IS_VIDEO, false)
        isIncoming = intent.getBooleanExtra(EXTRA_IS_INCOMING, false)
        isVideoEnabled = isVideoCall
        isRemoteVideoEnabled = isVideoCall
        isSpeakerOn = isVideoCall

        MessageDispatchManager.activeCallPartnerName = targetName
        MessageDispatchManager.activeCallIsVideo = isVideoCall
        MessageDispatchManager.isCallMinimized = false

        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        setupBackToBackgroundOrPip()
        setupUI()
        setupControls()

        if (isIncoming) {
            binding.layoutIncomingControls.visibility = View.VISIBLE
            binding.layoutActiveControls.visibility = View.GONE
            binding.tvCallStatus.text = if (isVideoCall) "Incoming video call..." else "Incoming voice call..."
            startRingtone()
        } else {
            binding.layoutIncomingControls.visibility = View.GONE
            binding.layoutActiveControls.visibility = View.VISIBLE
            binding.tvCallStatus.text = if (isVideoCall) "Video calling..." else "Calling..."
            checkPermissionsAndStart()
        }
    }

    private fun setupBackToBackgroundOrPip() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                minimizeOrEnterPip()
            }
        })
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isVideoCall && isCallConnected && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            enterCallPipMode()
        }
    }

    private fun minimizeOrEnterPip() {
        MessageDispatchManager.isCallMinimized = true
        if (isVideoCall && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)
        ) {
            enterCallPipMode()
        } else {
            showOngoingCallNotification()
            moveTaskToBack(true)
        }
    }

    private fun enterCallPipMode() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val params = PictureInPictureParams.Builder()
                    .setAspectRatio(Rational(9, 16))
                    .build()
                enterPictureInPictureMode(params)
            } catch (_: Exception) {
                showOngoingCallNotification()
                moveTaskToBack(true)
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        val uiVis = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        binding.layoutCallHeader.visibility = uiVis
        binding.btnMinimizeCall.visibility = uiVis
        binding.layoutActiveControls.visibility = uiVis
        if (isInPictureInPictureMode) {
            binding.cardLocalVideo.visibility = View.GONE
            binding.layoutIncomingControls.visibility = View.GONE
        } else {
            binding.cardLocalVideo.visibility = if (isVideoEnabled) View.VISIBLE else View.GONE
        }
    }

    private fun showOngoingCallNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val ch = NotificationChannel(
                    ONGOING_CALL_CHANNEL_ID,
                    "Ongoing Calls",
                    NotificationManager.IMPORTANCE_LOW
                )
                nm.createNotificationChannel(ch)
            }
            val returnIntent = Intent(this, CallActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
            }
            val pi = PendingIntent.getActivity(
                this,
                0,
                returnIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val notif = NotificationCompat.Builder(this, ONGOING_CALL_CHANNEL_ID)
                .setSmallIcon(if (isVideoCall) R.drawable.ic_video_call else R.drawable.ic_call)
                .setContentTitle(targetName)
                .setContentText("Ongoing ${if (isVideoCall) "video" else "voice"} call • Tap to return")
                .setOngoing(true)
                .setContentIntent(pi)
                .build()
            nm.notify(ONGOING_CALL_NOTIF_ID, notif)
        } catch (_: Exception) {}
    }

    private fun cancelOngoingCallNotification() {
        try {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(ONGOING_CALL_NOTIF_ID)
        } catch (_: Exception) {}
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        MessageDispatchManager.isCallMinimized = false
        cancelOngoingCallNotification()
    }

    override fun onResume() {
        super.onResume()
        MessageDispatchManager.isCallMinimized = false
        cancelOngoingCallNotification()
    }

    private fun setupUI() {
        val theme = AppThemeHelper.getTheme(this)
        val density = resources.displayMetrics.density
        binding.rootCall.background = AppThemeHelper.makeCanvasDrawable(theme)
        binding.layoutActiveControls.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (theme.isDark) "#7318181B" else "#88FFFFFF"))
            cornerRadius = 999f
            setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#33FFFFFF"))
        }
        binding.layoutIncomingControls.background = GradientDrawable().apply {
            setColor(Color.parseColor(if (theme.isDark) "#7318181B" else "#88FFFFFF"))
            cornerRadius = 28f * density
            setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#33FFFFFF"))
        }

        binding.tvCallPartnerName.text = targetName
        binding.tvCallAvatarInitials.text = targetName.take(1).uppercase()
        if (!targetAvatar.isNullOrEmpty()) {
            val fullUrl = if (targetAvatar!!.startsWith("http")) targetAvatar!! else "${ApiClient.BASE_URL.trimEnd('/')}/${targetAvatar!!.trimStart('/')}"
            binding.ivCallAvatar.visibility = View.VISIBLE
            binding.tvCallAvatarInitials.visibility = View.GONE
            Glide.with(this).load(fullUrl).into(binding.ivCallAvatar)
        }
        binding.btnSwitchCamera.visibility = if (isVideoCall) View.VISIBLE else View.GONE
        updateSpeakerUI()
        updateVideoButtonUI()
    }

    private fun setupControls() {
        binding.btnMinimizeCall.setOnClickListener {
            minimizeOrEnterPip()
        }

        setupDraggablePipCard()

        binding.btnAcceptCall.setOnClickListener {
            stopRingtone()
            binding.layoutIncomingControls.visibility = View.GONE
            binding.layoutActiveControls.visibility = View.VISIBLE
            binding.tvCallStatus.text = "Connecting..."
            checkPermissionsAndStart()
        }

        binding.btnDeclineCall.setOnClickListener {
            stopRingtone()
            MessageDispatchManager.emitCallEvent("call_reject", JSONObject().apply {
                put("targetUserId", targetUserId)
            })
            endAndClose(notifyPeer = false, outcome = "DECLINED")
        }

        binding.btnEndCall.setOnClickListener {
            val outcome = when {
                isCallConnected -> if (isIncoming) "INCOMING" else "OUTGOING"
                isIncoming -> "MISSED"
                else -> "MISSED"
            }
            endAndClose(notifyPeer = true, outcome = outcome)
        }

        binding.btnToggleMute.setOnClickListener {
            isMuted = !isMuted
            localAudioTrack?.setEnabled(!isMuted)
            binding.btnToggleMute.setImageResource(if (isMuted) R.drawable.ic_mic_off else R.drawable.ic_mic)
            binding.btnToggleMute.backgroundTintList = android.content.res.ColorStateList.valueOf(
                Color.parseColor(if (isMuted) "#FCA5A5" else "#27272A")
            )
            binding.btnToggleMute.setColorFilter(
                Color.parseColor(if (isMuted) "#111111" else "#FFFFFF")
            )
        }

        binding.btnToggleSpeaker.setOnClickListener {
            isSpeakerOn = !isSpeakerOn
            applyAudioRouting()
            updateSpeakerUI()
        }

        binding.btnSwitchCamera.setOnClickListener {
            isFrontCamera = !isFrontCamera
            updateMirrorStates()
            videoCapturer?.switchCamera(null)
        }

        binding.btnToggleVideo.setOnClickListener {
            toggleLocalVideoMidCall()
        }
    }

    private fun toggleLocalVideoMidCall() {
        if (isVideoEnabled) {
            isVideoEnabled = false
            localVideoTrack?.setEnabled(false)
            MessageDispatchManager.emitCallEvent("call_video_state", JSONObject().apply {
                put("targetUserId", targetUserId)
                put("videoEnabled", false)
            })
            refreshCallVideoLayout()
        } else {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                pendingCameraSwitchNotify = !isRemoteVideoEnabled
                cameraSwitchPermissionLauncher.launch(Manifest.permission.CAMERA)
            } else {
                enableLocalVideoMidCall(sendRequestToPeer = !isRemoteVideoEnabled)
            }
        }
    }

    private fun enableLocalVideoMidCall(sendRequestToPeer: Boolean) {
        initWebRtc()
        if (localVideoTrack == null) {
            val enumerator = Camera2Enumerator(this)
            val camName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
                ?: enumerator.deviceNames.firstOrNull()
            if (camName != null && factory != null && eglBase != null) {
                videoCapturer = enumerator.createCapturer(camName, null)
                surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", eglBase!!.eglBaseContext)
                val videoSource = factory!!.createVideoSource(videoCapturer!!.isScreencast)
                videoCapturer!!.initialize(surfaceTextureHelper, applicationContext, videoSource.capturerObserver)
                videoCapturer!!.startCapture(480, 360, 15)

                localVideoTrack = factory!!.createVideoTrack("ARDAMSv0", videoSource)
                localVideoTrack?.let { track ->
                    val sender = peerConnection?.addTrack(track, listOf("ARDAMS"))
                    capSenderBitrate(sender, 380_000)
                }
                if (isCallConnected) {
                    createAndSendOffer()
                }
            }
        } else {
            localVideoTrack?.setEnabled(true)
        }

        isVideoEnabled = true
        isVideoCall = true
        MessageDispatchManager.activeCallIsVideo = true
        MessageDispatchManager.emitCallEvent("call_video_state", JSONObject().apply {
            put("targetUserId", targetUserId)
            put("videoEnabled", true)
        })
        if (sendRequestToPeer && isCallConnected) {
            val prefs = getSharedPreferences("horizon_prefs", Context.MODE_PRIVATE)
            val myName = prefs.getString("username", "User") ?: "User"
            MessageDispatchManager.emitCallEvent("call_video_request", JSONObject().apply {
                put("targetUserId", targetUserId)
                put("callerName", myName)
            })
        }
        refreshCallVideoLayout()
    }

    private fun refreshCallVideoLayout() {
        val anyVideo = isVideoEnabled || isRemoteVideoEnabled
        isVideoCall = anyVideo
        MessageDispatchManager.activeCallIsVideo = anyVideo

        localVideoTrack?.removeSink(binding.localVideoView)
        localVideoTrack?.removeSink(binding.remoteVideoView)
        remoteVideoTrack?.removeSink(binding.remoteVideoView)
        remoteVideoTrack?.removeSink(binding.localVideoView)

        if (!anyVideo) {
            isSwappedViews = false
            binding.remoteVideoView.visibility = View.GONE
            binding.cardLocalVideo.visibility = View.GONE
            binding.layoutVoiceAvatar.visibility = View.VISIBLE
            binding.btnSwitchCamera.visibility = View.GONE
        } else {
            if (isSwappedViews) {
                if (isVideoEnabled && localVideoTrack != null) {
                    binding.remoteVideoView.visibility = View.VISIBLE
                    binding.layoutVoiceAvatar.visibility = View.GONE
                    localVideoTrack?.addSink(binding.remoteVideoView)
                } else {
                    binding.remoteVideoView.visibility = View.GONE
                    binding.layoutVoiceAvatar.visibility = View.VISIBLE
                }
                if (isRemoteVideoEnabled && remoteVideoTrack != null) {
                    binding.cardLocalVideo.visibility = View.VISIBLE
                    remoteVideoTrack?.addSink(binding.localVideoView)
                } else {
                    binding.cardLocalVideo.visibility = View.GONE
                }
            } else {
                if (isRemoteVideoEnabled && remoteVideoTrack != null) {
                    binding.remoteVideoView.visibility = View.VISIBLE
                    binding.layoutVoiceAvatar.visibility = View.GONE
                    remoteVideoTrack?.addSink(binding.remoteVideoView)
                } else {
                    binding.remoteVideoView.visibility = View.GONE
                    binding.layoutVoiceAvatar.visibility = View.VISIBLE
                }
                if (isVideoEnabled && localVideoTrack != null) {
                    binding.cardLocalVideo.visibility = View.VISIBLE
                    localVideoTrack?.addSink(binding.localVideoView)
                } else {
                    binding.cardLocalVideo.visibility = View.GONE
                }
            }
            binding.btnSwitchCamera.visibility = if (isVideoEnabled) View.VISIBLE else View.GONE
        }
        updateMirrorStates()
        updateVideoButtonUI()
    }

    private fun setupDraggablePipCard() {
        val density = resources.displayMetrics.density
        val slop = 10f * density
        var dX = 0f
        var dY = 0f
        var downX = 0f
        var downY = 0f
        var isDragging = false

        binding.cardLocalVideo.setOnTouchListener { v, event ->
            val parent = v.parent as? View ?: return@setOnTouchListener false
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    dX = v.x - event.rawX
                    dY = v.y - event.rawY
                    downX = event.rawX
                    downY = event.rawY
                    isDragging = false
                    true
                }
                android.view.MotionEvent.ACTION_MOVE -> {
                    val dist = kotlin.math.hypot((event.rawX - downX).toDouble(), (event.rawY - downY).toDouble())
                    if (dist > slop) isDragging = true
                    if (isDragging) {
                        val minX = 12f * density
                        val maxX = (parent.width - v.width - 12f * density).coerceAtLeast(minX)
                        val minY = (binding.layoutCallHeader.bottom + 12f * density)
                        val maxY = (binding.layoutActiveControls.top - v.height - 14f * density).coerceAtLeast(minY)
                        v.x = (event.rawX + dX).coerceIn(minX, maxX)
                        v.y = (event.rawY + dY).coerceIn(minY, maxY)
                    }
                    true
                }
                android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                    if (!isDragging) {
                        swapLocalAndRemoteVideo()
                    } else {
                        val minX = 16f * density
                        val maxX = (parent.width - v.width - 16f * density).coerceAtLeast(minX)
                        val minY = (binding.layoutCallHeader.bottom + 14f * density)
                        val maxY = (binding.layoutActiveControls.top - v.height - 16f * density).coerceAtLeast(minY)
                        val targetX = if (v.x + v.width / 2f < parent.width / 2f) minX else maxX
                        val targetY = if (v.y + v.height / 2f < (minY + maxY) / 2f) minY else maxY
                        v.animate().x(targetX).y(targetY).setDuration(180).start()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun updateMirrorStates() {
        try {
            binding.localVideoView.setMirror(if (!isSwappedViews) isFrontCamera else false)
            binding.remoteVideoView.setMirror(if (isSwappedViews) isFrontCamera else false)
        } catch (_: Exception) {}
    }

    private fun swapLocalAndRemoteVideo() {
        val local = localVideoTrack ?: return
        isSwappedViews = !isSwappedViews
        updateMirrorStates()
        local.removeSink(binding.localVideoView)
        local.removeSink(binding.remoteVideoView)
        remoteVideoTrack?.removeSink(binding.remoteVideoView)
        remoteVideoTrack?.removeSink(binding.localVideoView)

        if (isSwappedViews) {
            binding.remoteVideoView.visibility = View.VISIBLE
            binding.layoutVoiceAvatar.visibility = View.GONE
            local.addSink(binding.remoteVideoView)
            remoteVideoTrack?.addSink(binding.localVideoView)
        } else {
            local.addSink(binding.localVideoView)
            if (remoteVideoTrack != null) {
                binding.remoteVideoView.visibility = View.VISIBLE
                binding.layoutVoiceAvatar.visibility = View.GONE
                remoteVideoTrack?.addSink(binding.remoteVideoView)
            } else {
                binding.remoteVideoView.visibility = View.GONE
                binding.layoutVoiceAvatar.visibility = View.VISIBLE
            }
        }
    }

    private fun updateSpeakerUI() {
        binding.btnToggleSpeaker.backgroundTintList = android.content.res.ColorStateList.valueOf(
            Color.parseColor(if (isSpeakerOn) "#86EFAC" else "#27272A")
        )
        binding.btnToggleSpeaker.setColorFilter(
            Color.parseColor(if (isSpeakerOn) "#111111" else "#FFFFFF")
        )
    }

    private fun updateVideoButtonUI() {
        binding.btnToggleVideo.backgroundTintList = android.content.res.ColorStateList.valueOf(
            Color.parseColor(if (isVideoEnabled) "#86EFAC" else "#27272A")
        )
        binding.btnToggleVideo.setColorFilter(
            Color.parseColor(if (isVideoEnabled) "#111111" else "#FFFFFF")
        )
    }

    private fun checkPermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (isVideoCall && ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.CAMERA)
        }
        if (needed.isNotEmpty()) {
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            startCallFlow()
        }
    }

    private fun startCallFlow() {
        applyAudioRouting()
        initWebRtc()

        if (isIncoming) {
            MessageDispatchManager.emitCallEvent("call_accept", JSONObject().apply {
                put("targetUserId", targetUserId)
            })
        } else {
            val prefs = getSharedPreferences("horizon_prefs", Context.MODE_PRIVATE)
            val myName = prefs.getString("username", "User") ?: "User"
            MessageDispatchManager.emitCallEvent("call_invite", JSONObject().apply {
                put("targetUserId", targetUserId)
                put("callerName", myName)
                put("isVideo", isVideoCall)
            })
        }
    }

    private fun applyAudioRouting() {
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        @Suppress("DEPRECATION")
        audioManager.isSpeakerphoneOn = isSpeakerOn
    }

    private fun initWebRtc() {
        if (factory != null) return

        eglBase = EglBase.create()
        val initOptions = PeerConnectionFactory.InitializationOptions.builder(applicationContext)
            .setEnableInternalTracer(false)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(initOptions)

        val encoderFactory = DefaultVideoEncoderFactory(eglBase!!.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase!!.eglBaseContext)
        factory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()

        // Mirror front-facing selfie preview naturally; un-mirror rear camera and remote
        binding.localVideoView.init(eglBase!!.eglBaseContext, null)
        binding.localVideoView.setZOrderMediaOverlay(true)

        binding.remoteVideoView.init(eglBase!!.eglBaseContext, null)
        updateMirrorStates()

        val audioConstraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("googEchoCancellation", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googAutoGainControl", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googNoiseSuppression", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("googHighpassFilter", "true"))
        }
        val audioSource = factory!!.createAudioSource(audioConstraints)
        localAudioTrack = factory!!.createAudioTrack("ARDAMSa0", audioSource)

        if (isVideoCall) {
            val enumerator = Camera2Enumerator(this)
            val camName = enumerator.deviceNames.firstOrNull { enumerator.isFrontFacing(it) }
                ?: enumerator.deviceNames.firstOrNull()
            if (camName != null) {
                videoCapturer = enumerator.createCapturer(camName, null)
                surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", eglBase!!.eglBaseContext)
                val videoSource = factory!!.createVideoSource(videoCapturer!!.isScreencast)
                videoCapturer!!.initialize(surfaceTextureHelper, applicationContext, videoSource.capturerObserver)
                videoCapturer!!.startCapture(480, 360, 15)

                localVideoTrack = factory!!.createVideoTrack("ARDAMSv0", videoSource)
                localVideoTrack?.addSink(binding.localVideoView)
                binding.cardLocalVideo.visibility = View.VISIBLE
            }
        }

        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun2.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun3.l.google.com:19302").createIceServer()
        )
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers).apply {
            sdpSemantics = PeerConnection.SdpSemantics.UNIFIED_PLAN
            continualGatheringPolicy = PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY
        }

        peerConnection = factory!!.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onIceCandidate(candidate: IceCandidate) {
                MessageDispatchManager.emitCallEvent("call_ice", JSONObject().apply {
                    put("targetUserId", targetUserId)
                    put("sdpMid", candidate.sdpMid)
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                    put("candidate", candidate.sdp)
                })
            }

            override fun onTrack(transceiver: RtpTransceiver?) {
                val track = transceiver?.receiver?.track()
                if (track is VideoTrack) {
                    remoteVideoTrack = track
                    isRemoteVideoEnabled = true
                    runOnUiThread {
                        refreshCallVideoLayout()
                    }
                }
            }

            override fun onIceConnectionChange(newState: PeerConnection.IceConnectionState?) {
                android.util.Log.d("PChatCall", "ICE state: $newState")
                runOnUiThread {
                    when (newState) {
                        PeerConnection.IceConnectionState.CONNECTED -> {
                            if (!isCallConnected) {
                                isCallConnected = true
                                callSeconds = 0
                                MessageDispatchManager.activeCallConnectedAtMs = System.currentTimeMillis()
                                binding.tvCallStatus.text = "00:00"
                                timerHandler.postDelayed(timerRunnable, 1000L)
                            }
                        }
                        PeerConnection.IceConnectionState.DISCONNECTED,
                        PeerConnection.IceConnectionState.FAILED,
                        PeerConnection.IceConnectionState.CLOSED -> {
                            if (isCallConnected) {
                                Toast.makeText(this@CallActivity, "Call ended", Toast.LENGTH_SHORT).show()
                                endAndClose(notifyPeer = false, outcome = if (isIncoming) "INCOMING" else "OUTGOING")
                            }
                        }
                        else -> {}
                    }
                }
            }

            override fun onSignalingChange(p0: PeerConnection.SignalingState?) {}
            override fun onIceConnectionReceivingChange(p0: Boolean) {}
            override fun onIceGatheringChange(p0: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidatesRemoved(p0: Array<out IceCandidate>?) {}
            override fun onAddStream(p0: MediaStream?) {}
            override fun onRemoveStream(p0: MediaStream?) {}
            override fun onDataChannel(p0: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
        })

        val streamIds = listOf("ARDAMS")
        localAudioTrack?.let { track ->
            val sender = peerConnection?.addTrack(track, streamIds)
            capSenderBitrate(sender, 32_000)
        }
        localVideoTrack?.let { track ->
            val sender = peerConnection?.addTrack(track, streamIds)
            capSenderBitrate(sender, 380_000)
        }
    }

    private fun capSenderBitrate(sender: RtpSender?, maxBitrateBps: Int) {
        if (sender == null) return
        val params = sender.parameters
        if (params.encodings.isNotEmpty()) {
            params.encodings.forEach { enc -> enc.maxBitrateBps = maxBitrateBps }
            sender.parameters = params
        }
    }

    private fun createAndSendOffer() {
        val constraints = MediaConstraints().apply {
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveAudio", "true"))
            mandatory.add(MediaConstraints.KeyValuePair("OfferToReceiveVideo", "true"))
        }
        peerConnection?.createOffer(object : SimpleSdpObserver() {
            override fun onCreateSuccess(sdp: SessionDescription) {
                peerConnection?.setLocalDescription(SimpleSdpObserver(), sdp)
                MessageDispatchManager.emitCallEvent("call_offer", JSONObject().apply {
                    put("targetUserId", targetUserId)
                    put("sdp", sdp.description)
                })
            }
        }, constraints)
    }

    override fun onCallAccepted(data: JSONObject) {
        runOnUiThread {
            binding.tvCallStatus.text = "Connecting..."
            createAndSendOffer()
        }
    }

    override fun onCallRejected(data: JSONObject) {
        runOnUiThread {
            Toast.makeText(this, "Call declined", Toast.LENGTH_SHORT).show()
            endAndClose(notifyPeer = false, outcome = "DECLINED")
        }
    }

    override fun onCallBusy(data: JSONObject) {
        runOnUiThread {
            Toast.makeText(this, "$targetName is on another call", Toast.LENGTH_SHORT).show()
            endAndClose(notifyPeer = false, outcome = "MISSED")
        }
    }

    override fun onCallUnavailable(data: JSONObject) {
        runOnUiThread {
            Toast.makeText(this, data.optString("reason", "User is offline"), Toast.LENGTH_SHORT).show()
            endAndClose(notifyPeer = false, outcome = "MISSED")
        }
    }

    override fun onCallOffer(data: JSONObject) {
        val sdpDesc = data.optString("sdp", "")
        if (sdpDesc.isEmpty()) return
        runOnUiThread {
            initWebRtc()
            val offer = SessionDescription(SessionDescription.Type.OFFER, sdpDesc)
            peerConnection?.setRemoteDescription(object : SimpleSdpObserver() {
                override fun onSetSuccess() {
                    isRemoteDescriptionSet = true
                    flushPendingIce()
                    peerConnection?.createAnswer(object : SimpleSdpObserver() {
                        override fun onCreateSuccess(sdp: SessionDescription) {
                            peerConnection?.setLocalDescription(SimpleSdpObserver(), sdp)
                            MessageDispatchManager.emitCallEvent("call_answer", JSONObject().apply {
                                put("targetUserId", targetUserId)
                                put("sdp", sdp.description)
                            })
                        }
                    }, MediaConstraints())
                }
            }, offer)
        }
    }

    override fun onCallAnswer(data: JSONObject) {
        val sdpDesc = data.optString("sdp", "")
        if (sdpDesc.isEmpty()) return
        val answer = SessionDescription(SessionDescription.Type.ANSWER, sdpDesc)
        peerConnection?.setRemoteDescription(object : SimpleSdpObserver() {
            override fun onSetSuccess() {
                isRemoteDescriptionSet = true
                flushPendingIce()
            }
        }, answer)
    }

    override fun onCallIceCandidate(data: JSONObject) {
        val candidate = IceCandidate(
            data.optString("sdpMid"),
            data.optInt("sdpMLineIndex"),
            data.optString("candidate")
        )
        if (isRemoteDescriptionSet) {
            peerConnection?.addIceCandidate(candidate)
        } else {
            pendingRemoteIce.add(candidate)
        }
    }

    override fun onCallEnded(data: JSONObject) {
        runOnUiThread {
            Toast.makeText(this, "Call ended", Toast.LENGTH_SHORT).show()
            val outcome = if (isCallConnected) {
                if (isIncoming) "INCOMING" else "OUTGOING"
            } else {
                "MISSED"
            }
            endAndClose(notifyPeer = false, outcome = outcome)
        }
    }

    override fun onCallVideoRequest(data: JSONObject) {
        runOnUiThread {
            if (isVideoEnabled || isFinishing || isDestroyed) return@runOnUiThread
            androidx.appcompat.app.AlertDialog.Builder(this)
                .setTitle("Switch to Video Call?")
                .setMessage("$targetName turned on their camera. Turn on your camera too?")
                .setPositiveButton("Turn On Camera") { _, _ ->
                    if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                        pendingCameraSwitchNotify = false
                        cameraSwitchPermissionLauncher.launch(Manifest.permission.CAMERA)
                    } else {
                        enableLocalVideoMidCall(sendRequestToPeer = false)
                    }
                }
                .setNegativeButton("Keep Off", null)
                .show()
        }
    }

    override fun onCallVideoState(data: JSONObject) {
        val remoteOn = data.optBoolean("videoEnabled", false)
        runOnUiThread {
            isRemoteVideoEnabled = remoteOn
            refreshCallVideoLayout()
        }
    }

    private fun flushPendingIce() {
        pendingRemoteIce.forEach { peerConnection?.addIceCandidate(it) }
        pendingRemoteIce.clear()
    }

    private fun startRingtone() {
        try {
            val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
            ringtone = RingtoneManager.getRingtone(applicationContext, uri)?.apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isLooping = true
                play()
            }
            val pattern = longArrayOf(0, 500, 700)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager
                vibrator = vm.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                vibrator = getSystemService(Context.VIBRATOR_SERVICE) as Vibrator
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                vibrator?.vibrate(VibrationEffect.createWaveform(pattern, 0))
            }
        } catch (_: Exception) {}
    }

    private fun stopRingtone() {
        try { ringtone?.stop() } catch (_: Exception) {}
        try { vibrator?.cancel() } catch (_: Exception) {}
    }

    private fun recordCallIfNeeded(outcome: String) {
        if (hasLoggedCall || targetUserId <= 0) return
        hasLoggedCall = true

        CallLogHelper.addLog(
            context = applicationContext,
            partnerId = targetUserId,
            partnerName = targetName,
            partnerAvatar = targetAvatar,
            isVideo = isVideoCall,
            direction = outcome,
            durationSec = callSeconds
        )

        if (!isIncoming) {
            val prefs = getSharedPreferences("horizon_prefs", Context.MODE_PRIVATE)
            val myId = prefs.getInt("user_id", -1)
            if (myId > 0) {
                val summary = CallLogHelper.buildChatCallSummary(isVideoCall, outcome, callSeconds)
                MessageDispatchManager.enqueueMessage(
                    currentUserId = myId,
                    recipientId = targetUserId,
                    text = summary,
                    attachmentType = "CALL",
                    attachmentUrl = null,
                    thumbnailBlur = null,
                    fileSizeBytes = 0L,
                    isViewOnce = false,
                    replyToId = null
                )
            }
        }
    }

    private fun endAndClose(notifyPeer: Boolean, outcome: String) {
        callOutcomeDirection = outcome
        recordCallIfNeeded(outcome)
        if (notifyPeer && targetUserId > 0) {
            MessageDispatchManager.emitCallEvent("call_end", JSONObject().apply {
                put("targetUserId", targetUserId)
            })
        }
        cleanup()
        finish()
    }

    private fun cleanup() {
        stopRingtone()
        cancelOngoingCallNotification()
        timerHandler.removeCallbacks(timerRunnable)
        MessageDispatchManager.removeCallListener(this)
        MessageDispatchManager.isInActiveCall = false
        MessageDispatchManager.isCallMinimized = false
        MessageDispatchManager.activeCallConnectedAtMs = 0L
        MessageDispatchManager.activeCallPartnerName = ""

        try { videoCapturer?.stopCapture() } catch (_: Exception) {}
        try { videoCapturer?.dispose() } catch (_: Exception) {}
        videoCapturer = null

        try { surfaceTextureHelper?.dispose() } catch (_: Exception) {}
        surfaceTextureHelper = null

        try { binding.localVideoView.release() } catch (_: Exception) {}
        try { binding.remoteVideoView.release() } catch (_: Exception) {}

        try { peerConnection?.close() } catch (_: Exception) {}
        try { peerConnection?.dispose() } catch (_: Exception) {}
        peerConnection = null

        try { factory?.dispose() } catch (_: Exception) {}
        factory = null

        try { eglBase?.release() } catch (_: Exception) {}
        eglBase = null

        try {
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = false
            audioManager.mode = AudioManager.MODE_NORMAL
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        val fallbackOutcome = callOutcomeDirection ?: when {
            isCallConnected -> if (isIncoming) "INCOMING" else "OUTGOING"
            else -> "MISSED"
        }
        recordCallIfNeeded(fallbackOutcome)
        cleanup()
        super.onDestroy()
    }

    private open class SimpleSdpObserver : SdpObserver {
        override fun onCreateSuccess(sdp: SessionDescription) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(error: String?) {}
        override fun onSetFailure(error: String?) {}
    }
}
