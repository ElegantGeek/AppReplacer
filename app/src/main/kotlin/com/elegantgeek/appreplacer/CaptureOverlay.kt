package com.elegantgeek.appreplacer

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max

/**
 * 控件抓取浮层。
 *
 * 点抓取球只打开智能卡片，不立即进入抓取；卡片里的「开始抓取」才收起卡片、
 * 显示全屏 pick 画布并把球重新放到最上层。点中控件后再打开控件信息卡，
 * 只有「确定加入标记」才落库，关闭卡片不会结束会话。
 */
object CaptureOverlay {

    private enum class CardKind { NONE, CONTROL, DETAIL }

    private val main = Handler(Looper.getMainLooper())

    private var service: SwapService? = null
    private var wm: WindowManager? = null

    private var trigger: MarkBallView? = null
    private var triggerLp: WindowManager.LayoutParams? = null

    /** 球最后中心坐标（屏幕坐标），供卡片展开动画和重新 add 球使用。 */
    internal var lastBallCx: Float = Float.NaN
    internal var lastBallCy: Float = Float.NaN

    private var cardFrame: FrameLayout? = null
    private var cardPanel: GlassPanel? = null
    private var cardKind = CardKind.NONE

    private var pickFrame: FrameLayout? = null
    private var drawView: NodeDrawView? = null
    private var snapshot: NodeSnapshot? = null
    private var selected = -1
    private var picking = false

    private var targetPkg = ""
    private var targetLabel = ""
    private var targetActivity = ""

    private var screenW = 0
    private var screenH = 0

    // ---- 触发球 ----

