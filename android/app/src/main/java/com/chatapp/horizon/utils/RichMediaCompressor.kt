package com.chatapp.horizon.utils

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import com.bumptech.glide.gifdecoder.GifDecoder
import com.bumptech.glide.gifdecoder.GifHeaderParser
import com.bumptech.glide.gifdecoder.StandardGifDecoder
import java.io.ByteArrayOutputStream
import kotlin.math.min

/**
 * Compresses stickers (WebP) and animated GIFs down toward ~100KB for fast chat delivery.
 */
object RichMediaCompressor {

    private const val DEFAULT_MAX_BYTES = 100 * 1024

    fun compressSticker(rawBytes: ByteArray, maxBytes: Int = DEFAULT_MAX_BYTES): ByteArray {
        if (rawBytes.size <= maxBytes) return rawBytes
        val decoded = BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size) ?: return rawBytes

        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Bitmap.CompressFormat.WEBP_LOSSY
        } else {
            @Suppress("DEPRECATION")
            Bitmap.CompressFormat.WEBP
        }

        val maxDims = intArrayOf(384, 300, 240)
        val qualities = intArrayOf(80, 65, 50, 35, 22)

        var best = rawBytes
        for (dim in maxDims) {
            val scale = min(1f, dim.toFloat() / maxOf(decoded.width, decoded.height))
            val bmp = if (scale < 1f) {
                Bitmap.createScaledBitmap(
                    decoded,
                    (decoded.width * scale).toInt().coerceAtLeast(1),
                    (decoded.height * scale).toInt().coerceAtLeast(1),
                    true
                )
            } else decoded

            for (q in qualities) {
                val baos = ByteArrayOutputStream()
                bmp.compress(format, q, baos)
                val out = baos.toByteArray()
                if (out.size < best.size) best = out
                if (out.size <= maxBytes) return out
            }
        }
        return best
    }

    fun compressGif(rawBytes: ByteArray, maxBytes: Int = DEFAULT_MAX_BYTES): ByteArray {
        if (rawBytes.size <= maxBytes) return rawBytes
        return try {
            val headerParser = GifHeaderParser().setData(rawBytes)
            val header = headerParser.parseHeader()
            if (header.numFrames <= 0) return rawBytes

            val provider = object : GifDecoder.BitmapProvider {
                override fun obtain(width: Int, height: Int, config: Bitmap.Config): Bitmap =
                    Bitmap.createBitmap(width, height, config)
                override fun release(bitmap: Bitmap) {
                    if (!bitmap.isRecycled) bitmap.recycle()
                }
                override fun obtainByteArray(size: Int): ByteArray = ByteArray(size)
                override fun release(bytes: ByteArray) {}
                override fun obtainIntArray(size: Int): IntArray = IntArray(size)
                override fun release(array: IntArray) {}
            }

            val decoder = StandardGifDecoder(provider)
            decoder.setData(header, rawBytes)

            val totalFrames = decoder.frameCount
            val step = if (totalFrames > 18) 2 else 1

            for (targetDim in intArrayOf(220, 160, 120)) {
                decoder.resetFrameIndex()
                val out = ByteArrayOutputStream()
                val encoder = SimpleGifEncoder(out, targetDim, targetDim)
                var initialized = false

                for (i in 0 until totalFrames) {
                    decoder.advance()
                    val delayMs = decoder.nextDelay.coerceAtLeast(40)
                    if (i % step != 0) continue

                    val frame = decoder.nextFrame ?: continue
                    val scale = min(1f, targetDim.toFloat() / maxOf(frame.width, frame.height))
                    val w = (frame.width * scale).toInt().coerceAtLeast(1)
                    val h = (frame.height * scale).toInt().coerceAtLeast(1)
                    val scaled = if (scale < 1f) Bitmap.createScaledBitmap(frame, w, h, true) else frame

                    if (!initialized) {
                        encoder.start(w, h)
                        initialized = true
                    }
                    encoder.addFrame(scaled, delayMs * step)
                }
                if (initialized) {
                    encoder.finish()
                    val result = out.toByteArray()
                    if (result.size <= maxBytes || targetDim == 120) {
                        return if (result.size < rawBytes.size) result else rawBytes
                    }
                }
            }
            rawBytes
        } catch (_: Exception) {
            rawBytes
        }
    }

    /**
     * Minimal GIF89a encoder using a 216-color 6x6x6 web-safe palette + standard LZW compression.
     */
    private class SimpleGifEncoder(
        private val out: ByteArrayOutputStream,
        private var width: Int,
        private var height: Int
    ) {
        private val palette = ByteArray(256 * 3)

        init {
            var idx = 0
            for (r in 0 until 6) {
                for (g in 0 until 6) {
                    for (b in 0 until 6) {
                        palette[idx++] = (r * 51).toByte()
                        palette[idx++] = (g * 51).toByte()
                        palette[idx++] = (b * 51).toByte()
                    }
                }
            }
        }

        fun start(w: Int, h: Int) {
            width = w
            height = h
            out.write("GIF89a".toByteArray(Charsets.US_ASCII))
            writeShort(w)
            writeShort(h)
            out.write(0xF7) // Global color table, 8-bit color, 256 entries
            out.write(0)    // Background color index
            out.write(0)    // Pixel aspect ratio
            out.write(palette)
            // Netscape 2.0 loop extension
            out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
            out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
            out.write(byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))
        }

        fun addFrame(bmp: Bitmap, delayMs: Int) {
            // Graphic Control Extension
            val delayCs = (delayMs / 10).coerceIn(2, 65535)
            out.write(byteArrayOf(0x21, 0xF9.toByte(), 0x04, 0x04))
            writeShort(delayCs)
            out.write(0) // Transparent color index
            out.write(0)

            // Image Descriptor
            out.write(0x2C)
            writeShort(0)
            writeShort(0)
            writeShort(width)
            writeShort(height)
            out.write(0)

            val pixels = IntArray(width * height)
            bmp.getPixels(pixels, 0, width, 0, 0, width, height)
            val indices = ByteArray(pixels.size)
            for (i in pixels.indices) {
                val c = pixels[i]
                val r = (((c ushr 16) and 0xFF) * 5 + 127) / 255
                val g = (((c ushr 8) and 0xFF) * 5 + 127) / 255
                val b = ((c and 0xFF) * 5 + 127) / 255
                indices[i] = (r * 36 + g * 6 + b).toByte()
            }

            writeLzw(indices)
        }

        fun finish() {
            out.write(0x3B)
        }

        private fun writeShort(v: Int) {
            out.write(v and 0xFF)
            out.write((v ushr 8) and 0xFF)
        }

        private fun writeLzw(indices: ByteArray) {
            val minCodeSize = 8
            out.write(minCodeSize)
            val clearCode = 1 shl minCodeSize
            val eoiCode = clearCode + 1

            val subBlock = ByteArray(256)
            var subLen = 0
            var curAccum = 0
            var curBits = 0
            var codeSize = minCodeSize + 1

            fun flushSub() {
                if (subLen > 0) {
                    out.write(subLen)
                    out.write(subBlock, 0, subLen)
                    subLen = 0
                }
            }

            fun writeCode(code: Int) {
                curAccum = curAccum or (code shl curBits)
                curBits += codeSize
                while (curBits >= 8) {
                    subBlock[subLen++] = (curAccum and 0xFF).toByte()
                    if (subLen >= 254) flushSub()
                    curAccum = curAccum ushr 8
                    curBits -= 8
                }
            }

            val table = HashMap<Int, Int>(4096)
            var nextCode = eoiCode + 1
            writeCode(clearCode)

            var prefix = indices[0].toInt() and 0xFF
            for (i in 1 until indices.size) {
                val k = indices[i].toInt() and 0xFF
                val key = (prefix shl 8) or k
                val existing = table[key]
                if (existing != null) {
                    prefix = existing
                } else {
                    writeCode(prefix)
                    if (nextCode < 4096) {
                        table[key] = nextCode
                        if (nextCode == (1 shl codeSize) && codeSize < 12) {
                            codeSize++
                        }
                        nextCode++
                    } else {
                        writeCode(clearCode)
                        table.clear()
                        codeSize = minCodeSize + 1
                        nextCode = eoiCode + 1
                    }
                    prefix = k
                }
            }
            writeCode(prefix)
            writeCode(eoiCode)
            if (curBits > 0) {
                subBlock[subLen++] = (curAccum and 0xFF).toByte()
            }
            flushSub()
            out.write(0)
        }
    }
}
