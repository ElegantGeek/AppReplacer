package com.elegantgeek.appreplacer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * 星芒玻璃球：release / preview 共用同一套纯 Canvas + Shader 绘制。
 *
 * 参考几何：球体直径填满控件 95.4%，星芒尺寸 0.615×控件；四段三次贝塞尔，
 * K=0.275，控制点贴近中心十字轴，长针尖 + 深凹弧。所有 Paint / Path / Shader
 * 按尺寸、主题、tint 缓存，onDraw 不再分配对象。
 */
internal class StarGlassRenderer(private val density: Float) {

    companion object {
        const val BALL_DIAMETER_RATIO = 0.954f
        const val STAR_SIZE_RATIO = 0.615f
        const val STAR_K = 0.275f
        const val PRESS_BALL_SCALE = 0.93f
        const val PRESS_STAR_SCALE = 1.08f
        const val PRESS_DIM_ALPHA = 0.16f
        const val DISABLED_ALPHA = 0.45f
        const val SPRING_BALL_STIFFNESS = 300f
        const val SPRING_BALL_DAMPING = 17.5f
        const val SPRING_STAR_STIFFNESS = 460f
        const val SPRING_STAR_DAMPING = 43f
        const val STAR_CENTER_COLOR = 0xFFFFFCF6.toInt()

        fun starRadiusFor(controlSize: Float): Float = controlSize * STAR_SIZE_RATIO / 2f

        /** 按四段三次贝塞尔写入星芒路径：上→右→下→左，控制点落在中心十字轴。 */
        fun writeStarPath(path: Path, cx: Float, cy: Float, radius: Float, k: Float = STAR_K) {
            val c = k * radius
            path.reset()
            path.moveTo(cx, cy - radius)
            path.cubicTo(cx, cy - c, cx + c, cy, cx + radius, cy)
            path.cubicTo(cx + c, cy, cx, cy + c, cx, cy + radius)
            path.cubicTo(cx, cy + c, cx - c, cy, cx - radius, cy)
            path.cubicTo(cx - c, cy, cx, cy - c, cx, cy - radius)
            path.close()
        }

        fun buildStarPath(cx: Float, cy: Float, radius: Float, k: Float = STAR_K): Path =
            Path().also { writeStarPath(it, cx, cy, radius, k) }

        fun visualState(ballProgress: Float, starProgress: Float, disabled: Boolean): StarVisualState {
            val p = ballProgress.coerceIn(0f, 1f)
            val s = starProgress.coerceIn(0f, 1f)
            return StarVisualState(
                ballScale = 1f + (PRESS_BALL_SCALE - 1f) * p,
                starScale = 1f + (PRESS_STAR_SCALE - 1f) * s,
                dim = PRESS_DIM_ALPHA * p,
                alpha = if (disabled) DISABLED_ALPHA else 1f
            )
        }
    }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val starStroke = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dimPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ballPath = Path()
    private val starPath = Path()
    private val bandPath = Path()
    private val arcRect = RectF()

    private var ballRadiusKey = -1f
    private var ballNightKey: Boolean? = null
    private var baseShader: Shader? = null
    private var cloudShader: Shader? = null
    private var cloud2Shader: Shader? = null
    private var hazeShader: Shader? = null
    private var innerShadowShader: Shader? = null
    private var bandShader: Shader? = null
    private var arcShader: Shader? = null
    private var ridgeShader: Shader? = null
    private var rimShader: Shader? = null
    private var innerRimShader: Shader? = null

    private var starRadiusKey = -1f
    private var starNightKey: Boolean? = null
    private var starTintInit = false
    private var starTintKey = 0
    private var starShader: Shader? = null
    private var starGlowShader: Shader? = null

    private var ballStrokeWidth = 0f
    private var ridgeStrokeWidth = 0f
    private var arcStrokeWidth = 0f
    private var innerRimStrokeWidth = 0f
    private var starStrokeWidth = 0f


