package com.chatapp.horizon.utils

import android.app.Activity
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.TextView
import com.chatapp.horizon.network.MessageDispatchManager
import com.chatapp.horizon.ui.CallActivity
import java.util.Locale

class ActiveCallBannerHelper(
    private val activity: Activity,
    private val banner: View,
    private val label: TextView
) {
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            update()
            if (MessageDispatchManager.isInActiveCall) {
                handler.postDelayed(this, 1000L)
            }
        }
    }

    init {
        banner.setOnClickListener {
            if (MessageDispatchManager.isInActiveCall) {
                val intent = Intent(activity, CallActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                activity.startActivity(intent)
            }
        }
    }

    fun start() {
        handler.removeCallbacks(ticker)
        update()
        handler.postDelayed(ticker, 1000L)
    }

    fun stop() {
        handler.removeCallbacks(ticker)
    }

    private fun update() {
        if (MessageDispatchManager.isInActiveCall) {
            banner.visibility = View.VISIBLE
            val kind = if (MessageDispatchManager.activeCallIsVideo) "video" else "voice"
            val name = MessageDispatchManager.activeCallPartnerName.ifEmpty { "Call" }
            val startMs = MessageDispatchManager.activeCallConnectedAtMs
            val durStr = if (startMs > 0L) {
                val sec = ((System.currentTimeMillis() - startMs) / 1000L).toInt().coerceAtLeast(0)
                String.format(Locale.US, " (%02d:%02d)", sec / 60, sec % 60)
            } else {
                ""
            }
            label.text = "Tap to return to $kind call • $name$durStr"
        } else {
            banner.visibility = View.GONE
        }
    }
}
