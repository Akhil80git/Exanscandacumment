package com.examstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Typeface
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.util.zip.CRC32
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ImageSizeEngine {

    enum class SizeMode(val label: String) {
        AUTO_FIT("Auto Fit"),
        COMPRESS("Compress ↓"),
        INCREASE("Increase ↑")
    }

    enum class OutputFormat(val ext: String, val mime: String, val label: String) {
        JPG("jpg", "image/jpeg", "JPG"),
        JPEG("jpeg", "image/jpeg", "JPEG"),
        PNG("png", "image/png", "PNG"),
        WEBP("webp", "image/webp", "WEBP")
    }

    enum class CropRatio(val label: String, val ratioW: Float, val ratioH: Float) {
        FREE("Original", 0f, 0f),
        PASSPORT("3.5×4.5", 3.5f, 4.5f),
        SQUARE("1:1", 1f, 1f),
        POSTCARD("5×3.5", 5f, 3.5f),
        SIGNATURE("7×3", 7f, 3f)
    }

    data class ProcessOptions(
        val format: OutputFormat = OutputFormat.JPG,
        val sizeMode: SizeMode = SizeMode.AUTO_FIT,
        val targetBytes: Long? = null,
        val targetWidthPx: Int? = null,
        val targetHeightPx: Int? = null,
        val rotationDegrees: Int = 0,
        val flipHorizontal: Boolean = false,
        val cropRatio: CropRatio = CropRatio.FREE,
        val dopEnabled: Boolean = false,
        val dopName: String = "",
        val dopDate: String = "",
        val preserveOriginalWhenUnedited: Boolean = true
    )

    data class LoadedSource(
        val bitmap: Bitmap,
        val originalBytes: ByteArray?,
        val originalByteCount: Long,
        val originalWidth: Int,
        val originalHeight: Int,
        val detectedFormat: OutputFormat?
    )

    data class ProcessResult(
        val bytes: ByteArray,
        val previewBitmap: Bitmap,
        val finalWidth: Int,
        val finalHeight: Int,
        val format: OutputFormat,
        val actionNote: String
    )

    const val MAX_DIMENSION_PX = 4096
    const val MAX_TARGET_BYTES = 50L * 1024L * 1024L

    /**
     * Reads an image URI safely with EXIF orientation applied and downsampled if larger than maxDim
     * so even huge 20-50 MB gallery images never trigger OOM crashes.
     */
    fun loadFromUri(
        context: Context,
        uri: Uri,
        maxDim: Int = MAX_DIMENSION_PX,
        keepRawBytesUpTo: Long = 52L * 1024L * 1024L
    ): LoadedSource {
        val rawBytes = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                readStreamBounded(stream, keepRawBytesUpTo)
            }
        } catch (_: Throwable) {
            null
        }

        val mime = context.contentResolver.getType(uri)?.lowercase() ?: ""
        val detected = when {
            mime.contains("png") -> OutputFormat.PNG
            mime.contains("webp") -> OutputFormat.WEBP
            mime.contains("jpeg") -> OutputFormat.JPEG
            mime.contains("jpg") -> OutputFormat.JPG
            rawBytes != null && rawBytes.size >= 12 -> sniffFormat(rawBytes)
            else -> OutputFormat.JPG
        }

        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val exif = ExifInterface(stream)
                exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Throwable) {
            ExifInterface.ORIENTATION_NORMAL
        }

        // First pass: decode bounds only
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        if (rawBytes != null) {
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, bounds)
        } else {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, bounds)
            }
        }

        val rawW = max(1, bounds.outWidth)
        val rawH = max(1, bounds.outHeight)
        var sample = 1
        while ((rawW / sample) > maxDim || (rawH / sample) > maxDim) {
            sample *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val decoded = if (rawBytes != null) {
            BitmapFactory.decodeByteArray(rawBytes, 0, rawBytes.size, decodeOpts)
        } else {
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, decodeOpts)
            }
        } ?: throw IllegalStateException("Could not decode image.")

        val rotated = applyExifOrientation(decoded, orientation)
        if (rotated !== decoded) decoded.recycle()

        val finalCount = rawBytes?.size?.toLong() ?: estimateFileSize(context, uri)
        val swapDims = orientation == ExifInterface.ORIENTATION_ROTATE_90 ||
            orientation == ExifInterface.ORIENTATION_ROTATE_270 ||
            orientation == ExifInterface.ORIENTATION_TRANSPOSE ||
            orientation == ExifInterface.ORIENTATION_TRANSVERSE

        return LoadedSource(
            bitmap = rotated,
            originalBytes = rawBytes,
            originalByteCount = finalCount,
            originalWidth = if (swapDims) rawH else rawW,
            originalHeight = if (swapDims) rawW else rawH,
            detectedFormat = detected
        )
    }

    private fun readStreamBounded(stream: InputStream, maxBytes: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            val read = stream.read(buf)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }

    private fun estimateFileSize(context: Context, uri: Uri): Long {
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }

    private fun sniffFormat(bytes: ByteArray): OutputFormat? {
        if (bytes.size >= 3 && (bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xFF) == 0xD8) {
            return OutputFormat.JPG
        }
        if (bytes.size >= 8 &&
            (bytes[0].toInt() and 0xFF) == 0x89 &&
            bytes[1].toInt().toChar() == 'P' &&
            bytes[2].toInt().toChar() == 'N' &&
            bytes[3].toInt().toChar() == 'G'
        ) {
            return OutputFormat.PNG
        }
        if (bytes.size >= 12 &&
            String(bytes, 0, 4, Charsets.US_ASCII) == "RIFF" &&
            String(bytes, 8, 4, Charsets.US_ASCII) == "WEBP"
        ) {
            return OutputFormat.WEBP
        }
        return null
    }

    private fun applyExifOrientation(src: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> {
                matrix.setRotate(180f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.setRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.setRotate(-90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.setRotate(-90f)
            else -> return src
        }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    /**
     * Full processing pipeline: transform -> optional crop -> optional resize -> optional DOP strip ->
     * exact target byte sizing (Auto Fit / Compress / Increase up to 50 MB).
     */
    fun process(
        sourceBitmap: Bitmap,
        originalBytes: ByteArray?,
        originalFormat: OutputFormat?,
        options: ProcessOptions
    ): ProcessResult {
        val hasVisualEdits = options.rotationDegrees % 360 != 0 ||
            options.flipHorizontal ||
            options.cropRatio != CropRatio.FREE ||
            options.targetWidthPx != null ||
            options.targetHeightPx != null ||
            (options.dopEnabled && (options.dopName.isNotBlank() || options.dopDate.isNotBlank()))

        val sameFormat = originalFormat != null && (
            originalFormat == options.format ||
                (originalFormat == OutputFormat.JPG && options.format == OutputFormat.JPEG) ||
                (originalFormat == OutputFormat.JPEG && options.format == OutputFormat.JPG)
            )

        // Step 1: Build edited bitmap
        var working = transformBitmap(sourceBitmap, options.rotationDegrees, options.flipHorizontal)
        if (options.cropRatio != CropRatio.FREE) {
            val cropped = centerCropRatio(working, options.cropRatio.ratioW, options.cropRatio.ratioH)
            if (cropped !== working && working !== sourceBitmap) working.recycle()
            working = cropped
        }

        val reqW = options.targetWidthPx?.takeIf { it > 0 }
        val reqH = options.targetHeightPx?.takeIf { it > 0 }
        if (reqW != null || reqH != null) {
            val (outW, outH) = resolveTargetDims(working.width, working.height, reqW, reqH)
            if (outW != working.width || outH != working.height) {
                val scaled = Bitmap.createScaledBitmap(working, outW, outH, true)
                if (scaled !== working && working !== sourceBitmap) working.recycle()
                working = scaled
            }
        }

        if (options.dopEnabled && (options.dopName.isNotBlank() || options.dopDate.isNotBlank())) {
            val withStrip = applyNameDateStrip(working, options.dopName.trim(), options.dopDate.trim())
            if (withStrip !== working && working !== sourceBitmap) working.recycle()
            working = withStrip
        }

        val target = options.targetBytes?.coerceIn(1024L, MAX_TARGET_BYTES)
        val preview = makeSafePreview(working, 900)

        // No target requested -> encode at high quality or keep original bytes untouched
        if (target == null) {
            if (!hasVisualEdits && sameFormat && originalBytes != null && options.preserveOriginalWhenUnedited) {
                return ProcessResult(
                    bytes = originalBytes,
                    previewBitmap = preview,
                    finalWidth = sourceBitmap.width,
                    finalHeight = sourceBitmap.height,
                    format = options.format,
                    actionNote = "Original kept"
                )
            }
            val encoded = encodeBitmap(working, options.format, 95)
            val note = if (hasVisualEdits) "Edited & saved" else "Converted to ${options.format.label}"
            return ProcessResult(encoded, preview, working.width, working.height, options.format, note)
        }

        // Baseline bytes at best quality or original exact bytes when unedited
        val useOriginalBase = !hasVisualEdits && sameFormat && originalBytes != null && options.preserveOriginalWhenUnedited
        val highBytes = if (useOriginalBase) originalBytes!! else encodeBitmap(working, options.format, 100)

        return when (options.sizeMode) {
            SizeMode.INCREASE -> {
                if (highBytes.size.toLong() >= target) {
                    val note = if (useOriginalBase) "Original kept (already >= target)" else "Max quality saved (already >= target)"
                    ProcessResult(highBytes, preview, working.width, working.height, options.format, note)
                } else {
                    val padded = padToExactSize(highBytes, target.toInt(), options.format)
                    ProcessResult(padded, preview, working.width, working.height, options.format, "Increased to target")
                }
            }

            SizeMode.COMPRESS -> {
                if (useOriginalBase && highBytes.size.toLong() <= target) {
                    ProcessResult(highBytes, preview, working.width, working.height, options.format, "Original kept (already fits)")
                } else if (highBytes.size.toLong() <= target) {
                    ProcessResult(highBytes, preview, working.width, working.height, options.format, "Already under target")
                } else {
                    val compressed = compressStrictly(working, options.format, target.toInt())
                    ProcessResult(compressed.first, preview, compressed.second, compressed.third, options.format, "Compressed")
                }
            }

            SizeMode.AUTO_FIT -> {
                if (highBytes.size.toLong() == target) {
                    val note = if (useOriginalBase) "Original kept (exact)" else "Exact target matched"
                    ProcessResult(highBytes, preview, working.width, working.height, options.format, note)
                } else if (highBytes.size.toLong() < target) {
                    val padded = padToExactSize(highBytes, target.toInt(), options.format)
                    ProcessResult(padded, preview, working.width, working.height, options.format, "Increased to target")
                } else {
                    val compressed = compressStrictly(working, options.format, target.toInt())
                    // If compression landed slightly below target, cleanly pad up to exact target
                    val finalBytes = if (compressed.first.size.toLong() < target && target - compressed.first.size <= target / 5) {
                        padToExactSize(compressed.first, target.toInt(), options.format)
                    } else {
                        compressed.first
                    }
                    ProcessResult(finalBytes, preview, compressed.second, compressed.third, options.format, "Compressed")
                }
            }
        }
    }

    private fun transformBitmap(src: Bitmap, rotationDeg: Int, flipH: Boolean): Bitmap {
        val normRot = ((rotationDeg % 360) + 360) % 360
        if (normRot == 0 && !flipH) return src
        val matrix = Matrix()
        if (normRot != 0) matrix.postRotate(normRot.toFloat())
        if (flipH) matrix.postScale(-1f, 1f)
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    private fun centerCropRatio(src: Bitmap, ratioW: Float, ratioH: Float): Bitmap {
        val targetRatio = ratioW / ratioH
        val srcRatio = src.width.toFloat() / src.height.toFloat()
        return if (srcRatio > targetRatio) {
            val cropW = (src.height * targetRatio).roundToInt().coerceIn(1, src.width)
            val x = (src.width - cropW) / 2
            Bitmap.createBitmap(src, x, 0, cropW, src.height)
        } else {
            val cropH = (src.width / targetRatio).roundToInt().coerceIn(1, src.height)
            val y = (src.height - cropH) / 2
            Bitmap.createBitmap(src, 0, y, src.width, cropH)
        }
    }

    private fun resolveTargetDims(srcW: Int, srcH: Int, reqW: Int?, reqH: Int?): Pair<Int, Int> {
        return when {
            reqW != null && reqH != null -> reqW.coerceIn(16, MAX_DIMENSION_PX) to reqH.coerceIn(16, MAX_DIMENSION_PX)
            reqW != null -> {
                val h = ((reqW.toDouble() / srcW.toDouble()) * srcH.toDouble()).roundToInt().coerceIn(16, MAX_DIMENSION_PX)
                reqW.coerceIn(16, MAX_DIMENSION_PX) to h
            }
            reqH != null -> {
                val w = ((reqH.toDouble() / srcH.toDouble()) * srcW.toDouble()).roundToInt().coerceIn(16, MAX_DIMENSION_PX)
                w to reqH.coerceIn(16, MAX_DIMENSION_PX)
            }
            else -> srcW to srcH
        }
    }

    /**
     * Draws an official crisp white Name + Date of Photo (DOP) strip at the bottom.
     */
    fun applyNameDateStrip(src: Bitmap, fullName: String, dopDate: String): Bitmap {
        val hasName = fullName.isNotBlank()
        val hasDate = dopDate.isNotBlank()
        if (!hasName && !hasDate) return src

        val lines = if (hasName && hasDate) 2 else 1
        val stripHeight = max(36, (src.height * (if (lines == 2) 0.19f else 0.11f)).roundToInt())
        val out = Bitmap.createBitmap(src.width, src.height + stripHeight, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, 0f, 0f, null)

        // Subtle hairline divider between photo and strip
        val linePaint = Paint().apply {
            color = Color.argb(40, 0, 0, 0)
            strokeWidth = max(1f, src.width * 0.002f)
        }
        canvas.drawLine(0f, src.height.toFloat(), src.width.toFloat(), src.height.toFloat(), linePaint)

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }

        val maxTextWidth = src.width * 0.90f
        val centerX = src.width / 2f

        fun drawFittedText(text: String, centerY: Float, baseSize: Float) {
            var size = baseSize
            textPaint.textSize = size
            val measured = textPaint.measureText(text)
            if (measured > maxTextWidth && measured > 0f) {
                size *= (maxTextWidth / measured)
                textPaint.textSize = max(9f, size)
            }
            val bounds = Rect()
            textPaint.getTextBounds(text, 0, text.length, bounds)
            val baseline = centerY - bounds.exactCenterY()
            canvas.drawText(text, centerX, baseline, textPaint)
        }

        if (hasName && hasDate) {
            val base = stripHeight * 0.34f
            drawFittedText(fullName.uppercase(), src.height + stripHeight * 0.32f, base)
            drawFittedText("DOP: $dopDate", src.height + stripHeight * 0.72f, base * 0.88f)
        } else {
            val text = if (hasName) fullName.uppercase() else "DOP: $dopDate"
            drawFittedText(text, src.height + stripHeight * 0.50f, stripHeight * 0.46f)
        }

        return out
    }

    fun makeSafePreview(src: Bitmap, maxSide: Int = 800): Bitmap {
        val largest = max(src.width, src.height)
        if (largest <= maxSide) return src.copy(Bitmap.Config.ARGB_8888, false)
        val scale = maxSide.toFloat() / largest.toFloat()
        val w = max(1, (src.width * scale).roundToInt())
        val h = max(1, (src.height * scale).roundToInt())
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    fun encodeBitmap(bitmap: Bitmap, format: OutputFormat, quality: Int): ByteArray {
        val q = quality.coerceIn(1, 100)
        val baos = ByteArrayOutputStream()
        when (format) {
            OutputFormat.JPG, OutputFormat.JPEG -> {
                val safeBitmap = flattenAlphaToWhite(bitmap)
                safeBitmap.compress(Bitmap.CompressFormat.JPEG, q, baos)
                if (safeBitmap !== bitmap) safeBitmap.recycle()
            }
            OutputFormat.PNG -> {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, baos)
            }
            OutputFormat.WEBP -> {
                val webpFormat = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    if (q >= 100) Bitmap.CompressFormat.WEBP_LOSSLESS else Bitmap.CompressFormat.WEBP_LOSSY
                } else {
                    @Suppress("DEPRECATION")
                    Bitmap.CompressFormat.WEBP
                }
                bitmap.compress(webpFormat, q, baos)
            }
        }
        return baos.toByteArray()
    }

    private fun flattenAlphaToWhite(src: Bitmap): Bitmap {
        if (!src.hasAlpha()) return src
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)
        canvas.drawBitmap(src, 0f, 0f, null)
        return out
    }

    /**
     * Binary searches quality first, then gently scales down resolution only when needed
     * so output strictly fits <= targetBytes.
     */
    private fun compressStrictly(src: Bitmap, format: OutputFormat, targetBytes: Int): Triple<ByteArray, Int, Int> {
        var current = src
        var bestBytes: ByteArray? = null
        var bestW = current.width
        var bestH = current.height

        // Lossless PNG doesn't respond to JPEG quality, so shrink dimensions progressively
        if (format == OutputFormat.PNG) {
            var scale = 1.0f
            while (scale >= 0.12f) {
                val w = max(16, (src.width * scale).roundToInt())
                val h = max(16, (src.height * scale).roundToInt())
                val bmp = if (scale == 1.0f) src else Bitmap.createScaledBitmap(src, w, h, true)
                val bytes = encodeBitmap(bmp, OutputFormat.PNG, 100)
                if (bmp !== src) bmp.recycle()
                bestBytes = bytes
                bestW = w
                bestH = h
                if (bytes.size <= targetBytes) {
                    return Triple(bytes, w, h)
                }
                scale *= 0.85f
            }
            return Triple(bestBytes ?: encodeBitmap(src, OutputFormat.PNG, 100), bestW, bestH)
        }

        // Lossy JPG / JPEG / WEBP: binary search quality at current resolution first
        var scaleStep = 0
        while (scaleStep <= 8) {
            var low = 12
            var high = 98
            var foundUnder: ByteArray? = null
            var smallestTried: ByteArray? = null

            while (low <= high) {
                val mid = (low + high) / 2
                val encoded = encodeBitmap(current, format, mid)
                if (smallestTried == null || encoded.size < smallestTried.size) {
                    smallestTried = encoded
                }
                if (encoded.size <= targetBytes) {
                    foundUnder = encoded
                    low = mid + 1
                } else {
                    high = mid - 1
                }
            }

            if (foundUnder != null) {
                val w = current.width
                val h = current.height
                if (current !== src) current.recycle()
                return Triple(foundUnder, w, h)
            }

            bestBytes = smallestTried
            bestW = current.width
            bestH = current.height

            // Gentle resize down to reach tight KB targets
            scaleStep++
            val factor = Math.pow(0.84, scaleStep.toDouble())
            val nextW = max(32, (src.width * factor).roundToInt())
            val nextH = max(32, (src.height * factor).roundToInt())
            if (current !== src) current.recycle()
            if (nextW == bestW && nextH == bestH) break
            current = Bitmap.createScaledBitmap(src, nextW, nextH, true)
        }

        if (current !== src) current.recycle()
        return Triple(bestBytes ?: encodeBitmap(src, format, 12), bestW, bestH)
    }

    /**
     * Pads an encoded image to strictly match targetBytes using official format specs so files
     * open cleanly in Gallery, Chrome, Windows, and Indian govt exam portals:
     * - JPG/JPEG: ISO/IEC 10918-1 COM (0xFF 0xFE) segments with ASCII spaces right after SOI (0xFF 0xD8)
     * - PNG: W3C ancillary tEXt chunk ("Comment\0" + spaces) with valid CRC-32 right before IEND
     * - WEBP: RIFF JUNK chunk with updated 4-byte little-endian RIFF file size header
     */
    fun padToExactSize(bytes: ByteArray, targetBytes: Int, format: OutputFormat): ByteArray {
        val needed = targetBytes - bytes.size
        if (needed <= 0) return bytes
        return when (format) {
            OutputFormat.JPG, OutputFormat.JPEG -> padJpegCom(bytes, needed)
            OutputFormat.PNG -> padPngText(bytes, needed)
            OutputFormat.WEBP -> padWebpJunk(bytes, needed)
        }
    }

    private fun padJpegCom(jpeg: ByteArray, needed: Int): ByteArray {
        if (jpeg.size < 2 || (jpeg[0].toInt() and 0xFF) != 0xFF || (jpeg[1].toInt() and 0xFF) != 0xD8) {
            return jpeg
        }
        // Each COM segment has 4 bytes overhead: 0xFF, 0xFE, lenHi, lenLo (len = payloadLen + 2)
        // Max payload per segment = 65533 bytes (len = 0xFFFF = 65535)
        if (needed < 4) return jpeg

        val out = ByteArrayOutputStream(jpeg.size + needed)
        // Write SOI
        out.write(jpeg, 0, 2)

        var remaining = needed
        val spaceBlock = ByteArray(65533) { 0x20.toByte() }
        while (remaining >= 4) {
            val chunkTotal = when {
                remaining <= 65537 -> remaining
                remaining - 65537 < 4 -> remaining - 4 // leave exact 4-byte header room for final segment
                else -> 65537
            }
            val payloadLen = chunkTotal - 4
            val lenField = payloadLen + 2
            out.write(0xFF)
            out.write(0xFE)
            out.write((lenField ushr 8) and 0xFF)
            out.write(lenField and 0xFF)
            if (payloadLen > 0) {
                out.write(spaceBlock, 0, payloadLen)
            }
            remaining -= chunkTotal
        }

        // Write rest of original JPEG after SOI
        out.write(jpeg, 2, jpeg.size - 2)
        return out.toByteArray()
    }

    private fun padPngText(png: ByteArray, needed: Int): ByteArray {
        // Locate IEND chunk near the end (length=0, type="IEND", CRC=4 bytes => 12 bytes)
        val iendOffset = findPngIendOffset(png)
        if (iendOffset < 0) return png

        // PNG chunk overhead: 4 (len) + 4 ("tEXt") + 4 (CRC) = 12 bytes
        // Keyword prefix "Comment\0" = 8 bytes
        val keyword = byteArrayOf(
            'C'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte(), 'm'.code.toByte(),
            'e'.code.toByte(), 'n'.code.toByte(), 't'.code.toByte(), 0.toByte()
        )
        val minChunkSize = 12 + keyword.size
        if (needed < minChunkSize) return png

        val spaceCount = needed - minChunkSize
        val dataLen = keyword.size + spaceCount
        val typeBytes = byteArrayOf('t'.code.toByte(), 'E'.code.toByte(), 'X'.code.toByte(), 't'.code.toByte())
        val spaces = ByteArray(spaceCount) { 0x20.toByte() }

        val crc = CRC32()
        crc.update(typeBytes)
        crc.update(keyword)
        if (spaces.isNotEmpty()) crc.update(spaces)
        val crcVal = crc.value.toInt()

        val out = ByteArrayOutputStream(png.size + needed)
        out.write(png, 0, iendOffset)
        writeIntBE(out, dataLen)
        out.write(typeBytes)
        out.write(keyword)
        if (spaces.isNotEmpty()) out.write(spaces)
        writeIntBE(out, crcVal)
        out.write(png, iendOffset, png.size - iendOffset)
        return out.toByteArray()
    }

    private fun findPngIendOffset(png: ByteArray): Int {
        var pos = 8 // skip PNG signature
        while (pos + 12 <= png.size) {
            val len = ((png[pos].toInt() and 0xFF) shl 24) or
                ((png[pos + 1].toInt() and 0xFF) shl 16) or
                ((png[pos + 2].toInt() and 0xFF) shl 8) or
                (png[pos + 3].toInt() and 0xFF)
            if (png[pos + 4] == 'I'.code.toByte() &&
                png[pos + 5] == 'E'.code.toByte() &&
                png[pos + 6] == 'N'.code.toByte() &&
                png[pos + 7] == 'D'.code.toByte()
            ) {
                return pos
            }
            if (len < 0) return -1
            val next = pos + 12 + len
            if (next <= pos || next > png.size) return -1
            pos = next
        }
        return -1
    }

    private fun padWebpJunk(webp: ByteArray, needed: Int): ByteArray {
        if (webp.size < 12 ||
            String(webp, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(webp, 8, 4, Charsets.US_ASCII) != "WEBP"
        ) {
            return webp
        }
        // RIFF chunk header = 4 ("JUNK") + 4 (LE size) = 8 bytes
        if (needed < 8) return webp

        // Ensure original length is even before appending chunk if odd
        val prefixPad = if ((webp.size and 1) == 1) 1 else 0
        val effectiveNeeded = needed - prefixPad
        if (effectiveNeeded < 8) return webp

        // RIFF chunks occupy payload + 1 pad byte when payload is odd
        val payloadLen = effectiveNeeded - 8
        val paddedPayloadEven = if ((payloadLen and 1) == 1) payloadLen - 1 else payloadLen
        val trailingPad = if (paddedPayloadEven != payloadLen) 1 else 0

        val out = ByteArrayOutputStream(webp.size + needed)
        out.write(webp, 0, webp.size)
        if (prefixPad == 1) out.write(0)
        out.write(byteArrayOf('J'.code.toByte(), 'U'.code.toByte(), 'N'.code.toByte(), 'K'.code.toByte()))
        writeIntLE(out, paddedPayloadEven)
        if (paddedPayloadEven > 0) {
            val spaces = ByteArray(min(paddedPayloadEven, 65536)) { 0x20.toByte() }
            var left = paddedPayloadEven
            while (left > 0) {
                val n = min(left, spaces.size)
                out.write(spaces, 0, n)
                left -= n
            }
        }
        if (trailingPad == 1) out.write(0)

        val result = out.toByteArray()
        // Update RIFF header total size (bytes 4..7, little-endian) = fileSize - 8
        val riffSize = result.size - 8
        result[4] = (riffSize and 0xFF).toByte()
        result[5] = ((riffSize ushr 8) and 0xFF).toByte()
        result[6] = ((riffSize ushr 16) and 0xFF).toByte()
        result[7] = ((riffSize ushr 24) and 0xFF).toByte()
        return result
    }

    private fun writeIntBE(out: ByteArrayOutputStream, value: Int) {
        out.write((value ushr 24) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write(value and 0xFF)
    }

    private fun writeIntLE(out: ByteArrayOutputStream, value: Int) {
        out.write(value and 0xFF)
        out.write((value ushr 8) and 0xFF)
        out.write((value ushr 16) and 0xFF)
        out.write((value ushr 24) and 0xFF)
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024L -> "$bytes B"
            bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
            else -> String.format("%.2f MB", bytes / (1024.0 * 1024.0))
        }
    }
}
