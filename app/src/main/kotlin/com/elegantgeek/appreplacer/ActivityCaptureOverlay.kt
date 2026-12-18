package com.elegantgeek.appreplacer

import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * 抓活动页的智能卡片。
 *
 * 点球只打开卡片，不自动开始；「开始记录」后卡片收起、只留悬浮球，
 * 用户浏览目标应用后点球回来记录当前页。卡片打开时全屏 scrim + 居中玻璃卡；
 * 关闭卡片只移除卡片，不结束会话，也不主动移除球。
 */
object ActivityCaptureOverlay {

    private const val TICKER_MS = 1000L

    private val main = Handler(Looper.getMainLooper())

    private var service: SwapService? = null
    private var wm: WindowManager? = null

    private var cardFrame: FrameLayout? = null
    private var cardPanel: GlassPanel? = null
    private var headerSubtitle: TextView? = null
    private var currentLine: TextView? = null
    private var recordButton: TextView? = null
    private var resultsHost: LinearLayout? = null

    private var targetPkg = ""
    private var targetLabel = ""
    private var currentCls: String? = null
    private var started = false

    private var screenW = 0
    private var screenH = 0

    /**
     * 只在卡片可见时跟随当前 Activity。卡片关闭后立即移除，避免后台读窗口；
     * 读取失败不写日志，避免新增噪声。
     */
    private val ticker = object : Runnable {
        override fun run() {
            val c = service ?: return
            val pkg = targetPkg
            if (cardFrame == null || pkg.isBlank()) return
            val cls = runCatching { c.captureActivityClass(pkg) }.getOrNull()
            if (!cls.isNullOrBlank() && cls != currentCls) {
                currentCls = cls
                updateCurrentUi()
            }
            main.removeCallbacks(this)
            if (cardFrame != null) main.postDelayed(this, TICKER_MS)
        }
    }

