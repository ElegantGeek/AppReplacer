package com.elegantgeek.appreplacer

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Rect
import android.graphics.Shader
import android.os.Build
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.DecelerateInterpolator
import android.view.animation.OvershootInterpolator
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 底部悬浮导航：一条三格玻璃胶囊 + 右边一颗星芒球。
 * 整条可拖，选中框跟手并鼓起；长按球，胶囊被吸进球的点里，再从球里吐出管理条。
 */
class DockView(context: Context) : View(context) {

    private val barH = context.dp(62f)
    private val ballD = context.dp(62f)
    private val gap = context.dp(12f)
    private val side = context.dp(22f)
    private val bottom = context.dp(24f)

    var skin: Skin = Skin(true)
        set(v) {
            field = v
            liquid = null
            liquidSrc = null
            liquidKey = ""
            ballLiquid = null
            ballLiquidSrc = null
            ballLiquidKey = ""
            invalidate()
        }

    var labels: List<String> = listOf("规则", "识别", "诊断")
        set(v) { field = v; invalidate() }
    var manageLabels: List<String> = listOf("全选", "取消选择", "删除")
        set(v) { field = v; invalidate() }
    var index: Int = 0
        set(v) { field = v; animateLens(v) }
    var manage: Boolean = false
        set(v) { field = v; invalidate() }
    var ballHidden: Boolean = false
        set(v) {
            field = v
            moveBarTo(v)
            ballAlphaAnimator?.cancel()
            ballAlphaAnimator = ValueAnimator.ofFloat(ballAlpha, if (v) 0f else 1f).apply {
                duration = 220
                addUpdateListener {
                    ballAlpha = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

    /** 只移动胶囊，不动球：点开卡片时胶囊往右滑到正中。 */
    fun moveBarTo(centered: Boolean, duration: Long = 380) {
        shiftAnimator?.cancel()
        shiftAnimator = ValueAnimator.ofFloat(centerShift, if (centered) 1f else 0f).apply {
            this.duration = duration
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                centerShift = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    var onSelect: ((Int) -> Unit)? = null
    var onBallTap: (() -> Unit)? = null
    /** 传当前真实状态，调用方只同步，不再自己取反，避免动画回调把状态翻回去。 */
    var onManageToggle: ((Boolean) -> Unit)? = null
    var onManageAction: ((Int) -> Unit)? = null

    private var lens: Float = 0f
    private var lensAnimator: ValueAnimator? = null
    private var drag = false
    private var navDragging = false
    private var manageTap = false
    private var dragFraction = 0f
    private var tapTarget = 0
    private var downX = 0f
    private var downAt = 0L
    private var moved = false
    private var longFired = false
    private var inBall = false
    private var afterBall = false

    /** 和系统触控阈值一致，避免手指轻微抖动就把轻点误判成拖动。 */
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private var suck = 0f
    private var suckAnimator: ValueAnimator? = null
    private var aborted = false
    private var inSuckIn = false

    private var centerShift = 0f
    private var shiftAnimator: ValueAnimator? = null
    private var ballAlpha = 1f
    private var ballAlphaAnimator: ValueAnimator? = null

    var backdrop: android.graphics.Bitmap? = null
        set(v) {
            field = v
            liquid = null
            liquidSrc = null
            liquidKey = ""
            ballLiquid = null
            ballLiquidSrc = null
            ballLiquidKey = ""
            invalidate()
        }

    private var liquid: Shader? = null
    private var liquidSrc: Bitmap? = null
    private var liquidKey = ""
    private val liquidPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private var ballLiquid: Shader? = null
    private var ballLiquidSrc: Bitmap? = null
    private var ballLiquidKey = ""
    private val ballGlass = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ballSheen = Paint(Paint.ANTI_ALIAS_FLAG)

    private val barRect = RectF()
    private val lensRect = RectF()
    private val ballRect = RectF()

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hi = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ballRim = Paint(Paint.ANTI_ALIAS_FLAG)
    private val barRim = Paint(Paint.ANTI_ALIAS_FLAG)

    private val longPress = Runnable {
        if (!moved && inBall && !ballHidden) {
            longFired = true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            setManageAnimated(!manage)
        }
    }

    init {
        isClickable = true
    }

    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shadowRect = RectF()

    /** 手绘柔影：叠十几层半透明圆角，不依赖软件层，拖动也不掉帧。 */
    private fun softShadow(canvas: Canvas, rect: RectF, radius: Float, blur: Float, color: Int, dy: Float) {
        val layers = 10
        val baseA = Color.alpha(color)
        for (i in layers downTo 1) {
            val f = i.toFloat() / layers
            val grow = blur * f
            shadowPaint.color = Color.argb(
                (baseA * (1f - f) * (1f - f) / 6f).toInt().coerceAtLeast(0),
                Color.red(color), Color.green(color), Color.blue(color)
            )
            shadowRect.set(rect.left - grow, rect.top - grow + dy, rect.right + grow, rect.bottom + grow + dy)
            canvas.drawRoundRect(shadowRect, radius + grow, radius + grow, shadowPaint)
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(w, (barH + bottom).toInt())
    }

    private fun barWidth(): Float = width - side * 2 - ballD - gap

    /** 球藏起来后，胶囊真正的居中位移（不是按球宽瞎推）。 */
    private fun barShiftPx(): Float = ((width - barWidth()) / 2f - side).coerceAtLeast(0f)

    private fun ballLeft(): Float = width - side - ballD

    private fun itemWidth(): Float = barWidth() / (if (manage) manageLabels.size else labels.size)

    private fun itemCount(): Int = if (manage) manageLabels.size else labels.size

    /** 手指所在格子的连续边界坐标：0 = 第一格左边，1 = 第二格左边。 */
    private fun rawFraction(x: Float): Float {
        val iw = itemWidth()
        if (iw <= 0f) return 0f
        val left = side + centerShift * barShiftPx()
        return (x - left) / iw
    }

    /** 按下位置属于哪一格。用 floor，不能 round：格子中心在边界坐标的 x.5。 */
    private fun cellAt(x: Float): Int {
        val n = itemCount()
        if (n <= 1) return 0
        return floor(rawFraction(x)).toInt().coerceIn(0, n - 1)
    }

    private fun barLeft(): Float = side + centerShift * barShiftPx()
    private fun barRight(): Float = barLeft() + barWidth()

    /**
     * 命中测试：只有落在胶囊内部（横向在条内、纵向在 barH 内）才算一格。
     * 两侧空白、底部 24dp 留白、球隐藏后右侧空区都不接手势，
     * 否则 coerceIn 会把它们归到首格 / 末格，造成点空白就切页。
     */
    private fun hitCell(x: Float, y: Float): Int {
        if (y < 0f || y > barH) return -1
        if (x < barLeft() || x > barRight()) return -1
        return cellAt(x)
    }

    /**
     * 拖动时让镜片中心跟着手指，而不是跟到手指右边半格。
     * 镜片绘制以“格中心”为 f=i；手指在格中心时 rawFraction=i+0.5，所以这里减 0.5。
     */
    private fun lensFractionAt(x: Float): Float {
        val n = itemCount()
        if (n <= 1) return 0f
        return (rawFraction(x) - 0.5f).coerceIn(0f, (n - 1).toFloat())
    }

    private fun dp1(): Float = context.dp(1f)

    override fun onDraw(canvas: Canvas) {
        if (width == 0) return
        val shift = centerShift * barShiftPx()
        barRect.set(side + shift, 0f, side + shift + barWidth(), barH)
        ballRect.set(ballLeft(), 0f, ballLeft() + ballD, ballD)

        // 胶囊从左边一节一节被吃进右边的球；球自己不动、不放大
        drawBar(canvas)
        if (ballAlpha > 0.01f) {
            canvas.saveLayerAlpha(null, (ballAlpha * 255).toInt())
            drawBall(canvas)
            canvas.restore()
        }
    }

    /** 胶囊静止时用 AGSL 透镜；拖动/吸入过程中退回渐变，避免每帧重编着色器。 */
    private fun ensureLiquid(): Shader? {
        if (Build.VERSION.SDK_INT < 33) return null
        if (drag || suck > 0.01f) return null
        if (centerShift < 0.999f && centerShift > 0.001f) return null
        val bmp = backdrop ?: return null
        val w = barWidth()
        if (w <= 0f) return null
        val key = bmp.hashCode().toString() + "|" + barRect.left.toInt() + "|" + w.toInt() + "|" + skin.hashCode() + "|" + manage
        if (liquid != null && liquidSrc === bmp && liquidKey == key) return liquid
        return runCatching {
            val loc = IntArray(2)
            getLocationOnScreen(loc)
            val sx = bmp.width.toFloat() / width
            val sy = bmp.height.toFloat() / context.resources.displayMetrics.heightPixels
            val src = Rect(
                (barRect.left * sx).toInt().coerceIn(0, bmp.width - 1),
                ((loc[1] + barRect.top) * sy).toInt().coerceIn(0, bmp.height - 1),
                (barRect.right * sx).toInt().coerceIn(1, bmp.width),
                ((loc[1] + barRect.bottom) * sy).toInt().coerceIn(1, bmp.height)
            )
            val local = Bitmap.createBitmap(bmp, src.left, src.top, src.width(), src.height())
            val base = skin.glassTop
            val a = if (skin.night) 0.68f else 0.62f
            val tint = Color.argb(
                (Color.alpha(base) * a).toInt(),
                Color.red(base), Color.green(base), Color.blue(base)
            )
            LiquidGlass.build(local, w, barH, barH / 2f, tint, context.dp(10f), context.dp(0.8f)).also {
                liquid = it
                liquidSrc = bmp
                liquidKey = key
            }
        }.getOrNull()
    }

    /** 圆球单独取一块屏幕背影做圆形透镜；缓存键跟球位、皮肤和截图绑定。 */
    private fun ensureBallLiquid(): Shader? {
        if (Build.VERSION.SDK_INT < 33) return null
        val bmp = backdrop ?: return null
        if (ballD <= 0f) return null
        val key = bmp.hashCode().toString() + "|" + ballRect.left.toInt() + "|" + ballRect.top.toInt() + "|" + skin.hashCode()
        if (ballLiquid != null && ballLiquidSrc === bmp && ballLiquidKey == key) return ballLiquid
        return runCatching {
            val loc = IntArray(2)
            getLocationOnScreen(loc)
            val sx = bmp.width.toFloat() / width
            val sy = bmp.height.toFloat() / context.resources.displayMetrics.heightPixels
            val src = Rect(
                (ballRect.left * sx).toInt().coerceIn(0, bmp.width - 1),
                ((loc[1] + ballRect.top) * sy).toInt().coerceIn(0, bmp.height - 1),
                (ballRect.right * sx).toInt().coerceIn(1, bmp.width),
                ((loc[1] + ballRect.bottom) * sy).toInt().coerceIn(1, bmp.height)
            )
            if (src.width() < 2 || src.height() < 2) return null
            val local = Bitmap.createBitmap(bmp, src.left, src.top, src.width(), src.height())
            // 球体比底条再冷半度、再透一点，白底上也能看出玻璃体积。
            val base = if (skin.night) 0xFF30343A.toInt() else 0xFFF7F9FB.toInt()
            val a = if (skin.night) 0.64f else 0.66f
            val tint = Color.argb(
                (255f * a).toInt(),
                Color.red(base), Color.green(base), Color.blue(base)
            )
            LiquidGlass.build(
                local, ballD, ballD, ballD / 2f, tint,
                context.dp(8f), context.dp(0.6f)
            ).also {
                ballLiquid = it
                ballLiquidSrc = bmp
                ballLiquidKey = key
            }
        }.getOrNull()
    }

    private fun drawBar(canvas: Canvas) {
        val r = barH / 2f
        val cut = suck.coerceIn(0f, 1f) * 0.96f
        if (cut >= 0.96f) return
        val visibleLeft = barRect.left + barRect.width() * cut
        if (barRect.right - visibleLeft < dp1()) return

        val clip = Path().apply {
            addRoundRect(RectF(visibleLeft, barRect.top, barRect.right, barRect.bottom), r, r, Path.Direction.CW)
        }
        canvas.save()
        canvas.clipPath(clip)

        softShadow(canvas, barRect, r, context.dp(20f),
            if (skin.night) 0x66000000 else 0x33000000, context.dp(10f))

        val glass = ensureLiquid()
        if (glass != null) {
            liquidPaint.shader = glass
            canvas.drawRoundRect(barRect, r, r, liquidPaint)
            liquidPaint.shader = null
        } else {
            backdrop?.let { bmp ->
                val loc = IntArray(2)
                getLocationOnScreen(loc)
                val sx = bmp.width.toFloat() / width
                val sy = bmp.height.toFloat() / context.resources.displayMetrics.heightPixels
                val src = Rect(
                    (barRect.left * sx).toInt().coerceIn(0, bmp.width - 1),
                    ((loc[1] + barRect.top) * sy).toInt().coerceIn(0, bmp.height - 1),
                    (barRect.right * sx).toInt().coerceIn(1, bmp.width),
                    ((loc[1] + barRect.bottom) * sy).toInt().coerceIn(1, bmp.height)
                )
                canvas.drawBitmap(bmp, src, barRect, Paint(Paint.FILTER_BITMAP_FLAG))
            }
            fill.shader = LinearGradient(
                barRect.left, barRect.top, barRect.right, barRect.bottom,
                intArrayOf(skin.glassTop, mixColor(skin.glassTop, skin.glassBottom, 0.42f), skin.glassBottom),
                floatArrayOf(0f, 0.42f, 1f), Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(barRect, r, r, fill)
            fill.shader = null
        }

        // 顶部内侧一层很薄的湿光，底部内侧收一点暗；和圆球共用同一套玻璃层。
        val barGlow = Paint(Paint.ANTI_ALIAS_FLAG)
        barGlow.shader = LinearGradient(
            barRect.left, barRect.top, barRect.left, barRect.top + context.dp(16f),
            intArrayOf(
                if (skin.night) 0x24FFFFFF else 0x2EFFFFFF,
                Color.TRANSPARENT
            ),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(barRect, r, r, barGlow)
        val barBottomShade = Paint(Paint.ANTI_ALIAS_FLAG)
        barBottomShade.shader = LinearGradient(
            barRect.left, barRect.bottom - context.dp(14f), barRect.left, barRect.bottom,
            intArrayOf(Color.TRANSPARENT, if (skin.night) 0x1A000000 else 0x0E000000),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(barRect, r, r, barBottomShade)

        // 顶部一道高光
        hi.shader = LinearGradient(
            barRect.left + context.dp(18f), 0f, barRect.right - context.dp(18f), 0f,
            intArrayOf(Color.TRANSPARENT, skin.highlight, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRect(barRect.left + context.dp(18f), barRect.top,
            barRect.right - context.dp(18f), barRect.top + context.dp(1f), hi)
        hi.shader = null

        // 和圆球共用一套单圈渐变收边，让长条不再像一块白色贴纸。
        barRim.style = Paint.Style.STROKE
        barRim.strokeWidth = context.dp(0.9f)
        barRim.shader = LinearGradient(
            barRect.left, barRect.top, barRect.right, barRect.bottom,
            if (skin.night) intArrayOf(0x44FFFFFF, 0x0AFFFFFF, 0x22000000)
            else intArrayOf(0x4DFFFFFF, 0x0EFFFFFF, 0x1A000000),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(barRect, r, r, barRim)
        barRim.shader = null
        barRim.style = Paint.Style.FILL

        // 选中框只在普通导航栏存在。管理栏是三个动作按钮，
        // 不能出现会跟手滑动的“选择框”。
        val iw = itemWidth()
        val f = if (drag) dragFraction else lens
        if (!manage) {
            // 镜片收窄一点，给标签留出呼吸位；只有真正横向拖动时才轻微鼓起。
            val lensW = iw - iw * 0.16f + if (navDragging) context.dp(6f) else 0f
            val lensH = barH - context.dp(16f) + if (navDragging) context.dp(5f) else 0f
            lensRect.set(
                barRect.left + f * iw + (iw - lensW) / 2f,
                (barH - lensH) / 2f,
                barRect.left + f * iw + (iw + lensW) / 2f,
                (barH + lensH) / 2f
            )
            // 镜片下面先铺一层很淡的柔影，让它在底条上真正浮起来；
            // 镜片本身保持清透，不再靠一块实心白来当选中态。
            softShadow(
                canvas, lensRect, lensRect.height() / 2f, context.dp(9f),
                if (skin.night) 0x33000000 else 0x0D000000, context.dp(1f)
            )

            val lensPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            lensPaint.shader = LinearGradient(
                lensRect.left, lensRect.top, lensRect.left, lensRect.bottom,
                if (skin.night) intArrayOf(0x3AFFFFFF, 0x08FFFFFF)
                else intArrayOf(0x66FFFFFF, 0x1FFFFFFF),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(lensRect, lensRect.height() / 2f, lensRect.height() / 2f, lensPaint)

            // 镜片边缘用同一套渐变收边：上亮下暗，只留一圈。
            val lensRim = Paint(Paint.ANTI_ALIAS_FLAG)
            lensRim.style = Paint.Style.STROKE
            lensRim.strokeWidth = context.dp(0.8f)
            lensRim.shader = LinearGradient(
                lensRect.left, lensRect.top, lensRect.right, lensRect.bottom,
                if (skin.night) intArrayOf(0x8CFFFFFF.toInt(), 0x2AFFFFFF, 0x1A000000)
                else intArrayOf(0xD9FFFFFF.toInt(), 0x3DFFFFFF, 0x14000000),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(lensRect, lensRect.height() / 2f, lensRect.height() / 2f, lensRim)
            lensRim.shader = null
            lensRim.style = Paint.Style.FILL

            // 镜片顶部内侧一条短高光，让选中状态像玻璃浮起来。
            val lensTop = Paint(Paint.ANTI_ALIAS_FLAG)
            lensTop.shader = LinearGradient(
                lensRect.left + context.dp(18f), 0f, lensRect.right - context.dp(18f), 0f,
                intArrayOf(Color.TRANSPARENT, if (skin.night) 0x88FFFFFF.toInt() else 0xCCFFFFFF.toInt(), Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRect(
                lensRect.left + context.dp(18f), lensRect.top + context.dp(1.2f),
                lensRect.right - context.dp(18f), lensRect.top + context.dp(2.4f),
                lensTop
            )

            // 镜片底部内侧收一点暗，托住整块玻璃。
            val lensBottom = Paint(Paint.ANTI_ALIAS_FLAG)
            lensBottom.shader = LinearGradient(
                lensRect.left, lensRect.bottom - context.dp(10f), lensRect.left, lensRect.bottom,
                intArrayOf(Color.TRANSPARENT, if (skin.night) 0x1A000000 else 0x0E000000),
                null, Shader.TileMode.CLAMP
            )
            canvas.save()
            canvas.clipPath(Path().apply {
                addRoundRect(lensRect, lensRect.height() / 2f, lensRect.height() / 2f, Path.Direction.CW)
            })
            canvas.drawRoundRect(lensRect, lensRect.height() / 2f, lensRect.height() / 2f, lensBottom)
            canvas.restore()

            // 液滴里的一点柔光，像光被玻璃聚了一下
            val glow = Paint(Paint.ANTI_ALIAS_FLAG)
            glow.shader = RadialGradient(
                lensRect.centerX(), lensRect.top + lensRect.height() * 0.28f, lensRect.width() * 0.72f,
                intArrayOf(if (skin.night) 0x38FFFFFF else 0x50FFFFFF, Color.TRANSPARENT),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(lensRect, lensRect.height() / 2f, lensRect.height() / 2f, glow)
        }

        // 标签
        label.textSize = context.dp(13.5f)
        label.isAntiAlias = true
        val list = if (manage) manageLabels else labels
        for (i in list.indices) {
            val cx = barRect.left + iw * (i + 0.5f)
            val on = !manage && abs(f - i) < 0.5f
            label.color = when {
                manage -> skin.ink
                on -> skin.ink
                else -> skin.soft
            }
            label.typeface = if (on) android.graphics.Typeface.DEFAULT_BOLD else android.graphics.Typeface.DEFAULT
            val tw = label.measureText(list[i])
            canvas.drawText(list[i], cx - tw / 2f, barH / 2f - (label.ascent() + label.descent()) / 2f, label)
        }
        canvas.restore()
    }

    /** 从球里把胶囊吐出来；管理条靠这个换内容。 */
    fun revealBar(duration: Long = 460) {
        suckAnimator?.cancel()
        suckAnimator = ValueAnimator.ofFloat(suck, 0f).apply {
            this.duration = duration
            interpolator = OvershootInterpolator(1.1f)
            addUpdateListener {
                suck = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /** 卡片被中途关掉时，把吃到一半的胶囊放回来。 */
    fun resetBar() {
        if (suck <= 0.01f) return
        revealBar(260)
    }

    private fun drawBall(canvas: Canvas) {
        val cx = ballRect.centerX()
        val cy = ballRect.centerY()
        val r = ballD / 2f

        // 真玻璃球：有屏幕背影时用 AGSL 圆形透镜，透出背后的折射；
        // 取不到背影时退回半透明玻璃渐变，仍然保留通透感。
        val glass = ensureBallLiquid()
        if (glass != null) {
            ballGlass.shader = glass
            canvas.save()
            canvas.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
            canvas.drawCircle(cx, cy, r, ballGlass)
            canvas.restore()
            ballGlass.shader = null
        } else {
            backdrop?.let { bmp ->
                val loc = IntArray(2)
                getLocationOnScreen(loc)
                val sx = bmp.width.toFloat() / width
                val sy = bmp.height.toFloat() / context.resources.displayMetrics.heightPixels
                val src = Rect(
                    (ballRect.left * sx).toInt().coerceIn(0, bmp.width - 1),
                    ((loc[1] + ballRect.top) * sy).toInt().coerceIn(0, bmp.height - 1),
                    (ballRect.right * sx).toInt().coerceIn(1, bmp.width),
                    ((loc[1] + ballRect.bottom) * sy).toInt().coerceIn(1, bmp.height)
                )
                canvas.save()
                canvas.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
                canvas.drawBitmap(bmp, src, ballRect, Paint(Paint.FILTER_BITMAP_FLAG))
                canvas.restore()
            }
            val veil = Paint(Paint.ANTI_ALIAS_FLAG)
            veil.shader = LinearGradient(
                cx - r, cy - r, cx + r, cy + r,
                if (skin.night) intArrayOf(0xA6202228.toInt(), 0x8C141619.toInt(), 0xA6202228.toInt())
                else intArrayOf(0xE2F7F9FB.toInt(), 0xDAEEF2F6.toInt(), 0xDAEDF1F5.toInt()),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, veil)
        }

        // 用同一层很薄的白色玻璃雾把球的亮度拉回和长条同一档；
        // 它只做整体归一，不改变背后折射的方向。
        val ballVeil = Paint(Paint.ANTI_ALIAS_FLAG)
        ballVeil.color = if (skin.night) 0x1AFFFFFF else 0x4DFFFFFF
        canvas.save()
        canvas.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
        canvas.drawCircle(cx, cy, r, ballVeil)
        canvas.restore()

        // 一层很薄的液态柔光，再加一颗小的镜面高光；不做整颗球的立体渐变。
        ballSheen.shader = RadialGradient(
            cx - r * 0.36f, cy - r * 0.42f, r * 1.15f,
            intArrayOf(if (skin.night) 0x38FFFFFF else 0x5AFFFFFF, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, ballSheen)
        ballSheen.shader = RadialGradient(
            cx - r * 0.43f, cy - r * 0.48f, r * 0.17f,
            intArrayOf(if (skin.night) 0x99FFFFFF.toInt() else 0xD0FFFFFF.toInt(), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, ballSheen)
        ballSheen.shader = null

        // 底部一点很淡的透射光，让球心不是一块死灰。
        val caustic = Paint(Paint.ANTI_ALIAS_FLAG)
        caustic.shader = RadialGradient(
            cx - r * 0.16f, cy + r * 0.54f, r * 0.46f,
            intArrayOf(if (skin.night) 0x1AFFFFFF else 0x1EFFFFFF, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        canvas.save()
        canvas.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
        canvas.drawCircle(cx, cy, r, caustic)
        canvas.restore()

        // 只在边缘压一圈很薄的暗，中心保持通透，避免球心到球底出现大面积灰雾。
        val edgeShade = Paint(Paint.ANTI_ALIAS_FLAG)
        edgeShade.shader = RadialGradient(
            cx, cy, r * 0.70f,
            intArrayOf(Color.TRANSPARENT, if (skin.night) 0x12000000 else 0x06000000),
            floatArrayOf(0f, 1f), Shader.TileMode.CLAMP
        )
        canvas.save()
        canvas.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
        canvas.drawCircle(cx, cy, r, edgeShade)
        canvas.restore()

        // 单圈渐变收边：左上亮、右下暗，只留一条边。
        ballRim.style = Paint.Style.STROKE
        ballRim.strokeWidth = context.dp(1.0f)
        ballRim.shader = LinearGradient(
            cx - r, cy - r, cx + r, cy + r,
            if (skin.night) intArrayOf(0x88FFFFFF.toInt(), 0x20FFFFFF, 0x2A000000)
            else intArrayOf(0xCCFFFFFF.toInt(), 0x2AFFFFFF, 0x26000000),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r - context.dp(0.45f), ballRim)
        ballRim.shader = null
        ballRim.style = Paint.Style.FILL

        // 星芒在玻璃球里留出呼吸位，不再顶到收边。
        Sparkle.draw(
            context, canvas, cx, cy, r * 0.78f, skin.night,
            tint = if (manage) skin.accent else null
        )
    }

    // ---- 交互 ----

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // 吸/吐的过程中不接第二次手势，避免动画被打断
                if (suck > 0.02f) return true
                drag = false
                downX = e.x
                downAt = SystemClock.uptimeMillis()
                moved = false
                longFired = false
                navDragging = false
                inBall = !ballHidden && e.x >= ballLeft() - context.dp(4f) && e.y <= ballD + context.dp(6f)
                afterBall = false
                manageTap = false
                if (inBall) {
                    postDelayed(longPress, 520)
                } else if (manage) {
                    // 管理栏只响应三格点击，不跟手、不画选中镜片。
                    val cell = hitCell(e.x, e.y)
                    manageTap = cell >= 0
                    if (cell >= 0) dragFraction = cell.toFloat()
                } else {
                    val cell = hitCell(e.x, e.y)
                    drag = cell >= 0
                    if (cell >= 0) {
                        // 按下取手指所在格，不能对边界坐标 round：
                        // 格子中心在 x.5，round 会把「规则 / 标记」中心吸到下一格。
                        tapTarget = cell
                        dragFraction = cell.toFloat()
                        invalidate()
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (abs(e.x - downX) > touchSlop) {
                    moved = true
                    removeCallbacks(longPress)
                    if (manageTap) manageTap = false
                    if (drag) navDragging = true
                }
                if (drag && navDragging) {
                    dragFraction = lensFractionAt(e.x)
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val dt = SystemClock.uptimeMillis() - downAt
                val wasDragging = navDragging
                navDragging = false
                if (inBall) {
                    val opening = inSuckIn && suckAnimator?.isRunning == true && suck < 0.98f
                    if (opening) {
                        aborted = true
                        suckAnimator?.cancel()
                        ValueAnimator.ofFloat(suck, 0f).apply {
                            duration = 260
                            addUpdateListener { suck = it.animatedValue as Float; invalidate() }
                            start()
                        }
                        inBall = false
                        return true
                    }
                    if (!longFired && dt < 520 && !moved && !ballHidden && suck < 0.05f) {
                        onBallTap?.invoke()
                    }
                    inBall = false
                    return true
                }

                if (manageTap) {
                    manageTap = false
                    val cell = hitCell(e.x, e.y)
                    if (!moved && dt < 700 && cell >= 0) {
                        onManageAction?.invoke(cell)
                    }
                    return true
                }

                if (drag) {
                    drag = false
                    val n = itemCount()
                    val target = (if (wasDragging) {
                        dragFraction.roundToInt()
                    } else {
                        tapTarget
                    }).coerceIn(0, n - 1)
                    lens = target.toFloat()
                    invalidate()
                    if (manage) onManageAction?.invoke(target) else {
                        index = target
                        onSelect?.invoke(target)
                    }
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                drag = false
                navDragging = false
                manageTap = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(e)
    }

    private fun animateLens(target: Int) {
        lensAnimator?.cancel()
        lensAnimator = ValueAnimator.ofFloat(lens, target.toFloat()).apply {
            duration = 260
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                lens = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /** 吞进去 → 换内容 → 吐出来。球始终原大小。 */
    fun setManageAnimated(on: Boolean, notify: Boolean = true) {
        if (on == manage) return
        aborted = false
        inSuckIn = true
        suckAnimator?.cancel()
        suckAnimator = ValueAnimator.ofFloat(suck, 1f).apply {
            duration = 440
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                suck = it.animatedValue as Float
                invalidate()
            }
            doOnEnd {
                inSuckIn = false
                if (aborted) return@doOnEnd
                manage = on
                invalidate()
                if (notify) onManageToggle?.invoke(on)
                suckAnimator = ValueAnimator.ofFloat(1f, 0f).apply {
                    duration = 620
                    interpolator = OvershootInterpolator(1.0f)
                    addUpdateListener {
                        suck = it.animatedValue as Float
                        invalidate()
                    }
                    start()
                }
            }
            start()
        }
    }

    fun ballCenterOnScreen(): PointF {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        return PointF(loc[0] + ballRect.centerX(), loc[1] + ballRect.centerY())
    }

    private fun mixColor(a: Int, b: Int, f: Float): Int = Color.argb(
        (Color.alpha(a) * (1f - f) + Color.alpha(b) * f).toInt(),
        (Color.red(a) * (1f - f) + Color.red(b) * f).toInt(),
        (Color.green(a) * (1f - f) + Color.green(b) * f).toInt(),
        (Color.blue(a) * (1f - f) + Color.blue(b) * f).toInt()
    )

    private fun ValueAnimator.doOnEnd(block: () -> Unit) {
        addListener(object : android.animation.AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: android.animation.Animator) = block()
        })
    }
}
