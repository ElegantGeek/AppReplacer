package com.appreplacer.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kotlin.math.min

/** 文字配色归属：固定项走 accent，可滑动项走灰阶。 */
internal enum class WordTone { ACCENT, NEUTRAL }

/** 固定项样式决策结果；字段全部是可断言的纯数据，便于单测。 */
internal data class FixedWordStyle(
    val tone: WordTone,
    val bold: Boolean,
    val backgroundAlpha: Float,
    val outlined: Boolean
)

/** 取字面板的固定 / 可滑动项颜色与字重决策。 */
internal object MarkOverlayStyle {
    const val FIXED_BG_ALPHA_OFF = 0.09f
    const val FIXED_BG_ALPHA_ON = 0.22f

    /** 固定栏未选中项文字默认 accent；选中态加粗、底色加深并加描边，与默认态明确区分。 */
    fun fixedWord(on: Boolean): FixedWordStyle = FixedWordStyle(
        tone = WordTone.ACCENT,
        bold = on,
        backgroundAlpha = if (on) FIXED_BG_ALPHA_ON else FIXED_BG_ALPHA_OFF,
        outlined = on
    )

    /** 可滑动项始终走灰阶，不染绿。 */
    fun scrollWordTone(on: Boolean): WordTone = WordTone.NEUTRAL
}

/**
 * 取标记的会话。它只描述“现在在给哪个应用取标记”，不再用 8 秒超时把
 * 用户赶出去；只有用户点“结束”才 clear。
 */
object MarkPick {
    @Volatile var pkg: String = ""
        private set
    @Volatile var label: String = ""
        private set
    @Volatile var active: Boolean = false
        private set
    @Volatile var at: Long = 0
        private set

    fun request(pkg: String, label: String) {
        this.pkg = pkg
        this.label = label
        active = true
        at = System.currentTimeMillis()
    }

    fun matches(p: String): Boolean = active && pkg == p

    fun clear() {
        active = false
        pkg = ""
        label = ""
        at = 0
    }
}

/**
 * 标记浮层。
 *
 * 第一阶段只出现一颗贴右边缘的智能球，不挡用户操作；点球才开始扫当前页。
 * 扫描后从底部升上选词卡：底部左“提交”、右“结束”。
 * 提交只收起卡片并把智能球放回来，用户可以去别的页面继续点球；
 * 只有“结束”才关闭整段标记会话并回到替换应用。
 */
class MarkOverlay private constructor(private val service: AccessibilityService) {

    private val wm = service.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val skin = Skin(nightOf(service, "auto"))

    private var ballRoot: View? = null
    private var panelRoot: View? = null
    private var ballX: Int? = null
    private var ballY: Int? = null

    private data class WordScan(val fixed: List<String>, val scrollable: List<String>) {
        val all: List<String> get() = fixed + scrollable
    }

    private var sessionPkg = ""
    private var sessionLabel = ""
    private val picked = LinkedHashSet<String>()

    fun show(pkg: String, label: String) {
        if (pkg.isBlank()) return
        if (pkg == sessionPkg) {
            // The bubble is already there, or the word panel is open.  Calling
            // show() again must not close the panel and re-create the bubble:
            // repeated window events used to make the panel flash/disappear.
            if (ballRoot != null || panelRoot != null) return
            if (sessionLabel.isEmpty()) sessionLabel = label
            ensureBall()
            return
        }
        picked.clear()
        sessionPkg = pkg
        sessionLabel = label
        removePanel()
        removeBall()
        ensureBall()
    }

    fun forceDismiss() {
        removePanel()
        removeBall()
        picked.clear()
        sessionPkg = ""
        sessionLabel = ""
    }

    // ---------- 智能球 ----------

    private fun ensureBall() {
        if (ballRoot != null) return
        val size = service.dpi(56f)
        val margin = service.dpi(14f)
        val topMargin = service.dpi(24f)
        val screenW = service.resources.displayMetrics.widthPixels
        val screenH = service.resources.displayMetrics.heightPixels
        val maxX = (screenW - size - margin).coerceAtLeast(margin)
        val maxY = (screenH - size - topMargin).coerceAtLeast(topMargin)
        val lp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            // 用绝对坐标而不是 END，才能拖到左边后继续算吸附位置。
            gravity = Gravity.TOP or Gravity.START
            x = (ballX ?: maxX).coerceIn(margin, maxX)
            y = (ballY ?: ((screenH - size) / 2)).coerceIn(topMargin, maxY)
        }

        val ball = MarkBallView(service).apply {
            skin = this@MarkOverlay.skin
            contentDescription = "标记：点一下重新扫描当前页，长按拖动会吸附到边缘"
        }
        ball.setOnClickListener { openPanel() }