    fun showTrigger(service: SwapService, pkg: String, label: String): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { runCatching { showTrigger(service, pkg, label) } }
            return true
        }
        // pick 层存在时也要允许重新 add 球；只要球本身已在同一目标上才复用。
        if (trigger != null && triggerLp != null && targetPkg == pkg) return true
        removeTrigger()
        val window = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        this.service = service
        this.wm = window
        targetPkg = pkg
        targetLabel = label
        targetActivity = service.captureActivityClass(pkg) ?: targetActivity
        screenW = service.resources.displayMetrics.widthPixels
        screenH = service.resources.displayMetrics.heightPixels
        val size = CaptureCardUi.dp(service, 56f)
        val margin = CaptureCardUi.dp(service, 14f)
        val top = CaptureCardUi.dp(service, 24f)
        val maxX = (screenW - size - margin).coerceAtLeast(margin)
        val maxY = (screenH - size - top).coerceAtLeast(top)
        val saved = ballCenter()

        val lp = WindowManager.LayoutParams(
            size,
            size,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            if (saved != null) {
                x = (saved.first - size / 2f).toInt().coerceIn(margin, maxX)
                y = (saved.second - size / 2f).toInt().coerceIn(top, maxY)
            } else {
                x = maxX
                y = ((screenH - size) / 2).coerceIn(top, maxY)
            }
        }
        val ball = MarkBallView(service).apply {
            skin = CaptureCardUi.theme(service)
            contentDescription = "抓取控件：点一下打开抓取卡片，长按拖动可移动"
            isClickable = true
            setOnClickListener { CaptureSession.onTriggerTapped(service) }
        }
        attachTriggerDrag(service, ball, lp, size, margin, top, maxX, maxY)
        runCatching {
            window.addView(ball, lp)
            trigger = ball
            triggerLp = lp
            rememberBall(lp, size)
        }.onFailure {
            Log.add("Capture: trigger add failed ${it.javaClass.simpleName}")
            trigger = null
            triggerLp = null
        }
        if (trigger != null) Log.add("Capture: trigger ball added pkg=$pkg")
        return trigger != null
    }

    private fun attachTriggerDrag(
        service: SwapService,
        ball: View,
        lp: WindowManager.LayoutParams,
        size: Int,
        margin: Int,
        top: Int,
        maxX: Int,
        maxY: Int
    ) {
        val slop = ViewConfiguration.get(service).scaledTouchSlop
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false
        var moved = false
        // 长按后才进入拖拽，短按仍然是打开智能卡；和标记球的交互一致。
        val longPress = Runnable {
            if (!dragging && ball.isAttachedToWindow) {
                dragging = true
                ball.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            }
        }

        fun remember() {
            lastBallCx = lp.x + size / 2f
            lastBallCy = lp.y + size / 2f
        }

        fun update() {
            runCatching { wm?.updateViewLayout(ball, lp) }
                .onFailure { Log.add("Capture: drag update failed ${it.javaClass.simpleName}") }
            remember()
        }

        fun snapToEdge() {
            lp.x = if (lp.x + size / 2 < screenW / 2) margin else maxX
            lp.y = lp.y.coerceIn(top, maxY)
            update()
        }

        ball.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    moved = false
                    (ball as? StarGlassView)?.setPressFeedback(true)
                    ball.removeCallbacks(longPress)
                    ball.postDelayed(longPress, ViewConfiguration.getLongPressTimeout().toLong())
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && kotlin.math.hypot(dx.toDouble(), dy.toDouble()) > slop) {
                        // 长按计时未到就滑动：视为普通点击前的移动，取消拖拽资格。
                        moved = true
                        (ball as? StarGlassView)?.setPressFeedback(false)
                        ball.removeCallbacks(longPress)
                    }
                    if (dragging) {
                        lp.x = (startX + dx.toInt()).coerceIn(margin, maxX)
                        lp.y = (startY + dy.toInt()).coerceIn(top, maxY)
                        update()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    (ball as? StarGlassView)?.setPressFeedback(false)
                    ball.removeCallbacks(longPress)
                    if (dragging) snapToEdge() else if (!moved) v.performClick()
                    dragging = false
                    moved = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    (ball as? StarGlassView)?.setPressFeedback(false)
                    ball.removeCallbacks(longPress)
                    if (dragging) snapToEdge() else remember()
                    dragging = false
                    moved = false
                    true
                }
                else -> false
            }
        }
    }

    fun removeTrigger() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { removeTrigger() }
            return
        }
        val view = trigger ?: return
        rememberTriggerCenter(view)
        trigger = null
        triggerLp = null
        runCatching { wm?.removeView(view) }
            .onFailure { Log.add("Capture: trigger remove failed ${it.javaClass.simpleName}") }
    }

    private fun rememberBall(lp: WindowManager.LayoutParams, size: Int) {
        lastBallCx = lp.x + size / 2f
        lastBallCy = lp.y + size / 2f
    }

    private fun rememberTriggerCenter(view: View) {
        val loc = IntArray(2)
        runCatching { view.getLocationOnScreen(loc) }
        if (view.width > 0 && view.height > 0 && loc[0] != 0 && loc[1] != 0) {
            lastBallCx = loc[0] + view.width / 2f
            lastBallCy = loc[1] + view.height / 2f
            return
        }
        triggerLp?.let { lp ->
            if (view.width > 0) {
                lastBallCx = lp.x + view.width / 2f
                lastBallCy = lp.y + view.height / 2f
            }
        }
    }

    internal fun ballCenter(): Pair<Float, Float>? =
        if (lastBallCx.isFinite() && lastBallCy.isFinite()) lastBallCx to lastBallCy else null

    /**
     * 智能卡打开时把球藏到 scrim 下面（INVISIBLE 不接收触摸，但保留窗口位置），
     * 卡片关闭后再恢复。这样卡片打开时画面里只有居中的智能卡，符合规则页。
     */
    internal fun setTriggerVisible(visible: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { setTriggerVisible(visible) }
            return
        }
        trigger?.visibility = if (visible) View.VISIBLE else View.INVISIBLE
    }

    /** 关闭所有抓取窗口。窗口移除前先取消 AfterLayout 的 pending task。 */
    fun hideAll() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { hideAll() }
            return
        }
        AfterLayout.cancelAll()
        hideCard()
        hidePick()
        removeTrigger()
        // 清空本对象自己的主线程队列，避免 hideAll 之后残留的 show 回调重新复活旧浮层引用。
        main.removeCallbacksAndMessages(null)
        picking = false
        selected = -1
        snapshot = null
        service = null
        wm = null
        targetPkg = ""
        targetLabel = ""
        targetActivity = ""
    }

    // ---- 智能卡片 ----

    fun showControl(service: SwapService, pkg: String, label: String, activity: String): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post { runCatching { showControl(service, pkg, label, activity) } }
            return true
        }
        if (cardFrame != null) hideCard()
        val window = service.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return false
        if (picking && targetPkg.isNotBlank() && targetPkg != pkg) {
            // 正常由 CaptureSession 的 hideAll 收口；这里只做最后一道防串包。
            hidePick()
            picking = false
            selected = -1
        }
        this.service = service
        this.wm = window
        targetPkg = pkg
        targetLabel = label
        targetActivity = service.captureActivityClass(pkg) ?: activity
        screenW = service.resources.displayMetrics.widthPixels
        screenH = service.resources.displayMetrics.heightPixels
        snapshot = captureSnapshot(service, pkg) ?: NodeSnapshot.empty()
        drawView?.invalidate()
        return openCard(CardKind.CONTROL, null)
    }

    private fun captureSnapshot(svc: SwapService, pkg: String): NodeSnapshot? {
        val root = svc.captureRoot(pkg) ?: run {
            Log.add("Capture: target not foreground pkg=$pkg")
            return null
        }
        return NodeSnapshot.fromRoot(root, pkg, svc.packageName).also {
            Log.add("Capture: node snapshot pkg=$pkg nodes=${it.nodes.size} elapsed=${it.stats.elapsedMs}ms")
        }
    }

    private fun openCard(kind: CardKind, node: NodeSnapshot.Node?): Boolean {
        val svc = service ?: return false
        val window = wm ?: return false
        setTriggerVisible(true)
        val skin = CaptureCardUi.theme(svc)
        val (cardWidth, cardHeight) = CaptureCardUi.size(svc, screenW, screenH)
        val stage = CaptureCardUi.stage(svc, skin) { dismissCard() }
        val panel = when (kind) {
            CardKind.DETAIL -> node?.let { buildDetailCard(svc, skin, it) } ?: return false
            CardKind.CONTROL -> buildControlCard(svc, skin)
            CardKind.NONE -> return false
        }
        panel.maxHeightPx = cardHeight
        stage.addView(panel, FrameLayout.LayoutParams(cardWidth, cardHeight, Gravity.CENTER))
        cardFrame = stage
        cardPanel = panel
        cardKind = kind
        val lp = fullScreenParams()
        val added = runCatching { window.addView(stage, lp) }
            .onFailure {
                Log.add("Capture: card add failed ${it.javaClass.simpleName}")
                cardFrame = null
                cardPanel = null
                cardKind = CardKind.NONE
            }
            .isSuccess
        if (!added) return false
        setTriggerVisible(false)
        val anchor = ballCenter()
        CaptureCardUi.animateIn(
            panel,
            cardWidth,
            cardHeight,
            anchor?.first ?: Float.NaN,
            anchor?.second ?: Float.NaN
        )
        if (kind == CardKind.DETAIL) {
            Log.add("Capture: node detail open pkg=$targetPkg index=${node?.index ?: -1}")
        }
        return true
    }

    private fun buildControlCard(c: Context, skin: Skin): GlassPanel {
        val panel = CaptureCardUi.panel(c, skin)
        val content = CaptureCardUi.content(c)
        val count = snapshot?.nodes?.size ?: 0
        val subtitle = "${simpleActivity(targetActivity)} · $targetPkg · $count 个节点"
        content.addView(CaptureCardUi.header(
            c,
            skin,
            "抓取 · ${targetLabel.ifBlank { targetPkg }}",
            subtitle,
            onClose = { dismissCard() }
        ), LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(c).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        body.addView(CaptureCardUi.paragraph(
            c,
            skin,
            if (picking) {
                "抓取中：点卡片外的目标页控件选中，确认后加入标记；拖球可换位置。"
            } else {
                "点「开始抓取」收起卡片，只剩悬浮球；点目标页控件选中后确认。"
            }
        ), LinearLayout.LayoutParams(-1, -2))
        addResultSections(c, skin, body, 2)
        scroll.addView(body, ViewGroup.LayoutParams(-1, -2))
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val footer = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (picking) {
            footer.addView(CaptureCardUi.secondaryButton(c, skin, "停止抓取") {
                CaptureSession.finish("stop")
            }, LinearLayout.LayoutParams(0, CaptureCardUi.dp(c, 48f), 1f).apply {
                rightMargin = CaptureCardUi.dp(c, 6f)
            })
            footer.addView(CaptureCardUi.primaryButton(c, skin, "继续抓取") {
                safe("Resume") { resumePicking() }
            }, LinearLayout.LayoutParams(0, CaptureCardUi.dp(c, 48f), 1.35f).apply {
                leftMargin = CaptureCardUi.dp(c, 6f)
            })
        } else {
            footer.addView(CaptureCardUi.primaryButton(c, skin, "开始抓取") {
                safe("Begin") { beginPicking() }
            }, LinearLayout.LayoutParams(-1, CaptureCardUi.dp(c, 48f)))
        }
        content.addView(footer, LinearLayout.LayoutParams(-1, -2))

        panel.addView(content, FrameLayout.LayoutParams(-1, -1))
        return panel
    }

    private fun buildDetailCard(
        c: Context,
        skin: Skin,
        n: NodeSnapshot.Node
    ): GlassPanel {
        val panel = CaptureCardUi.panel(c, skin)
        val content = CaptureCardUi.content(c)
        content.addView(CaptureCardUi.header(
            c,
            skin,
            "控件信息",
            "${targetLabel.ifBlank { targetPkg }} · ${simpleActivity(targetActivity)}",
            onClose = { dismissCard() }
        ), LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(c).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        body.addView(CaptureCardUi.paragraph(
            c,
            skin,
            "确认后才会写入节点标记；点「重新选择」返回抓取画布。"
        ), LinearLayout.LayoutParams(-1, -2))
        body.addView(CaptureCardUi.infoRow(c, skin, "类名", n.className), LinearLayout.LayoutParams(-1, -2))
        body.addView(CaptureCardUi.infoRow(
            c,
            skin,
            "文本",
            n.text.trim().ifEmpty { n.desc.trim() }
        ), LinearLayout.LayoutParams(-1, -2))
        body.addView(CaptureCardUi.infoRow(
            c,
            skin,
            "viewId",
            n.viewId.trim().ifEmpty { "—" }
        ), LinearLayout.LayoutParams(-1, -2))
        body.addView(CaptureCardUi.infoRow(
            c,
            skin,
            "bounds",
            n.bounds.joinToString(", ")
        ), LinearLayout.LayoutParams(-1, -2))
        body.addView(CaptureCardUi.infoRow(
            c,
            skin,
            "状态",
            "可点击 ${if (n.clickable) "是" else "否"} · 可见 ${if (n.visible) "是" else "否"}"
        ), LinearLayout.LayoutParams(-1, -2))
        scroll.addView(body, ViewGroup.LayoutParams(-1, -2))
        content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        val footer = LinearLayout(c).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        footer.addView(CaptureCardUi.secondaryButton(c, skin, "重新选择") {
            dismissCard()
        }, LinearLayout.LayoutParams(0, CaptureCardUi.dp(c, 48f), 1f).apply {
            rightMargin = CaptureCardUi.dp(c, 6f)
        })
        footer.addView(CaptureCardUi.primaryButton(c, skin, "确定加入标记") {
            safe("Mark") { confirmMark(n) }
        }, LinearLayout.LayoutParams(0, CaptureCardUi.dp(c, 48f), 1.4f).apply {
            leftMargin = CaptureCardUi.dp(c, 6f)
        })
        content.addView(footer, LinearLayout.LayoutParams(-1, -2))

        panel.addView(content, FrameLayout.LayoutParams(-1, -1))
        return panel
    }

    private fun addResultSections(c: Context, skin: Skin, parent: LinearLayout, limit: Int) {
        val pages = ActivityPageStore(c).loadForPackage(targetPkg)
            .sortedByDescending { it.lastAt }
        val marks = Store.marks(c).filter { it.pkg == targetPkg }

        parent.addView(CaptureCardUi.sectionLabel(c, skin, "本应用活动页 · ${pages.size}"))
        if (pages.isEmpty()) {
            parent.addView(CaptureCardUi.emptyRow(c, skin, "暂无"))
        } else {
            pages.take(limit).forEach { page ->
                parent.addView(CaptureCardUi.resultRow(c, skin, page.simpleName(), page.value))
            }
        }

        parent.addView(CaptureCardUi.sectionLabel(c, skin, "本应用标记 · ${marks.size}"))
        if (marks.isEmpty()) {
            parent.addView(CaptureCardUi.emptyRow(c, skin, "暂无"))
        } else {
            marks.takeLast(limit).reversed().forEach { mark ->
                parent.addView(CaptureCardUi.resultRow(
                    c,
                    skin,
                    CaptureCardUi.markLabel(mark),
                    CaptureCardUi.markKindLabel(mark) + if (mark.enabled) "" else " · 已禁用",
                    active = mark.enabled
                ))
            }
        }
    }

    private fun dismissCard() {
        val wasDetail = cardKind == CardKind.DETAIL
        hideCard()
        setTriggerVisible(true)
        if (wasDetail) {
            selected = -1
            drawView?.invalidate()
        }
    }

    /** 只移除卡片；球和 pick 层保持原状，绝不结束会话。 */
    private fun hideCard() {
        AfterLayout.cancelAll()
        val root = cardFrame ?: return
        cardPanel?.animate()?.cancel()
        cardPanel?.setLayerType(View.LAYER_TYPE_NONE, null)
        cardFrame = null
        cardPanel = null
        cardKind = CardKind.NONE
        runCatching { wm?.removeView(root) }
            .onFailure { e -> Log.add("Capture: card remove failed ${e.javaClass.simpleName}") }
    }

    // ---- 开始/继续抓取 ----

    private fun beginPicking() {
        val svc = service ?: return
        // 取不到根时不能沿用打开卡片时的旧快照，否则会按过期 bounds 选中旧页面。
        snapshot = captureSnapshot(svc, targetPkg)
        val nodes = snapshot?.nodes
        if (nodes.isNullOrEmpty()) {
            snapshot = null
            selected = -1
            drawView?.invalidate()
            toast("目标窗口暂无可读节点")
            return
        }
        selected = -1
        enterPicking(svc)
    }

    private fun resumePicking() {
        val svc = service ?: return
        snapshot = captureSnapshot(svc, targetPkg) ?: snapshot
        if (snapshot?.nodes.isNullOrEmpty()) {
            toast("目标窗口暂无可读节点")
            return
        }
        selected = -1
        drawView?.invalidate()
        enterPicking(svc)
    }

    private fun enterPicking(svc: SwapService) {
        picking = true
        hideCard()
        removeTrigger()
        if (!showPick()) {
            picking = false
            if (!showTrigger(svc, targetPkg, targetLabel)) {
                toast("无法显示抓取画布")
                CaptureSession.finish("pick_failed")
                return
            }
            openCard(CardKind.CONTROL, null)
            toast("无法打开抓取画布")
            return
        }
        if (!showTrigger(svc, targetPkg, targetLabel)) {
            hidePick()
            picking = false
            toast("无法显示悬浮球")
            // 没有球就无法继续选控件；宁可结束会话，也不要把无球的抓取状态留在后台。
            CaptureSession.finish("trigger_failed")
            return
        }
        Log.add("Capture: pick started pkg=$targetPkg")
    }

    private fun showPick(): Boolean {
        if (pickFrame != null) return true
        val svc = service ?: return false
        val root = FrameLayout(svc).apply {
            setBackgroundColor(Color.TRANSPARENT)
            isClickable = false
            isFocusable = false
        }
        val draw = NodeDrawView(svc).apply {
            snapshotProvider = { snapshot }
            selectedProvider = { selected }
            onPick = { x, y -> hitTest(x, y) }
            skin = CaptureCardUi.theme(svc)
        }
        drawView = draw
        root.addView(draw, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT
        ))
        pickFrame = root
        val window = wm ?: run {
            pickFrame = null
            drawView = null
            return false
        }
        val ok = runCatching { window.addView(root, fullScreenParams()) }
            .onFailure { e ->
                Log.add("Capture: pick add failed ${e.javaClass.simpleName}")
                pickFrame = null
                drawView = null
            }
            .isSuccess
        if (!ok) {
            pickFrame = null
            drawView = null
        }
        return ok
    }

    private fun hidePick() {
        val root = pickFrame ?: return
        pickFrame = null
        drawView = null
        runCatching { wm?.removeView(root) }
            .onFailure { e -> Log.add("Capture: pick remove failed ${e.javaClass.simpleName}") }
    }

    // ---- 选中/确认 ----

    private fun hitTest(sx: Float, sy: Float) {
        safe("Tap") {
            // 页面可能已经滚动 / 刷新：点按瞬间重新抓一次树，避免沿用旧 bounds 错位。
            val svc = service ?: return@safe
            val fresh = captureSnapshot(svc, targetPkg)
            if (fresh != null) snapshot = fresh
            val s = snapshot ?: return@safe
            if (s.nodes.isEmpty()) return@safe
            val onlyVisible = pickNode(s, sx.toInt(), sy.toInt(), true)
            val best = onlyVisible ?: pickNode(s, sx.toInt(), sy.toInt(), false)
            if (best == null) {
                selected = -1
                drawView?.invalidate()
                return@safe
            }
            selected = best.index
            drawView?.invalidate()
            showNodeDetail(best)
        }
    }

    private fun pickNode(s: NodeSnapshot, x: Int, y: Int, onlyVisible: Boolean): NodeSnapshot.Node? {
        var best: NodeSnapshot.Node? = null
        var bestArea = Long.MAX_VALUE
        for (n in s.nodes) {
            if (onlyVisible && !n.visible) continue
            // 二次兜底只接受可点击节点，避免把离屏 / 隐藏面板里的过期控件选出来。
            if (!onlyVisible && !n.clickable) continue
            if (isRootLikeNode(n)) continue
            val r = capBoundsRect(n.bounds)
            if (r.width() <= 0 || r.height() <= 0) continue
            if (!r.contains(x, y)) continue
            val area = r.width().toLong() * r.height().toLong()
            if (best == null || area < bestArea || (area == bestArea && n.depth > best.depth)) {
                best = n
                bestArea = area
            }
        }
        return best
    }

    /**
     * 点空白不能选中根节点：depth=0、无 viewId/text、覆盖超过 90% 屏幕的
     * 全屏容器一律忽略。
     */
    private fun isRootLikeNode(n: NodeSnapshot.Node): Boolean {
        if (n.depth != 0) return false
        if (n.viewId.isNotBlank() || n.text.isNotBlank() || n.desc.isNotBlank()) return false
        val r = capBoundsRect(n.bounds)
        if (r.width() <= 0 || r.height() <= 0 || screenW <= 0 || screenH <= 0) return false
        val area = r.width().toLong() * r.height().toLong()
        val screenArea = screenW.toLong() * screenH.toLong()
        return area > (screenArea * 0.9f).toLong()
    }

    private fun showNodeDetail(node: NodeSnapshot.Node) {
        if (cardFrame != null) hideCard()
        openCard(CardKind.DETAIL, node)
    }

    private fun confirmMark(n: NodeSnapshot.Node) {
        val svc = service ?: return
        val result = CaptureResult.from(targetPkg, targetActivity.ifBlank { null }, n)
        if (!result.selector.isUsable()) {
            toast("这个控件没有可识别特征，请换个控件")
            Log.add("Capture: control rejected pkg=$targetPkg class=${n.className} reason=unusable")
            return
        }
        val mark = result.toMark(
            id = UUID.randomUUID().toString(),
            appLabel = targetLabel,
            note = "抓取 · ${n.className.substringAfterLast('.').ifEmpty { "Node" }}"
        )
        val marks = Store.marks(svc)
        if (marks.any { CaptureResult.sameSelector(it.selector, mark.selector) }) {
            toast("这个控件已在识别库")
            Log.add("Capture: control duplicate pkg=$targetPkg id=${n.viewId.ifBlank { "-" }}")
        } else {
            marks.add(mark)
            Store.saveMarks(svc, marks)
            toast("已添加识别控件")
            Log.add(
                "Capture: control added pkg=$targetPkg" +
                    " id=${n.viewId.ifBlank { "-" }} class=${n.className}"
            )
        }
        hideCard()
        setTriggerVisible(true)
        selected = -1
        drawView?.invalidate()
        // 不结束会话：回到 pick 层，可以继续选其它控件。
    }

    private fun simpleActivity(cls: String?): String {
        val value = cls?.trim().orEmpty()
        if (value.isEmpty()) return "—"
        return value.substringAfterLast('.').substringAfterLast('$').ifEmpty { value }
    }

    private fun toast(message: String) {
        val c = service ?: return
        runCatching { Toast.makeText(c, message, Toast.LENGTH_SHORT).show() }
    }

    private inline fun safe(tag: String, block: () -> Unit) {
        try {
            block()
        } catch (t: Throwable) {
            Log.add("Capture: $tag failed ${t.javaClass.simpleName}: ${t.message?.take(100) ?: ""}")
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

/**
 * 抓取画布：只在 picking 时存在，全屏可点节点轮廓；卡片区域由上层智能卡
 * 和 scrim 拦截。选中框使用 App 绿色，普通节点使用很淡的蓝。
 */
private class NodeDrawView(c: Context) : View(c) {

    var snapshotProvider: () -> NodeSnapshot? = { null }
    var selectedProvider: () -> Int = { -1 }
    var onPick: (Float, Float) -> Unit = { _, _ -> }
    var skin: Skin = Skin(true)
        set(value) { field = value; invalidate() }

    private val normal = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        color = 0x554FA6E8
        strokeWidth = 1.2f * resources.displayMetrics.density
    }
    private val selectedStroke = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * resources.displayMetrics.density
    }
    private val selectedFill = Paint().apply {
        isAntiAlias = true
        style = Paint.Style.FILL
    }
    private val origin = IntArray(2)
    private var downX = 0f
    private var downY = 0f
    private var moved = false
    private val slop = 12f * resources.displayMetrics.density

    init {
        isClickable = true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        try {
            val s = snapshotProvider() ?: return
            getLocationOnScreen(origin)
            val accent = skin.accent
            selectedStroke.color = accent
            selectedFill.color = Color.argb(
                0x26,
                Color.red(accent),
                Color.green(accent),
                Color.blue(accent)
            )
            canvas.save()
            canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())
            for (n in s.nodes) {
                if (!n.visible) continue
                val r = capBoundsRect(n.bounds)
                if (r.width() <= 0 || r.height() <= 0) continue
                canvas.drawRect(r, normal)
            }
            val sel = s.nodes.getOrNull(selectedProvider())
            if (sel != null) {
                val r = capBoundsRect(sel.bounds)
                if (r.width() > 0 && r.height() > 0) {
                    canvas.drawRect(r, selectedFill)
                    canvas.drawRect(r, selectedStroke)
                }
            }
            canvas.restore()
        } catch (t: Throwable) {
            Log.add("Capture: draw failed ${t.javaClass.simpleName}")
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        try {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX
                    downY = e.rawY
                    moved = false
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(e.rawX - downX) > slop || abs(e.rawY - downY) > slop) moved = true
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onPick(e.rawX, e.rawY)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> return true
            }
        } catch (t: Throwable) {
            Log.add("Capture: touch failed ${t.javaClass.simpleName}")
        }
        return false
    }
}
