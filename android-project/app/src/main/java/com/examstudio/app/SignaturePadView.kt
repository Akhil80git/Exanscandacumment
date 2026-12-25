package com.examstudio.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Smooth Bezier pressure-style signature canvas with Undo/Redo, ink color selection,
 * stroke thickness control, and whitespace auto-trim export.
 */
class SignaturePadView(context: Context) : View(context) {

    data class StrokeSegment(
        val x1: Float,
        val y1: Float,
        val cx: Float,
        val cy: Float,
        val x2: Float,
        val y2: Float,
        val width: Float,
        val color: Int
    )

    private data class Stroke(val segments: MutableList<StrokeSegment>, val color: Int, val baseWidth: Float)

    private val strokes = mutableListOf<Stroke>()
    private val redoStack = mutableListOf<Stroke>()
    private var activeStroke: Stroke? = null

    private var lastX = 0f
    private var lastY = 0f
    private var midX = 0f
    private var midY = 0f
    private var lastTime = 0L
    private var smoothedVelocity = 0f

    private var inkColor: Int = Color.parseColor("#0A0A0A")
    private var strokeThickness: Float = 9f

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val guidePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CBD5E1")
        strokeWidth = 2f
        style = Paint.Style.STROKE
    }

    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#94A3B8")
        textSize = 36f
        textAlign = Paint.Align.CENTER
    }

    private val tempPath = Path()
    var onStrokeChanged: (() -> Unit)? = null

    init {
        setBackgroundColor(Color.WHITE)
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun setInkColor(color: Int) {
        inkColor = color
    }

    fun setStrokeThickness(thicknessPx: Float) {
        strokeThickness = thicknessPx.coerceIn(2f, 28f)
    }

    fun canUndo(): Boolean = strokes.isNotEmpty()
    fun canRedo(): Boolean = redoStack.isNotEmpty()
    fun isEmpty(): Boolean = strokes.isEmpty()

    fun undo() {
        if (strokes.isNotEmpty()) {
            redoStack.add(strokes.removeAt(strokes.lastIndex))
            invalidate()
            onStrokeChanged?.invoke()
        }
    }

    fun redo() {
        if (redoStack.isNotEmpty()) {
            strokes.add(redoStack.removeAt(redoStack.lastIndex))
            invalidate()
            onStrokeChanged?.invoke()
        }
    }

    fun clear() {
        strokes.clear()
        redoStack.clear()
        activeStroke = null
        invalidate()
        onStrokeChanged?.invoke()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        val now = event.eventTime

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                redoStack.clear()
                val stroke = Stroke(mutableListOf(), inkColor, strokeThickness)
                activeStroke = stroke
                strokes.add(stroke)
                lastX = x
                lastY = y
                midX = x
                midY = y
                lastTime = now
                smoothedVelocity = 0f
                // Draw a tiny dot so quick taps are preserved
                stroke.segments.add(StrokeSegment(x, y, x, y, x + 0.1f, y + 0.1f, strokeThickness, inkColor))
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val stroke = activeStroke ?: return false
                val dist = hypot((x - lastX).toDouble(), (y - lastY).toDouble()).toFloat()
                if (dist < 1.5f) return true
                val dt = max(1L, now - lastTime).toFloat()
                val instVel = dist / dt
                smoothedVelocity = smoothedVelocity * 0.7f + instVel * 0.3f
                // Faster motion produces slightly thinner ink line (natural pen feel)
                val pressureFactor = (1.15f - smoothedVelocity * 0.18f).coerceIn(0.45f, 1.15f)
                val segWidth = stroke.baseWidth * pressureFactor

                val newMidX = (lastX + x) * 0.5f
                val newMidY = (lastY + y) * 0.5f
                stroke.segments.add(StrokeSegment(midX, midY, lastX, lastY, newMidX, newMidY, segWidth, stroke.color))
                midX = newMidX
                midY = newMidY
                lastX = x
                lastY = y
                lastTime = now
                invalidate()
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                val stroke = activeStroke
                if (stroke != null) {
                    stroke.segments.add(StrokeSegment(midX, midY, lastX, lastY, x, y, stroke.baseWidth * 0.85f, stroke.color))
                }
                activeStroke = null
                invalidate()
                onStrokeChanged?.invoke()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()

        // Clean baseline guide line when empty or drawing
        val guideY = h * 0.74f
        canvas.drawLine(w * 0.08f, guideY, w * 0.92f, guideY, guidePaint)

        if (strokes.isEmpty()) {
            canvas.drawText("Sign here with finger or stylus", w * 0.5f, h * 0.48f, hintPaint)
        }

        for (stroke in strokes) {
            for (seg in stroke.segments) {
                paint.color = seg.color
                paint.strokeWidth = seg.width
                tempPath.reset()
                tempPath.moveTo(seg.x1, seg.y1)
                tempPath.quadTo(seg.cx, seg.cy, seg.x2, seg.y2)
                canvas.drawPath(tempPath, paint)
            }
        }
    }

    /**
     * Renders strokes onto a pure white Bitmap with optional whitespace auto-trim and neat padding.
     */
    fun exportBitmap(autoTrim: Boolean = true, paddingPx: Int = 24): Bitmap? {
        if (strokes.isEmpty() || width <= 0 || height <= 0) return null

        val raw = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(raw)
        canvas.drawColor(Color.WHITE)

        val bounds = RectF(Float.MAX_VALUE, Float.MAX_VALUE, Float.MIN_VALUE, Float.MIN_VALUE)
        for (stroke in strokes) {
            for (seg in stroke.segments) {
                paint.color = seg.color
                paint.strokeWidth = seg.width
                tempPath.reset()
                tempPath.moveTo(seg.x1, seg.y1)
                tempPath.quadTo(seg.cx, seg.cy, seg.x2, seg.y2)
                canvas.drawPath(tempPath, paint)

                val half = seg.width * 0.6f
                bounds.left = min(bounds.left, min(seg.x1, min(seg.cx, seg.x2)) - half)
                bounds.top = min(bounds.top, min(seg.y1, min(seg.cy, seg.y2)) - half)
                bounds.right = max(bounds.right, max(seg.x1, max(seg.cx, seg.x2)) + half)
                bounds.bottom = max(bounds.bottom, max(seg.y1, max(seg.cy, seg.y2)) + half)
            }
        }

        if (!autoTrim || bounds.left >= bounds.right || bounds.top >= bounds.bottom) {
            return raw
        }

        val left = max(0, (bounds.left - paddingPx).toInt())
        val top = max(0, (bounds.top - paddingPx).toInt())
        val right = min(raw.width, (bounds.right + paddingPx).toInt())
        val bottom = min(raw.height, (bounds.bottom + paddingPx).toInt())
        val cw = max(1, right - left)
        val ch = max(1, bottom - top)
        val cropped = Bitmap.createBitmap(raw, left, top, cw, ch)
        if (cropped !== raw) raw.recycle()
        return cropped
    }
}
