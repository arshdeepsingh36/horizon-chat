package com.chatapp.horizon.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Single-bar video timeline trimmer with frame thumbnails and draggable left/right range handles.
 */
class TimelineTrimmerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val frames = mutableListOf<Bitmap>()
    private var durationMs = 0L
    private var startFraction = 0f
    private var endFraction = 1f
    private var playheadFraction = 0f

    var onRangeChanged: ((startMs: Long, endMs: Long, isStartHandle: Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val handleWidth = 18f * density
    private val touchPadding = 22f * density

    private val trackBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#27272A")
        style = Paint.Style.FILL
    }
    private val scrimPaint = Paint().apply {
        color = Color.parseColor("#AA000000")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#86EFAC")
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#86EFAC")
        style = Paint.Style.FILL
    }
    private val gripPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#111111")
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val playheadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }

    private enum class HandleDrag { NONE, LEFT, RIGHT }
    private var activeDrag = HandleDrag.NONE

    fun setVideo(context: Context, uri: Uri, durationMs: Long) {
        this.durationMs = durationMs.coerceAtLeast(1000L)
        this.startFraction = 0f
        this.endFraction = 1f
        this.playheadFraction = 0f
        frames.clear()
        invalidate()

        CoroutineScope(Dispatchers.IO).launch {
            val extracted = mutableListOf<Bitmap>()
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, uri)
                val count = 8
                for (i in 0 until count) {
                    val timeUs = (this@TimelineTrimmerView.durationMs * 1000L * i) / count
                    val bmp = retriever.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                    if (bmp != null) {
                        extracted.add(Bitmap.createScaledBitmap(bmp, 96, 96, true))
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { retriever.release() } catch (_: Exception) {}
            }
            withContext(Dispatchers.Main) {
                frames.clear()
                frames.addAll(extracted)
                invalidate()
            }
        }
    }

    fun setPlayheadMs(positionMs: Long) {
        if (durationMs <= 0) return
        playheadFraction = (positionMs.toFloat() / durationMs).coerceIn(startFraction, endFraction)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= handleWidth * 2 || h <= 0) return

        val trackLeft = handleWidth
        val trackRight = w - handleWidth
        val trackWidth = trackRight - trackLeft
        val trackRect = RectF(trackLeft, 4f * density, trackRight, h - 4f * density)

        canvas.drawRoundRect(trackRect, 8f * density, 8f * density, trackBgPaint)

        // Draw filmstrip frames
        if (frames.isNotEmpty()) {
            val frameW = trackWidth / frames.size
            frames.forEachIndexed { idx, bmp ->
                val left = trackLeft + idx * frameW
                val dst = RectF(left, trackRect.top, left + frameW, trackRect.bottom)
                canvas.drawBitmap(bmp, null, dst, null)
            }
        }

        val selLeft = trackLeft + startFraction * trackWidth
        val selRight = trackLeft + endFraction * trackWidth

        // Dim unselected regions
        if (selLeft > trackLeft) {
            canvas.drawRect(trackLeft, trackRect.top, selLeft, trackRect.bottom, scrimPaint)
        }
        if (selRight < trackRight) {
            canvas.drawRect(selRight, trackRect.top, trackRight, trackRect.bottom, scrimPaint)
        }

        // Top & bottom selection borders
        canvas.drawLine(selLeft, trackRect.top, selRight, trackRect.top, borderPaint)
        canvas.drawLine(selLeft, trackRect.bottom, selRight, trackRect.bottom, borderPaint)

        // Playhead
        val px = trackLeft + playheadFraction * trackWidth
        canvas.drawLine(px, trackRect.top, px, trackRect.bottom, playheadPaint)

        // Left handle
        val lhRect = RectF(selLeft - handleWidth, trackRect.top - 1f, selLeft, trackRect.bottom + 1f)
        canvas.drawRoundRect(lhRect, 6f * density, 6f * density, handlePaint)
        val midY = h / 2f
        canvas.drawLine(lhRect.centerX(), midY - 8f * density, lhRect.centerX(), midY + 8f * density, gripPaint)

        // Right handle
        val rhRect = RectF(selRight, trackRect.top - 1f, selRight + handleWidth, trackRect.bottom + 1f)
        canvas.drawRoundRect(rhRect, 6f * density, 6f * density, handlePaint)
        canvas.drawLine(rhRect.centerX(), midY - 8f * density, rhRect.centerX(), midY + 8f * density, gripPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val w = width.toFloat()
        val trackLeft = handleWidth
        val trackRight = w - handleWidth
        val trackWidth = (trackRight - trackLeft).coerceAtLeast(1f)
        val selLeft = trackLeft + startFraction * trackWidth
        val selRight = trackLeft + endFraction * trackWidth
        val minGapFraction = (1000f / durationMs.coerceAtLeast(1000L)).coerceIn(0.05f, 0.5f)

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.x
                activeDrag = when {
                    abs(x - (selLeft - handleWidth / 2f)) <= touchPadding -> HandleDrag.LEFT
                    abs(x - (selRight + handleWidth / 2f)) <= touchPadding -> HandleDrag.RIGHT
                    abs(x - selLeft) < abs(x - selRight) -> HandleDrag.LEFT
                    else -> HandleDrag.RIGHT
                }
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val fraction = ((event.x - trackLeft) / trackWidth).coerceIn(0f, 1f)
                when (activeDrag) {
                    HandleDrag.LEFT -> {
                        startFraction = fraction.coerceAtMost((endFraction - minGapFraction).coerceAtLeast(0f))
                        playheadFraction = startFraction
                        val sMs = (startFraction * durationMs).toLong()
                        val eMs = (endFraction * durationMs).toLong()
                        onRangeChanged?.invoke(sMs, eMs, true)
                    }
                    HandleDrag.RIGHT -> {
                        endFraction = fraction.coerceAtLeast((startFraction + minGapFraction).coerceAtMost(1f))
                        val sMs = (startFraction * durationMs).toLong()
                        val eMs = (endFraction * durationMs).toLong()
                        onRangeChanged?.invoke(sMs, eMs, false)
                    }
                    HandleDrag.NONE -> return false
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                activeDrag = HandleDrag.NONE
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