        val slop = ViewConfiguration.get(service).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        fun savePosition() {
            ballX = lp.x
            ballY = lp.y
        }

        fun snapToEdge() {
            val maxXNow = (screenW - size - margin).coerceAtLeast(margin)
            val maxYNow = (screenH - size - topMargin).coerceAtLeast(topMargin)
            lp.x = if (lp.x + size / 2 < screenW / 2) margin else maxXNow
            lp.y = lp.y.coerceIn(topMargin, maxYNow)
            runCatching { wm.updateViewLayout(ball, lp) }
            savePosition()
        }

        ball.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && Math.hypot(dx.toDouble(), dy.toDouble()) > slop) {
                        dragging = true
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    }
                    if (dragging) {
                        lp.x = (startX + dx.toInt()).coerceIn(margin, maxX)
                        lp.y = (startY + dy.toInt()).coerceIn(topMargin, maxY)
                        runCatching { wm.updateViewLayout(v, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (dragging) snapToEdge() else v.performClick()
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    if (dragging) snapToEdge()
                    true
                }
                else -> false
            }
        }

        runCatching {
            wm.addView(ball, lp)
            ballRoot = ball
            savePosition()
        }.onFailure {
            Log.add("Mark bubble error: ${it.message}")
        }
    }

    private fun removeBall() {
        ballRoot?.let { runCatching { wm.removeView(it) } }
        ballRoot = null
    }

    // ---------- 选词面板 ----------

    private fun openPanel() {
        if (panelRoot != null) return

        val current = runCatching { service.rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (!current.isNullOrEmpty() && current != sessionPkg) {
            Toast.makeText(service, "先回到 ${sessionLabel.ifEmpty { sessionPkg }} 再扫描", Toast.LENGTH_SHORT).show()
            return
        }

        val scan = scanWords()
        if (scan.all.isEmpty()) {
            Toast.makeText(service, "这一页没有能标记的文字，换个页面再点球", Toast.LENGTH_SHORT).show()
            return
        }

        picked.clear()
        removeBall()

        val fixedWords = scan.fixed
        val scrollWords = scan.scrollable

        val dim = FrameLayout(service).apply {
            setBackgroundColor(if (skin.night) 0xA6000000.toInt() else 0x8A000000.toInt())
            isClickable = true
            setOnClickListener { closePanel() }
        }

        var refresh: (() -> Unit)? = null

        val card = GlassPanel(service, 30f).apply {
            skin = this@MarkOverlay.skin
            tint = if (skin.night) 0xF216171A.toInt() else 0xF8FFFFFF.toInt()
            isClickable = true
            setOnClickListener { }
            maxHeightPx = (service.resources.displayMetrics.heightPixels * 0.74f).toInt()
        }

        val body = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(service.dpi(20f), service.dpi(18f), service.dpi(20f), service.dpi(16f))
        }

        val head = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(TextView(service).apply {
            text = "标记 · ${sessionLabel.ifEmpty { sessionPkg }}"
            setTextSize(16f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val count = TextView(service).apply {
            setTextSize(11.5f)
            setTextColor(skin.accent)
            setPadding(service.dpi(8f), service.dpi(4f), service.dpi(2f), service.dpi(4f))
        }
        head.addView(count)
        body.addView(head)

        body.addView(TextView(service).apply {
            text = "每次点球都会重新扫描这一页。绿色是固定显示的控件，置顶；灰色来自可滑动区域，也能选。"
            setTextSize(12f)
            setTextColor(skin.faint)
            setLineSpacing(service.dp(2f), 1f)
            setPadding(0, service.dpi(6f), 0, service.dpi(10f))
        })

        val fixedBlock = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
        }
        val fixedLabel = TextView(service).apply {
            setTextSize(11.5f)
            setTextColor(skin.accent)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, service.dpi(6f))
        }
        val fixedStrip = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val fixedScroll = HorizontalScrollView(service).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            addView(fixedStrip)
        }
        fixedBlock.addView(fixedLabel)
        fixedBlock.addView(fixedScroll)
        body.addView(fixedBlock, LinearLayout.LayoutParams(-1, -2))

        val scrollLabel = TextView(service).apply {
            setTextSize(11.5f)
            setTextColor(skin.faint)
            setPadding(0, service.dpi(8f), 0, service.dpi(6f))
        }
        body.addView(scrollLabel, LinearLayout.LayoutParams(-1, -2))

        val listBoxView = LinearLayout(service).apply {
            orientation = LinearLayout.VERTICAL
        }
        val listScroll = ScrollView(service).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(listBoxView, ViewGroup.LayoutParams(-1, -2))
        }
        val listHeight = if (fixedWords.isEmpty()) {
            min(service.dpi(310f), (service.resources.displayMetrics.heightPixels * 0.38f).toInt())
        } else {
            min(service.dpi(250f), (service.resources.displayMetrics.heightPixels * 0.31f).toInt())
        }
        body.addView(listScroll, LinearLayout.LayoutParams(-1, listHeight))

        val footer = LinearLayout(service).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, service.dpi(14f), 0, 0)
        }
        val submit = AccentButton(service).apply {
            skin = this@MarkOverlay.skin
            text = "提交"
        }
        val finish = GhostButton(service).apply {
            skin = this@MarkOverlay.skin
            text = "结束"
            setTextColor(if (skin.night) 0xFFA7A7AD.toInt() else 0xFF5F5F66.toInt())
        }
        footer.addView(submit, LinearLayout.LayoutParams(0, service.dpi(46f), 1f).apply {
            rightMargin = service.dpi(6f)
        })
        footer.addView(finish, LinearLayout.LayoutParams(0, service.dpi(46f), 1f).apply {
            leftMargin = service.dpi(6f)
        })
        body.addView(footer)

        fun toggleWord(word: String) {
            if (word in picked) picked.remove(word) else picked.add(word)
            refresh?.invoke()
        }

        refresh = {
            // 固定项单独置顶，不参与下方可滑动列表的滚动。
            fixedBlock.visibility = if (fixedWords.isEmpty()) View.GONE else View.VISIBLE
            fixedLabel.text = "固定显示 · ${fixedWords.size}"
            fixedStrip.removeAllViews()
            for (word in fixedWords) {
                val on = word in picked
                val style = MarkOverlayStyle.fixedWord(on)
                fixedStrip.addView(TextView(service).apply {
                    text = word
                    setTextSize(12.5f)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTextColor(skin.accent)
                    typeface = if (style.bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setPadding(service.dpi(12f), service.dpi(9f), service.dpi(12f), service.dpi(9f))
                    background = GradientDrawable().apply {
                        cornerRadius = service.dp(14f).toFloat()
                        setColor(withAlpha(skin.accent, style.backgroundAlpha))
                        if (style.outlined) setStroke(service.dp(1f).toInt(), skin.accent)
                    }
                    setOnClickListener { toggleWord(word) }
                }, LinearLayout.LayoutParams(-2, -2).apply {
                    rightMargin = service.dpi(6f)
                })
            }

            scrollLabel.text = if (scrollWords.isEmpty()) {
                "可滑动区域 · 没有可选项"
            } else {
                "可滑动区域 · ${scrollWords.size} · 灰色也能选"
            }

            listBoxView.removeAllViews()
            if (scrollWords.isEmpty()) {
                listBoxView.addView(TextView(service).apply {
                    text = "这一页没有可滑动区域里的文字，勾选上方固定项即可"
                    setTextSize(12f)
                    setTextColor(skin.faint)
                    setPadding(service.dpi(6f), service.dpi(10f), service.dpi(6f), service.dpi(10f))
                })
            }
            for (word in scrollWords) {
                val on = word in picked
                val row = LinearLayout(service).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(service.dpi(12f), service.dpi(11f), service.dpi(10f), service.dpi(11f))
                    background = softRow(on)
                    isClickable = true
                    setOnClickListener { toggleWord(word) }
                }
                row.addView(TextView(service).apply {
                    text = if (on) "●" else "○"
                    setTextSize(13f)
                    setTextColor(if (on) skin.ink else skin.faint)
                    setPadding(0, 0, service.dpi(10f), 0)
                })
                row.addView(TextView(service).apply {
                    text = word
                    setTextSize(13f)
                    setTextColor(if (on) skin.ink else skin.soft)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                listBoxView.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = service.dpi(6f)
                })
            }
            count.text = if (picked.isEmpty()) {
                "可选 ${fixedWords.size + scrollWords.size} 条"
            } else {
                "已选 ${picked.size}"
            }
            submit.alpha = if (picked.isEmpty()) 0.55f else 1f
        }

        submit.setOnClickListener {
            if (picked.isEmpty()) {
                Toast.makeText(service, "先点选至少一条文字", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val added = saveMarks()
            picked.clear()
            removePanel()
            ensureBall()
            Toast.makeText(
                service,
                if (added > 0) "已提交 $added 条，点球继续扫下一页" else "这些标记已经有了",
                Toast.LENGTH_SHORT
            ).show()
        }
        finish.setOnClickListener { finishAndReturn() }

        refresh.invoke()

        val cardLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
        ).apply {
            leftMargin = service.dpi(16f)
            rightMargin = service.dpi(16f)
            bottomMargin = service.dpi(22f)
        }
        card.addView(body, FrameLayout.LayoutParams(-1, -2))
        dim.addView(card, cardLp)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        runCatching {
            wm.addView(dim, lp)
            panelRoot = dim
            dim.alpha = 0f
            dim.animate().alpha(1f).setDuration(160).start()
            card.translationY = service.dp(24f)
            card.alpha = 0f
            card.animate().translationY(0f).alpha(1f).setDuration(200).start()
        }.onFailure {
            Log.add("Mark panel error: ${it.message}")
            panelRoot = null
            ensureBall()
        }
    }

    private fun softRow(on: Boolean): android.graphics.drawable.GradientDrawable =
        android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = service.dp(14f).toFloat()
            // 可滑动项只走灰阶，绿色只留给上方的固定项。
            setColor(
                if (on) {
                    if (skin.night) 0x24FFFFFF else 0x14000000
                } else if (skin.night) 0x0CFFFFFF else 0x06000000
            )
        }

    private fun closePanel() {
        removePanel()
        picked.clear()
        ensureBall()
    }

    private fun removePanel() {
        panelRoot?.let { runCatching { wm.removeView(it) } }
        panelRoot = null
    }

    private fun finishAndReturn() {
        MarkPick.clear()
        forceDismiss()
        runCatching {
            service.startActivity(
                Intent(service, HomeActivity::class.java).addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            )
        }
    }

    // ---------- 取词与保存 ----------

    private fun scanWords(): WordScan {
        val fixed = LinkedHashSet<String>()
        val scrollable = LinkedHashSet<String>()
        val root = runCatching { service.rootInActiveWindow }.getOrNull()
            ?: return WordScan(emptyList(), emptyList())

        fun walk(node: AccessibilityNodeInfo?, depth: Int, insideScroll: Boolean) {
            if (node == null || depth > 40 || fixed.size + scrollable.size > 120) return
            val cls = node.className?.toString().orEmpty()
            val scrollLike = node.isScrollable || isScrollContainer(cls)
            val childInside = insideScroll || scrollLike
            if (!cls.contains("EditText", true)) {
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val value = when {
                    text.length in 2..80 -> text
                    desc.length in 2..80 -> desc
                    else -> ""
                }
                if (value.isNotEmpty() && !value.contains("\n")) {
                    if (childInside) scrollable.add(value) else fixed.add(value)
                }
            }
            for (i in 0 until node.childCount) {
                val child = runCatching { node.getChild(i) }.getOrNull() ?: continue
                try {
                    walk(child, depth + 1, childInside)
                } finally {
                    @Suppress("DEPRECATION")
                    runCatching { child.recycle() }
                }
            }
        }
        try {
            walk(root, 0, false)
        } finally {
            @Suppress("DEPRECATION")
            runCatching { root.recycle() }
        }

        val fixedList = fixed.toList().take(20)
        // 同一段文字固定区和滚动区都出现时，固定区优先，避免上下重复。
        val scrollList = scrollable.filterNot { it in fixedList }.take(60)
        return WordScan(fixedList, scrollList)
    }

    private fun isScrollContainer(className: String): Boolean {
        val lower = className.lowercase()
        return lower.contains("scrollview") ||
            lower.contains("recyclerview") ||
            lower.contains("listview") ||
            lower.contains("viewpager") ||
            lower.contains("webview") ||
            lower.contains("horizontalscrollview")
    }

    private fun saveMarks(): Int {
        if (sessionPkg.isEmpty() || picked.isEmpty()) return 0
        val all = Store.marks(service)
        val existing = all.filter { it.pkg == sessionPkg }.map { it.text.trim().lowercase() }.toSet()
        var added = 0
        picked.forEach { word ->
            val key = word.trim().lowercase()
            if (key.isNotEmpty() && key !in existing) {
                all.add(
                    Mark(
                        id = "${System.currentTimeMillis()}-${added}-${key.hashCode()}",
                        pkg = sessionPkg,
                        appLabel = sessionLabel,
                        text = word.trim()
                    )
                )
                added++
            }
        }
        if (added > 0) {
            Store.saveMarks(service, all)
            Log.add("Mark submitted: $sessionPkg +$added")
        }
        return added
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (Color.alpha(color) * alpha).toInt().coerceIn(0, 255)
        return Color.argb(a, Color.red(color), Color.green(color), Color.blue(color))
    }

    companion object {
        @Volatile
        private var inst: MarkOverlay? = null

        fun showOn(service: AccessibilityService, pkg: String, label: String) {
            val o = inst?.takeIf { it.service === service } ?: MarkOverlay(service).also { inst = it }
            o.show(pkg, label)
        }

        fun forceDismiss() {
            inst?.forceDismiss()
            inst = null
        }
    }
}

/** 标记悬浮球：白色智能按钮 + 黑色四芒星，和底部星芒球同一套语言。 */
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
