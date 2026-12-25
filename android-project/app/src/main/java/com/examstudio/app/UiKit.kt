package com.examstudio.app

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Lightweight dark glassmorphism UI helper kit (#070A10 base, #0F172A card, #1E293B 1dp border,
 * #10B981 emerald primary, #0EA5E9 sky-blue secondary, #8B5CF6 purple accent).
 */
object UiKit {

    const val BG_BASE = 0xFF070A10.toInt()
    const val BG_CARD = 0xFF0F172A.toInt()
    const val BG_INPUT = 0xFF131C30.toInt()
    const val BORDER = 0xFF1E293B.toInt()
    const val BORDER_ACTIVE = 0xFF10B981.toInt()
    const val TEXT_PRIMARY = 0xFFF8FAFC.toInt()
    const val TEXT_SECONDARY = 0xFF94A3B8.toInt()
    const val TEXT_MUTED = 0xFF64748B.toInt()
    const val EMERALD = 0xFF10B981.toInt()
    const val EMERALD_DARK = 0xFF064E3B.toInt()
    const val SKY = 0xFF0EA5E9.toInt()
    const val PURPLE = 0xFF8B5CF6.toInt()
    const val ROSE = 0xFFF43F5E.toInt()
    const val AMBER = 0xFFF59E0B.toInt()

    fun dp(ctx: Context, value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), ctx.resources.displayMetrics).toInt()

    fun roundedBg(fill: Int, radiusDp: Int, ctx: Context, strokeColor: Int? = null, strokeDp: Int = 1): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, radiusDp).toFloat()
            setColor(fill)
            if (strokeColor != null) {
                setStroke(dp(ctx, strokeDp), strokeColor)
            }
        }
    }

    fun card(ctx: Context, padDp: Int = 14): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(BG_CARD, 16, ctx, BORDER, 1)
            val p = dp(ctx, padDp)
            setPadding(p, p, p, p)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(ctx, 12)
            }
        }
    }

    fun label(ctx: Context, text: String, sizeSp: Float = 13f, color: Int = TEXT_PRIMARY, bold: Boolean = false): TextView {
        return TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            setTextColor(color)
            if (bold) typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        }
    }

    fun sectionTitle(ctx: Context, text: String): TextView {
        return label(ctx, text, 13.5f, TEXT_PRIMARY, true).apply {
            setPadding(0, 0, 0, dp(ctx, 8))
        }
    }

    fun subtleNote(ctx: Context, text: String): TextView {
        return label(ctx, text, 11.5f, TEXT_SECONDARY, false).apply {
            setPadding(0, dp(ctx, 4), 0, dp(ctx, 4))
        }
    }

    fun primaryButton(ctx: Context, text: String, color: Int = EMERALD, onClick: () -> Unit): Button {
        return Button(ctx).apply {
            this.text = text
            isAllCaps = false
            setTextColor(if (color == EMERALD || color == SKY) 0xFF041016.toInt() else Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            background = roundedBg(color, 12, ctx)
            minimumHeight = dp(ctx, 46)
            setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 10))
            setOnClickListener { onClick() }
        }
    }

    fun secondaryButton(ctx: Context, text: String, onClick: () -> Unit): Button {
        return Button(ctx).apply {
            this.text = text
            isAllCaps = false
            setTextColor(TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            background = roundedBg(BG_INPUT, 10, ctx, BORDER, 1)
            minimumHeight = dp(ctx, 40)
            setPadding(dp(ctx, 12), dp(ctx, 6), dp(ctx, 12), dp(ctx, 6))
            setOnClickListener { onClick() }
        }
    }

    fun chip(ctx: Context, text: String, active: Boolean, activeColor: Int = EMERALD, onClick: () -> Unit): TextView {
        return TextView(ctx).apply {
            this.text = text
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            typeface = Typeface.create(Typeface.SANS_SERIF, if (active) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (active) 0xFF041016.toInt() else TEXT_PRIMARY)
            background = roundedBg(
                if (active) activeColor else BG_INPUT,
                10,
                ctx,
                if (active) activeColor else BORDER,
                1
            )
            setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                rightMargin = dp(ctx, 6)
            }
        }
    }

    fun input(ctx: Context, hint: String, numeric: Boolean = false, decimal: Boolean = false): EditText {
        return EditText(ctx).apply {
            this.hint = hint
            setHintTextColor(TEXT_MUTED)
            setTextColor(TEXT_PRIMARY)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            background = roundedBg(BG_INPUT, 10, ctx, BORDER, 1)
            setPadding(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 10))
            inputType = when {
                decimal -> InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
                numeric -> InputType.TYPE_CLASS_NUMBER
                else -> InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
            }
            isSingleLine = true
        }
    }

    fun row(ctx: Context, gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout {
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            this.gravity = gravity
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    fun chipStrip(ctx: Context): Pair<HorizontalScrollView, LinearLayout> {
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val scroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(inner)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(ctx, 6)
            }
        }
        return scroll to inner
    }

    fun spacer(ctx: Context, widthDp: Int = 8, heightDp: Int = 0): View {
        return View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(ctx, widthDp), dp(ctx, heightDp))
        }
    }

    fun weightLp(weight: Float = 1f, marginEndDp: Int = 0, ctx: Context? = null): LinearLayout.LayoutParams {
        return LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
            if (marginEndDp > 0 && ctx != null) rightMargin = dp(ctx, marginEndDp)
        }
    }
}
