package com.elegantgeek.appreplacer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import kotlin.math.min

/** 抓取会话的悬浮球视图（原 MarkOverlay 中的独立控件，随抓取卡片复用）。 */
internal class MarkBallView(context: Context) : View(context) {
    var skin: Skin = Skin(true)
        set(value) { field = value; invalidate() }

    init {
        isClickable = true
        isFocusable = true
        elevation = 0f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(context.dpi(56f), context.dpi(56f))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val cx = w / 2f
        val cy = h / 2f
        val r = min(w, h) / 2f - context.dp(2f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)

        // 浮层拿不到屏幕背影，用半透明玻璃底色模拟同一套材质：
        // 上面偏亮、下面压深，能透出一点当前应用的颜色。
        p.shader = RadialGradient(
            cx, cy - r * 0.35f, r * 1.18f,
            if (skin.night) intArrayOf(0xE62A2D33.toInt(), 0xE616181C.toInt())
            else intArrayOf(0xE2F7F9FB.toInt(), 0xDAEEF2F6.toInt()),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, p)
        p.shader = null

        // 和底部导航球同档的白色玻璃雾，避免浮球在纯白页面上变灰。
        val veil = Paint(Paint.ANTI_ALIAS_FLAG)
        veil.color = if (skin.night) 0x1AFFFFFF else 0x3DFFFFFF
        canvas.drawCircle(cx, cy, r, veil)

        // 一层薄柔光 + 一颗小镜面高光，不做整颗球的上下渐变。
        val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
        sheen.shader = RadialGradient(
            cx - r * 0.36f, cy - r * 0.42f, r * 1.15f,
            intArrayOf(if (skin.night) 0x38FFFFFF else 0x5AFFFFFF, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, sheen)
        sheen.shader = RadialGradient(
            cx - r * 0.43f, cy - r * 0.48f, r * 0.17f,
            intArrayOf(if (skin.night) 0x99FFFFFF.toInt() else 0xD0FFFFFF.toInt(), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, sheen)

        // 只在边缘压一圈薄暗，中心保持通透。
        val edgeShade = Paint(Paint.ANTI_ALIAS_FLAG)
        edgeShade.shader = RadialGradient(
            cx, cy, r * 0.70f,
            intArrayOf(Color.TRANSPARENT, if (skin.night) 0x12000000 else 0x06000000),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, edgeShade)

        // 底部一点很淡的透射光。
        val caustic = Paint(Paint.ANTI_ALIAS_FLAG)
        caustic.shader = RadialGradient(
            cx - r * 0.16f, cy + r * 0.54f, r * 0.46f,
            intArrayOf(if (skin.night) 0x1AFFFFFF else 0x1EFFFFFF, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, caustic)

        // 单圈渐变收边：和底部导航球同一套语言，不再叠内环。
        val rim = Paint(Paint.ANTI_ALIAS_FLAG)
        rim.style = Paint.Style.STROKE
        rim.strokeWidth = context.dp(1.0f)
        rim.shader = LinearGradient(
            cx - r, cy - r, cx + r, cy + r,
            if (skin.night) intArrayOf(0x88FFFFFF.toInt(), 0x20FFFFFF, 0x2A000000)
            else intArrayOf(0xCCFFFFFF.toInt(), 0x2AFFFFFF, 0x26000000),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r - context.dp(0.45f), rim)

        // 星芒在球里留出呼吸位，不再顶到收边。
        Sparkle.draw(context, canvas, cx, cy, r * 0.78f, skin.night)
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }
}
