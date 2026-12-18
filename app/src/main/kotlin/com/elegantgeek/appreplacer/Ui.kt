package com.elegantgeek.appreplacer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.TextView

/** 两套配色，只跟随系统或用户指定，不做花哨主题。 */
class Skin(val night: Boolean) {
    val bg: Int = if (night) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    val ink: Int = if (night) 0xFFF2F2F4.toInt() else 0xFF0D0D0F.toInt()
    val soft: Int = if (night) 0xFF9A9AA0.toInt() else 0xFF6E6E73.toInt()
    val faint: Int = if (night) 0xFF5C5C62.toInt() else 0xFFB5B5BA.toInt()
    // 全应用只有一个强调色：绿色。其余状态一律退到灰阶。
    val accent: Int = if (night) 0xFF3AD67F.toInt() else 0xFF12A45C.toInt()
    val glassTop: Int = if (night) 0xB81C1C1F.toInt() else 0xBEF3F5F8.toInt()
    val glassBottom: Int = if (night) 0xA8141416.toInt() else 0xAAE7EBF0.toInt()
    val highlight: Int = if (night) 0x33FFFFFF else 0xAAFFFFFF.toInt()
    val hair: Int = if (night) 0x0DFFFFFF else 0x0A000000
}

fun Context.dp(v: Float): Float = v * resources.displayMetrics.density
fun Context.dpi(v: Float): Int = (v * resources.displayMetrics.density).toInt()

/** 一块玻璃：圆角、渐变、顶部一道高光、没有描边。高度靠 elevation 落影。 */
class GlassPanel(context: Context, private val radiusDp: Float = 28f, elevationDp: Float = 10f) : android.widget.FrameLayout(context) {

    var skin: Skin = Skin(true)
        set(value) { field = value; liquid = null; shaderNight = null; invalidate() }

    var highlight = true
    var tint: Int? = null
        set(value) { field = value; liquid = null; invalidate() }
    /** 预先压小、模糊过的整屏快照，贴在玻璃底下，才是真的通透。 */
    var backdrop: android.graphics.Bitmap? = null
        set(value) {
            field = value
            liquid = null
            liquidSrc = null
            invalidate()
        }

    /** 内容太多时别让卡片顶出屏幕，超出交给里面的 ScrollView。 */
    var maxHeightPx: Int = Int.MAX_VALUE

    /**
     * 牌堆手势：卡片根布局先判断“这一下是不是横向拖整张牌”，
     * 是就截住事件，避免手指落在输入框 / 标签 / 按钮上时拖不动。
     * 竖直滚动仍然由里面的 ScrollView 处理。
     */
    var deckIntercept: ((MotionEvent) -> Boolean)? = null
    var deckTouch: ((MotionEvent) -> Boolean)? = null

    private val rect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val hi = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clipPath = Path()

    // 玻璃卡的渐变/画笔只随尺寸与主题变化，不能每帧 new。
    // 这些对象原来都在 onDraw 里创建，拖动/缩放时会造成主线程抖动。
    private val backdropPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val tintPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val leftPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bottomPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var baseShader: Shader? = null
    private var hiShader: Shader? = null
    private var glowShader: Shader? = null
    private var leftShader: Shader? = null
    private var bottomShader: Shader? = null
    private var shaderW = -1
    private var shaderH = -1
    private var shaderNight: Boolean? = null