    fun draw(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        controlSize: Float,
        night: Boolean,
        tint: Int? = null,
        ballScale: Float = 1f,
        starScale: Float = 1f,
        dim: Float = 0f,
        alpha: Float = 1f,
        disabled: Boolean = false
    ) {
        val effectiveAlpha = alpha * (if (disabled) DISABLED_ALPHA else 1f)
        if (effectiveAlpha <= 0.001f || controlSize <= 0f) return
        val r = controlSize / 2f * BALL_DIAMETER_RATIO
        val starR = starRadiusFor(controlSize)
        ensureBall(r, night)
        ensureStar(starR, night, tint)

        canvas.save()
        if (effectiveAlpha < 0.999f) {
            canvas.saveLayerAlpha(null, (effectiveAlpha * 255f).toInt().coerceIn(0, 255))
        }
        canvas.translate(cx, cy)

        canvas.save()
        canvas.scale(ballScale, ballScale)
        drawBall(canvas, r)
        canvas.restore()

        canvas.save()
        canvas.scale(starScale, starScale)
        drawStar(canvas, starR)
        canvas.restore()

        if (dim > 0.001f) {
            canvas.save()
            canvas.scale(ballScale, ballScale)
            canvas.clipPath(ballPath)
            dimPaint.style = Paint.Style.FILL
            dimPaint.shader = null
            dimPaint.color = Color.argb(
                (255f * dim.coerceIn(0f, PRESS_DIM_ALPHA)).toInt().coerceIn(0, 255),
                0, 0, 0
            )
            canvas.drawCircle(0f, 0f, r, dimPaint)
            canvas.restore()
        }

        if (effectiveAlpha < 0.999f) canvas.restore()
        canvas.restore()
    }

    /** 只画星芒本体（给兼容旧 Sparkle 调用的位置使用），同样走纯路径 + 径向渐变。 */
    fun drawStarOnly(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        starRadius: Float,
        night: Boolean,
        tint: Int? = null,
        alpha: Float = 1f
    ) {
        if (alpha <= 0.001f || starRadius <= 0f) return
        ensureStar(starRadius, night, tint)
        canvas.save()
        if (alpha < 0.999f) canvas.saveLayerAlpha(null, (alpha * 255f).toInt().coerceIn(0, 255))
        canvas.translate(cx, cy)
        drawStar(canvas, starRadius)
        if (alpha < 0.999f) canvas.restore()
        canvas.restore()
    }

