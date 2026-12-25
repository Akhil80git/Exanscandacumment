package com.examstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Pure Android SDK PDF Studio Engine:
 * - Multi-page Image -> PDF with optional B&W scan filter
 * - Existing PDF import + re-compression via PdfRenderer
 * - Exact target KB/MB compression & safe PDF comment padding
 * - Passport Photo Sheet Generator (4x6 inch or A4 with faint cut lines)
 */
object PdfStudioEngine {

    enum class SheetPaper(val label: String, val widthPx: Int, val heightPx: Int) {
        PHOTO_4X6("4×6 inch", 1200, 1800), // 300 DPI
        A4("A4 Sheet", 2480, 3508)         // 300 DPI
    }

    data class PdfBuildResult(
        val bytes: ByteArray,
        val pageCount: Int,
        val actionNote: String
    )

    /**
     * Imports pages from an existing PDF URI into Bitmaps using native PdfRenderer.
     */
    fun importPdfPages(context: Context, uri: Uri, maxPages: Int = 20, maxSidePx: Int = 1800): List<Bitmap> {
        val tempFile = File(context.cacheDir, "import_${System.currentTimeMillis()}.pdf")
        val pages = mutableListOf<Bitmap>()
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempFile).use { output -> input.copyTo(output) }
            } ?: return emptyList()

            ParcelFileDescriptor.open(tempFile, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                PdfRenderer(pfd).use { renderer ->
                    val count = min(renderer.pageCount, maxPages)
                    for (i in 0 until count) {
                        renderer.openPage(i).use { page ->
                            val scale = min(
                                maxSidePx.toFloat() / max(1, page.width),
                                maxSidePx.toFloat() / max(1, page.height)
                            ).coerceIn(1f, 3f)
                            val w = max(1, (page.width * scale).roundToInt())
                            val h = max(1, (page.height * scale).roundToInt())
                            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            bmp.eraseColor(Color.WHITE)
                            page.render(bmp, null, null, PdfRenderer.PAGE_RENDER_MODE_FOR_DISPLAY)
                            pages.add(bmp)
                        }
                    }
                }
            }
        } finally {
            tempFile.delete()
        }
        return pages
    }

    /**
     * Builds a clean multi-page PDF and optionally targets an exact byte size (compress or pad).
     */
    fun buildPdf(
        pages: List<Bitmap>,
        applyBwScan: Boolean,
        targetBytes: Long?
    ): PdfBuildResult {
        require(pages.isNotEmpty()) { "Add at least one page to create a PDF." }

        val prepared = pages.map { bmp ->
            if (applyBwScan) {
                SignatureCleaner.clean(bmp, SignatureCleaner.CleanMode.DOC_SCAN_BW, brightness = 18, contrast = 42, preserveInkHue = false)
            } else {
                bmp
            }
        }

        try {
            if (targetBytes == null) {
                val bytes = renderPdfBytes(prepared, quality = 85, maxSidePx = 1800)
                return PdfBuildResult(bytes, prepared.size, "PDF created (${prepared.size} page${if (prepared.size > 1) "s" else ""})")
            }

            val target = targetBytes.coerceIn(10L * 1024L, 50L * 1024L * 1024L).toInt()
            val highBytes = renderPdfBytes(prepared, quality = 95, maxSidePx = 2000)

            if (highBytes.size == target) {
                return PdfBuildResult(highBytes, prepared.size, "Exact target matched")
            }

            if (highBytes.size < target) {
                val padded = padPdfWithComment(highBytes, target)
                return PdfBuildResult(padded, prepared.size, "Increased PDF to target")
            }

            // Compress by trying JPEG quality and then max page dimension
            val dimSteps = intArrayOf(1800, 1400, 1100, 880, 700, 560)
            var best = highBytes
            for (maxDim in dimSteps) {
                var low = 18
                var high = 92
                var fitBytes: ByteArray? = null
                while (low <= high) {
                    val mid = (low + high) / 2
                    val candidate = renderPdfBytes(prepared, quality = mid, maxSidePx = maxDim)
                    if (candidate.size <= target) {
                        fitBytes = candidate
                        best = candidate
                        low = mid + 1
                    } else {
                        if (candidate.size < best.size) best = candidate
                        high = mid - 1
                    }
                }
                if (fitBytes != null) {
                    val finalOut = if (target - fitBytes.size > 20 && target - fitBytes.size <= target / 6) {
                        padPdfWithComment(fitBytes, target)
                    } else {
                        fitBytes
                    }
                    return PdfBuildResult(finalOut, prepared.size, "Compressed PDF to target")
                }
            }

            return PdfBuildResult(best, prepared.size, "Compressed to smallest size")
        } finally {
            if (applyBwScan) {
                prepared.forEachIndexed { idx, bmp ->
                    if (bmp !== pages[idx]) bmp.recycle()
                }
            }
        }
    }

    private fun renderPdfBytes(pages: List<Bitmap>, quality: Int, maxSidePx: Int): ByteArray {
        val doc = PdfDocument()
        try {
            pages.forEachIndexed { idx, src ->
                // A4 portrait at 72 dpi = 595 x 842 pts (landscape if wide)
                val isLandscape = src.width > src.height
                val pageW = if (isLandscape) 842 else 595
                val pageH = if (isLandscape) 595 else 842

                val pageInfo = PdfDocument.PageInfo.Builder(pageW, pageH, idx + 1).create()
                val page = doc.startPage(pageInfo)
                val canvas = page.canvas
                canvas.drawColor(Color.WHITE)

                val downsampled = scaleDown(src, maxSidePx)
                // Re-encode via JPEG into compact bitmap before placing on PdfDocument canvas
                val jpgBytes = ImageSizeEngine.encodeBitmap(downsampled, ImageSizeEngine.OutputFormat.JPG, quality)
                if (downsampled !== src) downsampled.recycle()
                val compactBmp = android.graphics.BitmapFactory.decodeByteArray(jpgBytes, 0, jpgBytes.size)

                val margin = 18f
                val availW = pageW - margin * 2f
                val availH = pageH - margin * 2f
                val scale = min(availW / compactBmp.width, availH / compactBmp.height)
                val drawW = compactBmp.width * scale
                val drawH = compactBmp.height * scale
                val left = (pageW - drawW) / 2f
                val top = (pageH - drawH) / 2f

                canvas.drawBitmap(compactBmp, null, RectF(left, top, left + drawW, top + drawH), null)
                compactBmp.recycle()
                doc.finishPage(page)
            }
            val out = ByteArrayOutputStream()
            doc.writeTo(out)
            return out.toByteArray()
        } finally {
            doc.close()
        }
    }

    private fun scaleDown(src: Bitmap, maxSidePx: Int): Bitmap {
        val largest = max(src.width, src.height)
        if (largest <= maxSidePx) return src
        val ratio = maxSidePx.toFloat() / largest.toFloat()
        val w = max(1, (src.width * ratio).roundToInt())
        val h = max(1, (src.height * ratio).roundToInt())
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    /**
     * Safely increases PDF size using valid ISO 32000 PDF comment lines (`% ...`) before `%%EOF`.
     */
    private fun padPdfWithComment(pdf: ByteArray, targetBytes: Int): ByteArray {
        val needed = targetBytes - pdf.size
        if (needed < 4) return pdf
        val marker = "%%EOF".toByteArray(Charsets.US_ASCII)
        val eofIdx = findLastBytes(pdf, marker)
        val insertPos = if (eofIdx > 0) eofIdx else pdf.size

        val out = ByteArrayOutputStream(targetBytes)
        out.write(pdf, 0, insertPos)
        out.write('\n'.code)
        var left = needed - 2 // leading \n and trailing \n
        while (left > 0) {
            val lineLen = min(left, 120)
            if (lineLen == 1) {
                out.write(' '.code)
            } else {
                out.write('%'.code)
                for (i in 1 until lineLen) out.write(' '.code)
            }
            left -= lineLen
            if (left > 0) {
                out.write('\n'.code)
                left -= 1
            }
        }
        out.write('\n'.code)
        out.write(pdf, insertPos, pdf.size - insertPos)
        return out.toByteArray()
    }

    private fun findLastBytes(haystack: ByteArray, needle: ByteArray): Int {
        for (i in haystack.size - needle.size downTo 0) {
            var matched = true
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) {
                    matched = false
                    break
                }
            }
            if (matched) return i
        }
        return -1
    }

    /**
     * Passport Photo Sheet Generator: tiles 4, 6, 8, or 12 copies onto 4x6 inch or A4 at 300 DPI
     * with faint dashed scissor cut lines.
     */
    fun generatePassportSheet(
        photo: Bitmap,
        paper: SheetPaper,
        count: Int
    ): Bitmap {
        val sheet = Bitmap.createBitmap(paper.widthPx, paper.heightPx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.WHITE)

        val (cols, rows) = when (paper) {
            SheetPaper.PHOTO_4X6 -> when (count) {
                4 -> 2 to 2
                6 -> 2 to 3
                8 -> 2 to 4
                else -> 3 to 4
            }
            SheetPaper.A4 -> when (count) {
                4 -> 2 to 2
                6 -> 3 to 2
                8 -> 4 to 2
                else -> 3 to 4
            }
        }

        val outerMargin = (paper.widthPx * 0.04f)
        val gap = (paper.widthPx * 0.025f)
        val cellW = (paper.widthPx - outerMargin * 2 - gap * (cols - 1)) / cols
        val cellH = (paper.heightPx - outerMargin * 2 - gap * (rows - 1)) / rows

        // Standard Indian passport photo ratio 3.5 x 4.5 cm (7:9)
        val targetRatio = 3.5f / 4.5f
        var drawW = cellW
        var drawH = drawW / targetRatio
        if (drawH > cellH) {
            drawH = cellH
            drawW = drawH * targetRatio
        }

        // Crop photo to passport aspect ratio cleanly
        val srcRatio = photo.width.toFloat() / photo.height.toFloat()
        val srcRect = if (srcRatio > targetRatio) {
            val cropW = (photo.height * targetRatio).roundToInt().coerceIn(1, photo.width)
            val x = (photo.width - cropW) / 2
            Rect(x, 0, x + cropW, photo.height)
        } else {
            val cropH = (photo.width / targetRatio).roundToInt().coerceIn(1, photo.height)
            val y = (photo.height - cropH) / 2
            Rect(0, y, photo.width, y + cropH)
        }

        val totalGridW = cols * drawW + (cols - 1) * gap
        val totalGridH = rows * drawH + (rows - 1) * gap
        val startX = (paper.widthPx - totalGridW) / 2f
        val startY = (paper.heightPx - totalGridH) / 2f

        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 100, 116, 139)
            style = Paint.Style.STROKE
            strokeWidth = 2f
            pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f)
        }

        var placed = 0
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                if (placed >= count) break
                val left = startX + c * (drawW + gap)
                val top = startY + r * (drawH + gap)
                val dst = RectF(left, top, left + drawW, top + drawH)
                canvas.drawBitmap(photo, srcRect, dst, null)
                canvas.drawRect(dst, borderPaint)
                placed++
            }
        }

        return sheet
    }
}