    private var liquid: Shader? = null
    private var liquidSrc: android.graphics.Bitmap? = null
    private var liquidW = 0f
    private var liquidH = 0f
    private val liquidPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setWillNotDraw(false)
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, context.dp(radiusDp))
            }
        }
        elevation = context.dp(elevationDp)
        clipToOutline = false
        // Android 默认的 elevation 阴影又硬又黑，长条玻璃会像贴了一层脏边。
        // 只留一点朝下的 spot shadow，把四周 ambient 收掉。
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            outlineAmbientShadowColor = Color.TRANSPARENT
            outlineSpotShadowColor = 0x14000000
        }
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (deckIntercept?.invoke(ev) == true) return true
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (deckTouch?.invoke(ev) == true) return true
        return super.onTouchEvent(ev)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (measuredHeight > maxHeightPx) {
            setMeasuredDimension(measuredWidth, maxHeightPx)
        }
    }

    /** 先把 AGSL 透镜编好，别等卡片第一次显形时才编译，那一帧会闪。 */
    fun ensureLiquid() {
        val bmp = backdrop
        if (bmp == null || width <= 0 || height <= 0) {
            liquid = null; liquidSrc = null; return
        }
        if (liquid != null && liquidSrc === bmp &&
            liquidW == width.toFloat() && liquidH == height.toFloat()) return
        val t = tint
        val base = t ?: if (skin.night) 0xFF1A1B1F.toInt() else 0xFFFFFFFF.toInt()
        // 玻璃要有实体感，但不能是 88% 不透明的白板：
        // 白天留 81%、夜间 75% 的底色，剩下交给背后已经模糊的页面。
        // 内层小条（tint 带透明度）保留 tint 的真实强度，最低只兜到 12%，
        // 不能像旧实现那样一律抬到 47% 的灰，把设置卡内部压成一排水泥条。
        val a = if (t != null) Color.alpha(t).coerceIn(0x1F, 0xB8)
        else if (skin.night) 0xBC else 0xC4
        val tintColor = Color.argb(
            a,
            Color.red(base), Color.green(base), Color.blue(base)
        )
        liquid = LiquidGlass.build(
            bmp, width.toFloat(), height.toFloat(), context.dp(radiusDp),
            tintColor, context.dp(5.5f), context.dp(0.35f)
        )
        liquidSrc = bmp
        liquidW = width.toFloat()
        liquidH = height.toFloat()
    }

    private fun ensureShaders() {
        if (shaderW == width && shaderH == height && shaderNight == skin.night) return
        shaderW = width
        shaderH = height
        shaderNight = skin.night
        val w = width.toFloat()
        val h = height.toFloat()
        val baseTop = if (skin.night) 0xFF1A1B1F.toInt() else 0xFFFFFFFF.toInt()
        val baseBottom = if (skin.night) 0xFF111216.toInt() else 0xFFF7F8FA.toInt()
        baseShader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(baseTop, mix(baseTop, baseBottom, 0.46f), baseBottom),
            floatArrayOf(0f, 0.46f, 1f), Shader.TileMode.CLAMP
        )
        val hl = context.dp(18f)
        hiShader = LinearGradient(
            hl, 0f, w - hl, 0f,
            intArrayOf(Color.TRANSPARENT, withAlpha(skin.highlight, 0xB8), Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        glowShader = android.graphics.RadialGradient(
            w * 0.24f, -h * 0.08f, kotlin.math.max(w, h) * 0.62f,
            intArrayOf(if (skin.night) 0x08FFFFFF else 0x0AFFFFFF, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        leftShader = LinearGradient(
            0f, 0f, context.dp(42f), 0f,
            intArrayOf(if (skin.night) 0x08FFFFFF else 0x09FFFFFF, Color.TRANSPARENT),
            null, Shader.TileMode.CLAMP
        )
        bottomShader = LinearGradient(
            0f, h - context.dp(28f), 0f, h,
            intArrayOf(Color.TRANSPARENT, if (skin.night) 0x0A000000 else 0x06000000),
            null, Shader.TileMode.CLAMP
        )
        backdropPaint.alpha = if (skin.night) 0x34 else 0x40
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        shaderW = -1
        ensureShaders()
        ensureLiquid()
    }

    override fun onDraw(canvas: Canvas) {
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        val r = context.dp(radiusDp)
        clipPath.reset()
        clipPath.addRoundRect(rect, r, r, Path.Direction.CW)

        ensureShaders()
        // 1. 实体底。先铺一层近乎不透明的玻璃，避免底下的页面文字
        //    直接透上来，卡片看起来像一张半透明纸。
        paint.reset()
        paint.isAntiAlias = true
        paint.shader = baseShader
        canvas.drawRoundRect(rect, r, r, paint)

        // 2. 背后模糊图必须裁进圆角里，否则会露出一个生硬的矩形边，
        //    也就是之前那张“玻璃里又套了一块白玻璃”的来源。
        backdrop?.let { bmp ->
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawBitmap(bmp, null, rect, backdropPaint)
            tint?.let { color ->
                tintPaint.color = color
                canvas.drawRect(rect, tintPaint)
            }
            canvas.restore()
        }

        // 3. 透镜着色器只在有真实背景时启用；没有背景就走实体渐变。
        ensureLiquid()
        val sh = liquid
        if (sh != null) {
            liquidPaint.reset()
            liquidPaint.isAntiAlias = true
            runCatching {
                liquidPaint.shader = sh
                canvas.drawRoundRect(rect, r, r, liquidPaint)
                liquidPaint.shader = null
            }.onFailure {
                paint.reset()
                paint.isAntiAlias = true
                paint.shader = baseShader
                canvas.drawRoundRect(rect, r, r, paint)
            }
        } else if (tint != null) {
            // 没有背景时，tint 只做薄薄一层色偏，不再用大块半透明覆盖。
            paint.reset()
            paint.isAntiAlias = true
            paint.color = tint ?: Color.TRANSPARENT
            canvas.save()
            canvas.clipPath(clipPath)
            canvas.drawRect(rect, paint)
            canvas.restore()
        }

        if (highlight) {
            canvas.save()
            canvas.clipPath(clipPath)
            // 顶边一道很细的折射高光，不画成一条粗白线。
            val m = context.dp(18f)
            hi.reset()
            hi.isAntiAlias = true
            hi.shader = hiShader
            canvas.drawRect(m, 0f, width - m, context.dp(1.0f), hi)

            // 左上角的柔光收进圆角内，只留一层很轻的湿润感。
            glowPaint.shader = glowShader
            canvas.drawRoundRect(rect, r, r, glowPaint)

            // 左侧一层极淡的冷暖转折，玻璃不像一张纸。
            leftPaint.shader = leftShader
            canvas.drawRect(0f, 0f, context.dp(42f), height.toFloat(), leftPaint)

            // 底边内侧压暗，做出一点厚度。
            bottomPaint.shader = bottomShader
            canvas.drawRoundRect(rect, r, r, bottomPaint)
            canvas.restore()
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int {
        val a = (Color.alpha(color) * alpha / 255).coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    private fun mix(a: Int, b: Int, f: Float): Int = Color.argb(
        (Color.alpha(a) * (1f - f) + Color.alpha(b) * f).toInt(),
        (Color.red(a) * (1f - f) + Color.red(b) * f).toInt(),
        (Color.green(a) * (1f - f) + Color.green(b) * f).toInt(),
        (Color.blue(a) * (1f - f) + Color.blue(b) * f).toInt()
    )
}

/**
 * 主按钮：所有按钮统一为透明液态玻璃底，只让强调文字用绿色。
 * 不填整块绿色，也不加绿色描边；玻璃的边界靠轻微明暗折射，不靠描边。
 */
class AccentButton(context: Context) : TextView(context) {
    var skin: Skin = Skin(true)
        set(v) { field = v; invalidate() }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        setTextColor(0xFF12A45C.toInt())
        textSize = 15f
        typeface = android.graphics.Typeface.DEFAULT_BOLD
        gravity = android.view.Gravity.CENTER
        setPadding(context.dpi(26f), context.dpi(13f), context.dpi(26f), context.dpi(13f))
        isClickable = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
            }
        }
        elevation = 0f
    }

    override fun onDraw(canvas: Canvas) {
        val r = height / 2f
        fill.reset()
        fill.isAntiAlias = true
        // 透明液态玻璃底：一层很轻的白色/黑色折射；没有绿色填充，也没有绿色描边。
        fill.color = if (skin.night) 0x20FFFFFF else 0x12000000
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, fill)
        setTextColor(skin.accent)
        super.onDraw(canvas)
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        alpha = if (enabled) 1f else 0.42f
    }

    private fun withAlpha(c: Int, f: Float) =
        Color.argb((Color.alpha(c) * f).toInt(), Color.red(c), Color.green(c), Color.blue(c))
}

/** 次要按钮：一层极淡的填充，不做描边。 */
class GhostButton(context: Context) : TextView(context) {
    var skin: Skin = Skin(true)
        set(v) { field = v; invalidate() }

    init {
        setTextColor(0xFF6E6E73.toInt())
        textSize = 13f
        gravity = android.view.Gravity.CENTER
        setPadding(context.dpi(18f), context.dpi(10f), context.dpi(18f), context.dpi(10f))
        isClickable = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        setTextColor(skin.accent)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = height / 2f
        p.color = if (skin.night) 0x1CFFFFFF else 0x0E000000
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, p)
        super.onDraw(canvas)
    }
}