    fun showControl(service: SwapService, pkg: String, label: String): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { runCatching { showControl(service, pkg, label) } }
            return true
        }
        if (cardFrame != null) hideCard()
        val window = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        if (targetPkg.isNotBlank() && targetPkg != pkg) {
            started = false
            currentCls = null
        }
        this.service = service
        this.wm = window
        targetPkg = pkg
        targetLabel = label
        currentCls = service.captureActivityClass(pkg) ?: currentCls
        screenW = service.resources.displayMetrics.widthPixels
        screenH = service.resources.displayMetrics.heightPixels
        return openCard()
    }

    private fun openCard(): Boolean {
        val svc = service ?: return false
        val window = wm ?: return false
        CaptureOverlay.setTriggerVisible(true)
        val skin = CaptureCardUi.theme(svc)
        val (cardWidth, cardHeight) = CaptureCardUi.size(svc, screenW, screenH)
        val stage = CaptureCardUi.stage(svc, skin) { dismissCard() }
        val panel = buildCard(svc, skin)
        panel.maxHeightPx = cardHeight
        stage.addView(panel, FrameLayout.LayoutParams(cardWidth, cardHeight, Gravity.CENTER))
        cardFrame = stage
        cardPanel = panel
        val added = runCatching { window.addView(stage, fullScreenParams()) }
            .onFailure { e ->
                Log.add("Capture: activity card add failed ${e.javaClass.simpleName}")
                cardFrame = null
                cardPanel = null
                headerSubtitle = null
                currentLine = null
                recordButton = null
                resultsHost = null
            }
            .isSuccess
        if (!added) return false
        CaptureOverlay.setTriggerVisible(false)
        val anchor = CaptureOverlay.ballCenter()
        CaptureCardUi.animateIn(
            panel,
            cardWidth,
            cardHeight,
            anchor?.first ?: Float.NaN,
            anchor?.second ?: Float.NaN
        )
        startTicker()
        Log.add("Capture: activity card open pkg=$targetPkg current=${currentCls ?: "none"}")
        return true
    }

    private fun buildCard(c: Context, skin: Skin): GlassPanel {
        val panel = CaptureCardUi.panel(c, skin)
        val content = CaptureCardUi.content(c)
        val header = CaptureCardUi.header(
            c,
            skin,
            "活动页 · ${targetLabel.ifBlank { targetPkg }}",
            currentActivityLabel(),
            onClose = { dismissCard() }
        )
        headerSubtitle = CaptureCardUi.subtitleOf(header)
        content.addView(header, LinearLayout.LayoutParams(-1, -2))

        if (!started) {
            val scroll = ScrollView(c).apply {
                isFillViewport = false
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            body.addView(CaptureCardUi.paragraph(
                c,
                skin,
                "点「开始记录」收起卡片，只剩悬浮球；浏览目标应用，点球回来记录当前页。"
            ), LinearLayout.LayoutParams(-1, -2))
            resultsHost = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            val resultList = resultsHost!!
            body.addView(resultList, LinearLayout.LayoutParams(-1, -2))
            renderResults(c, skin, 3)
            scroll.addView(body, ViewGroup.LayoutParams(-1, -2))
            content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

            content.addView(CaptureCardUi.primaryButton(c, skin, "开始记录") {
                safe("Start") { startRecording() }
            }, LinearLayout.LayoutParams(-1, CaptureCardUi.dp(c, 48f)))
        } else {
            currentLine = TextView(c).apply {
                text = "当前 Activity · —"
                setTextSize(13.5f)
                setTextColor(skin.ink)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setPadding(0, CaptureCardUi.dp(c, 8f), 0, CaptureCardUi.dp(c, 9f))
            }
            val line = currentLine!!
            content.addView(line, LinearLayout.LayoutParams(-1, -2))

            val scroll = ScrollView(c).apply {
                isFillViewport = false
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
            }
            resultsHost = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
            val resultList = resultsHost!!
            scroll.addView(resultList, ViewGroup.LayoutParams(-1, -2))
            content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
            renderResults(c, skin, 5)
            updateCurrentUi()

            val footer = LinearLayout(c).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            footer.addView(CaptureCardUi.secondaryButton(c, skin, "停止") {
                CaptureSession.finish("stop")
            }, LinearLayout.LayoutParams(0, CaptureCardUi.dp(c, 48f), 1f).apply {
                rightMargin = CaptureCardUi.dp(c, 6f)
            })
            recordButton = CaptureCardUi.primaryButton(c, skin, "记录当前页") {
                safe("Record") { recordCurrent() }
            }
            val record = recordButton!!
            footer.addView(record, LinearLayout.LayoutParams(
                0, CaptureCardUi.dp(c, 48f), 1.35f
            ).apply {
                leftMargin = CaptureCardUi.dp(c, 6f)
            })
            content.addView(footer, LinearLayout.LayoutParams(-1, -2))
        }

        panel.addView(content, FrameLayout.LayoutParams(-1, -1))
        return panel
    }

    private fun startRecording() {
        started = true
        dismissCard()
        // 不结束会话：只收起卡片，保留球；用户浏览后点球回来记录。
    }

    private fun startTicker() {
        main.removeCallbacks(ticker)
        main.postDelayed(ticker, TICKER_MS)
    }

    /** 关闭卡片并恢复悬浮球；用于用户主动关闭/开始记录。 */
    private fun dismissCard() {
        hideCard()
        CaptureOverlay.setTriggerVisible(true)
    }

    /** 关闭卡片只移除本卡片窗口，球与抓取会话保持。 */
    private fun hideCard() {
        main.removeCallbacks(ticker)
        AfterLayout.cancelAll()
        val root = cardFrame ?: return
        cardPanel?.animate()?.cancel()
        cardPanel?.setLayerType(View.LAYER_TYPE_NONE, null)
        cardFrame = null
        cardPanel = null
        headerSubtitle = null
        currentLine = null
        recordButton = null
        resultsHost = null
        runCatching { wm?.removeView(root) }
            .onFailure { e -> Log.add("Capture: activity card remove failed ${e.javaClass.simpleName}") }
    }

    fun hideAll() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { hideAll() }
            return
        }
        main.removeCallbacksAndMessages(null)
        hideCard()
        started = false
        currentCls = null
        targetPkg = ""
        targetLabel = ""
        service = null
        wm = null
    }

    private fun updateCurrentUi() {
        val label = simpleActivity(currentCls)
        headerSubtitle?.text = label
        currentLine?.text = "当前 Activity · $label"
        recordButton?.isEnabled = !currentCls.isNullOrBlank()
        recordButton?.alpha = if (recordButton?.isEnabled == true) 1f else 0.45f
    }

    private fun currentActivityLabel(): String = simpleActivity(currentCls)

    private fun renderResults(c: Context, skin: Skin, limit: Int) {
        val host = resultsHost ?: return
        host.removeAllViews()
        val pages = ActivityPageStore(c).loadForPackage(targetPkg)
            .sortedByDescending { it.lastAt }
        val marks = Store.marks(c).filter { it.pkg == targetPkg }

        host.addView(CaptureCardUi.sectionLabel(c, skin, "本应用活动页 · ${pages.size}"))
        if (pages.isEmpty()) {
            host.addView(CaptureCardUi.emptyRow(c, skin, "暂无"))
        } else {
            pages.take(limit).forEach { page ->
                host.addView(CaptureCardUi.resultRow(c, skin, page.simpleName(), page.value))
            }
        }

        host.addView(CaptureCardUi.sectionLabel(c, skin, "本应用标记 · ${marks.size}"))
        if (marks.isEmpty()) {
            host.addView(CaptureCardUi.emptyRow(c, skin, "暂无"))
        } else {
            marks.takeLast(limit).reversed().forEach { mark ->
                host.addView(CaptureCardUi.resultRow(
                    c,
                    skin,
                    CaptureCardUi.markLabel(mark),
                    CaptureCardUi.markKindLabel(mark) + if (mark.enabled) "" else " · 已禁用",
                    active = mark.enabled
                ))
            }
        }
    }

    private fun recordCurrent() {
        val c = service ?: return
        // 点按瞬间再读一次，确保落库的是用户看到并点击记录的那一页。
        currentCls = c.captureActivityClass(targetPkg) ?: currentCls
        val cls = currentCls?.trim().orEmpty()
        if (cls.isEmpty()) {
            Toast.makeText(c, "当前应用暂无活动记录", Toast.LENGTH_SHORT).show()
            return
        }
        ActivityPageStore(c).record(targetPkg, cls)
        Log.add("Capture: activity recorded pkg=$targetPkg cls=$cls")
        updateCurrentUi()
        renderResults(c, CaptureCardUi.theme(c), 5)
        Toast.makeText(c, "已记录活动页", Toast.LENGTH_SHORT).show()
        // 卡片保持打开，用户可以继续记录或点空白/关闭回到球。
    }

    private fun simpleActivity(cls: String?): String {
        val value = cls?.trim().orEmpty()
        if (value.isEmpty()) return "—"
        return value.substringAfterLast('.').substringAfterLast('$').ifEmpty { value }
    }

    private fun safe(tag: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.add("Capture: activity $tag failed ${t.javaClass.simpleName}: ${t.message?.take(100) ?: ""}")
            service?.let { c ->
                runCatching { Toast.makeText(c, "操作失败：${t.javaClass.simpleName}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun fullScreenParams(): WindowManager.LayoutParams =
        WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
}