    private fun ensureBall(r: Float, night: Boolean) {
        if (ballRadiusKey == r && ballNightKey == night) return
        ballRadiusKey = r
        ballNightKey = night

        ballPath.reset()
        ballPath.addCircle(0f, 0f, r, Path.Direction.CW)

        // 冷灰透明玻璃底：左上偏亮、右下压深，保留背景透色。
        baseShader = RadialGradient(
            -r * 0.24f, -r * 0.30f, r * 1.52f,
            if (night) intArrayOf(0x995D6878.toInt(), 0x8C3A4554.toInt(), 0x991E2732.toInt(), 0xB00D1219.toInt())
            else intArrayOf(0xB8B5C0CC.toInt(), 0xA68F9AA8.toInt(), 0xB06A7482.toInt(), 0xC84A5460.toInt()),
            floatArrayOf(0f, 0.34f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        // 左上云雾反光。
        cloudShader = RadialGradient(
            -r * 0.32f, -r * 0.40f, r * 0.86f,
            intArrayOf(
                if (night) 0x52FFFFFF else 0x66FFFFFF,
                if (night) 0x24FFFFFF else 0x2EFFFFFF,
                0x00FFFFFF
            ),
            floatArrayOf(0f, 0.46f, 1f),
            Shader.TileMode.CLAMP
        )
        cloud2Shader = RadialGradient(
            r * 0.12f, -r * 0.50f, r * 0.56f,
            intArrayOf(if (night) 0x1FFFFFFF else 0x26FFFFFF, 0x00FFFFFF),
            null,
            Shader.TileMode.CLAMP
        )
        // 左侧纵向反光带：圆角窄带，沿球面竖向渐隐。
        bandPath.reset()
        bandPath.addRoundRect(
            -r * 0.70f, -r * 0.56f, -r * 0.55f, r * 0.30f,
            r * 0.078f, r * 0.078f, Path.Direction.CW
        )
        bandShader = LinearGradient(
            0f, -r * 0.56f, 0f, r * 0.30f,
            intArrayOf(
                0x00FFFFFF,
                if (night) 0x66FFFFFF else 0x78FFFFFF,
                if (night) 0x26FFFFFF else 0x30FFFFFF,
                0x00FFFFFF
            ),
            floatArrayOf(0f, 0.18f, 0.74f, 1f),
            Shader.TileMode.CLAMP
        )
        // 右下弧面反光。
        arcRect.set(-r * 0.88f, -r * 0.88f, r * 0.88f, r * 0.88f)
        arcShader = LinearGradient(
            r * 0.10f, r * 0.16f, r * 0.78f, r * 0.80f,
            intArrayOf(0x00FFFFFF, if (night) 0x5AFFFFFF else 0x66FFFFFF),
            null,
            Shader.TileMode.CLAMP
        )
        // 轻微底雾与内阴影。
        hazeShader = RadialGradient(
            0f, r * 0.64f, r * 0.78f,
            intArrayOf(0x00FFFFFF, if (night) 0x33101620 else 0x2A1B2531),
            null,
            Shader.TileMode.CLAMP
        )
        innerShadowShader = RadialGradient(
            0f, 0f, r * 1.04f,
            intArrayOf(
                0x00000000,
                if (night) 0x24070B11 else 0x1F18202A,
                if (night) 0x52070B11 else 0x3D18202A
            ),
            floatArrayOf(0f, 0.72f, 1f),
            Shader.TileMode.CLAMP
        )
        // 内侧柔和折射脊。
        ridgeShader = LinearGradient(
            -r * 0.82f, -r * 0.82f, r * 0.82f, r * 0.82f,
            intArrayOf(
                if (night) 0x42DCE8F5.toInt() else 0x52FFFFFF.toInt(),
                if (night) 0x1AFFFFFF else 0x24FFFFFF,
                if (night) 0x30243A52.toInt() else 0x301D2B3A.toInt()
            ),
            floatArrayOf(0f, 0.48f, 1f),
            Shader.TileMode.CLAMP
        )
        // 厚玻璃壁外缘高光：左上亮、右下暗。
        rimShader = LinearGradient(
            -r, -r, r, r,
            intArrayOf(
                if (night) 0xD8FFFFFF.toInt() else 0xE6FFFFFF.toInt(),
                if (night) 0x40FFFFFF else 0x4DFFFFFF,
                if (night) 0x70060A10 else 0x80202C3A.toInt()
            ),
            floatArrayOf(0f, 0.52f, 1f),
            Shader.TileMode.CLAMP
        )
        innerRimShader = LinearGradient(
            r, r, -r, -r,
            intArrayOf(0x00FFFFFF, if (night) 0x30FFFFFF else 0x38FFFFFF),
            null,
            Shader.TileMode.CLAMP
        )
        ballStrokeWidth = max(r * 0.052f, density * 1.1f)
        ridgeStrokeWidth = r * 0.055f
        arcStrokeWidth = r * 0.075f
        innerRimStrokeWidth = max(r * 0.022f, density * 0.7f)
    }

    private fun ensureStar(starR: Float, night: Boolean, tint: Int?) {
        val tintKey = tint ?: 0
        if (starRadiusKey == starR && starNightKey == night && starTintInit && starTintKey == tintKey) return
        starRadiusKey = starR
        starNightKey = night
        starTintInit = true
        starTintKey = tintKey
        writeStarPath(starPath, 0f, 0f, starR, STAR_K)

        val colors: IntArray = if (tint != null) {
            intArrayOf(
                mixColor(tint, 0xFFFFFFFF.toInt(), 0.68f),
                mixColor(tint, 0xFFFFFFFF.toInt(), 0.18f),
                tint,
                mixColor(tint, 0xFF07130B.toInt(), 0.40f)
            )
        } else if (night) {
            intArrayOf(
                STAR_CENTER_COLOR,
                0xFFFFF6EA.toInt(),
                0xFFDDE3EA.toInt(),
                0xFF9DA9B8.toInt()
            )
        } else {
            intArrayOf(
                STAR_CENTER_COLOR,
                0xFFFFF7EF.toInt(),
                0xFFD6DDE6.toInt(),
                0xFF6E7986.toInt()
            )
        }
        starShader = RadialGradient(
            0f, 0f, starR,
            colors,
            if (tint != null) floatArrayOf(0f, 0.34f, 0.70f, 1f)
            else floatArrayOf(0f, 0.34f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )
        val glowBase = if (tint != null) mixColor(tint, 0xFFFFFFFF.toInt(), 0.72f) else 0xFFF7EA
        val glowColor = Color.argb(
            if (tint != null) 0x2C else 0x24,
            Color.red(glowBase), Color.green(glowBase), Color.blue(glowBase)
        )
        val clearGlow = Color.argb(0, Color.red(glowBase), Color.green(glowBase), Color.blue(glowBase))
        starGlowShader = RadialGradient(
            0f, 0f, starR * 1.06f,
            intArrayOf(glowColor, clearGlow),
            null,
            Shader.TileMode.CLAMP
        )
        starStrokeWidth = max(density * 0.7f, starR * 0.024f)
        starStroke.style = Paint.Style.STROKE
        starStroke.strokeWidth = starStrokeWidth
        starStroke.strokeJoin = Paint.Join.ROUND
        starStroke.strokeCap = Paint.Cap.ROUND
        starStroke.color = if (tint != null) mixColor(tint, 0xFF000000.toInt(), 0.38f)
        else if (night) 0x33101822 else 0x55313A46
    }

    private fun drawBall(canvas: Canvas, r: Float) {
        paint.style = Paint.Style.FILL
        paint.strokeCap = Paint.Cap.BUTT
        paint.shader = baseShader
        canvas.drawCircle(0f, 0f, r, paint)

        canvas.save()
        canvas.clipPath(ballPath)

        paint.shader = cloudShader
        canvas.drawCircle(0f, 0f, r, paint)
        paint.shader = cloud2Shader
        canvas.drawCircle(0f, 0f, r, paint)

        paint.shader = hazeShader
        canvas.drawCircle(0f, 0f, r, paint)
        paint.shader = innerShadowShader
        canvas.drawCircle(0f, 0f, r, paint)

        paint.shader = bandShader
        paint.style = Paint.Style.FILL
        canvas.drawPath(bandPath, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = arcStrokeWidth
        paint.shader = arcShader
        canvas.drawArc(arcRect, 6f, 84f, false, paint)

        paint.strokeCap = Paint.Cap.BUTT
        paint.strokeWidth = ridgeStrokeWidth
        paint.shader = ridgeShader
        canvas.drawCircle(0f, 0f, r * 0.84f, paint)

        paint.strokeWidth = innerRimStrokeWidth
        paint.shader = innerRimShader
        canvas.drawCircle(0f, 0f, r * 0.94f, paint)
        canvas.restore()

        // 厚玻璃壁外缘高光；描边内收，球体实际直径保持 95.4% 控件。
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = ballStrokeWidth
        paint.strokeCap = Paint.Cap.BUTT
        paint.shader = rimShader
        canvas.drawCircle(0f, 0f, r - ballStrokeWidth / 2f, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawStar(canvas: Canvas, starR: Float) {
        // 中心很淡的暖白光晕，避免星芒像贴上去的平面图形。
        paint.style = Paint.Style.FILL
        paint.shader = starGlowShader
        canvas.drawCircle(0f, 0f, starR * 1.06f, paint)
        paint.shader = starShader
        canvas.drawPath(starPath, paint)
        paint.shader = null
        canvas.drawPath(starPath, starStroke)
    }

    private fun mixColor(a: Int, b: Int, t: Float): Int {
        val f = t.coerceIn(0f, 1f)
        return Color.argb(
            (Color.alpha(a) * (1f - f) + Color.alpha(b) * f).toInt(),
            (Color.red(a) * (1f - f) + Color.red(b) * f).toInt(),
            (Color.green(a) * (1f - f) + Color.green(b) * f).toInt(),
            (Color.blue(a) * (1f - f) + Color.blue(b) * f).toInt()
        )
    }
}

internal data class StarVisualState(
    val ballScale: Float,
    val starScale: Float,
    val dim: Float,
    val alpha: Float
)

/** 轻量阻尼弹簧（半隐式欧拉，内部固定 120Hz 子步），用于球体与星芒按压回弹。 */
internal class StarSpringValue(
    initial: Float,
    val stiffness: Float,
    val damping: Float
) {
    var value: Float = initial
        private set
    var velocity: Float = 0f
        private set
    var target: Float = initial
        private set

    fun setGoal(t: Float) {
        target = t
    }

    fun snap(v: Float) {
        value = v
        target = v
        velocity = 0f
    }

    /** 推进 dt 秒；返回是否仍在运动，用于决定是否继续请求下一帧。 */
    fun step(dtSeconds: Float): Boolean {
        val dt = dtSeconds.coerceIn(0.001f, 0.033f)
        val steps = max(1, ceil(dt / (1f / 120f)).toInt())
        val h = dt / steps
        repeat(steps) {
            val a = stiffness * (target - value) - damping * velocity
            velocity += a * h
            value += velocity * h
        }
        if (abs(target - value) < 0.0005f && abs(velocity) < 0.001f) {
            value = target
            velocity = 0f
            return false
        }
        return true
    }
}

/** 可复用的星芒玻璃球 View：release / preview、停靠栏与抓取悬浮球统一外观与按压反馈。 */
open class StarGlassView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    var night: Boolean = true
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    var tint: Int? = null
        set(value) {
            if (field != value) {
                field = value
                invalidate()
            }
        }

    private val renderer = StarGlassRenderer(resources.displayMetrics.density)
    private val ballPress = StarSpringValue(
        0f, StarGlassRenderer.SPRING_BALL_STIFFNESS, StarGlassRenderer.SPRING_BALL_DAMPING
    )
    private val starPress = StarSpringValue(
        0f, StarGlassRenderer.SPRING_STAR_STIFFNESS, StarGlassRenderer.SPRING_STAR_DAMPING
    )
    private var pressRunning = false
    private var lastStepAt = 0L
    private var down = false
    private var suppressClick = false
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f

    private val springTick = object : Runnable {
        override fun run() {
            if (!pressRunning) return
            val now = SystemClock.uptimeMillis()
            val dt = ((now - lastStepAt).coerceIn(1L, 33L)) / 1000f
            lastStepAt = now
            val ballMoving = ballPress.step(dt)
            val starMoving = starPress.step(dt)
            invalidate()
            if (ballMoving || starMoving) postOnAnimation(this) else pressRunning = false
        }
    }

    init {
        isClickable = true
        isFocusable = true
        elevation = 0f
    }

    protected open fun preferredSizeDp(): Float = 62f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = context.dpi(preferredSizeDp())
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        if (!enabled) {
            down = false
            setPressFeedback(false)
        }
        invalidate()
    }

    /** 外部 OnTouchListener（例如浮球拖拽）可显式驱动按压反馈。 */
    fun setPressFeedback(active: Boolean) {
        val on = active && isEnabled
        ballPress.setGoal(if (on) 1f else 0f)
        starPress.setGoal(if (on) 1f else 0f)
        if (!pressRunning) {
            pressRunning = true
            lastStepAt = SystemClock.uptimeMillis()
            postOnAnimation(springTick)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!isEnabled) return false
                down = true
                suppressClick = false
                downX = event.x
                downY = event.y
                setPressFeedback(true)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (down) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    val outside = event.x < 0f || event.y < 0f || event.x > width || event.y > height ||
                        dx * dx + dy * dy > touchSlop * touchSlop
                    if (outside) suppressClick = true
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val click = down && !suppressClick &&
                    event.x >= 0f && event.y >= 0f && event.x <= width && event.y <= height
                down = false
                setPressFeedback(false)
                if (click) performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                down = false
                setPressFeedback(false)
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(springTick)
        pressRunning = false
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height).toFloat()
        if (size <= 0f) return
        val bp = ballPress.value.coerceIn(0f, 1f)
        val sp = starPress.value.coerceIn(0f, 1f)
        val ballScale = 1f + (StarGlassRenderer.PRESS_BALL_SCALE - 1f) * bp
        val starScale = 1f + (StarGlassRenderer.PRESS_STAR_SCALE - 1f) * sp
        renderer.draw(
            canvas = canvas,
            cx = width / 2f,
            cy = height / 2f,
            controlSize = size,
            night = night,
            tint = tint,
            ballScale = ballScale,
            starScale = starScale,
            dim = StarGlassRenderer.PRESS_DIM_ALPHA * bp,
            disabled = !isEnabled
        )
    }
}