/** 右上角关闭：中性透明玻璃球，不带红黄绿，也不跟主题抢颜色。 */
class GlassCloseButton(
    context: Context,
    var skin: Skin,
    private val onTap: () -> Unit
) : View(context) {

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rim = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glyph = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        isClickable = true
        isFocusable = true
        contentDescription = "关闭"
        setWillNotDraw(false)
    }

    private fun dp(v: Float) = context.dp(v)

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height / 2f
        val r = minOf(width, height) / 2f - dp(1f)
        if (r <= 0f) return

        val neutral = if (skin.night) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        fill.reset()
        fill.isAntiAlias = true
        fill.shader = android.graphics.RadialGradient(
            cx - r * 0.34f, cy - r * 0.55f, r * 1.28f,
            intArrayOf(
                Color.argb(if (skin.night) 0x20 else 0x12, Color.red(neutral), Color.green(neutral), Color.blue(neutral)),
                Color.argb(if (skin.night) 0x0A else 0x06, Color.red(neutral), Color.green(neutral), Color.blue(neutral)),
                Color.TRANSPARENT
            ),
            floatArrayOf(0f, 0.56f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, fill)

        rim.reset()
        rim.isAntiAlias = true
        rim.style = Paint.Style.STROKE
        rim.strokeWidth = dp(0.8f)
        rim.color = Color.argb(if (skin.night) 0x38 else 0x22, Color.red(neutral), Color.green(neutral), Color.blue(neutral))
        canvas.drawCircle(cx, cy, r - dp(0.4f), rim)

        // 顶边一弧很轻的高光，玻璃才有厚度。
        rim.color = Color.argb(if (skin.night) 0x24 else 0x13, Color.red(neutral), Color.green(neutral), Color.blue(neutral))
        rim.strokeWidth = dp(1.2f)
        canvas.drawArc(
            cx - r + dp(2f), cy - r + dp(2f),
            cx + r - dp(2f), cy + r - dp(2f),
            198f, 74f, false, rim
        )

        val x = r * 0.27f
        glyph.reset()
        glyph.isAntiAlias = true
        glyph.style = Paint.Style.STROKE
        glyph.strokeWidth = dp(1.15f)
        glyph.strokeCap = Paint.Cap.ROUND
        glyph.color = Color.argb(
            if (skin.night) 0xD6 else 0xAC,
            Color.red(neutral), Color.green(neutral), Color.blue(neutral)
        )
        canvas.drawLine(cx - x, cy - x, cx + x, cy + x, glyph)
        canvas.drawLine(cx + x, cy - x, cx - x, cy + x, glyph)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                animate().scaleX(0.92f).scaleY(0.92f).alpha(0.72f).setDuration(90).start()
            }
            MotionEvent.ACTION_UP -> {
                animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120).start()
                if (event.x >= 0f && event.x <= width && event.y >= 0f && event.y <= height) {
                    performClick()
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120).start()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTap()
        return true
    }
}

