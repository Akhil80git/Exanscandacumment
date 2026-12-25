package com.examstudio.app

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.max
import kotlin.math.min

/**
 * Pure Kotlin O(W*H) integral-image adaptive luminance cleaner for paper signatures,
 * thumb impressions, and B&W document scans. Converts yellow/grey shadows into pure #FFFFFF.
 */
object SignatureCleaner {

    enum class CleanMode {
        SIGNATURE,
        THUMB_PRINT,
        DOC_SCAN_BW
    }

    /**
     * @param brightness -100..100 (positive brightens background, removes more shadow)
     * @param contrast   -100..100 (positive sharpens ink strokes)
     * @param preserveInkHue keeps blue/dark-navy ink hue for signatures & thumbprints
     */
    fun clean(
        source: Bitmap,
        mode: CleanMode = CleanMode.SIGNATURE,
        brightness: Int = 15,
        contrast: Int = 35,
        preserveInkHue: Boolean = true,
        autoTrimWhitespace: Boolean = false
    ): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val luma = IntArray(w * h)
        for (i in pixels.indices) {
            val c = pixels[i]
            val r = (c shr 16) and 0xFF
            val g = (c shr 8) and 0xFF
            val b = c and 0xFF
            luma[i] = (r * 77 + g * 150 + b * 29) shr 8
        }

        // Build integral image (LongArray to prevent overflow on 4096x4096 images)
        val stride = w + 1
        val integral = LongArray(stride * (h + 1))
        for (y in 0 until h) {
            var rowSum = 0L
            val rowIdx = y * w
            val intRow = (y + 1) * stride
            val prevIntRow = y * stride
            for (x in 0 until w) {
                rowSum += luma[rowIdx + x]
                integral[intRow + x + 1] = integral[prevIntRow + x + 1] + rowSum
            }
        }

        val windowRatio = when (mode) {
            CleanMode.SIGNATURE -> 0.08f
            CleanMode.THUMB_PRINT -> 0.12f
            CleanMode.DOC_SCAN_BW -> 0.07f
        }
        val radius = max(12, (min(w, h) * windowRatio).toInt()).coerceAtMost(80)

        // Offset tuned by mode + user brightness slider
        val baseOffset = when (mode) {
            CleanMode.SIGNATURE -> 20
            CleanMode.THUMB_PRINT -> 14
            CleanMode.DOC_SCAN_BW -> 18
        }
        val thresholdOffset = (baseOffset - (brightness * 0.28f)).toInt().coerceIn(4, 52)
        val contrastGain = 1.0f + (contrast / 45f)

        val out = IntArray(w * h)
        var minX = w
        var minY = h
        var maxX = 0
        var maxY = 0

        for (y in 0 until h) {
            val y0 = max(0, y - radius)
            val y1 = min(h - 1, y + radius)
            val intY0 = y0 * stride
            val intY1 = (y1 + 1) * stride
            val rowOffset = y * w

            for (x in 0 until w) {
                val x0 = max(0, x - radius)
                val x1 = min(w - 1, x + radius)
                val area = (x1 - x0 + 1) * (y1 - y0 + 1)
                val sum = integral[intY1 + x1 + 1] - integral[intY0 + x1 + 1] -
                    integral[intY1 + x0] + integral[intY0 + x0]
                val localMean = (sum / area).toInt()
                val idx = rowOffset + x
                val px = luma[idx]

                if (px >= localMean - thresholdOffset) {
                    // Pure white paper background
                    out[idx] = Color.WHITE
                } else {
                    val delta = (localMean - thresholdOffset - px).toFloat()
                    val inkStrength = ((delta / max(18f, localMean.toFloat() * 0.45f)) * contrastGain).coerceIn(0f, 1f)
                    if (inkStrength < 0.08f) {
                        out[idx] = Color.WHITE
                    } else {
                        if (x < minX) minX = x
                        if (x > maxX) maxX = x
                        if (y < minY) minY = y
                        if (y > maxY) maxY = y

                        if (preserveInkHue && mode != CleanMode.DOC_SCAN_BW) {
                            val orig = pixels[idx]
                            val r0 = (orig shr 16) and 0xFF
                            val g0 = (orig shr 8) and 0xFF
                            val b0 = orig and 0xFF
                            val inv = 1f - inkStrength
                            // Darken while preserving natural blue/black ink hue
                            val r = (r0 * (0.45f + 0.55f * inv)).toInt().coerceIn(0, 240)
                            val g = (g0 * (0.45f + 0.55f * inv)).toInt().coerceIn(0, 240)
                            val b = (b0 * (0.65f + 0.35f * inv)).toInt().coerceIn(0, 245)
                            // Blend toward white slightly for anti-aliased edge
                            val fr = (r * inkStrength + 255f * inv).toInt().coerceIn(0, 255)
                            val fg = (g * inkStrength + 255f * inv).toInt().coerceIn(0, 255)
                            val fb = (b * inkStrength + 255f * inv).toInt().coerceIn(0, 255)
                            out[idx] = Color.rgb(fr, fg, fb)
                        } else {
                            val gray = (255f * (1f - inkStrength)).toInt().coerceIn(0, 245)
                            out[idx] = Color.rgb(gray, gray, gray)
                        }
                    }
                }
            }
        }

        val cleaned = Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
        if (!autoTrimWhitespace || minX >= maxX || minY >= maxY) {
            return cleaned
        }

        val pad = max(14, (min(w, h) * 0.03f).toInt())
        val cropL = max(0, minX - pad)
        val cropT = max(0, minY - pad)
        val cropR = min(w, maxX + pad)
        val cropB = min(h, maxY + pad)
        val trimmed = Bitmap.createBitmap(cleaned, cropL, cropT, max(1, cropR - cropL), max(1, cropB - cropT))
        if (trimmed !== cleaned) cleaned.recycle()
        return trimmed
    }
}
