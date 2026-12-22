package com.chatapp.horizon.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Interactive free-form image cropper with draggable corner handles and movable crop box.
 */
class CropImageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var bitmap: Bitmap? = null
    private val imageRect = RectF()
    private val cropRect = RectF()

    var isCropEnabled: Boolean = false
        set(value) {
            field = value
            if (value && !imageRect.isEmpty) {
                resetCropRect()
            }
            invalidate()
        }

    private val scrimPaint = Paint().apply {
        color = Color.parseColor("#99000000")
        style = Paint.Style.FILL
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * resources.displayMetrics.density
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#66FFFFFF")
        style = Paint.Style.STROKE
        strokeWidth = 1f * resources.displayMetrics.density
    }
    private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#86EFAC")
        style = Paint.Style.STROKE
        strokeWidth = 4f * resources.displayMetrics.density
        strokeCap = Paint.Cap.ROUND
    }

    private enum class DragMode { NONE, MOVE, TL, TR, BL, BR }
    private var dragMode = DragMode.NONE
    private var lastX = 0f
    private var lastY = 0f
    private val touchSlop = 28f * resources.displayMetrics.density
    private val minCropPx = 64f * resources.displayMetrics.density

    fun setImageBitmap(bmp: Bitmap?) {
        bitmap = bmp
        computeImageRect()
        resetCropRect()
        invalidate()
    }

    fun resetCropRect() {
        if (!imageRect.isEmpty) {
            val insetX = imageRect.width() * 0.08f
            val insetY = imageRect.height() * 0.08f
            cropRect.set(
                imageRect.left + insetX,
                imageRect.top + insetY,
                imageRect.right - insetX,
                imageRect.bottom - insetY
            )
            invalidate()
        }
    }

    fun getCroppedBitmap(): Bitmap? {
        val bmp = bitmap ?: return null
        if (imageRect.isEmpty || cropRect.isEmpty) return bmp
        val scaleX = bmp.width / imageRect.width()
        val scaleY = bmp.height / imageRect.height()

        val left = ((cropRect.left - imageRect.left) * scaleX).toInt().coerceIn(0, bmp.width - 1)
        val top = ((cropRect.top - imageRect.top) * scaleY).toInt().coerceIn(0, bmp.height - 1)
        val w = (cropRect.width() * scaleX).toInt().coerceIn(1, bmp.width - left)
        val h = (cropRect.height() * scaleY).toInt().coerceIn(1, bmp.height - top)
        return Bitmap.createBitmap(bmp, left, top, w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeImageRect()
        resetCropRect()
    }

    private fun computeImageRect() {
        val bmp = bitmap ?: return
        if (width <= 0 || height <= 0) return
        val vw = width.toFloat()
        val vh = height.toFloat()
        val scale = min(vw / bmp.width, vh / bmp.height)
        val dw = bmp.width * scale
        val dh = bmp.height * scale
        val left = (vw - dw) / 2f
        val top = (vh - dh) / 2f
        imageRect.set(left, top, left + dw, top + dh)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap ?: return
        if (imageRect.isEmpty) computeImageRect()
        canvas.drawBitmap(bmp, null, imageRect, null)

        if (!isCropEnabled || cropRect.isEmpty) return

        // Scrim outside cropRect
        canvas.drawRect(imageRect.left, imageRect.top, imageRect.right, cropRect.top, scrimPaint)
        canvas.drawRect(imageRect.left, cropRect.bottom, imageRect.right, imageRect.bottom, scrimPaint)
        canvas.drawRect(imageRect.left, cropRect.top, cropRect.left, cropRect.bottom, scrimPaint)
        canvas.drawRect(cropRect.right, cropRect.top, imageRect.right, cropRect.bottom, scrimPaint)

        // Rule of thirds
        val thirdW = cropRect.width() / 3f
        val thirdH = cropRect.height() / 3f
        for (i in 1..2) {
            val x = cropRect.left + thirdW * i
            val y = cropRect.top + thirdH * i
            canvas.drawLine(x, cropRect.top, x, cropRect.bottom, gridPaint)
            canvas.drawLine(cropRect.left, y, cropRect.right, y, gridPaint)
        }

        // Border
        canvas.drawRect(cropRect, borderPaint)

        // Corner handles
        val len = 18f * resources.displayMetrics.density
        // TL
        canvas.drawLine(cropRect.left, cropRect.top, cropRect.left + len, cropRect.top, handlePaint)
        canvas.drawLine(cropRect.left, cropRect.top, cropRect.left, cropRect.top + len, handlePaint)
        // TR
        canvas.drawLine(cropRect.right - len, cropRect.top, cropRect.right, cropRect.top, handlePaint)
        canvas.drawLine(cropRect.right, cropRect.top, cropRect.right, cropRect.top + len, handlePaint)
        // BL
        canvas.drawLine(cropRect.left, cropRect.bottom, cropRect.left + len, cropRect.bottom, handlePaint)
        canvas.drawLine(cropRect.left, cropRect.bottom - len, cropRect.left, cropRect.bottom, handlePaint)
        // BR
        canvas.drawLine(cropRect.right - len, cropRect.bottom, cropRect.right, cropRect.bottom, handlePaint)
        canvas.drawLine(cropRect.right, cropRect.bottom - len, cropRect.right, cropRect.bottom, handlePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isCropEnabled) return false
        val x = event.x
        val y = event.y

        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                lastX = x
                lastY = y
                dragMode = when {
                    abs(x - cropRect.left) <= touchSlop && abs(y - cropRect.top) <= touchSlop -> DragMode.TL
                    abs(x - cropRect.right) <= touchSlop && abs(y - cropRect.top) <= touchSlop -> DragMode.TR
                    abs(x - cropRect.left) <= touchSlop && abs(y - cropRect.bottom) <= touchSlop -> DragMode.BL
                    abs(x - cropRect.right) <= touchSlop && abs(y - cropRect.bottom) <= touchSlop -> DragMode.BR
                    cropRect.contains(x, y) -> DragMode.MOVE
                    else -> DragMode.NONE
                }
                return dragMode != DragMode.NONE
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = x - lastX
                val dy = y - lastY
                lastX = x
                lastY = y
                when (dragMode) {
                    DragMode.MOVE -> {
                        val nx = (cropRect.left + dx).coerceIn(imageRect.left, imageRect.right - cropRect.width())
                        val ny = (cropRect.top + dy).coerceIn(imageRect.top, imageRect.bottom - cropRect.height())
                        cropRect.offsetTo(nx, ny)
                    }
                    DragMode.TL -> {
                        cropRect.left = (cropRect.left + dx).coerceIn(imageRect.left, cropRect.right - minCropPx)
                        cropRect.top = (cropRect.top + dy).coerceIn(imageRect.top, cropRect.bottom - minCropPx)
                    }
                    DragMode.TR -> {
                        cropRect.right = (cropRect.right + dx).coerceIn(cropRect.left + minCropPx, imageRect.right)
                        cropRect.top = (cropRect.top + dy).coerceIn(imageRect.top, cropRect.bottom - minCropPx)
                    }
                    DragMode.BL -> {
                        cropRect.left = (cropRect.left + dx).coerceIn(imageRect.left, cropRect.right - minCropPx)
                        cropRect.bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + minCropPx, imageRect.bottom)
                    }
                    DragMode.BR -> {
                        cropRect.right = (cropRect.right + dx).coerceIn(cropRect.left + minCropPx, imageRect.right)
                        cropRect.bottom = (cropRect.bottom + dy).coerceIn(cropRect.top + minCropPx, imageRect.bottom)
                    }
                    DragMode.NONE -> return false
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragMode = DragMode.NONE
                return true
            }
        }
        return super.onTouchEvent(event)
    }
}