/** 星芒资产：短厚四尖、尖端小圆角，石墨 / 银灰缎面渐变，无硬高光和外投影。 */
object Sparkle {
    private var light: Bitmap? = null
    private var dark: Bitmap? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val dest = RectF()

    fun draw(
        context: Context,
        canvas: Canvas,
        cx: Float,
        cy: Float,
        radius: Float,
        night: Boolean,
        tint: Int? = null
    ) {
        val bitmap = bitmap(context, night) ?: return
        val size = radius * 2f
        dest.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
        paint.colorFilter = tint?.let { PorterDuffColorFilter(it, PorterDuff.Mode.SRC_IN) }
        canvas.drawBitmap(bitmap, null, dest, paint)
        paint.colorFilter = null
    }

    private fun bitmap(context: Context, night: Boolean): Bitmap? {
        val cached = if (night) dark else light
        if (cached != null && !cached.isRecycled) return cached
        val id = if (night) R.drawable.ic_sparkle_gloss_dark else R.drawable.ic_sparkle_gloss
        val decoded = runCatching {
            BitmapFactory.decodeResource(context.resources, id)
        }.getOrNull() ?: return null
        if (night) dark = decoded else light = decoded
        return decoded
    }

    /** 旧矢量路径保留给纯几何场景，新界面统一走 [draw]。 */
    fun path(cx: Float, cy: Float, r: Float, k: Float = 0.16f): Path {
        val p = Path()
        p.moveTo(cx, cy - r)
        p.quadTo(cx + k * r, cy - k * r, cx + r, cy)
        p.quadTo(cx + k * r, cy + k * r, cx, cy + r)
        p.quadTo(cx - k * r, cy + k * r, cx - r, cy)
        p.quadTo(cx - k * r, cy - k * r, cx, cy - r)
        p.close()
        return p
    }
}

