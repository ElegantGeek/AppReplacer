package com.elegantgeek.appreplacer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.PathInterpolator

/**
 * 球长成卡片的过场。以前这段画在 DockView 里，被底栏那 86dp 的高度裁掉，
 * 所以看起来像“先全消失、再蹦出一张卡片”。这里单独一层全屏 View，画真正的膨胀。
 */
class MorphView(context: Context) : View(context) {

    var skin: Skin = Skin(true)
        set(v) { field = v; invalidate() }

    private var progress = 0f
    private var from = RectF()
    private var target = RectF()
    private var fromRadius = 0f
    private var toRadius = 0f
    private var backdrop: android.graphics.Bitmap? = null
    private var animator: ValueAnimator? = null
    private var done: (() -> Unit)? = null
    private var cancelled = false

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val photo = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        isClickable = false
        visibility = GONE
    }

    fun expand(fromRect: RectF, toRect: RectF, fromR: Float, toR: Float,
               backdropBitmap: android.graphics.Bitmap?, onDone: () -> Unit) {
        cancelled = false
        animator?.cancel()
        from.set(fromRect)
        target.set(toRect)
        fromRadius = fromR
        toRadius = toR
        backdrop = backdropBitmap
        done = onDone
        progress = 0f
        visibility = VISIBLE
        invalidate()
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 460
            interpolator = PathInterpolator(0.18f, 0.9f, 0.1f, 1f)
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    visibility = GONE
                    if (!cancelled) done?.invoke()
                }
            })
            start()
        }
    }

    fun cancel() {
        cancelled = true
        animator?.cancel()
        visibility = GONE
    }

    private fun mixColor(a: Int, b: Int, f: Float): Int = Color.argb(
        (Color.alpha(a) * (1f - f) + Color.alpha(b) * f).toInt(),
        (Color.red(a) * (1f - f) + Color.red(b) * f).toInt(),
        (Color.green(a) * (1f - f) + Color.green(b) * f).toInt(),
        (Color.blue(a) * (1f - f) + Color.blue(b) * f).toInt()
    )

    override fun onDraw(canvas: Canvas) {
        if (progress <= 0f || progress >= 1f) return
        val t = progress
        val rect = RectF(
            from.left + (target.left - from.left) * t,
            from.top + (target.top - from.top) * t,
            from.right + (target.right - from.right) * t,
            from.bottom + (target.bottom - from.bottom) * t
        )
        val radius = fromRadius * (1f - t) + toRadius * t

        // 影子后段才出来，前面像个圆球
        if (t > 0.25f) {
            shadow.color = if (skin.night) 0x55000000 else 0x2A000000
            shadow.setShadowLayer(context.dp(26f) * t, 0f, context.dp(12f) * t, shadow.color)
            canvas.drawRoundRect(rect, radius, radius, shadow)
            shadow.clearShadowLayer()
        }

        // 背后的模糊图，按当前矩形位置裁一块贴进去
        val bmp = backdrop
        if (bmp != null) {
            val screenW = context.resources.displayMetrics.widthPixels
            val screenH = context.resources.displayMetrics.heightPixels
            val sx = bmp.width.toFloat() / screenW
            val sy = bmp.height.toFloat() / screenH
            val src = Rect(
                (rect.left * sx).toInt().coerceIn(0, bmp.width - 1),
                (rect.top * sy).toInt().coerceIn(0, bmp.height - 1),
                (rect.right * sx).toInt().coerceIn(1, bmp.width),
                (rect.bottom * sy).toInt().coerceIn(1, bmp.height)
            )
            val path = Path().apply { addRoundRect(rect, radius, radius, Path.Direction.CW) }
            canvas.save()
            canvas.clipPath(path)
            canvas.drawBitmap(bmp, src, rect, photo)
            canvas.restore()
        }

        fill.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            intArrayOf(skin.glassTop, mixColor(skin.glassTop, skin.glassBottom, 0.42f), skin.glassBottom),
            floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, radius, radius, fill)
        fill.shader = null

        rim.color = skin.highlight
        rim.strokeWidth = context.dp(1.2f)
        rim.style = Paint.Style.STROKE
        canvas.drawRoundRect(rect, radius, radius, rim)
        rim.style = Paint.Style.FILL

        // 顶边亮线
        val hp = Paint(Paint.ANTI_ALIAS_FLAG)
        hp.shader = LinearGradient(rect.left + radius, 0f, rect.right - radius, 0f,
            intArrayOf(Color.TRANSPARENT, skin.highlight, Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
        canvas.drawRect(rect.left + radius, rect.top, rect.right - radius, rect.top + context.dp(1f), hp)
    }
}
