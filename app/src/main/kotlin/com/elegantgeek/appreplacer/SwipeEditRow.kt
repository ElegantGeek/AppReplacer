package com.elegantgeek.appreplacer

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.max

/**
 * 规则 / 标记子卡的手势壳：
 * - 点击 -> 收起整组
 * - 长按 -> 只切换这一条
 * - 左滑 -> 编辑
 * - 右滑 -> 无动作，也不触发点击
 *
 * 不提供任何删除手势；删除只保留在管理态。
 */
class SwipeEditRow(context: Context) : FrameLayout(context) {

    var onTap: (() -> Unit)? = null
    var onLongPress: (() -> Unit)? = null
    var onEdit: (() -> Unit)? = null

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val maxDrag = context.dp(78f)
    private val editHint = TextView(context).apply {
        text = "编辑"
        setTextSize(12f)
        setTextColor(0xFF12A45C.toInt())
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        setPadding(0, 0, context.dpi(24f), 0)
        alpha = 0f
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private var card: View? = null
    private var downRawX = 0f
    private var downRawY = 0f
    private var horizontal = false
    private var longFired = false
    private var lastDx = 0f

    private val longRunnable = Runnable {
        if (!horizontal && !longFired) {
            longFired = true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            onLongPress?.invoke()
        }
    }

    init {
        isClickable = true
        isFocusable = true
        isLongClickable = true
        addView(editHint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun bind(card: View) {
        this.card = card
        addView(card, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> prepareDown(ev)
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.rawX - downRawX
                val dy = ev.rawY - downRawY
                if (!horizontal && abs(dx) > slop && abs(dx) > abs(dy) * 1.25f) {
                    horizontal = true
                    removeCallbacks(longRunnable)
                    applyDrag(dx)
                    return true
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> removeCallbacks(longRunnable)
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                prepareDown(ev)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!horizontal) {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (abs(dx) > slop && abs(dx) > abs(dy) * 1.25f) {
                        horizontal = true
                        removeCallbacks(longRunnable)
                        applyDrag(dx)
                        return true
                    }
                }
                if (horizontal) {
                    applyDrag(ev.rawX - downRawX)
                    return true
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longRunnable)
                if (horizontal) {
                    if (lastDx < -context.dp(36f)) {
                        resetCard(false)
                        onEdit?.invoke()
                    } else {
                        resetCard(true)
                    }
                } else if (!longFired) {
                    performClick()
                }
                horizontal = false
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longRunnable)
                resetCard(true)
                horizontal = false
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTap?.invoke()
        return true
    }

    override fun performLongClick(): Boolean {
        if (longFired) return true
        removeCallbacks(longRunnable)
        longFired = true
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        onLongPress?.invoke()
        return true
    }

    private fun prepareDown(ev: MotionEvent) {
        downRawX = ev.rawX
        downRawY = ev.rawY
        horizontal = false
        longFired = false
        lastDx = 0f
        removeCallbacks(longRunnable)
        postDelayed(longRunnable, 460)
    }

    private fun applyDrag(dx: Float) {
        lastDx = dx
        val c = card ?: return
        if (dx < 0f) {
            val shift = max(dx, -maxDrag)
            c.translationX = shift
            editHint.alpha = (-shift / context.dp(56f)).coerceIn(0f, 1f)
        } else {
            // 右滑不承载任何动作。
            c.translationX = 0f
            editHint.alpha = 0f
        }
    }

    private fun resetCard(animate: Boolean) {
        val c = card ?: return
        if (animate) {
            c.animate().translationX(0f).setDuration(150).start()
            editHint.animate().alpha(0f).setDuration(150).start()
        } else {
            c.translationX = 0f
            editHint.alpha = 0f
        }
    }
}