/** 一像素的横向分隔，浅到几乎只是「气口」。 */
fun divider(context: Context, skin: Skin): View = View(context).apply {
    layoutParams = android.widget.LinearLayout.LayoutParams(
        android.widget.LinearLayout.LayoutParams.MATCH_PARENT, context.dpi(0.5f)
    )
    setBackgroundColor(skin.hair)
}

fun textStyle(tv: TextView, size: Float, color: Int, bold: Boolean = false) {
    tv.setTextSize(size)
    tv.setTextColor(color)
    if (bold) tv.typeface = android.graphics.Typeface.DEFAULT_BOLD
}

fun nightOf(context: Context, mode: String): Boolean {
    if (mode == "night" || mode == "dark") return true
    if (mode == "light") return false
    val ui = context.resources.configuration.uiMode and
        android.content.res.Configuration.UI_MODE_NIGHT_MASK
    return ui == android.content.res.Configuration.UI_MODE_NIGHT_YES
}

fun buildWithoutShadows(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O

/** 自己画的小开关：46×28，开是强调色，关是浅灰，跟玻璃一套。 */
class Toggle(context: Context) : View(context) {

    var skin: Skin = Skin(false)
        set(value) { field = value; invalidate() }

    var checked = false
        private set

    var onChange: ((Boolean) -> Unit)? = null

    private var pos = 0f
    private var anim: android.animation.ValueAnimator? = null

    init {
        setWillNotDraw(false)
    }

    fun setChecked(v: Boolean, animate: Boolean = false) {
        if (checked == v && !animate) { invalidate(); return }
        checked = v
        anim?.cancel()
        if (animate) {
            anim = android.animation.ValueAnimator.ofFloat(pos, if (v) 1f else 0f).apply {
                duration = 180
                addUpdateListener { pos = it.animatedValue as Float; invalidate() }
                start()
            }
        } else {
            pos = if (v) 1f else 0f
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(context.dpi(46f), context.dpi(28f))
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val r = h / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = if (checked) skin.accent else if (skin.night) 0x33FFFFFF else 0xFFE4E5EA.toInt()
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, p)

        val knobR = r - context.dp(3f)
        val x = knobR + context.dp(3f) + (width - 2f * (knobR + context.dp(3f))) * pos
        p.color = if (skin.night) 0xFFF2F2F4.toInt() else 0xFFFFFFFF.toInt()
        canvas.drawCircle(x, h / 2f, knobR, p)
    }

    override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
        if (!isEnabled) return false
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_UP -> {
                if (isPressed) {
                    isPressed = false
                    setChecked(!checked, true)
                    onChange?.invoke(checked)
                }
                return true
            }
            android.view.MotionEvent.ACTION_DOWN -> {
                isPressed = true
                return true
            }
            android.view.MotionEvent.ACTION_CANCEL -> {
                isPressed = false
                return true
            }
        }
        return super.onTouchEvent(e)
    }
}
