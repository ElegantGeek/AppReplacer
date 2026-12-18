package com.appreplacer.app

import android.app.Activity
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import rikka.shizuku.Shizuku
import kotlin.math.abs
import kotlin.math.min
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
private const val SHIZUKU_REQUEST_CODE = 4097
private const val SHORTCUT_ROLE_REQUEST = 4098
private const val EXPORT_CONFIG_REQUEST = 4099
private const val IMPORT_CONFIG_REQUEST = 4100
private const val FEEDBACK_FORM_URL = "https://yunbiz.wps.cn/c/collect/cWnVfCoOzv4"
private const val CONFIG_FILE_MAX_BYTES = 2 * 1024 * 1024

/**
 * 识别组收起态标题：应用名 + 分类型数量。数量口径以标记为准；
 * 另有快捷方式 / 活动页时把对应数量一并标清，纯快捷方式组不显示「0 标记」。
 */
internal fun identifyGroupTitle(
    label: String,
    markCount: Int,
    shortcutCount: Int,
    activityCount: Int
): String {
    if (markCount <= 0 && shortcutCount <= 0 && activityCount <= 0) return label
    val parts = mutableListOf<String>()
    if (markCount > 0) parts += "$markCount 标记"
    if (shortcutCount > 0) parts += "$shortcutCount 快捷方式"
    if (activityCount > 0) parts += "$activityCount 活动页"
    return "$label · ${parts.joinToString(" · ")}"
}

class HomeActivity : Activity() {

    /** 手动触发的去重窗口，见 TriggerThrottle。 */
    private val triggerThrottle = TriggerThrottle()

    private lateinit var skin: Skin
    private lateinit var root: FrameLayout
    private lateinit var content: FrameLayout
    private lateinit var overlay: FrameLayout
    private lateinit var dock: DockView
    private lateinit var morph: MorphView

    private var page = 0
    private var lastRenderedPage = 0
    private var hadWindowFocus = false
    private var managing = false
    private var advancedPermsOpen = false
    /** 标记 / 规则组条展开后，刷新页面也要保持展开；管理态强制收起。 */
    private val expandedMarkGroups = mutableSetOf<String>()
    private val expandedRuleGroups = mutableSetOf<String>()
    private val selected = HashSet<String>()

    private var rules: MutableList<Rule> = mutableListOf()
    private var marks: MutableList<Mark> = mutableListOf()
    private var shortcuts: MutableList<SavedShortcut> = mutableListOf()
    private var pendingRoleCallback: (() -> Unit)? = null
    /** 导出待写入的配置文本；等系统文档选择器返回 URI 后再落盘。 */
    private var pendingExportText: String? = null

    private val cards = mutableListOf<CardEntry>()
    /**
     * 左滑看下一张时，把刚划走的“当前前卡”记在这里；
     * 右滑只能从这里弹回上一张，绝不能把牌堆底部的旧卡当成“上一张”。
     * 新开卡、切页、关闭牌堆都会清空，避免跨页面把无关卡片翻回来。
     */
    private val deckBackStack = mutableListOf<CardEntry>()
    private val pageGlass = mutableListOf<GlassPanel>()
    private var appList: List<AppInfo> = emptyList()

    /** 规则 / 标记 / 权限都可能从外部页面返回后变化；用快照决定是否需要重画。 */
    private data class PermissionState(
        val accessibility: Boolean,
        val background: Boolean,
        val usage: Boolean,
        val root: Boolean,
        val shizuku: Boolean
    ) {
        val ready: Int get() = listOf(accessibility, background, usage, root, shizuku).count { it }
    }

    private var lastPermissionState: PermissionState? = null

    /** 刷新被跳过时的日志节流：相同 reason 30 秒内只写一条。 */
    private var lastSkipReason = ""

    /** Root 异步探测完成后回到主线程刷新，避免高级权限一直停在旧状态。 */
    private val rootCheckListener: (Boolean) -> Unit = {
        runOnUiThread {
            if (!isFinishing && !isDestroyed) refreshState("root probe result")
        }
    }

    private val shizukuBinderListener = object : Shizuku.OnBinderReceivedListener {
        override fun onBinderReceived() {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) refreshState("shizuku binder", force = true)
            }
        }
    }

    private val shizukuPermissionListener = object : Shizuku.OnRequestPermissionResultListener {
        override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
            if (requestCode != SHIZUKU_REQUEST_CODE) return
            Log.add(if (grantResult == PackageManager.PERMISSION_GRANTED) {
                "Shizuku permission: granted"
            } else {
                "Shizuku permission: denied"
            })
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                refreshState("shizuku permission", force = true)
                Toast.makeText(
                    this@HomeActivity,
                    if (grantResult == PackageManager.PERMISSION_GRANTED) "Shizuku 已授权" else "Shizuku 未授权",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private class CardEntry(
        val view: View,
        val page: Int,
        /** 页面主卡：切页/点球时优先置顶并复用，选择器、确认卡等子卡不参与。 */
        val primary: Boolean,
        val onClose: () -> Unit
    )

    private data class ShizukuState(
        val state: String,
        val action: String?,
        val granted: Boolean,
        val running: Boolean
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = savedInstanceState?.getInt("page", 0) ?: 0
        skin = Skin(nightOf(this, Store.themeMode(this)))
        rules = Store.rules(this)
        marks = Store.marks(this)
        runCatching { ShortcutStore(this).markStale(this) }
        shortcuts = ShortcutStore(this).load()
        Log.init(this)
        Log.add("App launched")
        CrashGuard.install()
        RootCheck.observe(rootCheckListener)
        runCatching {
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderListener)
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
        }

        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = skin.bg
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                window.setDecorFitsSystemWindows(false)
                window.insetsController?.setSystemBarsAppearance(
                    if (skin.night) 0 else WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                )
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                (if (skin.night) 0 else View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR)
        }

        root = FrameLayout(this).apply { setBackgroundColor(skin.bg) }
        content = FrameLayout(this)
        overlay = FrameLayout(this).apply { visibility = View.GONE }
        dock = DockView(this).apply {
            this.skin = this@HomeActivity.skin
            index = page
            onSelect = { i -> go(i) }
            onBallTap = { ballTapped() }
            onManageToggle = { on ->
                // DockView 传真实状态：进入/退出都同步，不再这里自己取反。
                managing = on
                selected.clear()
                dock.index = page
                dock.manageLabels = manageLabelsFor(page)
                renderPage(false)
            }
            onManageAction = { i -> manageAction(i) }
        }

        morph = MorphView(this).apply { skin = this@HomeActivity.skin }
        root.addView(content, FrameLayout.LayoutParams(-1, -1))
        root.addView(overlay, FrameLayout.LayoutParams(-1, -1))
        root.addView(dock, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        // 过场层压在最上面，球膨胀时才是“球本身变成卡片”，不是球浮在卡片上
        root.addView(morph, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        dock.post { dock.translationY = 0f }
        renderPage(true)
        lastPermissionState = permissionState()
        window.decorView.post { RecentsVisibility.sync(this) }
        Update.checkOnLaunch(this) { release ->
            window.decorView.post {
                if (isFinishing || isDestroyed) return@post
                if (cards.isEmpty()) {
                    showUpdateCard(release)
                } else {
                    Log.add("Update found: ${release.versionName}; card left open")
                    Toast.makeText(this, "发现新版本 ${release.versionName}，可在诊断页检查更新", Toast.LENGTH_LONG).show()
                }
            }
        }

        val g = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (kotlin.math.abs(dx) > dp(56f) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.6f) {
                    if (dx < 0 && page < 2) { go(page + 1); return true }
                    if (dx > 0 && page > 0) { go(page - 1); return true }
                }
                return false
            }
        })
        content.setOnTouchListener { _, ev -> g.onTouchEvent(ev) }
    }

    // ---------- 页面 ----------

    private fun go(i: Int) {
        if (i == page) return
        val hadCards = cards.isNotEmpty()
        val wasManaging = managing
        page = i
        dock.index = i
        managing = false
        selected.clear()
        if (wasManaging) dock.setManageAnimated(false, notify = false)
        if (i == 2) RootCheck.refreshAsync()
        renderPage(false)

        if (!hadCards) return
        deckBackStack.clear()
        deckRightPrev = null
        // 用户已经点空白收起整副牌：切页只换页面，不恢复、不长新卡。
        if (deckDismissed) return
        // 三页同一套：保留旧牌堆，恢复收起状态，再把本页主卡置顶；
        // 诊断页不再特判收回，否则刚收起的规则/标记卡会把诊断卡截走。
        content.post {
            if (page != i) return@post
            dock.backdrop = captureBackdrop()
            refreshCardBackdrops()
            if (overlay.visibility != View.VISIBLE) restoreCards()
            ensurePageCard(i, bringToTop = true)
        }
    }

    /** 切页后把每张卡片的玻璃底也换到新页面，不然会透出上一页的内容。 */
    private fun refreshCardBackdrops() {
        val full = dock.backdrop ?: return
        val origin = IntArray(2).also { content.getLocationOnScreen(it) }
        for (entry in cards) {
            val card = entry.view as? GlassPanel ?: continue
            val loc = IntArray(2)
            card.getLocationOnScreen(loc)
            card.backdrop = cropBackdrop(
                full, loc[0] - origin[0], loc[1] - origin[1], card.width, card.height
            )
        }
    }

    private fun renderPage(first: Boolean) {
        try {
            renderPageUnsafe(first)
        } catch (t: Throwable) {
            Log.add("Page render exception: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun renderPageUnsafe(first: Boolean) {
        // 启动早期窗口事件可能先于 onCreate 的建页调用；此时 dock 尚未挂上，
        // 直接等 onCreate 里的 renderPage(true)，避免刷出 lateinit 异常日志。
        if (!::dock.isInitialized) return
        pageGlass.clear()
        dock.manageLabels = manageLabelsFor(page)
        val view = when (page) {
            0 -> rulesPage()
            1 -> marksPage()
            else -> diagPage()
        }
        // 不再先 removeAllViews 再 add：旧页面留在下面，新页面从侧边压进来，
        // 中间不会有一帧空白，长按进管理态也不会“闪一下”。
        val olds = (0 until content.childCount).map { content.getChildAt(it) }
        val samePage = page == lastRenderedPage
        val dir = if (page >= lastRenderedPage) 1f else -1f
        content.addView(view, FrameLayout.LayoutParams(-1, -1))
        // 新页第一帧就是完全不透明，且自带页面底色；不再从 alpha=0 起步。
        // 否则新页栅格化慢的那一帧会露出底下的白/灰空屏，录屏里就是一整帧空白。
        view.alpha = 1f
        view.setBackgroundColor(skin.bg)
        if (olds.isEmpty()) {
            view.translationX = 0f
        } else {
            if (samePage) {
                // 同页刷新（开关、主题、管理态）直接换页，不做淡入淡出。
                view.translationX = 0f
                for (old in olds) if (old.parent === content) content.removeView(old)
            } else {
                // 换页只做横向压入：新页从侧边盖住旧页，旧页只位移退出，
                // 不参与 alpha 动画，避免整页离屏图层造成的掉帧。
                view.translationX = dp(26f) * dir
                view.animate().translationX(0f).setDuration(240)
                    .setInterpolator(PathInterpolator(0.22f, 0.8f, 0.18f, 1f)).start()
                for (old in olds) {
                    old.animate().translationX(-dp(18f) * dir).setDuration(240)
                        .withEndAction { if (old.parent === content) content.removeView(old) }.start()
                }
            }
        }
        lastRenderedPage = page
        val pageNow = page
        // 一页只拍一次背景，所有玻璃卡共用；先隐掉玻璃卡，避免把卡里的字
        // 又拍回玻璃底里，形成一层脏灰。
        content.postDelayed({
            if (page != pageNow || view.parent !== content) return@postDelayed
            val full = capturePageBackdrop()
            dock.backdrop = full
            val origin = IntArray(2).also { content.getLocationOnScreen(it) }
            for (card in pageGlass.toList()) {
                if (card.width <= 0 || card.height <= 0) continue
                val loc = IntArray(2)
                card.getLocationOnScreen(loc)
                card.backdrop = cropBackdrop(
                    full, loc[0] - origin[0], loc[1] - origin[1], card.width, card.height
                )
                card.invalidate()
            }
            refreshCardBackdrops()
        }, 280)
    }

    /** 先隐藏当前页所有玻璃卡，再拍页面；这样背景里只留下页面本体。 */
    private fun capturePageBackdrop(): android.graphics.Bitmap? {
        if (pageGlass.isEmpty()) return captureBackdrop()
        val alphas = pageGlass.map { it.alpha }
        for (card in pageGlass) card.alpha = 0f
        val full = captureBackdrop()
        pageGlass.forEachIndexed { i, card -> card.alpha = alphas.getOrElse(i) { 1f } }
        return full
    }

    private fun pageShell(): Pair<ScrollView, LinearLayout> {
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
            setPadding(0, statusBarHeight(), 0, dp(150f))
        }
        val column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(column, ViewGroup.LayoutParams(-1, -2))
        return scroll to column
    }

    /**
     * 页面抬头只有标题和右侧数量，标题下不再写描述。
     * 数量位是复用的：普通态显示总数/启用数，管理态显示已选/总数。
     */
    private fun header(column: LinearLayout, title: String, meta: String) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(dp(22f), dp(44f), dp(22f), 0)
        }
        row.addView(TextView(this).apply {
            text = title
            setTextSize(32f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, -2, 1f))
        if (meta.isNotEmpty()) row.addView(TextView(this).apply {
            text = meta
            setTextSize(12f)
            setTextColor(skin.soft)
            gravity = Gravity.END
            setPadding(dp(10f), 0, 0, dp(7f))
            isSingleLine = true
            contentDescription = meta
        })
        column.addView(row)
    }

    private fun rulesPage(): View {
        val (scroll, column) = pageShell()
        header(column, "规则", rulesMeta())

        if (rules.isEmpty()) return scroll

        // 同一个来源应用合成一条大长条：点它展开 / 收起，长按整组启停。
        // 展开后每条规则自己长按只启停自己，点进则是编辑。
        val groups = LinkedHashMap<String, MutableList<Rule>>()
        for (r in rules) {
            groups.getOrPut(ruleGroupKey(r)) { mutableListOf() }.add(r)
        }
        for ((key, list) in groups) {
            column.addView(ruleGroupCard(key, list), linearParams(bottom = 14))
        }
        return scroll
    }

    private fun marksPage(): View {
        val (scroll, column) = pageShell()
        val activityPages = ActivityPageStore(this).load()
        val markGroups = marks.groupBy { it.pkg }
        val shortcutGroups = shortcuts.groupBy { it.packageName }
        val activityGroups = activityPages.groupBy { it.pkg }
        val packages = LinkedHashSet<String>()
        packages.addAll(markGroups.keys)
        packages.addAll(shortcutGroups.keys)
        packages.addAll(activityGroups.keys)
        header(column, "识别", marksMeta(activityPages.size))

        if (packages.isEmpty()) return scroll

        // 一个应用一条大长条；标记、快捷方式和活动页都挂在同一个应用组下。
        for (pkg in packages) {
            val markList = markGroups[pkg].orEmpty()
            val shortcutList = shortcutGroups[pkg].orEmpty()
            val activityList = activityGroups[pkg].orEmpty()
            column.addView(
                identifyAppCard(pkg, markList, shortcutList, activityList),
                linearParams(bottom = 14)
            )
        }
        return scroll
    }

    private fun ruleGroupKey(r: Rule): String =
        ruleGroupKeyOf(r.sourceKind, r.sourceValue, r.sourceLabel, r.id)

    private fun ruleGroupLabel(list: List<Rule>): String {
        val raw = list.first().sourceLabel.ifBlank { list.first().sourceValue }
        return raw.substringBefore(" · ").ifBlank { raw }
    }

    private fun rulesMeta(): String =
        if (managing) "已选 ${selected.size} · 共 ${rules.size}"
        else "${rules.size} 条 · ${rules.count { it.enabled }} 启用"

    private fun marksMeta(activityCount: Int = 0): String {
        val total = marks.size + shortcuts.size + activityCount
        val enabled = marks.count { it.enabled } + shortcuts.count { it.enabled }
        return if (managing) "已选 ${selected.size} · 共 $total"
        else "$total 个 · $enabled 启用"
    }

    /** 智能卡片里的抓取入口：选完目标应用直接拉起它，会话由 G6 的抓取浮层接管。 */
    private fun beginCapture(activity: Boolean) {
        // 控件抓取 / 活动页记录会话仅在预览通道提供：真机耗时与坐标换算尚未验证，
        // 正式版保留已有节点标记与活动页数据的读取/匹配，不提供新建入口。
        if (!BuildConfig.PREVIEW) return
        if (!SwapService.isOn(this@HomeActivity)) {
            Toast.makeText(this@HomeActivity, "先开启无障碍服务，再抓取", Toast.LENGTH_SHORT).show()
            return
        }
        pushAppPicker { pkg, label ->
            val li = LaunchTargets.forPackage(this@HomeActivity.packageManager, pkg)
            if (li == null) {
                Toast.makeText(
                    this@HomeActivity,
                    "这个应用没有可调起的入口",
                    Toast.LENGTH_SHORT
                ).show()
                return@pushAppPicker
            }
            val ok = if (activity) {
                CaptureSession.armActivity(this@HomeActivity, pkg, label)
            } else {
                CaptureSession.armNode(this@HomeActivity, pkg, label)
            }
            if (!ok) {
                Toast.makeText(
                    this@HomeActivity,
                    "抓取会话启动失败，检查无障碍服务",
                    Toast.LENGTH_SHORT
                ).show()
                return@pushAppPicker
            }
            closeAll()
            val launch = runCatching { this@HomeActivity.startActivity(li) }
            launch.onFailure {
                CaptureSession.cancel()
                Toast.makeText(
                    this@HomeActivity,
                    "打不开：${it.message}",
                    Toast.LENGTH_SHORT
                ).show()
            }
            if (launch.isSuccess) {
                Toast.makeText(
                    this@HomeActivity,
                    "正在打开「$label」，点屏幕边缘的抓取球继续",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun appLabelForPackage(pkg: String): String = runCatching {
        packageManager.getApplicationLabel(
            packageManager.getApplicationInfo(pkg, 0)
        ).toString()
    }.getOrDefault(pkg).ifBlank { pkg }

    private fun manageLabelsFor(page: Int): List<String> =
        if (page == 2) listOf("反馈", "导出", "清空")
        else listOf("全选", "取消选择", "删除")

    /** 只询问当前状态，不假设任何页面已经同步。 */
    private fun permissionState(): PermissionState {
        val ignoring = (getSystemService(POWER_SERVICE) as PowerManager)
            .isIgnoringBatteryOptimizations(packageName)
        return PermissionState(
            accessibility = SwapService.isOn(this),
            background = ignoring,
            usage = UsageAccess.granted(this),
            root = RootCheck.granted(this),
            shizuku = shizukuStatus().granted
        )
    }

    /**
     * 统一的刷新入口：规则 / 标记从磁盘重新读，权限重新询问；
     * 页面在后台被改过、或从系统设置返回后都走这里。
     */
    private fun refreshState(reason: String, force: Boolean = false) {
        try {
            refreshStateUnsafe(reason, force)
        } catch (t: Throwable) {
            Log.add("Refresh exception: ${t.javaClass.simpleName}: ${t.message}")
        }
    }

    private fun refreshStateUnsafe(reason: String, force: Boolean = false) {
        if (isFinishing || isDestroyed) return
        val freshRules = Store.rules(this)
        val freshMarks = Store.marks(this)
        runCatching { ShortcutStore(this).markStale(this) }
        val freshShortcuts = ShortcutStore(this).load()
        val perms = permissionState()
        val dataChanged = freshRules != rules || freshMarks != marks || freshShortcuts != shortcuts
        val permissionChanged = lastPermissionState != null && lastPermissionState != perms
        val first = lastPermissionState == null
        // 只有数据真的变了才换列表。即使状态没变，也不能用新建的空列表
        // 替换 UI 正在持有的对象，否则长按开关会作用在旧对象上、写不回磁盘。
        if (cards.isEmpty() && dataChanged) {
            rules = freshRules
            marks = freshMarks
            shortcuts = freshShortcuts
        }
        lastPermissionState = perms
        if (!force && !dataChanged && !permissionChanged && !first) {
            // 状态未变（同一 reason）不再重复写；reason 翻转才记一条。
            if (reason != lastSkipReason) {
                Log.add("Refresh skipped: $reason")
                lastSkipReason = reason
            }
            return
        }
        Log.add(
            "Refresh: $reason" +
                " (rules=${freshRules.size}, marks=${freshMarks.size}, shortcuts=${freshShortcuts.size}, ready=${perms.ready}/5)"
        )
        renderPage(true)
    }

    private fun diagPage(): View {
        val (scroll, column) = pageShell()

        val a11y = SwapService.isOn(this)
        val rootOk = RootCheck.granted(this)
        val shizuku = shizukuStatus()
        val usage = UsageAccess.granted(this)
        val ignoring = (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        val ready = listOf(a11y, ignoring, usage, rootOk, shizuku.granted).count { it }
        header(column, "诊断", "$ready/5 就绪")

        // 权限：一条权限一张长卡，不再分组，不再写说明句。
        diagSection(column, "权限", top = 26f)
        column.addView(permissionCard(
            "无障碍服务",
            if (a11y) "已开启" else "未开启",
            a11y,
            required = true,
            action = if (a11y) null else "去开启"
        ) { openAccessibilitySettings() }, linearParams(bottom = 9))

        column.addView(permissionCard(
            "允许后台运行",
            if (ignoring) "无限制" else "受限制",
            ignoring,
            required = true,
            action = if (ignoring) null else "去设置"
        ) { openBackgroundSettings() }, linearParams(bottom = 9))

        column.addView(permissionCard(
            "使用情况访问",
            if (usage) "已开启" else "未开启",
            usage,
            required = true,
            action = if (usage) null else "去开启"
        ) {
            Log.add("Open usage access settings")
            UsageAccess.openSettings(this)
        }, linearParams(bottom = 9))

        if (!usage) {
            column.addView(permissionCard(
                "活动页识别已降级",
                "未授予使用情况访问",
                false,
                required = false,
                action = "去开启"
            ) {
                UsageAccess.openSettings(this)
            }, linearParams(bottom = 9))
        }

        // Root / Shizuku 默认折叠在“高级权限”里。整条都可点、可长按展开；
        // 展开后长按任意一张权限卡再合回。绿点只在两项中任意一项开启时点亮；
        // 两项都没开时保留灰点占位，避免标题左侧突然缺一块。
        val anyAdvanced = rootOk || shizuku.granted
        val advancedBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (advancedPermsOpen) View.VISIBLE else View.GONE
            clipChildren = false
            clipToPadding = false
        }
        val advancedHint = TextView(this).apply {
            text = if (advancedPermsOpen) "收起" else "展开"
            setTextSize(11.5f)
            setTextColor(skin.accent)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8f), dp(9f), 0, dp(9f))
            // 提示字只做视觉提示；点击和长按都交给整条卡片。
            isClickable = false
            isFocusable = false
        }
        val advancedRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(15f), dp(16f), dp(15f))
            // Keep the collapsed row on the same 70dp rhythm as the
            // normal permission strips; the old 62dp pill looked fatter
            // because its 24dp radius was almost half the height.
            minimumHeight = dp(70f)
            isClickable = false
            isFocusable = false
        }
        // 长条统一左侧点：任意一项高级权限开启就亮绿，两项都关时用灰点占位。
        advancedRow.addView(
            dot(if (anyAdvanced) skin.accent else skin.faint),
            LinearLayout.LayoutParams(dp(8f), dp(8f)).apply {
                rightMargin = dp(12f)
            }
        )
        advancedRow.addView(TextView(this).apply {
            text = "高级权限"
            setTextSize(14.5f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, -2, 1f))
        advancedHint.gravity = Gravity.CENTER
        advancedHint.setPadding(dp(8f), 0, 0, 0)
        advancedHint.isClickable = true
        advancedHint.isFocusable = true
        advancedRow.addView(advancedHint)

        val advancedRowCard = glassCard(advancedRow)
        val advancedHost = FrameLayout(this).apply {
            clipChildren = false
            clipToPadding = false
        }
        advancedHost.addView(advancedBox, FrameLayout.LayoutParams(-1, -2))
        advancedHost.addView(advancedRowCard, FrameLayout.LayoutParams(-1, -2))

        var advancedBoxH = 0
        var advancedAnimator: ValueAnimator? = null

        fun cardHeight(v: View): Int {
            if (v.height > 0) return v.height
            if (v.measuredHeight > 0) return v.measuredHeight
            val w = advancedBox.width.takeIf { it > 0 }
                ?: (advancedHost.width - dp(44f)).coerceAtLeast(dp(200f))
            v.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            return v.measuredHeight.coerceAtLeast(dp(56f))
        }

        fun measureBoxHeight(): Int {
            val w = advancedHost.width.takeIf { it > 0 }
                ?: (content.width - dp(44f)).coerceAtLeast(dp(200f))
            advancedBox.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            val measured = advancedBox.measuredHeight
            if (measured > 0) return measured
            return cardHeight(advancedBox.getChildAt(0)) + dp(9f) +
                cardHeight(advancedBox.getChildAt(1)) + dp(11f)
        }

        fun rowHeight(): Int = advancedRowCard.height.takeIf { it > 0 }
            ?: advancedRow.minimumHeight.takeIf { it > 0 }
            ?: dp(70f)

        /** 两张卡从同一条长条的垂直中心开始，再向上下分开。 */
        fun splitOffsets(rowH: Int): Pair<Float, Float> {
            val rootH = cardHeight(advancedBox.getChildAt(0))
            val shH = cardHeight(advancedBox.getChildAt(1))
            val rowCenter = rowH / 2f
            val rootCenter = rootH / 2f
            val shCenter = rootH + dp(9f) + shH / 2f
            return Pair(rowCenter - rootCenter, rowCenter - shCenter)
        }

        fun expandAdvanced(animate: Boolean) {
            advancedPermsOpen = true
            advancedHint.text = "收起"
            advancedHint.contentDescription = "收起高级权限"
            advancedAnimator?.cancel()
            advancedAnimator = null
            advancedRowCard.animate().cancel()
            for (i in 0 until advancedBox.childCount) advancedBox.getChildAt(i).animate().cancel()
            advancedBox.visibility = View.VISIBLE

            if (!animate) {
                advancedHost.layoutParams = advancedHost.layoutParams.apply {
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
                advancedRowCard.visibility = View.GONE
                advancedRowCard.alpha = 1f
                advancedRowCard.scaleY = 1f
                for (i in 0 until advancedBox.childCount) {
                    val card = advancedBox.getChildAt(i)
                    card.alpha = 1f
                    card.translationY = 0f
                    card.scaleX = 1f
                    card.scaleY = 1f
                }
                return
            }

            val rowH = rowHeight()
            val boxH = measureBoxHeight().coerceAtLeast(rowH)
            advancedBoxH = boxH
            val (rootStart, shStart) = splitOffsets(rowH)
            val root = advancedBox.getChildAt(0)
            val sh = advancedBox.getChildAt(1)

            advancedHost.layoutParams = advancedHost.layoutParams.apply { height = rowH }
            advancedRowCard.visibility = View.VISIBLE
            advancedRowCard.alpha = 1f
            advancedRowCard.scaleY = 1f
            advancedRowCard.pivotY = rowH / 2f
            root.alpha = 0f
            root.translationY = rootStart
            root.scaleX = 0.98f
            // Start as a half-height bar in the middle of the row.  It then
            // grows into the full Root bar while Shizuku slides down.
            root.scaleY = 0.5f
            sh.alpha = 0f
            sh.translationY = shStart
            sh.scaleX = 0.98f
            sh.scaleY = 0.5f

            // The row itself splits: fade/squeeze around its vertical center
            // while the two permission bars open from that center.
            root.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(20).setDuration(280)
                .setInterpolator(DecelerateInterpolator()).start()
            sh.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setStartDelay(80).setDuration(300)
                .setInterpolator(DecelerateInterpolator()).start()
            advancedRowCard.animate().alpha(0f).scaleY(0.5f)
                .setDuration(210)
                .setInterpolator(PathInterpolator(0.2f, 0.9f, 0.1f, 1f))
                .start()

            advancedAnimator = ValueAnimator.ofInt(rowH, boxH).apply {
                duration = 300
                interpolator = PathInterpolator(0.2f, 0.9f, 0.1f, 1f)
                addUpdateListener { va ->
                    advancedHost.layoutParams = advancedHost.layoutParams.apply {
                        height = va.animatedValue as Int
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (advancedPermsOpen) {
                            advancedHost.layoutParams = advancedHost.layoutParams.apply { height = boxH }
                            advancedRowCard.visibility = View.GONE
                            advancedRowCard.alpha = 1f
                            advancedRowCard.scaleY = 1f
                        }
                        advancedAnimator = null
                    }
                })
                start()
            }
        }

        fun collapseAdvanced(animate: Boolean = true) {
            advancedPermsOpen = false
            advancedHint.text = "展开"
            advancedHint.contentDescription = "展开高级权限"
            advancedAnimator?.cancel()
            advancedAnimator = null
            advancedRowCard.animate().cancel()
            for (i in 0 until advancedBox.childCount) advancedBox.getChildAt(i).animate().cancel()

            if (!animate) {
                advancedHost.layoutParams = advancedHost.layoutParams.apply {
                    height = ViewGroup.LayoutParams.WRAP_CONTENT
                }
                advancedRowCard.visibility = View.VISIBLE
                advancedRowCard.alpha = 1f
                advancedRowCard.scaleY = 1f
                advancedBox.visibility = View.GONE
                for (i in 0 until advancedBox.childCount) advancedBox.getChildAt(i).alpha = 0f
                return
            }

            val rowH = rowHeight()
            advancedBox.visibility = View.VISIBLE
            val boxH = advancedBoxH.takeIf { it > 0 }
                ?: advancedHost.height.takeIf { it > 0 }
                ?: measureBoxHeight().coerceAtLeast(rowH)
            val (rootStart, shStart) = splitOffsets(rowH)
            val root = advancedBox.getChildAt(0)
            val sh = advancedBox.getChildAt(1)

            advancedHost.layoutParams = advancedHost.layoutParams.apply { height = boxH }
            advancedRowCard.visibility = View.VISIBLE
            advancedRowCard.alpha = 0f
            advancedRowCard.scaleY = 0.5f
            advancedRowCard.pivotY = rowH / 2f
            root.alpha = 1f
            root.translationY = 0f
            root.scaleX = 1f
            root.scaleY = 1f
            sh.alpha = 1f
            sh.translationY = 0f
            sh.scaleX = 1f
            sh.scaleY = 1f

            root.animate().alpha(0f).translationY(rootStart).scaleX(0.98f).scaleY(0.5f)
                .setStartDelay(30).setDuration(190)
                .setInterpolator(android.view.animation.AccelerateInterpolator()).start()
            sh.animate().alpha(0f).translationY(shStart).scaleX(0.98f).scaleY(0.5f)
                .setStartDelay(55).setDuration(190)
                .setInterpolator(android.view.animation.AccelerateInterpolator()).start()
            advancedRowCard.animate().alpha(1f).scaleY(1f)
                .setStartDelay(30).setDuration(240)
                .setInterpolator(DecelerateInterpolator()).start()

            advancedAnimator = ValueAnimator.ofInt(boxH, rowH).apply {
                duration = 280
                interpolator = PathInterpolator(0.2f, 0.9f, 0.1f, 1f)
                addUpdateListener { va ->
                    advancedHost.layoutParams = advancedHost.layoutParams.apply {
                        height = va.animatedValue as Int
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (!advancedPermsOpen) {
                            advancedHost.layoutParams = advancedHost.layoutParams.apply {
                                height = ViewGroup.LayoutParams.WRAP_CONTENT
                            }
                            advancedRowCard.visibility = View.VISIBLE
                            advancedRowCard.alpha = 1f
                            advancedRowCard.scaleY = 1f
                            advancedBox.visibility = View.GONE
                            for (i in 0 until advancedBox.childCount) {
                                val card = advancedBox.getChildAt(i)
                                card.alpha = 0f
                                card.translationY = 0f
                                card.scaleX = 1f
                                card.scaleY = 1f
                            }
                        }
                        advancedAnimator = null
                    }
                })
                start()
            }
        }

        advancedRowCard.isClickable = true
        advancedRowCard.isFocusable = true
        advancedRowCard.contentDescription = "高级权限" + when {
            rootOk && shizuku.granted -> "，Root 与 Shizuku 均已开启"
            rootOk -> "，Root 已开启"
            shizuku.granted -> "，Shizuku 已开启"
            else -> "，Root 与 Shizuku 均未开启"
        }
        advancedRowCard.setOnClickListener {
            if (!advancedPermsOpen) expandAdvanced(true)
        }
        advancedHint.setOnClickListener {
            if (!advancedPermsOpen) expandAdvanced(true)
        }
        advancedRowCard.setOnLongClickListener {
            if (!advancedPermsOpen) {
                advancedRowCard.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                expandAdvanced(true)
            }
            true
        }
        advancedBox.addView(permissionCard(
            "Root",
            if (rootOk) "已授权" else "未授权",
            rootOk,
            required = false,
            action = if (rootOk) null else "去授权",
            onTap = { requestSu() },
            onLongTap = { collapseAdvanced(true) }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(9f) })
        advancedBox.addView(permissionCard(
            "Shizuku",
            shizuku.state,
            shizuku.granted,
            required = false,
            action = shizuku.action,
            onTap = { handleShizuku(shizuku) },
            onLongTap = { collapseAdvanced(true) }
        ), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(11f) })
        column.addView(advancedHost, linearParams(bottom = 9))
        if (advancedPermsOpen) expandAdvanced(false) else collapseAdvanced(false)

        // 两条入口状态放在权限区，但只统计五项系统权限：它们各占一行，
        // 不进 x/5 分母；隐藏最近任务整条点击 / 长按都能切换，右侧只写状态。
        val hideRecents = Store.hideRecents(this)
        fun toggleHideRecents() {
            val next = !Store.hideRecents(this)
            Store.setHideRecents(this, next)
            RecentsVisibility.sync(this)
            Log.add(if (next) "Hide recents: on" else "Hide recents: off")
            renderPage(true)
        }
        column.addView(permissionCard(
            "隐藏最近任务",
            if (hideRecents) "已开启" else "未开启",
            hideRecents,
            required = false,
            action = null,
            onLongTap = { toggleHideRecents() }
        ) { toggleHideRecents() }, linearParams(bottom = 9))

        val roleHeld = ShortcutAccess.hasHostPermission(this)
        column.addView(permissionCard(
            "临时桌面",
            if (roleHeld) "已设为桌面" else "当前：" + ShortcutAccess.currentHomeLabel(this),
            roleHeld,
            required = false,
            action = if (roleHeld) "管理" else "去切换"
        ) { openDesktopRoleCard() }, linearParams(bottom = 9))

        // 运行日志只读；导出、清空、反馈、偏好和版本都收进星芒球长按的诊断管理栏。
        diagSection(column, "运行日志", top = 26f, bottom = 10f)
        val logBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val logHead = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(15f), dp(18f), dp(9f))
        }
        logHead.addView(dot(skin.accent), LinearLayout.LayoutParams(dp(6f), dp(6f)).apply {
            rightMargin = dp(8f)
        })
        logHead.addView(TextView(this).apply {
            text = "自动记录"
            setTextSize(11.5f)
            setTextColor(skin.accent)
            typeface = Typeface.DEFAULT_BOLD
        })
        logHead.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        logHead.addView(TextView(this).apply {
            text = "查看全部 ›"
            setTextSize(10f)
            setTextColor(skin.faint)
        })
        logBox.addView(logHead)

        val entries = Log.recent(5)
        if (entries.isEmpty()) {
            logBox.addView(TextView(this).apply {
                text = "还没有运行记录"
                setTextSize(12f)
                setTextColor(skin.faint)
                setPadding(dp(18f), dp(8f), dp(18f), dp(16f))
            })
        } else {
            entries.forEachIndexed { index, line ->
                val (stamp, seq, message) = Log.parts(line)
                // Compact date + time in the card: MM-dd HH:mm. The export keeps
                // the full YYYY-MM-DD HH:mm:ss and the #NNNN entry number.
                val shortStamp = if (stamp.length >= 16) stamp.substring(5, 16) else stamp
                val shown = if (seq.isBlank()) message else "#${seq}  $message"
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(18f), dp(6f), dp(18f), dp(6f))
                }
                row.addView(TextView(this).apply {
                    text = shortStamp
                    setTextSize(9.5f)
                    setTextColor(skin.faint)
                    typeface = Typeface.MONOSPACE
                }, LinearLayout.LayoutParams(dp(76f), -2))
                row.addView(dot(skin.faint), LinearLayout.LayoutParams(dp(4f), dp(4f)).apply {
                    leftMargin = dp(4f)
                    rightMargin = dp(8f)
                })
                row.addView(TextView(this).apply {
                    text = shown
                    setTextSize(11f)
                    setTextColor(skin.soft)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                logBox.addView(row)
                if (index != entries.lastIndex) {
                    logBox.addView(divider(this, skin))
                }
            }
        }
        val logCard = glassCard(logBox)
        logCard.isClickable = true
        logCard.isFocusable = true
        logCard.contentDescription = "运行日志，查看全部"
        logCard.setOnClickListener { openLogCard() }
        column.addView(logCard, linearParams(bottom = if (BuildConfig.PREVIEW) 10 else 30))

        if (BuildConfig.PREVIEW) {
            val mcpClass = runCatching {
                Class.forName("com.appreplacer.app.McpServer")
            }.getOrNull()
            val mcpRaw = runCatching {
                mcpClass?.getMethod("info")?.invoke(null) as? String
            }.getOrNull()
            val mcpLabel = runCatching {
                mcpClass?.getMethod("title")?.invoke(null) as? String
            }.getOrNull() ?: ""
            val mcpParts = mcpRaw?.split('|') ?: emptyList()
            val mcpRunning = mcpParts.getOrNull(0) == "1"
            val mcpPort = mcpParts.getOrNull(1)?.toIntOrNull() ?: 0
            val mcpRequests = mcpParts.getOrNull(2)?.toIntOrNull() ?: 0
            val mcpLast = mcpParts.getOrNull(3).orEmpty()
            val portText = if (mcpPort > 0) mcpPort.toString() else "—"
            val mcpHost = runCatching {
                mcpClass?.getMethod("endpoint")?.invoke(null) as? String
            }.getOrNull().orEmpty()
            val mcpToken = runCatching {
                mcpClass?.getMethod("token")?.invoke(null) as? String
            }.getOrNull().orEmpty()
            val mcpAddress = if (mcpHost.isNotEmpty()) "http://$mcpHost:$portText/mcp" else "http://127.0.0.1:$portText/mcp"

            fun copyMcp(text: String) {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("MCP", text))
                Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
            }

            fun mcpRow(value: String, copyText: String?): LinearLayout {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(18f), dp(7f), dp(18f), dp(7f))
                }
                row.addView(TextView(this).apply {
                    text = value
                    setTextSize(11.5f)
                    setTextColor(skin.soft)
                    typeface = Typeface.MONOSPACE
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (copyText != null) {
                    row.addView(TextView(this).apply {
                        text = "复制"
                        setTextSize(11.5f)
                        setTextColor(skin.accent)
                        typeface = Typeface.DEFAULT_BOLD
                        setPadding(dp(10f), dp(6f), 0, dp(6f))
                        isClickable = true
                        isFocusable = true
                        contentDescription = "复制 $mcpLabel"
                        setOnClickListener { copyMcp(copyText) }
                    })
                }
                return row
            }

            val mcpBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            val mcpTitle = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(18f), dp(15f), dp(18f), dp(10f))
            }
            mcpTitle.addView(dot(if (mcpRunning) skin.accent else skin.faint), LinearLayout.LayoutParams(dp(7f), dp(7f)).apply {
                rightMargin = dp(9f)
            })
            mcpTitle.addView(TextView(this).apply {
                text = mcpLabel
                setTextSize(14.5f)
                setTextColor(skin.ink)
                typeface = Typeface.DEFAULT_BOLD
            }, LinearLayout.LayoutParams(0, -2, 1f))
            mcpTitle.addView(TextView(this).apply {
                text = if (mcpRunning) "监听中" else "未启动"
                setTextSize(11.5f)
                setTextColor(if (mcpRunning) skin.accent else skin.faint)
                typeface = Typeface.DEFAULT_BOLD
            })
            mcpBox.addView(mcpTitle)
            mcpBox.addView(divider(this, skin))
            mcpBox.addView(mcpRow(mcpAddress, mcpAddress))
            if (mcpToken.isNotEmpty()) {
                mcpBox.addView(TextView(this).apply {
                    text = "Authorization: Bearer $mcpToken"
                    setTextSize(10.5f)
                    setTextColor(skin.faint)
                    typeface = Typeface.MONOSPACE
                    setPadding(dp(18f), dp(4f), dp(18f), dp(4f))
                })
            }
            mcpBox.addView(TextView(this).apply {
                text = if (mcpRequests > 0) {
                    "5 个只读工具 · 已处理 $mcpRequests 次请求 · 最近 ${mcpLast.ifBlank { "—" }}"
                } else {
                    "5 个只读工具 · 还没有客户端连接"
                }
                setTextSize(11.5f)
                setTextColor(skin.soft)
                setPadding(dp(18f), dp(5f), dp(18f), dp(5f))
            })
            mcpBox.addView(TextView(this).apply {
                text = "预览专属；仅 127.0.0.1 回环，请求需带本机随机令牌"
                setTextSize(10.5f)
                setTextColor(skin.faint)
                setPadding(dp(18f), dp(4f), dp(18f), dp(15f))
            })
            val mcpCard = glassCard(mcpBox)
            mcpCard.contentDescription = mcpLabel
            column.addView(mcpCard, linearParams(bottom = 30))
        }

        return scroll
    }

    /**
     * 全量运行日志卡：复用智能卡片牌堆，不新开页面；筛选、导出、清空都在卡内。
     */
    private fun openLogCard() {
        val version = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrDefault("?")

        var filter = ""
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(22f))
        }
        body.addView(cardHeader(
            "运行日志",
            "EGLC ${Log.EGLC_VERSION} · $version",
            close = { closeTop() }
        ))
        val summaryView = TextView(this).apply {
            setTextSize(11.5f)
            setTextColor(skin.soft)
            setPadding(0, dp(8f), 0, dp(4f))
        }
        body.addView(summaryView, LinearLayout.LayoutParams(-1, -2))

        val chipLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chipScroll = android.widget.HorizontalScrollView(this).apply {
            isFillViewport = false
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(chipLine, LinearLayout.LayoutParams(-2, -2))
        }
        body.addView(chipScroll, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(6f)
        })

        val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(listBox, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(8f)
        })

        fun bytesText(n: Long): String = when {
            n < 1024L -> "$n B"
            n < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", n / 1024.0)
            else -> String.format(Locale.US, "%.1f MB", n / (1024.0 * 1024.0))
        }

        fun refreshSummary() {
            val s = runCatching { Log.summary() }.getOrElse {
                Log.Summary(0L, 0L, 0L, 0L, false)
            }
            summaryView.text = if (s.nativeAvailable) {
                "${s.records} 条 · ${bytesText(s.bytes)} · 丢弃 ${s.dropped} · 失败 ${s.failedWrites}"
            } else {
                "内存兜底 · ${s.records} 条"
            }
        }

        fun levelColor(level: String): Int = when (level.lowercase(Locale.US)) {
            "warn" -> if (skin.night) 0xFFFFB340.toInt() else 0xFFB26A00.toInt()
            "error", "fatal" -> if (skin.night) 0xFFFF6B6B.toInt() else 0xFFC62828.toInt()
            else -> skin.accent
        }

        fun refreshList() {
            refreshSummary()
            listBox.removeAllViews()
            val entries = runCatching {
                Log.entries(200, filter, "", "newest")
            }.getOrElse { emptyList() }
            if (entries.isEmpty()) {
                listBox.addView(TextView(this).apply {
                    text = "还没有运行记录"
                    setTextSize(12f)
                    setTextColor(skin.faint)
                    setPadding(dp(16f), dp(18f), dp(16f), dp(18f))
                })
                return
            }
            entries.forEachIndexed { index, entry ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
                }
                val head = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                head.addView(dot(levelColor(entry.level)), LinearLayout.LayoutParams(dp(5f), dp(5f)).apply {
                    rightMargin = dp(7f)
                })
                head.addView(TextView(this).apply {
                    text = entry.level.uppercase(Locale.US)
                    setTextSize(9.5f)
                    setTextColor(levelColor(entry.level))
                    typeface = Typeface.DEFAULT_BOLD
                })
                head.addView(TextView(this).apply {
                    text = entry.ts
                    setTextSize(9.5f)
                    setTextColor(skin.faint)
                    typeface = Typeface.MONOSPACE
                    setPadding(dp(8f), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(head)
                row.addView(TextView(this).apply {
                    text = entry.message.ifBlank { "(空)" }
                    setTextSize(12.5f)
                    setTextColor(skin.ink)
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    setLineSpacing(dp(2f).toFloat(), 1f)
                    setPadding(0, dp(4f), 0, 0)
                })
                listBox.addView(row)
                if (index != entries.lastIndex) listBox.addView(divider(this, skin))
            }
        }

        val chipList = mutableListOf<Pair<String, TextView>>()
        fun paintChip(v: TextView, on: Boolean) {
            v.setTextColor(if (on) skin.accent else skin.soft)
            v.typeface = if (on) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            v.background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(if (on) {
                    if (skin.night) 0x24FFFFFF else 0x14000000
                } else if (skin.night) 0x0AFFFFFF else 0x08F4F4F6.toInt())
            }
        }
        fun addChip(label: String, value: String) {
            val chip = TextView(this).apply {
                text = label
                setTextSize(12f)
                gravity = Gravity.CENTER
                maxLines = 1
                minWidth = dp(58f)
                setPadding(dp(11f), dp(7f), dp(11f), dp(7f))
                paintChip(this, filter == value)
                setOnClickListener {
                    if (filter == value) return@setOnClickListener
                    filter = value
                    chipList.forEach { (v, chipView) -> paintChip(chipView, v == filter) }
                    refreshList()
                }
            }
            chipList.add(value to chip)
            chipLine.addView(chip, LinearLayout.LayoutParams(-2, -2).apply {
                rightMargin = dp(7f)
            })
        }
        addChip("全部", "")
        addChip("Info", "info")
        addChip("Warn", "warn")
        addChip("Error", "error")

        val footer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(dp(22f), 0, dp(22f), 0)
        }
        footer.addView(GhostButton(this).apply {
            skin = this@HomeActivity.skin
            text = "导出"
            contentDescription = "导出运行日志"
            setOnClickListener { exportLog() }
        }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8f) })
        footer.addView(GhostButton(this).apply {
            skin = this@HomeActivity.skin
            text = "清空"
            contentDescription = "清空运行日志"
            setOnClickListener {
                confirmClearLog { refreshList() }
            }
        }, LinearLayout.LayoutParams(-2, -2))

        refreshList()
        pushCard(body, primary = true, footer = footer)
    }

    /**
     * 诊断页星芒球短按打开的“设置”卡：偏好、WebView 浏览器管理、关于。
     * 不新开设置页，也不引第三方浏览器；清理动作全部走系统 API。
     */
    private fun diagSettingsCard() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(22f))
        }
        body.addView(cardHeader("设置", null, close = { closeTop() }))

        body.addView(sectionLabel("偏好"))
        val pref = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        // 偏好只留主题；隐藏最近任务与临时桌面已移到诊断页权限区。
        // 主题：标题一行，三个选项单独一行并可横向滚动。
        // 原来挤在 52dp 单行里，320dp 窄屏或 1.3 倍字体时「主题」会被压成两行。
        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(12f), dp(16f), dp(12f))
            background = rowBg()
            layoutParams = LinearLayout.LayoutParams(-1, -2)
        }
        val themeTitle = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        themeTitle.addView(dot(skin.accent), LinearLayout.LayoutParams(dp(8f), dp(8f)).apply {
            rightMargin = dp(12f)
        })
        themeTitle.addView(TextView(this@HomeActivity).apply {
            text = "主题"
            setTextSize(14.5f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, -2, 1f))
        themeRow.addView(themeTitle, LinearLayout.LayoutParams(-1, -2))
        val chipScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
        }
        val chipLine = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10f), 0, 0)
        }
        chipLine.addView(themeChip("白天", "light"))
        chipLine.addView(themeChip("夜晚", "night"))
        chipLine.addView(themeChip("跟随系统", "system"))
        chipScroll.addView(chipLine, LinearLayout.LayoutParams(-2, -2))
        themeRow.addView(chipScroll, LinearLayout.LayoutParams(-1, -2))
        pref.addView(themeRow)
        body.addView(pref)

        // 配置导出/导入整体只在预览通道编译与展示（ConfigTransfer 位于 preview 源码集）。
        if (BuildConfig.PREVIEW) {
            body.addView(sectionLabel("配置"))
            val config = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            config.addView(settingsActionRow(
                "导出配置",
                "规则、标记、快捷方式与偏好存为 JSON 文件",
                "导出"
            ) { exportConfig() })
            config.addView(settingsActionRow(
                "导入配置",
                "校验通过后整体覆盖现有配置",
                "导入",
                topMargin = 8f
            ) { importConfig() })
            body.addView(config)
        }

        body.addView(sectionLabel("浏览器"))
        val browser = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        browser.addView(settingsActionRow(
            "清除应用缓存",
            null,
            "清除"
        ) { clearAppCache() })
        browser.addView(settingsActionRow(
            "清除 Cookie",
            null,
            "清除",
            topMargin = 8f
        ) { clearBrowserCookies() })
        body.addView(browser)

        body.addView(sectionLabel("关于"))
        val ver = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrDefault("").orEmpty()
        val vrow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), 0, dp(14f), 0)
            background = rowBg()
            layoutParams = settingsRowParams()
        }
        vrow.addView(TextView(this).apply {
            text = "版本"
            setTextSize(13f)
            setTextColor(skin.soft)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        vrow.addView(TextView(this).apply {
            text = ver
            setTextSize(13.5f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
        })
        body.addView(vrow)

        body.addView(GhostButton(this).apply {
            skin = this@HomeActivity.skin
            text = "检查更新"
            setOnClickListener {
                Update.checkNow(this@HomeActivity) { result ->
                    val release = result.release
                    if (release != null) {
                        showUpdateCard(release)
                    } else {
                        Toast.makeText(
                            this@HomeActivity,
                            "当前 ${result.currentVersion} · ${result.message}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
        }, LinearLayout.LayoutParams(-1, dp(42f)).apply { topMargin = dp(12f) })

        pushCard(body, primary = true)
    }

    /** 发现新版本时的下载/安装卡；不内置浏览器，直链交给原生下载器和系统安装器。 */
    private fun showUpdateCard(release: Update.RemoteRelease) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(22f))
        }
        body.addView(cardHeader("发现新版本", null, close = { closeTop() }))
        body.addView(TextView(this).apply {
            text = "AppReplacer ${release.versionName}"
            setTextSize(25f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(0, dp(10f), 0, dp(2f))
        })
        body.addView(TextView(this).apply {
            text = "当前 ${Update.currentVersion(this@HomeActivity)} → 最新 ${release.versionName}"
            setTextSize(11.5f)
            setTextColor(skin.soft)
        })
        body.addView(TextView(this).apply {
            text = "${Update.formatSize(release.apkSize)} · 下载后校验包名、版本和签名"
            setTextSize(11f)
            setTextColor(skin.faint)
            setPadding(0, dp(6f), 0, 0)
        })

        val progress = TextView(this).apply {
            text = "还没有开始下载"
            setTextSize(11.5f)
            setTextColor(skin.faint)
            setPadding(0, dp(14f), 0, dp(2f))
        }
        body.addView(progress)

        val downloadBar = android.widget.ProgressBar(
            this, null, android.R.attr.progressBarStyleHorizontal
        ).apply {
            max = 100
            setProgress(0)
            progressTintList = android.content.res.ColorStateList.valueOf(skin.accent)
            backgroundTintList = android.content.res.ColorStateList.valueOf(skin.hair)
            visibility = View.GONE
        }
        body.addView(downloadBar, LinearLayout.LayoutParams(-1, dp(3f)).apply { topMargin = dp(8f) })

        var busy = false
        val action = GhostButton(this).apply {
            skin = this@HomeActivity.skin
            text = "下载并安装"
            setOnClickListener {
                if (busy) return@setOnClickListener
                busy = true
                text = "下载中…"
                alpha = 0.6f
                downloadBar.progress = 0
                downloadBar.visibility = View.VISIBLE
                progress.setTextColor(skin.accent)
                progress.text = "正在准备下载…"
                Update.download(this@HomeActivity, release,
                    onProgress = { percent ->
                        downloadBar.progress = percent
                        progress.text = "正在下载 $percent%"
                    },
                    onDone = { file, error ->
                        busy = false
                        text = "下载并安装"
                        alpha = 1f
                        downloadBar.visibility = View.GONE
                        if (error != null || file == null) {
                            progress.setTextColor(skin.faint)
                            progress.text = error ?: "下载失败"
                        } else {
                            progress.text = "校验通过，正在打开系统安装器…"
                            val installError = Update.install(this@HomeActivity, file)
                            if (installError != null) {
                                progress.setTextColor(skin.faint)
                                progress.text = installError
                            }
                        }
                    })
            }
        }
        body.addView(TextView(this).apply {
            text = "首次安装需要允许“安装未知应用”；下载包会保存在应用私有目录，不占公共存储。"
            setTextSize(10.5f)
            setTextColor(skin.faint)
            setPadding(0, dp(14f), 0, 0)
        })

        pushCard(body, primary = true, footer = action)
    }

    /** 兼容旧测试/旧调用的入口名，实际已经只承载偏好与关于。 */
    private fun diagToolsCard() = diagSettingsCard()

    private fun diagSection(column: LinearLayout, title: String, top: Float = 26f, bottom: Float = 10f) {
        column.addView(TextView(this).apply {
            text = title
            setTextSize(14f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(22f), dp(top), dp(22f), dp(bottom))
        })
    }

    private fun permissionCard(
        title: String,
        value: String,
        active: Boolean,
        required: Boolean,
        action: String?,
        onLongTap: (() -> Unit)? = null,
        onTap: () -> Unit
    ): View {
        val stateColor = when {
            active -> skin.accent
            required -> skin.soft
            else -> skin.faint
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(15f), dp(16f), dp(15f))
            minimumHeight = dp(70f)
            isClickable = true
            isFocusable = true
            contentDescription = "$title，$value" + if (action != null) "，$action" else ""
            setOnClickListener { onTap() }
            if (onLongTap != null) {
                isLongClickable = true
                setOnLongClickListener {
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                    onLongTap()
                    true
                }
            }
        }
        row.addView(dot(if (active) skin.accent else skin.faint),
            LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { rightMargin = dp(12f) })
        row.addView(TextView(this).apply {
            text = title
            setTextSize(14.5f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, -2, 1f))
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }
        right.addView(TextView(this).apply {
            text = value
            setTextSize(10.5f)
            setTextColor(stateColor)
        })
        if (action != null) {
            right.addView(TextView(this).apply {
                text = action
                setTextSize(11.5f)
                setTextColor(skin.accent)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, dp(4f), 0, 0)
            })
        }
        row.addView(right, LinearLayout.LayoutParams(-2, -2))
        return glassCard(row)
    }

    private fun versionCard(version: String): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(14f), dp(16f), dp(14f))
        }
        row.addView(TextView(this).apply {
            text = "版本"
            setTextSize(11f)
            setTextColor(skin.faint)
        }, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = version
            setTextSize(13.5f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
        })
        val panel = GlassPanel(this, 18f, 2f).apply {
            skin = this@HomeActivity.skin
            addView(row, FrameLayout.LayoutParams(-1, -2))
            pageGlass.add(this)
        }
        return panel
    }

    private fun shizukuStatus(): ShizukuState {
        // 不先查安装包：模块安装、Sui 或改名分支查不到包名，但 binder 仍然可能是活的。
        val running = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val granted = running && runCatching {
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
        }.getOrDefault(false)
        val state = if (granted) "已授权" else "未授权"
        val action = if (granted) null else "去授权"
        return ShizukuState(state, action, granted, running)
    }

    private fun handleShizuku(state: ShizukuState) {
        if (state.granted) {
            Toast.makeText(this, "Shizuku 已授权", Toast.LENGTH_SHORT).show()
            return
        }

        // 第一步永远是申请；能走到权限弹窗就继续，不提前用包名把路堵死。
        Log.add("Shizuku: permission request")
        val requested = runCatching {
            if (!Shizuku.pingBinder()) return@runCatching false
            Shizuku.requestPermission(SHIZUKU_REQUEST_CODE)
            true
        }.getOrDefault(false)
        if (requested) return

        // 申请不到（服务没起来 / 没有 binder）之后，才检查是否装了 Shizuku。
        val installed = runCatching {
            packageManager.getPackageInfo(SHIZUKU_PACKAGE, 0)
        }.isSuccess
        Log.add(if (installed) "Shizuku: service not running" else "Shizuku: not installed")
        if (installed) {
            Toast.makeText(this, "先启动 Shizuku 服务，再回来授权", Toast.LENGTH_LONG).show()
            openShizuku(true)
        } else {
            Toast.makeText(this, "没有检测到 Shizuku；如果通过模块安装，请手动启动模块后再试", Toast.LENGTH_LONG).show()
            openShizuku(false)
        }
    }

    private fun openAccessibilitySettings() {
        Log.add("Open accessibility settings")
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    /**
     * 先按厂商的「应用耗电管理 / 后台运行」页跳，失败后再走 Android 原生豁免流程。
     * 系统页只负责把用户带到正确开关，最终「无限制」由用户确认。
     */
    private fun openBackgroundSettings() {
        val appLabel = runCatching {
            packageManager.getApplicationLabel(
                packageManager.getApplicationInfo(packageName, 0)
            ).toString()
        }.getOrDefault("替换应用")
        val manufacturer = Build.MANUFACTURER.lowercase(Locale.US)
        val brand = Build.BRAND.lowercase(Locale.US)
        Log.add("Open battery settings: $manufacturer $brand")
        val candidates = mutableListOf<Intent>()

        fun add(pkg: String, cls: String, label: Boolean = false) {
            val i = Intent().setComponent(ComponentName(pkg, cls))
            if (label) i.putExtra("package_name", packageName).putExtra("package_label", appLabel)
            candidates.add(i)
        }

        when {
            manufacturer.contains("xiaomi") || manufacturer.contains("redmi") ||
                manufacturer.contains("poco") || manufacturer.contains("blackshark") ||
                brand.contains("xiaomi") || brand.contains("redmi") ||
                brand.contains("poco") || brand.contains("blackshark") -> {
                add("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity", true)
                add("com.miui.powercenter.legacypowerrank", "com.miui.powercenter.legacypowerrank.PowerDetailActivity", true)
                add("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity")
            }
            manufacturer.contains("huawei") || manufacturer.contains("honor") ||
                brand.contains("huawei") || brand.contains("honor") -> {
                add("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
                add("com.huawei.systemmanager", "com.huawei.systemmanager.optimize.process.ProtectActivity")
                add("com.huawei.systemmanager", "com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity")
                add("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity")
            }
            manufacturer.contains("oppo") || manufacturer.contains("realme") ||
                manufacturer.contains("oneplus") || brand.contains("oppo") ||
                brand.contains("realme") || brand.contains("oneplus") -> {
                add("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity")
                add("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerConsumptionActivity")
                add("com.coloros.oppoguardelf", "com.coloros.powermanager.fuelgaue.PowerSaverModeActivity")
                add("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")
                add("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")
                add("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity")
                add("com.oneplus.security", "com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity")
            }
            manufacturer.contains("vivo") || manufacturer.contains("iqoo") ||
                brand.contains("vivo") || brand.contains("iqoo") -> {
                add("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity")
                add("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager")
                add("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity")
            }
            manufacturer.contains("samsung") -> {
                add("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")
                add("com.samsung.android.lool", "com.samsung.android.sm.ui.battery.BatteryActivity")
            }
            manufacturer.contains("meizu") || brand.contains("meizu") -> {
                add("com.meizu.safe", "com.meizu.safe.permission.SmartBGActivity")
            }
            manufacturer.contains("letv") -> {
                add("com.letv.android.letvsafe", "com.letv.android.letvsafe.AutobootManageActivity")
            }
            manufacturer.contains("360") || manufacturer.contains("qiku") -> {
                add("com.yulong.android.coolsafe", "com.yulong.android.coolsafe.ui.activity.autorun.AutoRunListActivity")
            }
        }

        // 原生 Android 和所有未命中 ROM 的最后兜底。
        candidates.add(Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:$packageName")
        ))
        candidates.add(Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:$packageName")
        ))
        candidates.add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))

        for (intent in candidates) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { startActivity(intent); true }.getOrDefault(false)) return
        }
        Toast.makeText(this, "没能打开后台设置，请到应用信息里手动设为无限制", Toast.LENGTH_LONG).show()
    }

    private fun openFeedback() {
        Log.add("Open feedback form")
        // 预览通道用内嵌 WebView 页；正式版不编译该 Activity，统一交给系统浏览器打开固定表单。
        if (BuildConfig.PREVIEW) {
            val inApp = Intent().setClassName(packageName, "com.appreplacer.app.FeedbackActivity")
            if (runCatching { startActivity(inApp); true }.getOrDefault(false)) return
        }
        val url = Uri.parse(FEEDBACK_FORM_URL)
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure {
            Toast.makeText(this, "没有可用的浏览器，没能打开反馈页", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmClearLog(onDone: (() -> Unit)? = null) {
        confirmCard("清空日志", "只清空本机记录，不影响规则和识别。", "清空") {
            Log.clear()
            closeTop()
            Toast.makeText(this, "日志已清空", Toast.LENGTH_SHORT).show()
            renderPage(true)
            onDone?.invoke()
        }
    }

    // ---------- 卡片 ----------

    private fun openRuleEditor(initial: Rule?) {
        val initialSourceKind = initial?.sourceKind ?: "app"
        val initialSourceValue = initial?.sourceValue.orEmpty()
        val initialSourceParts = initialSourceValue.split("/", limit = 2)
        val legacySource = initialSourceKind.takeIf { it != "app" && it != "activity" }

        var sv = when {
            initialSourceKind == "activity" -> initialSourceParts.firstOrNull().orEmpty()
            legacySource == "url" || legacySource == "wxmp" -> ""
            else -> initialSourceValue
        }
        var sl = when {
            initialSourceKind == "activity" -> initial?.sourceLabel?.substringBefore(" · ").orEmpty()
            legacySource == "url" || legacySource == "wxmp" -> ""
            else -> initial?.sourceLabel.orEmpty()
        }
        // 来源和目标都保留活动类型：旧数据不降级，编辑时继续显示具体页面。
        val hasSourceActivity = initialSourceKind == "activity" && initialSourceParts.size == 2 &&
            initialSourceParts[1].isNotBlank()
        var sAct = if (hasSourceActivity) initialSourceParts[1] else ""
        var sActLabel = if (hasSourceActivity) {
            initial?.sourceLabel?.substringAfter(" · ", "").orEmpty()
        } else ""
        var sk = if (hasSourceActivity) "activity" else "app"

        val initialTargetKind = initial?.targetKind ?: "app"
        var tk = initialTargetKind
        var tvv = initial?.targetValue.orEmpty()
        var tl = initial?.targetLabel.orEmpty()

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(22f))
        }
        body.addView(cardHeader(if (initial == null) "规则" else "编辑规则",
            null, close = { closeTop() }))
        val pickedMarks = (initial?.markIds ?: emptyList()).filter { id ->
            marks.any { it.id == id && it.enabled && (sv.isEmpty() || it.pkg == sv) }
        }.toMutableSet()
        // 没选应用前标记区完全不出现在卡里；选完应用后再由 renderMarks 打开。
        val markHost = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }

        fun valuePlaceholder(kind: String, source: Boolean): String = when (kind) {
            "app" -> "选择应用"
            "activity" -> "选择应用与活动"
            "shortcut" -> "选择快捷方式"
            "url" -> "填链接"
            "cmd" -> "填命令"
            "intent" -> "填 活动 / Intent"
            "broadcast" -> "旧广播"
            else -> "选择"
        }

        fun renderKinds(host: LinearLayout, cur: String, list: List<Pair<String, String>>, onPick: (String) -> Unit) {
            host.removeAllViews()
            for ((key, label) in list) {
                host.addView(TextView(this).apply {
                    text = label
                    setTextSize(11.5f)
                    gravity = Gravity.CENTER
                    minHeight = dp(44f)
                    setTextColor(if (cur == key) skin.accent else skin.soft)
                    typeface = if (cur == key) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                    setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(13f).toFloat()
                        setColor(if (cur == key) {
                            if (skin.night) 0x24FFFFFF else 0x14000000
                        } else if (skin.night) 0x14FFFFFF else 0x0A000000)
                    }
                    setOnClickListener { onPick(key) }
                }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(2f) })
            }
        }

        fun renderValue(host: LinearLayout, kind: String, value: String, label: String,
                        source: Boolean, pick: () -> Unit, smart: Boolean = false,
                        onSmart: (() -> Unit)? = null,
                        onText: (String) -> Unit) {
            host.removeAllViews()
            val display = when {
                value.isNotEmpty() -> label.orElse(value)
                smart -> "粘贴任意内容，自动识别"
                else -> valuePlaceholder(kind, source)
            }
            host.addView(TextView(this).apply {
                text = if (value.isEmpty()) display else "$display  ›"
                setTextSize(12.5f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(if (value.isEmpty()) skin.faint else skin.accent)
                setPadding(dp(16f), dp(13f), dp(16f), dp(13f))
                background = null
                setOnClickListener {
                    when {
                        smart -> onSmart?.invoke()
                        kind == "app" || kind == "activity" -> pick()
                        else -> editValueDialog(
                            when (kind) {
                                "url" -> "链接"
                                "cmd" -> "命令"
                                "intent" -> "活动 / Intent"
                                "broadcast" -> "旧广播"
                                else -> "内容"
                            },
                            when (kind) {
                                "url" -> "https://… 或 scheme://…"
                                "cmd" -> "am start / input / pm / settings，需要 Root"
                                "intent" -> "intent://… 或 包名/.Activity"
                                "broadcast" -> "旧广播规则，建议重新选择其他类型"
                                else -> ""
                            },
                            value
                        ) { onText(it) }
                    }
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }

        fun paintChip(v: TextView, on: Boolean) {
            v.setTextColor(if (on) skin.accent else skin.soft)
            v.background = GradientDrawable().apply {
                cornerRadius = dp(14f).toFloat()
                setColor(if (on) {
                    if (skin.night) 0x24FFFFFF else 0x14000000
                } else if (skin.night) 0x0AFFFFFF else 0x08F4F4F6.toInt())
            }
        }

        fun chip(text: String, on: Boolean): TextView = TextView(this).apply {
            this.text = text
            setTextSize(12f)
            gravity = Gravity.CENTER
            maxLines = 1
            minWidth = dp(62f)
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(dp(10f), dp(8f), dp(10f), dp(8f))
            paintChip(this, on)
        }

        // 标记区只保留一颗整行长条：点开独立选择页，选中的集合写回 pickedMarks，
        // 只改按钮文字，不重建整个编辑器（避免输入焦点和滚动位置丢失）。
        var markButton: TextView? = null
        var markButtonDot: View? = null

        fun markButtonText(ids: Set<String>): String =
            if (ids.isEmpty()) "选择标记" else "标记 · 已选 ${ids.size}"

        fun paintMarkButton(ids: Set<String>) {
            val b = markButton ?: return
            val has = ids.isNotEmpty()
            b.text = markButtonText(ids)
            b.setTextColor(if (has) skin.accent else skin.faint)
            b.typeface = if (has) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            b.background = liquidButtonBg(has)
            b.contentDescription = if (has) "页面标记，已选 ${ids.size} 个" else "选择页面标记"
            markButtonDot?.background = ovalBackground(if (has) skin.accent else skin.faint)
        }

        fun enabledMarksHere(): List<Mark> = marks.filter { it.pkg == sv && it.enabled }

        fun refreshMarkButton(ids: Set<String>) = paintMarkButton(ids)

        fun openMarkPicker() {
            if (sv.isEmpty()) return
            val pkg = sv
            val appLabel = (if (sk == "activity") sl.substringBefore(" · ") else sl).ifEmpty { pkg }
            // 草稿集合：关闭 / 返回都视为取消，pickedMarks 只在「完成」时改写。
            val draft = pickedMarks.toMutableSet()
            val pool = enabledMarksHere()
            var filter = "all"

            val body = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22f), dp(18f), dp(22f), dp(10f))
            }
            body.addView(cardHeader("选择标记", null, close = { closeTop() }))

            val appRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
                background = rowBg()
            }
            appRow.addView(appIconView(pkg, appLabel), LinearLayout.LayoutParams(dp(34f), dp(34f)).apply {
                rightMargin = dp(10f)
            })
            val appTextBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            appTextBox.addView(TextView(this).apply {
                text = appLabel
                setTextSize(14f)
                setTextColor(skin.ink)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            appTextBox.addView(TextView(this).apply {
                text = pkg
                setTextSize(11f)
                setTextColor(skin.soft)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(3f), 0, 0)
            })
            appRow.addView(appTextBox, LinearLayout.LayoutParams(0, -2, 1f))
            body.addView(appRow, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })

            val search = EditText(this).apply {
                hint = "搜索标记文字、viewId 或类名"
                setTextSize(13f)
                setTextColor(skin.ink)
                setHintTextColor(skin.faint)
                setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
                background = softBg()
            }
            body.addView(search, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })

            val filterHost = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            body.addView(filterHost, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10f) })

            val listBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, 0, 0, dp(14f))
            }
            // 标题 / 应用行 / 搜索 / 筛选固定，只有标记列表自己滚。
            val listScroll = ScrollView(this).apply {
                isFillViewport = false
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                clipToPadding = false
                addView(listBox, FrameLayout.LayoutParams(-1, -2))
            }
            body.addView(listScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8f) })

            val complete = AccentButton(this).apply {
                skin = this@HomeActivity.skin
                text = "完成 · ${draft.size}"
                setTextSize(13.5f)
            }

            fun simpleClassName(raw: String): String =
                raw.substringAfterLast('.').replace('$', ' ').trim().ifEmpty { raw }

            fun markTitle(m: Mark): String = when {
                m.text.isNotBlank() -> m.text
                m.note.isNotBlank() -> m.note
                else -> "节点标记"
            }

            fun markSubtitle(m: Mark): String {
                if (m.normalizedMarkKind() == Mark.KIND_TEXT) return "文字标记"
                val s = m.selector
                val node = s?.viewId?.takeIf { it.isNotBlank() }
                    ?.let { it.substringAfterLast('/').ifBlank { it } }
                    ?: s?.className?.takeIf { it.isNotBlank() }?.let { simpleClassName(it) }
                    ?: "节点"
                val sb = StringBuilder("节点 · ").append(node)
                val at = s?.capturedAt ?: 0L
                if (at > 0L) {
                    sb.append(" · ").append(
                        SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(at))
                    )
                }
                val bounds = s?.bounds.orEmpty()
                if (bounds.size == 4) sb.append(" · [").append(bounds.joinToString(",")).append(']')
                return sb.toString()
            }

            var paintFilter: () -> Unit = {}

            fun renderList(query: String) {
                listBox.removeAllViews()
                listScroll.scrollTo(0, 0)
                val q = query.trim()
                val visible = pool.filter { m ->
                    val kind = m.normalizedMarkKind()
                    val typeOk = when (filter) {
                        "text" -> kind == Mark.KIND_TEXT
                        "node" -> kind == Mark.KIND_NODE || kind == Mark.KIND_BOTH
                        else -> true
                    }
                    val s = m.selector
                    typeOk && (q.isEmpty() ||
                        m.text.contains(q, true) ||
                        m.note.contains(q, true) ||
                        s?.viewId.orEmpty().contains(q, true) ||
                        s?.className.orEmpty().contains(q, true))
                }
                if (visible.isEmpty()) {
                    listBox.addView(TextView(this).apply {
                        text = if (pool.isEmpty()) "这个应用还没有启用的标记" else "没有匹配的标记"
                        setTextSize(13f)
                        setTextColor(skin.faint)
                        setPadding(dp(12f), dp(18f), dp(12f), dp(18f))
                    })
                    return
                }
                for (m in visible) {
                    val on = m.id in draft
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(dp(14f), dp(11f), dp(12f), dp(11f))
                        background = if (on) selectionWash() else rowBg()
                        isClickable = true
                        isFocusable = true
                        contentDescription = (if (on) "已选中，" else "未选中，") + markTitle(m)
                    }
                    row.addView(dot(skin.accent), LinearLayout.LayoutParams(dp(8f), dp(8f)).apply {
                        rightMargin = dp(10f)
                    })
                    val textBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    textBox.addView(TextView(this).apply {
                        text = markTitle(m)
                        setTextSize(14f)
                        setTextColor(skin.ink)
                        typeface = Typeface.DEFAULT_BOLD
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    textBox.addView(TextView(this).apply {
                        text = markSubtitle(m)
                        setTextSize(10.5f)
                        setTextColor(skin.soft)
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, dp(3f), 0, 0)
                    })
                    row.addView(textBox, LinearLayout.LayoutParams(0, -2, 1f))
                    val check = TextView(this).apply {
                        text = if (on) "✓" else "○"
                        setTextSize(15f)
                        setTextColor(if (on) skin.accent else skin.soft)
                        gravity = Gravity.CENTER
                        minWidth = dp(26f)
                        setPadding(dp(8f), 0, 0, 0)
                    }
                    row.addView(check, LinearLayout.LayoutParams(-2, -2))
                    row.setOnClickListener {
                        val now = if (m.id in draft) {
                            draft.remove(m.id)
                            false
                        } else {
                            draft.add(m.id)
                            true
                        }
                        row.background = if (now) selectionWash() else rowBg()
                        check.text = if (now) "✓" else "○"
                        check.setTextColor(if (now) skin.accent else skin.soft)
                        complete.text = "完成 · ${draft.size}"
                        row.contentDescription = (if (now) "已选中，" else "未选中，") + markTitle(m)
                        // 编辑器里的按钮跟着草稿立即更新；取消时由 attach 监听回滚。
                        refreshMarkButton(draft)
                    }
                    listBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                        bottomMargin = dp(6f)
                    })
                }
            }

            paintFilter = {
                renderKinds(
                    filterHost,
                    filter,
                    listOf("all" to "全部", "text" to "文字", "node" to "节点")
                ) { key ->
                    filter = key
                    paintFilter()
                    renderList(search.text.toString())
                }
            }
            paintFilter()
            renderList("")
            search.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) =
                    renderList(s?.toString() ?: "")
                override fun afterTextChanged(s: android.text.Editable?) {}
            })

            var committed = false
            val card = pushCard(body, scrollBody = false, footer = complete)
            card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {}
                override fun onViewDetachedFromWindow(v: View) {
                    // 关闭 / 返回 / 滑走都算取消：把按钮恢复成原来的集合。
                    if (!committed) refreshMarkButton(pickedMarks)
                }
            })
            complete.setOnClickListener {
                val alive = pool.map { it.id }.toSet()
                pickedMarks.clear()
                pickedMarks.addAll(draft.filter { it in alive })
                committed = true
                refreshMarkButton(pickedMarks)
                closeTop()
            }
        }

        fun renderMarks() {
            // 值刷新或换来源时才重建整条；选择结果回到这里只改按钮文字。
            markHost.removeAllViews()
            markButton = null
            markButtonDot = null
            val markPkg = sv
            if (markPkg.isEmpty()) {
                markHost.visibility = View.GONE
                return
            }
            markHost.visibility = View.VISIBLE
            markHost.addView(sectionLabel("页面识别 · 可多选"))

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16f), 0, dp(16f), 0)
                background = liquidButtonBg(pickedMarks.isNotEmpty())
                isClickable = true
                isFocusable = true
                contentDescription = if (pickedMarks.isEmpty()) "选择页面标记"
                    else "页面标记，已选 ${pickedMarks.size} 个"
                setOnClickListener { openMarkPicker() }
            }
            val dotView = dot(if (pickedMarks.isEmpty()) skin.faint else skin.accent)
            row.addView(dotView, LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { rightMargin = dp(10f) })
            val title = TextView(this).apply {
                text = markButtonText(pickedMarks)
                setTextSize(12.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(if (pickedMarks.isEmpty()) skin.faint else skin.accent)
                typeface = if (pickedMarks.isEmpty()) Typeface.DEFAULT else Typeface.DEFAULT_BOLD
            }
            row.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            row.addView(TextView(this).apply {
                text = "›"
                setTextSize(16f)
                setTextColor(if (pickedMarks.isEmpty()) skin.faint else skin.accent)
                setPadding(dp(8f), 0, 0, 0)
            }, LinearLayout.LayoutParams(-2, -2))
            markButton = title
            markButtonDot = dotView
            markHost.addView(row, LinearLayout.LayoutParams(-1, dp(52f)))

            if (enabledMarksHere().isEmpty()) {
                markHost.addView(TextView(this).apply {
                    text = "这个应用还没有可用标记，先去识别抓一条"
                    setTextSize(11.5f)
                    setTextColor(skin.soft)
                    setPadding(0, dp(8f), 0, dp(2f))
                })
            }
        }

        // 方式和内容各占一整行：方式在上，内容在下，左边缘对齐。
        // 不再把“选择应用”向右缩进成第二列。
        // 类型选择器：横向可滚动的液态玻璃条。按下就锁牌堆，
        // 长按后左右拖只滚这条，不会换卡。
        fun kindBar(strip: LinearLayout): GlassPanel {
            val scroll = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                clipToPadding = false
                addView(strip)
            }
            attachDeckLock(scroll)
            return GlassPanel(this, 20f, 0f).apply {
                skin = this@HomeActivity.skin
                tint = if (skin.night) 0x18FFFFFF else 0x0C000000
                highlight = true
                clipChildren = false
                setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
                addView(scroll, FrameLayout.LayoutParams(-1, -2))
                attachDeckLock(this)
            }
        }

        fun valueBar(host: LinearLayout): GlassPanel = GlassPanel(this, 18f, 0f).apply {
            skin = this@HomeActivity.skin
            tint = if (skin.night) 0x10FFFFFF else 0x08000000
            highlight = false
            addView(host, FrameLayout.LayoutParams(-1, -2))
        }

        // 来源只保留“应用”这一层，但视觉上和下方“替换为”的应用值行
        // 使用同一颗长条按钮，不再单独做一条绿色“应用”标签。
        val sourceValueHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val sourceValueBar = valueBar(sourceValueHost)

        // “替换为”四个互斥入口：应用 / 活动页面 / 快捷方式 / 智能识别。
        // 选中一个就只高亮一个；不再单独放一个额外按钮。
        val targetStrip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, 0)
        }
        val targetKindBar = targetStrip

        fun renderTargetModes(host: LinearLayout, cur: String, onPick: (String) -> Unit) {
            host.removeAllViews()
            val appOn = cur == "app"
            val activityOn = cur == "activity"
            val shortcutOn = cur == "shortcut"
            // 链接 / 命令 / Intent / 旧类型都归“智能识别”，旧规则打开时按钮仍高亮。
            val smartOn = !appOn && !activityOn && !shortcutOn
            val appText = if (appOn) tl.ifEmpty { tvv }.ifEmpty { "选择应用" } else "选择应用"
            host.addView(TextView(this).apply {
                text = if (appOn && (tl.isNotEmpty() || tvv.isNotEmpty())) "$appText  ›" else appText
                setTextSize(12.5f)
                minHeight = dp(44f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                setTextColor(if (appOn && (tl.isNotEmpty() || tvv.isNotEmpty())) skin.accent else if (appOn) skin.faint else skin.soft)
                setPadding(dp(16f), dp(13f), dp(16f), dp(13f))
                background = liquidButtonBg(false)
                contentDescription = if (appOn && tvv.isNotEmpty()) "替换应用，$appText" else "选择替换应用"
                setOnClickListener { onPick("app") }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) })

            val activityText = if (activityOn && (tl.isNotEmpty() || tvv.isNotEmpty()))
                "活动页面 · ${tl.ifEmpty { tvv }}" else "活动页面"
            host.addView(TextView(this).apply {
                text = if (activityOn && (tl.isNotEmpty() || tvv.isNotEmpty()))
                    "$activityText  ›" else activityText
                setTextSize(12.5f)
                minHeight = dp(44f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                typeface = if (activityOn) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(
                    if (activityOn && (tl.isNotEmpty() || tvv.isNotEmpty())) skin.accent
                    else if (activityOn) skin.faint else skin.soft
                )
                setPadding(dp(16f), dp(13f), dp(16f), dp(13f))
                background = liquidButtonBg(activityOn)
                contentDescription = if (activityOn && tvv.isNotEmpty())
                    "替换活动页面，${tl.ifEmpty { tvv }}" else "选择替换活动页面"
                setOnClickListener { onPick("activity") }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) })

            val shortcutText = if (shortcutOn && tvv.isNotEmpty())
                "快捷方式 · ${tl.ifEmpty { "已选" }}" else "快捷方式"
            host.addView(TextView(this).apply {
                text = if (shortcutOn && tvv.isNotEmpty()) "$shortcutText  ›" else shortcutText
                setTextSize(12.5f)
                minHeight = dp(44f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER_VERTICAL
                typeface = if (shortcutOn) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (shortcutOn) skin.accent else skin.soft)
                setPadding(dp(16f), dp(13f), dp(16f), dp(13f))
                background = liquidButtonBg(shortcutOn)
                contentDescription = if (shortcutOn && tvv.isNotEmpty())
                    "快捷方式，${tl.ifEmpty { tvv }}" else "选择快捷方式"
                setOnClickListener { onPick("shortcut") }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) })

            val smartText = if (smartOn && tvv.isNotEmpty()) "智能识别 · ${tl.ifEmpty { "已选" }}" else "智能识别"
            host.addView(TextView(this).apply {
                text = if (smartOn && tvv.isNotEmpty()) "$smartText  ›" else smartText
                setTextSize(12.5f)
                minHeight = dp(44f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                typeface = if (smartOn) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setTextColor(if (smartOn) skin.accent else skin.soft)
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                background = liquidButtonBg(smartOn)
                contentDescription = if (smartOn && tvv.isNotEmpty()) "智能识别，${tl.ifEmpty { tvv }}" else "智能识别"
                setOnClickListener { onPick("input") }
            }, LinearLayout.LayoutParams(-1, -2))
        }

        var valueUpdater: () -> Unit = {}

        fun activitySimpleName(value: String): String =
            value.substringAfterLast('.').replace('$', ' ').trim().ifEmpty { "活动" }

        fun sourceDisplay(): String {
            if (sk == "activity" && sAct.isNotEmpty()) {
                val app = sl.ifEmpty { sv }
                val act = sActLabel.ifEmpty { activitySimpleName(sAct) }
                return "$app · $act"
            }
            return sl.ifEmpty { sv }
        }

        // 来源只选应用；来源页的 Activity 仍由旧规则原样保留，
        // 但新建 / 重选来源不再弹活动选择器。
        fun pickSource() {
            pushAppPicker { p, l ->
                sv = p
                sl = l
                sk = "app"
                sAct = ""
                sActLabel = ""
                pickedMarks.clear()
                valueUpdater()
            }
        }

        // “替换为”的应用入口只代表整个应用；任何具体活动页、链接、
        // Intent、命令都从下面的“智能识别”输入，统一自动补全。
        fun pickTargetApp() {
            pushAppPicker(asTarget = true) { p, l ->
                tk = "app"
                tvv = p
                tl = l
                valueUpdater()
            }
        }

        fun installedAppLabel(pkg: String): String = runCatching {
            packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)

        /** 目标应用包：app 直接用 tvv；activity 取 tvv 里 `/` 前那段包名。 */
        fun targetAppContext(): Pair<String, String>? {
            val pkg = when (tk) {
                "app" -> tvv
                "activity" -> tvv.substringBefore('/')
                else -> ""
            }
            if (pkg.isEmpty()) return null
            if (runCatching { packageManager.getPackageInfo(pkg, 0) }.isFailure) return null
            val label = when (tk) {
                "app" -> tl.ifEmpty { installedAppLabel(pkg) }
                else -> tl.substringBefore(" · ").ifEmpty { installedAppLabel(pkg) }
            }
            return pkg to label
        }

        /** 选完应用后的第二层：默认入口回退成整个应用，具体活动写 activity。 */
        fun openActivityTarget(pkg: String, appLabel: String) {
            pushActivityPicker(pkg, appLabel, asTarget = true) { value, label ->
                if (value.contains('/')) {
                    tk = "activity"
                    tvv = value
                    tl = label
                } else {
                    tk = "app"
                    tvv = pkg
                    tl = label.ifEmpty { appLabel }
                }
                valueUpdater()
            }
        }

        fun pickTargetActivity() {
            val known = targetAppContext()
            if (known != null) {
                openActivityTarget(known.first, known.second)
            } else {
                pushAppPicker(asTarget = true) { p, l -> openActivityTarget(p, l) }
            }
        }

        fun openShortcutTarget() {
            val pickBody = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22f), dp(14f), dp(22f), dp(22f))
            }
            pickBody.addView(cardHeader("选择快捷方式", null, close = { closeTop() }))
            val list = ShortcutStore(this).load()
            if (list.isEmpty()) {
                pickBody.addView(TextView(this).apply {
                    text = "识别页还没有快捷方式。先回识别页，用「读取已有快捷方式」或「接收创建的快捷方式」加一条。"
                    setTextSize(12.5f)
                    setTextColor(skin.soft)
                    setLineSpacing(dp(4f).toFloat(), 1f)
                    setPadding(0, dp(12f), 0, dp(8f))
                })
                pushCard(pickBody)
                return
            }
            pickBody.addView(TextView(this).apply {
                text = "只列出识别页里保存的快捷方式；启用的会排在前面。"
                setTextSize(11.5f)
                setTextColor(skin.faint)
                setPadding(0, dp(8f), 0, dp(8f))
            })
            list.sortedByDescending { it.enabled }.forEach { entry ->
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                    background = softBg()
                    isClickable = true
                    isFocusable = true
                    contentDescription = entry.label
                    setOnClickListener {
                        tk = "shortcut"
                        tvv = entry.key
                        tl = entry.label.ifBlank { entry.shortcutId }
                        valueUpdater()
                        closeTop()
                    }
                }
                row.addView(dot(if (entry.enabled) skin.accent else skin.faint),
                    LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { rightMargin = dp(10f) })
                val textBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                textBox.addView(TextView(this).apply {
                    text = entry.label.ifBlank { "快捷方式" }
                    setTextSize(13.5f)
                    setTextColor(if (entry.enabled) skin.ink else skin.soft)
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                textBox.addView(TextView(this).apply {
                    text = entry.appLabel + " · " + entry.sourceLabel
                    setTextSize(10.5f)
                    setTextColor(skin.soft)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                row.addView(textBox, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(TextView(this).apply {
                    text = if (tvv == entry.key && tk == "shortcut") "当前" else "选择"
                    setTextSize(11.5f)
                    setTextColor(if (tvv == entry.key && tk == "shortcut") skin.accent else skin.soft)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(10f), 0, 0, 0)
                }, LinearLayout.LayoutParams(-2, -2))
                pickBody.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(7f)
                })
            }
            pushCard(pickBody)
        }

        fun openSmartTarget() {
            val smartBody = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(22f), dp(14f), dp(22f), dp(22f))
            }
            smartBody.addView(cardHeader("智能识别", null, close = { closeTop() }))

            // 输入框和右下角的粘贴按钮共用一张底：没有顶部“一键粘贴 / 一键识别”按钮。
            val inputBox = FrameLayout(this).apply {
                background = roundedBg(16f, if (skin.night) 0x18FFFFFF else 0x0D000000)
            }
            val input = EditText(this).apply {
                hint = "粘贴活动页、链接、Intent 或命令"
                setTextSize(12.5f)
                setTextColor(skin.ink)
                setHintTextColor(skin.faint)
                setPadding(dp(14f), dp(12f), dp(14f), dp(44f))
                minLines = 3
                maxLines = 6
                gravity = Gravity.TOP or Gravity.START
                background = null
                setText(if (topKind(tk) == "input") tvv else "")
                setSelection(text.length)
            }
            inputBox.addView(input, FrameLayout.LayoutParams(-1, -2))
            val paste = TextView(this).apply {
                text = "粘贴"
                setTextSize(12f)
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(skin.accent)
                setPadding(dp(12f), 0, dp(12f), 0)
                background = roundedBg(12f, if (skin.night) 0x20FFFFFF else 0x10000000)
                isClickable = true
                contentDescription = "从剪贴板粘贴"
            }
            inputBox.addView(paste, FrameLayout.LayoutParams(dp(62f), dp(28f),
                Gravity.BOTTOM or Gravity.END).apply {
                rightMargin = dp(8f)
                bottomMargin = dp(8f)
            })
            smartBody.addView(inputBox, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(10f)
            })

            val badge = TextView(this).apply {
                setTextSize(11.5f)
                setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
                background = roundedBg(13f, if (skin.night) 0x16FFFFFF else 0x09000000)
            }
            smartBody.addView(badge, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(8f)
            })

            var detected = ""
            fun refreshBadge() {
                val text = input.text.toString().trim()
                detected = if (text.isEmpty()) "" else TargetDetect.kindOf(text)
                val name = when {
                    text.isEmpty() -> "等待粘贴"
                    detected.isEmpty() -> "无法识别"
                    else -> TargetDetect.typeName(detected)
                }
                badge.text = "自动归类：$name"
                badge.setTextColor(when {
                    text.isEmpty() -> skin.faint
                    detected.isEmpty() -> skin.soft
                    else -> skin.accent
                })
            }
            refreshBadge()
            input.addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    // 输入即解析：不设确认按钮，每次文本变化都刷新归类。
                    refreshBadge()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })

            fun pasteClipboard() {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                val text = clipboard?.primaryClip?.takeIf { it.itemCount > 0 }
                    ?.getItemAt(0)?.coerceToText(this@HomeActivity)?.toString()?.trim().orEmpty()
                if (text.isEmpty()) {
                    Toast.makeText(this@HomeActivity, "剪贴板里没有文字", Toast.LENGTH_SHORT).show()
                    return
                }
                input.setText(text)
                input.setSelection(text.length)
                refreshBadge()
            }
            paste.setOnClickListener { pasteClipboard() }

            fun tutorial(title: String, body: String) {
                val block = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
                    background = roundedBg(13f, if (skin.night) 0x10FFFFFF else 0x07000000)
                }
                block.addView(TextView(this).apply {
                    text = title
                    setTextSize(12f)
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(skin.accent)
                })
                block.addView(TextView(this).apply {
                    text = body
                    setTextSize(11f)
                    setTextColor(skin.soft)
                    setLineSpacing(dp(3f).toFloat(), 1f)
                    setPadding(0, dp(4f), 0, 0)
                })
                smartBody.addView(block, LinearLayout.LayoutParams(-1, -2).apply {
                    topMargin = dp(7f)
                })
            }

            smartBody.addView(TextView(this).apply {
                text = "怎么获取"
                setTextSize(12f)
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(skin.ink)
                setPadding(0, dp(14f), 0, dp(2f))
            })
            tutorial(
                "活动 / Intent",
                "直接粘活动类名（如 QzoneFriendFeedProActivity），会自动补成 包名/完整类名；" +
                    "写成 包名/类名 或 包名/.类名 也可以。只写包名（如 com.tencent.mm）按整个应用处理。\n" +
                    "Intent 和活动是同一类目标，写法也收在这里：intent://…#Intent;…;end、裸 action、" +
                    "action:android.intent.action.VIEW；显式组件与活动页等价。"
            )
            tutorial(
                "链接",
                "域名和缺 scheme 的链接会自动补 https://；原来的 http:// 保留；" +
                    "http:/、https:/、//host 这类残缺写法会自动修正。"
            )
            if (BuildConfig.PREVIEW) {
                tutorial(
                    "命令",
                    "am start、input、pm、settings 等 shell 命令；需要 Root，当前用 su -c 执行。" +
                        "也可以写 shell: 前缀。"
                )
            }

            val use = AccentButton(this).apply {
                skin = this@HomeActivity.skin
                text = "使用识别结果"
                setTextSize(13.5f)
                setOnClickListener {
                    val text = input.text.toString().trim()
                    if (text.isEmpty()) {
                        Toast.makeText(this@HomeActivity, "先输入一段内容", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    // 统一走识别层：活动组件、链接 scheme、Intent、命令都在这里
                    // 一次性补全，UI 不再单独弹“选择活动”。
                    val resolved = TargetDetect.resolve(
                        text,
                        sv.substringBefore("/").trim(),
                        this@HomeActivity
                    )
                    if (resolved.error != null) {
                        Toast.makeText(this@HomeActivity, resolved.error, Toast.LENGTH_LONG).show()
                        return@setOnClickListener
                    }
                    val kind = resolved.kind
                    val value = resolved.value
                    if (kind == "intent" && !Actions.canResolve(this@HomeActivity, kind, value)) {
                        Toast.makeText(
                            this@HomeActivity,
                            "这个 Intent 没有可打开的 Activity，先检查组件名或 action",
                            Toast.LENGTH_LONG
                        ).show()
                        return@setOnClickListener
                    }
                    if ((kind == "app" || kind == "activity") &&
                        !Actions.canResolve(this@HomeActivity, kind, value)) {
                        Toast.makeText(
                            this@HomeActivity,
                            if (kind == "activity") "这个活动现在打不开，检查类名或导出状态"
                            else "这个应用现在打不开",
                            Toast.LENGTH_LONG
                        ).show()
                        return@setOnClickListener
                    }
                    tk = kind
                    tvv = value
                    tl = resolved.label
                    valueUpdater()
                    closeTop()
                    if (resolved.note.isNotEmpty()) {
                        Toast.makeText(
                            this@HomeActivity,
                            resolved.note + "：" + value,
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            pushCard(smartBody, footer = use)
        }

        valueUpdater = {
            renderValue(
                sourceValueHost,
                sk,
                sv,
                sourceDisplay(),
                true,
                pick = { pickSource() }
            ) { /* 来源只从应用选择器写回 */ }

            renderTargetModes(targetStrip, tk) { key ->
                when (key) {
                    "app" -> pickTargetApp()
                    "activity" -> pickTargetActivity()
                    "shortcut" -> openShortcutTarget()
                    else -> openSmartTarget()
                }
            }
            renderMarks()
        }
        valueUpdater()

        body.addView(sectionLabel("来源"))
        if (legacySource != null) body.addView(TextView(this).apply {
            text = "旧的${kindLabel(legacySource)}来源不再支持，请重新选择应用"
            setTextSize(11.5f)
            setTextColor(skin.faint)
            setPadding(0, 0, 0, dp(4f))
        })
        body.addView(sourceValueBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2f) })
        body.addView(markHost)
        body.addView(sectionLabel("替换"))
        body.addView(targetKindBar, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2f) })

        fun snapshot(): Rule {
            val activitySource = sk == "activity" && sAct.isNotEmpty()
            return Rule(
                id = initial?.id ?: System.currentTimeMillis().toString(),
                sourceKind = if (activitySource) "activity" else "app",
                sourceValue = if (activitySource) "$sv/$sAct" else sv,
                sourceLabel = sourceDisplay(),
                targetKind = tk,
                targetValue = tvv,
                targetLabel = tl,
                markIds = pickedMarks.filter { id ->
                    marks.any { it.id == id && it.enabled && it.pkg == sv }
                }
            )
        }

        fun validate(): Boolean {
            if (sv.isEmpty() || tvv.isEmpty()) {
                Toast.makeText(this@HomeActivity, "来源和目标都要选", Toast.LENGTH_SHORT).show()
                return false
            }
            if (sk == "activity" && sAct.isEmpty()) {
                Toast.makeText(this@HomeActivity, "请重新选择来源活动", Toast.LENGTH_SHORT).show()
                return false
            }
            if ((tk == "app" || tk == "activity") && !Actions.canResolve(this@HomeActivity, tk, tvv)) {
                Toast.makeText(
                    this@HomeActivity,
                    if (tk == "app") "这个应用没有可启动的入口" else "这个活动页面现在打不开",
                    Toast.LENGTH_LONG
                ).show()
                return false
            }
            if (tk == "shortcut" && !Actions.canResolve(this@HomeActivity, tk, tvv)) {
                Toast.makeText(this@HomeActivity, "这个快捷方式已经被删掉了，请重新选择", Toast.LENGTH_LONG).show()
                return false
            }
            if (!BuildConfig.PREVIEW && (tk == "cmd" || tk == "broadcast" || tk == "wxmp")) {
                Toast.makeText(this@HomeActivity, "该目标类型仅在预览版提供", Toast.LENGTH_LONG).show()
                return false
            }
            if ((tk == "wxmp" || tk == "alimp") && !Actions.canResolve(this@HomeActivity, tk, tvv)) {
                Toast.makeText(this@HomeActivity, "旧的小程序目标已不再支持，请改选快捷方式", Toast.LENGTH_LONG).show()
                return false
            }
            if (tk == "intent" && !Actions.canResolve(this@HomeActivity, tk, tvv)) {
                Toast.makeText(
                    this@HomeActivity,
                    "这个 Intent 没有可打开的 Activity，先检查组件名或 action",
                    Toast.LENGTH_LONG
                ).show()
                return false
            }
            return true
        }

        fun persist(r: Rule) {
            if (initial == null) rules.add(r) else {
                val i = rules.indexOfFirst { it.id == initial.id }
                if (i >= 0) rules[i] = r else rules.add(r)
            }
            Store.saveRules(this@HomeActivity, rules)
            Log.add("Rule saved: ${r.sourceValue} -> ${r.targetValue} marks=${r.markIds.size}")
        }

        val save = AccentButton(this).apply {
            skin = this@HomeActivity.skin
            text = if (initial == null) "规则" else "保存"
            setOnClickListener {
                if (!validate()) return@setOnClickListener
                persist(snapshot())
                closeAll()
                refreshState("rule saved", force = true)
            }
        }
        pushCard(body, primary = true, footer = save)
    }

    private fun editValueDialog(title: String, hint: String, value: String, onDone: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(value)
            this.hint = hint
            setTextSize(14f)
            setTextColor(skin.ink)
            setHintTextColor(skin.faint)
            setSingleLine(false)
            minLines = 1
            maxLines = 4
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = softBg()
        }
        val wrap = FrameLayout(this).apply {
            setPadding(dp(22f), dp(10f), dp(22f), dp(2f))
            addView(input, FrameLayout.LayoutParams(-1, -2))
        }
        android.app.AlertDialog.Builder(this)
            .setTitle(title)
            .setView(wrap)
            .setNegativeButton("取消", null)
            .setPositiveButton("确定") { _, _ -> onDone(input.text.toString().trim()) }
            .show()
    }

    /**
     * 标记编辑卡：仅测试可见。生产路径已无调用点，识别页标记只读展示；
     * 截图 / 夜间态用例经反射直接调用这两个重载，勿按生产入口删除。
     */
    private fun openMarkEditor(pkg0: String) = openMarkEditor(pkg0, "")

    /**
     * 识别页右下角智能球的主卡：控件/活动页抓取、快捷方式读取与接收。
     * 标记入口已移除；识别页的标记只读展示。
     */
    private fun openIdentifyAddCard() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(22f))
        }
        body.addView(cardHeader("识别", null, close = { closeTop() }))
        body.addView(TextView(this).apply {
            text = "抓取当前应用里的控件或活动页；快捷方式从系统桌面读取或接收。"
            setTextSize(12f)
            setTextColor(skin.soft)
            setLineSpacing(dp(3f).toFloat(), 1f)
            setPadding(0, dp(8f), 0, dp(14f))
        })

        fun addOption(title: String, desc: String, onClick: () -> Unit) {
            val option = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16f), dp(13f), dp(16f), dp(13f))
                background = softBg()
                isClickable = true
                isFocusable = true
                contentDescription = title
                setOnClickListener { onClick() }
            }
            option.addView(TextView(this).apply {
                text = title
                setTextSize(14f)
                setTextColor(skin.ink)
                typeface = Typeface.DEFAULT_BOLD
            })
            option.addView(TextView(this).apply {
                text = desc
                setTextSize(11.5f)
                setTextColor(skin.soft)
                setLineSpacing(dp(3f).toFloat(), 1f)
                setPadding(0, dp(4f), 0, 0)
            })
            body.addView(option, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(9f)
            })
        }

        if (BuildConfig.PREVIEW) {
            addOption(
                "抓取控件",
                "进入目标应用，点屏幕边缘的「抓」球，选中一个控件生成节点标记。"
            ) {
                beginCapture(activity = false)
            }
            addOption(
                "抓取活动页",
                "进入目标应用，记录当前页面；识别页按应用展示活动页。"
            ) {
                beginCapture(activity = true)
            }
        }
        addOption(
            "读取已有快捷方式",
            "临时把替换应用设为桌面，读取系统里已有的动态 / 固定快捷方式。"
        ) {
            openShortcutReadCard()
        }
        addOption(
            "接收创建的快捷方式",
            "设为桌面后，打开任意目标应用点「添加到桌面」，创建请求会落到识别里。"
        ) {
            openShortcutCaptureCard()
        }
        pushCard(body, primary = true)
    }

    /**
     * 临时桌面是独立卡片：所有「设为桌面 / 切回原桌面」动作只在这里做，
     * 识别页的读取和接收卡片只提供进入这张卡的入口。
     */
    private fun openDesktopRoleCard(onRoleReady: (() -> Unit)? = null) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(22f))
        }

        fun render() {
            body.removeAllViews()
            body.addView(cardHeader("临时桌面", null, close = { closeTop() }))
            body.addView(TextView(this).apply {
                text = "临时把「替换应用」设为默认桌面，系统才允许读取和接收快捷方式；" +
                    "不改应用数据，也不影响原来的桌面。"
                setTextSize(12f)
                setTextColor(skin.soft)
                setLineSpacing(dp(4f).toFloat(), 1f)
                setPadding(0, dp(8f), 0, dp(12f))
            })

            val held = ShortcutAccess.hasHostPermission(this@HomeActivity)
            body.addView(sectionLabel("桌面身份"))
            body.addView(TextView(this).apply {
                text = "当前桌面：" + ShortcutAccess.currentHomeLabel(this@HomeActivity)
                setTextSize(12f)
                setTextColor(skin.soft)
                setPadding(0, dp(4f), 0, dp(2f))
            })
            body.addView(TextView(this).apply {
                text = if (held)
                    "替换应用当前拥有桌面身份，可以读取和固定快捷方式。"
                else
                    "替换应用还没有桌面身份；先临时切换，再回识别页读取或接收。"
                setTextSize(11.5f)
                setTextColor(if (held) skin.accent else skin.faint)
                setLineSpacing(dp(3f).toFloat(), 1f)
                setPadding(0, dp(2f), 0, dp(10f))
            })

            if (!held) {
                body.addView(AccentButton(this@HomeActivity).apply {
                    skin = this@HomeActivity.skin
                    text = "临时设为桌面"
                    contentDescription = "申请默认桌面身份"
                    setOnClickListener {
                        requestHomeRole {
                            render()
                            onRoleReady?.invoke()
                        }
                    }
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) })
            } else {
                body.addView(GhostButton(this@HomeActivity).apply {
                    skin = this@HomeActivity.skin
                    text = "切回原桌面"
                    contentDescription = "打开系统桌面设置，选择原来的桌面"
                    setOnClickListener { startActivity(ShortcutAccess.settingsIntent()) }
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) })
            }
            body.addView(GhostButton(this@HomeActivity).apply {
                skin = this@HomeActivity.skin
                text = "刷新桌面状态"
                setOnClickListener { render() }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) })
            body.addView(GhostButton(this@HomeActivity).apply {
                skin = this@HomeActivity.skin
                text = "打开系统桌面设置"
                setOnClickListener { startActivity(ShortcutAccess.settingsIntent()) }
            }, LinearLayout.LayoutParams(-1, -2))

            val saved = ShortcutStore(this@HomeActivity).load()
            body.addView(sectionLabel("已保存"))
            body.addView(TextView(this).apply {
                text = "${saved.size} 条快捷方式 · 读取和接收都在「识别」页的智能球里"
                setTextSize(11.5f)
                setTextColor(skin.soft)
                setLineSpacing(dp(3f).toFloat(), 1f)
                setPadding(0, dp(4f), 0, dp(4f))
            })
        }

        render()
        pushCard(body, primary = true)
    }

    /**
     * 方式二：读取系统桌面里已经存在的快捷方式（通常 100 多条），选中后固定到本应用。
     */
    private fun openShortcutReadCard() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(22f))
        }
        var all: List<SavedShortcut> = emptyList()
        var busy = false
        val picked = LinkedHashSet<String>()
        var load: () -> Unit = {}

        fun render() {
            body.removeAllViews()
            body.addView(cardHeader("读取已有快捷方式", null, close = { closeTop() }))
            body.addView(TextView(this).apply {
                text = if (ShortcutAccess.hasHostPermission(this@HomeActivity))
                    "当前桌面身份已就绪。读取只会把选中的快捷方式固定到本应用。"
                else
                    "先把「替换应用」临时设为默认桌面，系统才允许读取快捷方式。"
                setTextSize(12f)
                setTextColor(skin.soft)
                setLineSpacing(dp(3f).toFloat(), 1f)
                setPadding(0, dp(8f), 0, dp(12f))
            })

            if (!ShortcutAccess.hasHostPermission(this)) {
                body.addView(TextView(this).apply {
                    text = "先去「临时桌面」卡片切换桌面身份，再回来读取。"
                    setTextSize(11.5f)
                    setTextColor(skin.faint)
                    setLineSpacing(dp(3f).toFloat(), 1f)
                    setPadding(0, 0, 0, dp(8f))
                })
                body.addView(AccentButton(this).apply {
                    skin = this@HomeActivity.skin
                    text = "打开临时桌面卡片"
                    contentDescription = "打开临时桌面设置"
                    setOnClickListener { openDesktopRoleCard { load() } }
                }, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(8f)
                })
                body.addView(GhostButton(this).apply {
                    skin = this@HomeActivity.skin
                    text = "我已切换，开始读取"
                    setOnClickListener { load() }
                }, LinearLayout.LayoutParams(-1, -2))
                return
            }

            body.addView(TextView(this).apply {
                text = "当前桌面：" + ShortcutAccess.currentHomeLabel(this@HomeActivity)
                setTextSize(11.5f)
                setTextColor(skin.faint)
                setPadding(0, 0, 0, dp(8f))
            })
            body.addView(GhostButton(this).apply {
                skin = this@HomeActivity.skin
                text = "临时桌面设置"
                setOnClickListener { openDesktopRoleCard { load() } }
            }, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(8f)
            })
            val read = AccentButton(this).apply {
                skin = this@HomeActivity.skin
                text = if (busy) "读取中…" else if (all.isEmpty()) "读取快捷方式" else "重新读取"
                isEnabled = !busy
                setOnClickListener { load() }
            }
            body.addView(read, LinearLayout.LayoutParams(-1, -2).apply {
                bottomMargin = dp(10f)
            })

            if (busy) {
                body.addView(TextView(this).apply {
                    text = "正在扫描系统快捷方式…"
                    setTextSize(12f)
                    setTextColor(skin.faint)
                    setPadding(0, dp(8f), 0, dp(8f))
                })
                return
            }
            if (all.isEmpty()) {
                body.addView(TextView(this).apply {
                    text = "还没有读到快捷方式。请确认当前是默认桌面，或先让应用创建过快捷方式。"
                    setTextSize(12f)
                    setTextColor(skin.faint)
                    setPadding(0, dp(8f), 0, dp(8f))
                })
                return
            }

            body.addView(sectionLabel("可读取 · ${all.size} 个"))
            all.forEach { entry ->
                val on = entry.key in picked
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
                    background = softBg()
                    isClickable = true
                    isFocusable = true
                    contentDescription = entry.label
                    setOnClickListener {
                        if (on) picked.remove(entry.key) else picked.add(entry.key)
                        render()
                    }
                }
                row.addView(dot(if (on) skin.accent else skin.faint),
                    LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { rightMargin = dp(10f) })
                val textBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                textBox.addView(TextView(this).apply {
                    text = entry.label
                    setTextSize(13.5f)
                    setTextColor(skin.ink)
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                textBox.addView(TextView(this).apply {
                    text = entry.appLabel + " · " + entry.packageName
                    setTextSize(10.5f)
                    setTextColor(skin.soft)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                row.addView(textBox, LinearLayout.LayoutParams(0, -2, 1f))
                row.addView(TextView(this).apply {
                    text = if (on) "已选" else "选择"
                    setTextSize(11.5f)
                    setTextColor(if (on) skin.accent else skin.soft)
                    typeface = Typeface.DEFAULT_BOLD
                    setPadding(dp(10f), 0, 0, 0)
                }, LinearLayout.LayoutParams(-2, -2))
                body.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(7f)
                })
            }

            val add = AccentButton(this).apply {
                skin = this@HomeActivity.skin
                text = if (picked.isEmpty()) "先选择快捷方式" else "加入识别 · ${picked.size} 个"
                isEnabled = picked.isNotEmpty()
                setOnClickListener {
                    if (picked.isEmpty()) return@setOnClickListener
                    val chosen = all.filter { it.key in picked }
                    val button = this
                    button.isEnabled = false
                    button.text = "正在加入…"
                    Thread {
                        val confirmed = runCatching { ShortcutAccess.pin(this@HomeActivity, chosen) }.getOrDefault(emptyList())
                        val store = ShortcutStore(this@HomeActivity)
                        val saved = if (confirmed.isEmpty()) emptyList() else confirmed.onEach { store.upsert(it) }
                        runOnUiThread {
                            if (isFinishing || isDestroyed) return@runOnUiThread
                            if (saved.isEmpty()) {
                                button.isEnabled = true
                                button.text = "重试加入"
                                Toast.makeText(this@HomeActivity, "没有固定成功，请确认桌面身份后重试", Toast.LENGTH_LONG).show()
                                Log.add("Shortcut add failed: requested=${chosen.size}")
                            } else {
                                closeAll()
                                shortcuts = store.load()
                                refreshState("shortcut added", force = true)
                                Toast.makeText(
                                    this@HomeActivity,
                                    "已加入识别：${saved.size} 个快捷方式",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                        }
                    }.start()
                }
            }
            body.addView(add, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(12f)
            })
            body.addView(GhostButton(this).apply {
                skin = this@HomeActivity.skin
                text = "临时桌面设置"
                setOnClickListener { openDesktopRoleCard { load() } }
            }, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(8f)
            })
        }

        load = {
            if (!ShortcutAccess.hasHostPermission(this)) {
                Toast.makeText(this@HomeActivity, "先到「临时桌面」卡片切换桌面身份", Toast.LENGTH_SHORT).show()
                render()
            } else {
                busy = true
                render()
                Thread {
                    val list = runCatching { ShortcutAccess.query(this) }.getOrDefault(emptyList())
                    runOnUiThread {
                        if (isFinishing || isDestroyed) return@runOnUiThread
                        busy = false
                        all = list
                        picked.retainAll(all.map { it.key }.toSet())
                        Log.add("Shortcut read card loaded: ${all.size}")
                        render()
                    }
                }.start()
            }
        }

        render()
        pushCard(body, primary = false)
    }

    /**
     * 方式三：AppReplacer 当桌面时，接收其他应用创建到桌面的快捷方式。
     */
    private fun openShortcutCaptureCard() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(22f))
        }

        fun render() {
            body.removeAllViews()
            body.addView(cardHeader("接收创建的快捷方式", null, close = { closeTop() }))
            body.addView(TextView(this).apply {
                text = "把「替换应用」临时设为默认桌面；然后打开目标应用，在应用里点「添加到桌面」。\n" +
                    "创建请求会落到本应用，确认后自动加入识别。不同应用都走同一入口。"
                setTextSize(12f)
                setTextColor(skin.soft)
                setLineSpacing(dp(4f).toFloat(), 1f)
                setPadding(0, dp(8f), 0, dp(12f))
            })

            if (!ShortcutAccess.hasHostPermission(this)) {
                body.addView(TextView(this).apply {
                    text = "桌面身份还没切换。打开「临时桌面」卡片切换后，再回来接收。"
                    setTextSize(11.5f)
                    setTextColor(skin.faint)
                    setLineSpacing(dp(3f).toFloat(), 1f)
                    setPadding(0, 0, 0, dp(8f))
                })
                body.addView(AccentButton(this).apply {
                    skin = this@HomeActivity.skin
                    text = "打开临时桌面卡片"
                    contentDescription = "打开临时桌面设置"
                    setOnClickListener { openDesktopRoleCard { render() } }
                }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) })
                body.addView(GhostButton(this).apply {
                    skin = this@HomeActivity.skin
                    text = "我已切换，刷新状态"
                    setOnClickListener { render() }
                }, LinearLayout.LayoutParams(-1, -2))
                return
            }

            body.addView(TextView(this).apply {
                text = "当前桌面：" + ShortcutAccess.currentHomeLabel(this@HomeActivity)
                setTextSize(11.5f)
                setTextColor(skin.faint)
                setPadding(0, 0, 0, dp(8f))
            })
            body.addView(GhostButton(this).apply {
                skin = this@HomeActivity.skin
                text = "打开应用"
                contentDescription = "选择目标应用并打开，去创建快捷方式"
                setOnClickListener {
                    pushAppPicker { p, l ->
                        val launch = LaunchTargets.forPackage(packageManager, p)
                        if (launch == null) {
                            Toast.makeText(this@HomeActivity, "这个应用没有可打开的入口", Toast.LENGTH_SHORT).show()
                        } else {
                            runCatching {
                                startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                            }.onSuccess {
                                Log.add("Capture open app: $p")
                            }.onFailure {
                                Toast.makeText(this@HomeActivity, "打不开 $l", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) })
            body.addView(GhostButton(this).apply {
                skin = this@HomeActivity.skin
                text = "临时桌面设置"
                setOnClickListener { openDesktopRoleCard { render() } }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8f) })
            val received = ShortcutStore(this).load().filter { it.source == "接收" }
            body.addView(sectionLabel("已接收 · ${received.size} 个"))
            if (received.isEmpty()) {
                body.addView(TextView(this).apply {
                    text = "还没有收到创建请求。打开目标应用后，在应用里选择「添加到桌面」。"
                    setTextSize(12f)
                    setTextColor(skin.faint)
                    setPadding(0, dp(6f), 0, dp(8f))
                })
            } else {
                received.takeLast(8).forEach { entry ->
                    body.addView(TextView(this).apply {
                        text = "· ${entry.label}  ·  ${entry.appLabel}"
                        setTextSize(12f)
                        setTextColor(skin.ink)
                        setPadding(0, dp(4f), 0, dp(4f))
                    })
                }
            }
            body.addView(AccentButton(this).apply {
                skin = this@HomeActivity.skin
                text = "刷新已接收列表"
                setOnClickListener {
                    shortcuts = ShortcutStore(this@HomeActivity).load()
                    render()
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12f) })
            body.addView(GhostButton(this).apply {
                skin = this@HomeActivity.skin
                text = "临时桌面设置"
                setOnClickListener { openDesktopRoleCard { render() } }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
        }

        render()
        pushCard(body, primary = false)
    }

    /** 见上方单参重载注释：编辑卡仅测试可见，生产无调用点。 */
    private fun openMarkEditor(pkg0: String, label0: String) {
        var pkg = pkg0
        var label = label0.ifEmpty { marks.firstOrNull { it.pkg == pkg }?.appLabel ?: "" }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(22f))
        }

        // 选完应用就在当前这张卡里重建内容，不关卡片、不重开卡片，
        // 避免选择器的移除动画和新建卡片的膨胀动画互相打架。
        var rebuild: () -> Unit = {}
        fun chooseApp() {
            pushAppPicker { p, l ->
                pkg = p
                label = l
                rebuild()
            }
        }

        fun enterMarkMode() {
            if (!SwapService.isOn(this@HomeActivity)) {
                Toast.makeText(this@HomeActivity, "先把无障碍打开", Toast.LENGTH_SHORT).show()
                startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
                return
            }
            val svc = SwapService.instance
            if (svc == null) {
                Toast.makeText(this@HomeActivity, "无障碍已开启，但服务还没连上，请关闭再打开一次", Toast.LENGTH_SHORT).show()
                return
            }
            // 系统桌面只有 HOME，没有普通 LAUNCHER；不能再拿
            // getLaunchIntentForPackage 直接判死刑。
            val li = LaunchTargets.forPackage(packageManager, pkg)
            if (li == null) {
                Toast.makeText(this@HomeActivity, "这个应用没有可调起的入口", Toast.LENGTH_SHORT).show()
            } else {
                MarkPick.request(pkg, label)
                Log.add("Mark: open $pkg")
                closeAll()
                runCatching { startActivity(li) }.onFailure {
                    MarkPick.clear()
                    Toast.makeText(
                        this@HomeActivity,
                        "打不开：${it.message}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                svc.showMarkOverlaySoon(pkg, label)
            }
        }

        val addMark = AccentButton(this).apply {
            skin = this@HomeActivity.skin
            text = "标记"
            setOnClickListener {
                if (pkg.isEmpty()) chooseApp() else enterMarkMode()
            }
        }

        fun build() {
            body.removeAllViews()
            body.addView(cardHeader("新增标记", null, close = { closeTop() }))

            // 应用行始终留在当前卡片里。选完应用不再切到一张“添加标记”
            // 详情页，也不隐藏应用行；用户看到的是当前选中的应用。
            body.addView(sectionLabel("应用"))
            val appRow = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
                background = softBg()
                isClickable = true
                setOnClickListener { chooseApp() }
            }
            if (pkg.isEmpty()) {
                appRow.addView(TextView(this).apply {
                    text = "选择应用"
                    setTextSize(13.5f)
                    setTextColor(skin.faint)
                })
            } else {
                appRow.addView(TextView(this).apply {
                    text = label.orElse(pkg)
                    setTextSize(14f)
                    setTextColor(skin.ink)
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                appRow.addView(TextView(this).apply {
                    text = pkg
                    setTextSize(10.5f)
                    setTextColor(skin.soft)
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(3f), 0, 0)
                })
            }
            body.addView(appRow, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(2f)
            })

            // 全卡唯一动作固定在底部；未选应用时先打开应用选择，选好后再取字。
            addMark.text = "标记"
            addMark.contentDescription = if (pkg.isEmpty()) "先选择应用，再添加标记" else "进入目标应用取字"
            body.requestLayout()
        }
        rebuild = { build() }

        build()
        // 编辑卡仅测试可见；生产识别页不提供进入这张卡的入口。
        pushCard(body, primary = false, footer = addMark)
    }

    /** 全项目唯一的应用选择卡片：标题 + 搜索 + 应用列表，规则、标记都复用它。 */
    private fun pushAppPicker(onPick: (String, String) -> Unit) = pushAppPicker(false, onPick)

    private fun pushAppPicker(asTarget: Boolean, onPick: (String, String) -> Unit) {
        if (appList.isEmpty()) appList = loadApps()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(10f))
        }
        // 顶部只保留标题和关闭；不再写“搜索 · 全部 / 第三方 / 系统”描述。
        body.addView(cardHeader("选择应用", null, close = { closeTop() }))

        val search = EditText(this).apply {
            hint = "搜索应用名或包名"
            setTextSize(13f)
            setTextColor(skin.ink)
            setHintTextColor(skin.faint)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = softBg()
        }
        body.addView(search, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(12f)
        })

        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(14f))
        }
        // 搜索固定在卡片头部，只有应用列表自己滚动；整张卡不再套外层 ScrollView。
        val listScroll = android.widget.ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            addView(listBox, FrameLayout.LayoutParams(-1, -2))
        }
        body.addView(listScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(8f)
        })

        val picker = pushCard(body, scrollBody = false)

        fun fill(q: String) {
            listBox.removeAllViews()
            val query = q.trim()
            val visible = appList.filter { a ->
                // 应用名和包名都参与搜索，忽略大小写；不再按系统 / 第三方分组。
                a.label.contains(query, true) || a.pkg.contains(query, true)
            }.take(300)
            if (visible.isEmpty()) {
                listBox.addView(TextView(this).apply {
                    text = "没有匹配的应用"
                    setTextSize(13f)
                    setTextColor(skin.faint)
                    setPadding(dp(12f), dp(18f), dp(12f), dp(18f))
                })
            }
            for (a in visible) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12f), dp(9f), dp(12f), dp(9f))
                    background = rowBg()
                    isClickable = true
                    setOnClickListener {
                        // 子卡片先把选中的值交回父卡片，再缩回父卡片后面
                        onPick(a.pkg, a.label)
                        picker.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f)
                            .setDuration(160).withEndAction { removeCard(picker) }.start()
                    }
                }
                row.addView(TextView(this).apply {
                    text = a.label
                    setTextSize(14f)
                    setTextColor(skin.ink)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                // 每一行都在应用名下方固定显示包名，方便直接核对、也方便按包名搜索。
                row.addView(TextView(this).apply {
                    text = a.pkg
                    setTextSize(11f)
                    setTextColor(skin.soft)
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(3f), 0, 0)
                })
                listBox.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = dp(6f)
                })
            }
        }

        fill("")
        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = fill(s?.toString() ?: "")
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
    }

    /**
     * 选完应用后的第二层子卡：默认启动页永远置顶且预选，点它 = 直接使用应用；
     * 点其他 Activity = 精确到活动页。单选项，点选即确认，没有“添加”按钮。
     */
    private fun pushActivityPicker(pkg: String, appLabel: String,
                                   onPick: (String, String) -> Unit) =
        pushActivityPicker(pkg, appLabel, false, onPick)

    private fun pushActivityPicker(pkg: String, appLabel: String, asTarget: Boolean,
                                   onPick: (String, String) -> Unit) {
        val pm = packageManager
        val blockedHomeActs = emptySet<String>()
        val launcherNames = LinkedHashSet<String>()
        runCatching {
            pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), 0
            )
        }.getOrNull().orEmpty().forEach { launcherNames.add(it.activityInfo.name) }

        val acts = LinkedHashMap<String, android.content.pm.ActivityInfo>()
        runCatching {
            // 无障碍能看到未导出的页面，来源选择也必须能看到；
            // 目标如果选到不可直接打开的页面，会在保存校验时被拦住。
            pm.getPackageInfo(pkg, android.content.pm.PackageManager.GET_ACTIVITIES)
                .activities.orEmpty().forEach { a -> acts[a.name] = a }
        }
        runCatching {
            pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), 0
            )
        }.getOrNull().orEmpty().forEach { acts[it.activityInfo.name] = it.activityInfo }

        val defaultComponent = LaunchTargets.forPackage(pm, pkg)?.component
            ?.takeIf { it.packageName == pkg }
        val defaultName = defaultComponent?.className
            ?: launcherNames.firstOrNull()
            ?: acts.keys.firstOrNull()
        if (defaultName != null && acts[defaultName] == null) {
            runCatching {
                pm.getActivityInfo(ComponentName(pkg, defaultName), 0)
            }.getOrNull()?.let { acts[it.name] = it }
        }

        val appIcon = runCatching { pm.getApplicationIcon(pkg) }.getOrNull()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(12f))
        }
        body.addView(cardHeader(
            "选择活动",
            null,
            close = { closeTop() }
        ))

        val search = EditText(this).apply {
            hint = "搜索活动名或类名"
            setTextSize(13f)
            setTextColor(skin.ink)
            setHintTextColor(skin.faint)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
            background = softBg()
        }
        body.addView(search, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(12f)
        })

        val listBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 0, 0, dp(14f))
        }
        // 搜索和标题固定；只有活动列表自己滚。
        val listScroll = android.widget.ScrollView(this).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = false
            addView(listBox, FrameLayout.LayoutParams(-1, -2))
        }
        body.addView(listScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply {
            topMargin = dp(8f)
        })
        val picker = pushCard(body, scrollBody = false)

        fun simpleName(name: String): String =
            name.substringAfterLast('.').replace('$', ' ').trim().ifEmpty { name }

        val manualClassPath = Regex("^(?:[A-Za-z_$][A-Za-z0-9_$]*\\.)*[A-Za-z_$][A-Za-z0-9_$]*$")

        /**
         * 搜索不到时，把输入当成当前应用里的活动类名：
         * - `Activity_xxx` → `包名.Activity_xxx`
         * - `.ui.Main` → `包名.ui.Main`
         * - `包名/.Main` / `包名/完整类名` → 规范化
         * - 完整类名即使命名空间不是当前包也接受（QQ 的 QZone 页面就在
         *   com.qzone 命名空间下）；纯包名、空白、非法字符仍然拒绝。
         * 这是最基本的防呆：先保证它像一个活动类名，保存目标时再做可启动校验。
         */
        fun manualClass(raw: String): String? {
            val text = raw.trim()
            if (text.isEmpty() || text == pkg || text.any { it.isWhitespace() }) return null
            if (text.contains("/")) {
                val owner = text.substringBefore("/").trim()
                val ref = text.substringAfter("/").trim()
                if (owner != pkg || ref.isEmpty()) return null
                val cls = if (ref.startsWith(".")) pkg + ref else ref
                return cls.takeIf { manualClassPath.matches(it) && it != pkg }
            }
            if (text.startsWith(".")) {
                val cls = pkg + text
                return cls.takeIf { manualClassPath.matches(it) && it != pkg }
            }
            // 纯包名不能被当成活动：包括当前包和机器上任何已安装包。
            if (text == pkg || runCatching { pm.getPackageInfo(text, 0) }.isSuccess) return null
            val cls = when {
                text.startsWith("$pkg.") -> text
                text.contains(".") -> text
                else -> "$pkg.$text"
            }
            return cls.takeIf { manualClassPath.matches(it) && it != pkg }
        }

        fun labelOf(act: android.content.pm.ActivityInfo): String {
            val loaded = runCatching { act.loadLabel(pm).toString().trim() }.getOrDefault("")
            // 很多页面没有自己的 label，loadLabel 会返回应用名；
            // 除了默认入口，其他行退回类名，避免一列全是同一个应用名。
            return when {
                loaded.isEmpty() || loaded == pkg || loaded == act.name -> simpleName(act.name)
                loaded == appLabel && act.name != defaultName -> simpleName(act.name)
                else -> loaded
            }
        }

        fun closePick(v: String, t: String) {
            onPick(v, t)
            picker.animate().alpha(0f).scaleX(0.94f).scaleY(0.94f)
                .setDuration(160).withEndAction { removeCard(picker) }.start()
        }

        fun row(act: android.content.pm.ActivityInfo?, isDefault: Boolean): View {
            val title = if (isDefault) appLabel.ifEmpty { act?.let { labelOf(it) } ?: pkg }
            else act?.let { labelOf(it) } ?: pkg
            val launcher = act?.name?.let { it in launcherNames } ?: false
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
                background = rowBg()
                isClickable = true
                setOnClickListener {
                    if (isDefault) {
                        // 默认入口就是“整个应用”，不写具体 Activity；
                        // 这样来源 / 目标都不依赖活动类名是否识别得准。
                        closePick(pkg, appLabel.ifEmpty { pkg })
                    } else {
                        val a = act ?: return@setOnClickListener
                        closePick("$pkg/${a.name}", "${appLabel.ifEmpty { pkg }} · $title")
                    }
                }
                if (appIcon != null) {
                    addView(ImageView(this@HomeActivity).apply {
                        setImageDrawable(appIcon)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
                    }, LinearLayout.LayoutParams(dp(38f), dp(38f)).apply {
                        rightMargin = dp(10f)
                    })
                }
                addView(LinearLayout(this@HomeActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(this@HomeActivity).apply {
                        text = title
                        setTextSize(14f)
                        setTextColor(if (isDefault) skin.accent else skin.ink)
                        typeface = if (isDefault) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    })
                    addView(TextView(this@HomeActivity).apply {
                        text = when {
                            isDefault -> "默认启动页 · 点击直接使用应用"
                            launcher -> "桌面入口 · ${act?.let { simpleName(it.name) }.orEmpty()}"
                            else -> act?.let { simpleName(it.name) }.orEmpty()
                        }
                        setTextSize(11f)
                        setTextColor(if (isDefault || launcher) skin.accent else skin.faint)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(0, dp(3f), 0, 0)
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(this@HomeActivity).apply {
                    text = if (isDefault) "✓" else "›"
                    setTextSize(if (isDefault) 14f else 16f)
                    setTextColor(if (isDefault) skin.accent else skin.faint)
                    setPadding(dp(8f), 0, dp(2f), 0)
                })
            }
        }

        /** 搜不到时出现的“新增活动”条目；点击直接把输入的活动类名作为当前应用的活动。 */
        fun newActivityRow(raw: String, cls: String): View =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
                background = rowBg()
                isClickable = true
                setOnClickListener {
                    closePick(
                        "$pkg/$cls",
                        "${appLabel.ifEmpty { pkg }} · ${simpleName(cls)}"
                    )
                }
                if (appIcon != null) {
                    addView(ImageView(this@HomeActivity).apply {
                        setImageDrawable(appIcon)
                        scaleType = ImageView.ScaleType.CENTER_INSIDE
                        setPadding(dp(2f), dp(2f), dp(2f), dp(2f))
                    }, LinearLayout.LayoutParams(dp(38f), dp(38f)).apply {
                        rightMargin = dp(10f)
                    })
                }
                addView(LinearLayout(this@HomeActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(TextView(this@HomeActivity).apply {
                        text = "新增活动"
                        setTextSize(14f)
                        setTextColor(skin.accent)
                        typeface = Typeface.DEFAULT_BOLD
                    })
                    addView(TextView(this@HomeActivity).apply {
                        text = "使用 “$raw”"
                        setTextSize(11f)
                        setTextColor(skin.soft)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(0, dp(3f), 0, 0)
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(this@HomeActivity).apply {
                    text = "＋"
                    setTextSize(17f)
                    setTextColor(skin.accent)
                    setPadding(dp(8f), 0, dp(2f), 0)
                })
            }

        fun render(query: String) {
            listBox.removeAllViews()
            listScroll.scrollTo(0, 0)
            val q = query.trim()
            val defaultAct = defaultName?.let { acts[it] }
            val defaultBlocked = asTarget && defaultName != null &&
                (defaultName in blockedHomeActs || (defaultAct != null && !defaultAct.exported))
            // 默认入口永远第一行，不参与搜索过滤，也不会因为选了别的活动而沉底。
            // 即使系统没返回任何 ActivityInfo（部分系统应用 / 无桌面入口的包），
            // 也要保留“整个应用”这一行，否则用户连应用层都选不了。
            if (!defaultBlocked) {
                listBox.addView(groupLabel("默认入口"))
                listBox.addView(row(defaultAct, true), rowParams())
            }
            val others = acts.values
                .asSequence()
                .filter { it.name != defaultName }
                .filter { !asTarget || (it.name !in blockedHomeActs && it.exported) }
                .filter { act ->
                    q.isEmpty() || labelOf(act).contains(q, true) ||
                        act.name.contains(q, true) || act.packageName.contains(q, true)
                }
                .sortedWith(
                    compareByDescending<android.content.pm.ActivityInfo> { it.name in launcherNames }
                        .thenBy { labelOf(it).lowercase() }
                )
                .take(300)
                .toList()
            if (others.isEmpty()) {
                // 搜不到已有活动时，把像活动类名的输入变成一张“新增活动”卡。
                if (q.isNotEmpty()) {
                    manualClass(q)?.let { cls ->
                        listBox.addView(groupLabel("新增活动"))
                        listBox.addView(newActivityRow(q, cls), rowParams())
                        return
                    }
                }
                listBox.addView(TextView(this).apply {
                    text = if (q.isEmpty()) {
                        if (defaultBlocked) "这个页面不能作为替换目标" else "这个应用没有其他可调起活动"
                    } else "没有匹配的其他活动"
                    setTextSize(12.5f)
                    setTextColor(skin.faint)
                    setPadding(dp(6f), dp(18f), dp(6f), dp(18f))
                })
                return
            }
            listBox.addView(groupLabel(if (q.isEmpty()) "其他活动" else "搜索结果"))
            others.forEach { listBox.addView(row(it, false), rowParams()) }
        }

        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = render(s?.toString() ?: "")
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        render("")
    }

    private fun groupLabel(text: String): View = TextView(this).apply {
        this.text = text
        setTextSize(11f)
        setTextColor(skin.faint)
        letterSpacing = 0.06f
        setPadding(dp(4f), dp(12f), dp(4f), dp(6f))
    }

    private fun rowParams(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7f) }

    /**
     * 智能卡片沿用已验收 HTML 的舞台尺寸：
     * width = min(89vw, 420dp, (可用高度 - 190dp) * 1285/1660)
     * 高度按 1285:1660 的固定比例反推，所有卡片同尺寸，牌堆才不会一张高一张矮。
     */
    private fun smartCardSize(): Pair<Int, Int> {
        val aspect = 1285f / 1660f
        val dm = resources.displayMetrics
        // 用实际内容区而不是死读 displayMetrics，分屏/折叠屏和测试布局下
        // 卡片也仍然能按 89vw 的比例落在窗口里。
        val stageW = content.width.takeIf { it > 0 }
            ?: root.width.takeIf { it > 0 }
            ?: dm.widthPixels
        val stageH = content.height.takeIf { it > 0 }
            ?: root.height.takeIf { it > 0 }
            ?: dm.heightPixels
        val byWidth = stageW.toFloat() * 0.89f
        val byLimit = dp(420f).toFloat()
        val byHeight = (stageH.toFloat() - dp(190f).toFloat()) * aspect
        val width = minOf(byWidth, byLimit, byHeight).toInt().coerceAtLeast(1)
        val height = (width / aspect).toInt().coerceAtLeast(1)
        return width to height
    }

    /**
     * 参考视频里卡片不是直接浮在规则页上，而是落在一层压暗、模糊过的舞台上。
     * 这里复用 captureBackdrop 已经压小并模糊过的整页快照，再压一层暗色，
     * 避免卡片后面透出规则条文字，把牌堆边缘弄脏。
     */
    private fun ensureDeckStage(full: android.graphics.Bitmap?) {
        var stage = deckStage
        if (stage == null) {
            stage = FrameLayout(this).apply {
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val bg = ImageView(this@HomeActivity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                alpha = if (skin.night) 0.32f else 0.30f
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            stage.addView(bg, FrameLayout.LayoutParams(-1, -1))
            val scrim = View(this@HomeActivity).apply {
                setBackgroundColor(if (skin.night) 0xE6000000.toInt() else 0x99000000.toInt())
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            stage.addView(scrim, FrameLayout.LayoutParams(-1, -1))
            overlay.addView(stage, FrameLayout.LayoutParams(-1, -1))
            deckStage = stage
            deckBackdrop = bg
        }
        if (full != null) deckBackdrop?.setImageBitmap(full)
    }

    private fun pushCard(
        body: LinearLayout,
        primary: Boolean = false,
        scrollBody: Boolean = true,
        footer: View? = null
    ): View {
        // 任何用户主动新建/打开卡片的路径，都意味着牌堆重新进入工作状态。
        deckDismissed = false
        val (width, cardH) = smartCardSize()
        // 页面切换的淡入/重建瞬间 content 可能还没量到尺寸；
        // 不能退到 displayMetrics（它不等于当前窗口），否则新卡会比旧卡大一圈。
        val stageW = content.width.takeIf { it > 0 }
            ?: root.width.takeIf { it > 0 }
            ?: resources.displayMetrics.widthPixels
        val stageH = content.height.takeIf { it > 0 }
            ?: root.height.takeIf { it > 0 }
            ?: resources.displayMetrics.heightPixels
        val full = dock.backdrop ?: captureBackdrop()
        val cardLeft = (stageW - width) / 2
        val cardTop = ((stageH - cardH) / 2).coerceAtLeast(0)

        val content: View = if (scrollBody) {
            android.widget.ScrollView(this).apply {
                isFillViewport = false
                isVerticalScrollBarEnabled = false
                overScrollMode = View.OVER_SCROLL_NEVER
                clipToPadding = false
                addView(body, FrameLayout.LayoutParams(-1, -2))
            }
        } else {
            // 固定头部的卡片：搜索/筛选不跟着列表滚，只有内部列表自己滚。
            body.layoutParams = FrameLayout.LayoutParams(-1, -1)
            body
        }
        val card = GlassPanel(this, 28f, 6f).apply {
            skin = this@HomeActivity.skin
            backdrop = cropBackdrop(full, cardLeft, cardTop, width, cardH)
            addView(content, FrameLayout.LayoutParams(-1, -1).apply {
                // 正文在底部悬浮按钮上方结束，滚到末尾也不会钻到按钮底下。
                if (footer != null) bottomMargin = dp(76f)
            })
            if (footer != null) {
                addView(footer, FrameLayout.LayoutParams(-1, dp(48f), Gravity.BOTTOM).apply {
                    leftMargin = dp(22f)
                    rightMargin = dp(22f)
                    bottomMargin = dp(20f)
                })
            }
            // 后层牌仍然显示内容，但只当背景：透明盾牌挡住后层的关闭键和滚动，
            // 避免用户在一叠牌里点到下面那张。前卡 renderDeck 时会把盾牌收掉。
            val shield = View(this@HomeActivity).apply {
                isClickable = true
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                setOnClickListener { }
            }
            addView(shield, FrameLayout.LayoutParams(-1, -1))
            tag = shield
            layoutParams = FrameLayout.LayoutParams(width, cardH).apply {
                gravity = Gravity.CENTER
            }
            maxHeightPx = cardH
        }
        card.alpha = 0f

        val stacked = overlay.visibility == View.VISIBLE && cards.isNotEmpty()
        if (stacked) {
            // 已经有卡片时再开一张：让它从后层升上来，而不是再长一遍。
            deckBackStack.clear()
            deckRightPrev = null
            overlay.addView(card)
            cards.add(CardEntry(card, page, primary) { removeCard(card) })
            deckZOrderDirty = true
            bindCardGestures(card)
            card.setOnClickListener { }
            restackCards()
            return card
        }

        overlay.visibility = View.VISIBLE
        ensureDeckStage(full)
        deckBackStack.clear()
        deckRightPrev = null
        overlay.addView(card)
        cards.add(CardEntry(card, page, primary) { removeCard(card) })
        deckZOrderDirty = true
        bindCardGestures(card)

        overlay.setOnClickListener { collapseAll() }
        card.setOnClickListener { }

        card.post {
            // A1：不再让 MorphView 画一张“仿玻璃”再交给真实卡。
            // 直接对真实 GlassPanel 做球→卡的同一条属性动画，内容与玻璃一起长大，
            // 没有灰片→内容硬切，也没有两套绘制管线抢帧。
            val c = dock.ballCenterOnScreen()
            // 用 overlay 的屏幕坐标 + 已经算好的 cardLeft/cardTop，不在动画中读
            // card.getLocationOnScreen()：布局未完成时它可能返回 0，卡会从左边长出来。
            val overlayLoc = IntArray(2)
            overlay.getLocationOnScreen(overlayLoc)
            val targetCenterX = overlayLoc[0] + cardLeft + width / 2f
            val targetCenterY = overlayLoc[1] + cardTop + cardH / 2f
            card.pivotX = width / 2f
            card.pivotY = cardH / 2f
            card.translationX = c.x - targetCenterX
            card.translationY = c.y - targetCenterY
            card.scaleX = 0.14f
            card.scaleY = 0.14f
            card.alpha = 0f
            card.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            dock.ballHidden = true
            card.animate()
                .translationX(0f).translationY(0f)
                .scaleX(1f).scaleY(1f).alpha(1f)
                .setDuration(420)
                .setInterpolator(PathInterpolator(0.18f, 0.9f, 0.1f, 1f))
                .withEndAction {
                    if (overlay.visibility != View.VISIBLE) return@withEndAction
                    card.alpha = 1f
                    card.translationX = 0f
                    card.translationY = 0f
                    card.scaleX = 1f
                    card.scaleY = 1f
                    card.setLayerType(View.LAYER_TYPE_NONE, null)
                    restackCards()
                }.start()
        }
        return card
    }

    private fun cropBackdrop(full: android.graphics.Bitmap?, left: Int, top: Int, w: Int, h: Int): android.graphics.Bitmap? {
        if (full == null || w <= 0 || h <= 0) return null
        // full 是 content 的快照；必须用 content 自己的尺寸换算。
        // 用 displayMetrics 会在分屏 / 手势条 / 状态栏不同的窗口里把裁片错位。
        val stageW = content.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels
        val stageH = content.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
        val sx = full.width.toFloat() / stageW
        val sy = full.height.toFloat() / stageH
        val r = android.graphics.Rect(
            (left * sx).toInt().coerceIn(0, full.width - 1),
            (top * sy).toInt().coerceIn(0, full.height - 1),
            ((left + w) * sx).toInt().coerceIn(0, full.width),
            ((top + h) * sy).toInt().coerceIn(0, full.height)
        )
        if (r.width() <= 0 || r.height() <= 0) return null
        return runCatching { android.graphics.Bitmap.createBitmap(full, r.left, r.top, r.width(), r.height()) }.getOrNull()
    }

    private fun captureBackdrop(): android.graphics.Bitmap? = try {
        val w = content.width
        val h = content.height
        if (w <= 0 || h <= 0) null else {
            val scale = 6
            val small = android.graphics.Bitmap.createBitmap(
                (w / scale).coerceAtLeast(1), (h / scale).coerceAtLeast(1),
                android.graphics.Bitmap.Config.ARGB_8888
            )
            val c = android.graphics.Canvas(small)
            c.scale(1f / scale, 1f / scale)
            content.draw(c)
            val blurred = Blur.of(small, 6, 3)
            blurred
        }
    } catch (e: Exception) {
        null
    }

    private var collapsed = false
    /**
     * 用户点空白把整副牌收进球后，切页不能再自动把牌堆恢复。
     * 只有用户主动点星芒球 / 新建卡片时才清掉。
     */
    private var deckDismissed = false
    private var collapsing = false
    private var collapseRunnable: Runnable? = null
    private var deckProgress = 0f
    private var deckAnimator: ValueAnimator? = null
    private var deckStage: FrameLayout? = null
    private var deckBackdrop: ImageView? = null
    private var deckRightPrepared = false
    /** 右滑准备阶段被临时移到第二层的“上一张”；取消时要放回原位。 */
    private var deckRightPrev: CardEntry? = null
    private var deckRightPrevIndex = 0
    /**
     * 牌堆层级只在卡片增删/换序时改变。拖动帧里绝不能反复 bringChildToFront，
     * 那会触发 requestLayout，30fps 录屏里就会一卡一卡。
     */
    private var deckZOrderDirty = true
    /** 拖动帧复用同一个缓动器，避免每个 MOVE 都 new PathInterpolator。 */
    private val deckEase = PathInterpolator(0.22f, 0.82f, 0.16f, 1f)
    /** 手指落在横向选择器上时锁住牌堆，左右拖动只滚选择器。 */
    private var deckLocked = false

    private data class DeckPose(
        val x: Float,
        val y: Float,
        val scale: Float,
        val rotationY: Float,
        val alpha: Float,
        val z: Float
    )

    private inner class DeckGesture(private val card: View) {
        private val slop = android.view.ViewConfiguration.get(this@HomeActivity).scaledTouchSlop.toFloat()
        private var downX = 0f
        private var downY = 0f
        private var startProgress = 0f
        private var dragging = false
        private var tracker: VelocityTracker? = null

        private fun isTop(): Boolean =
            cards.lastOrNull()?.view === card && overlay.visibility == View.VISIBLE

        private fun recycleTracker() {
            tracker?.recycle()
            tracker = null
        }

        private fun begin(e: MotionEvent) {
            deckAnimator?.let {
                deckAnimator = null
                it.cancel()
            }
            // 只在新手势开始时取消一次卡片属性动画；renderDeck 的每个拖动帧
            // 不再 cancel，避免反复创建/取消 ViewPropertyAnimator。
            for (entry in cards) {
                entry.view.animate().cancel()
                if (entry.view.layerType == View.LAYER_TYPE_HARDWARE) {
                    entry.view.setLayerType(View.LAYER_TYPE_NONE, null)
                }
            }
            downX = e.rawX
            downY = e.rawY
            startProgress = deckProgress
            dragging = false
            recycleTracker()
            tracker = VelocityTracker.obtain().apply { addMovement(e) }
        }

        /** 卡片根布局先判断横向拖动；只要判定成拖牌就截住事件。 */
        fun intercept(e: MotionEvent): Boolean {
            if (deckLocked) {
                // 起手点在类型条等横向控件上时，子控件可能中途不再收事件；
                // 根布局仍会收到 UP/CANCEL，必须在这里解锁，否则牌堆会一直拖着不动。
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                    deckLocked = false
                    recycleTracker()
                    dragging = false
                }
                return false
            }
            if (!isTop()) {
                if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                    recycleTracker()
                    dragging = false
                }
                return false
            }
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    begin(e)
                    return false
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) return true
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (abs(dx) > slop && abs(dx) > abs(dy) * 1.15f) {
                        // 右滑只在真的翻过左滑、有“上一张”可回时才接管；
                        // 否则一开局右滑会把牌堆底部那张当成上一张，看起来还是“下一张”。
                        if (dx > 0f && deckBackStack.isEmpty()) return false
                        dragging = true
                        if (dx > 0f) prepareDeckForRight() else cancelDeckRight()
                        return true
                    }
                    return false
                }
                MotionEvent.ACTION_UP,
                MotionEvent.ACTION_CANCEL -> return dragging
                else -> return false
            }
        }

        /** 被根布局截住后，后续 MOVE / UP 在这里统一处理。 */
        fun handle(e: MotionEvent): Boolean {
            if (deckLocked || !dragging) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    tracker?.addMovement(e)
                    val dx = e.rawX - downX
                    val w = card.width.takeIf { it > 0 } ?: smartCardSize().first
                    val p = (startProgress - dx / (w.toFloat() * 0.94f)).coerceIn(-1f, 1f)
                    if (p >= 0f) cancelDeckRight()
                    else if (abs(p) > 0.02f) prepareDeckForRight()
                    renderDeck(p, animate = false)
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    tracker?.addMovement(e)
                    var vx = 0f
                    tracker?.let {
                        it.computeCurrentVelocity(1000)
                        vx = it.xVelocity
                    }
                    val p = deckProgress
                    val fling = abs(vx) > dp(900f).toFloat()
                    val target = when {
                        p > 0.24f || (fling && vx < 0f && p > 0.02f) -> 1f
                        p < -0.24f || (fling && vx > 0f && p < -0.02f) -> -1f
                        else -> 0f
                    }
                    recycleTracker()
                    dragging = false
                    settleDeck(target)
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    recycleTracker()
                    dragging = false
                    settleDeck(0f)
                    return true
                }
                else -> return true
            }
        }
    }

    private fun bindCardGestures(card: View) {
        val panel = card as? GlassPanel ?: return
        val gesture = DeckGesture(card)
        panel.deckIntercept = gesture::intercept
        panel.deckTouch = gesture::handle
    }

    /**
     * 横向滚动控件按下时锁牌堆：长按类型条再左右拖，只滚类型条，
     * 不会把整张智能卡片拖走。返回 false，控件本身的滚动/点击照常。
     */
    private fun attachDeckLock(vararg targets: View) {
        for (v in targets) v.setOnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> deckLocked = true
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> deckLocked = false
            }
            false
        }
    }

    /**
     * 右滑是往回翻：把上一张从牌堆里提到当前层的最上面，
     * 这样它是“从屏幕左侧被拉回来的完整一张”，而不是躲在当前卡下面露出一条边。
     */
    private fun prepareDeckForRight() {
        if (deckRightPrepared || cards.size < 2) return
        val prev = deckBackStack.lastOrNull() ?: return
        val index = cards.indexOf(prev)
        if (index < 0 || index >= cards.size - 1) return
        deckRightPrev = prev
        deckRightPrevIndex = index
        cards.removeAt(index)
        // 提成最上层；拖动时由 renderDeck 给它“从左侧回到 0”的专属姿态。
        cards.add(prev)
        deckZOrderDirty = true
        deckRightPrepared = true
    }

    private fun cancelDeckRight() {
        if (!deckRightPrepared) return
        val prev = deckRightPrev
        if (prev != null) {
            val index = cards.indexOf(prev)
            if (index >= 0) cards.removeAt(index)
            cards.add(deckRightPrevIndex.coerceIn(0, cards.size), prev)
            deckZOrderDirty = true
        }
        deckRightPrev = null
        deckRightPrepared = false
        renderDeck(deckProgress, animate = false)
    }

    /**
     * 牌堆位置照参考视频，不照旧的 3D 卡片：
     * 前卡永远完整大小、不旋转；横向拖时整张牌平移到画外，
     * 后一张从它让出来的那一侧露出来。只有层叠位移和很轻的缩放。
     */
    private fun deckPose(slot: Float, width: Float, leavingRight: Boolean = false): DeckPose {
        // 数值逐点照 preview-rule-cards-2026-11-20.html 的 slotPosition：
        // 前卡 0/0/0°/1/1；第二张 10dp/-12dp/7°/.98/.88；
        // 第三张 20dp/-24dp/14°/.96/.72；再往前回到前卡。
        if (slot < 0f) {
            val t = min(1f, -slot)
            return DeckPose(
                x = -t * width * 1.06f,
                y = 0f,
                scale = 1f - 0.09f * t,
                rotationY = 0f,
                alpha = 1f - 0.78f * t,
                z = 100f
            )
        }
        if (leavingRight) {
            val t = min(1f, slot)
            return DeckPose(
                x = t * width * 1.06f,
                y = 0f,
                scale = 1f - 0.09f * t,
                rotationY = 0f,
                alpha = 1f - 0.78f * t,
                z = 100f
            )
        }
        if (slot < 1f) {
            val t = slot
            return DeckPose(
                x = dp(10f).toFloat() * t,
                y = -dp(12f).toFloat() * t,
                scale = 1f - 0.02f * t,
                rotationY = 0f,
                alpha = 1f - 0.12f * t,
                z = 100f - 10f * t
            )
        }
        if (slot < 2f) {
            val t = slot - 1f
            return DeckPose(
                x = dp(10f).toFloat() + dp(10f).toFloat() * t,
                y = -dp(12f).toFloat() - dp(12f).toFloat() * t,
                scale = 0.98f - 0.02f * t,
                rotationY = 0f,
                alpha = 0.88f - 0.16f * t,
                z = 90f - 10f * t
            )
        }
        val t = (slot - 2f).coerceIn(0f, 1f)
        return DeckPose(
            x = dp(20f).toFloat() - dp(20f).toFloat() * t,
            y = -dp(24f).toFloat() + dp(24f).toFloat() * t,
            scale = 0.96f + 0.04f * t,
            rotationY = 0f,
            alpha = 0.72f + 0.28f * t,
            z = 80f + 20f * t
        )
    }

    private fun renderDeck(progress: Float, animate: Boolean) {
        if (cards.isEmpty()) return
        deckProgress = progress
        val count = cards.size
        val width = cards.last().view.width.takeIf { it > 0 }?.toFloat()
            ?: smartCardSize().first.toFloat()
        val t = abs(progress).coerceAtMost(1f)
        val rightPrevView = if (deckRightPrepared && progress < 0f) deckRightPrev?.view else null

        for (i in cards.indices) {
            val v = cards[i].view
            val rel = (count - 1 - i).toFloat()
            if (rel > 2f) {
                // 隐藏卡也必须归零，否则下次重新入场会带着上一轮的位移/缩放，
                // 表现就是“某张卡比正常牌堆高出来一截”。
                v.translationX = 0f
                v.translationY = 0f
                v.translationZ = 0f
                v.scaleX = 1f
                v.scaleY = 1f
                v.rotationY = 0f
                v.alpha = 0f
                v.visibility = View.INVISIBLE
                v.isClickable = false
                (v.tag as? View)?.visibility = View.VISIBLE
                continue
            }
            v.visibility = View.VISIBLE
            // HTML 的 perspective:1180px，用 dp 折算；原生不再用大角度 rotateY，
            // 否则整张卡会变成梯形，看起来像“高出来一截”。
            v.cameraDistance = dp(1180f).toFloat()
            // 后卡以顶边为缩放锚点，-12/-24dp 的顶边才是真正露出来的层叠；
            // 前卡保持中心缩放，拖动离开时左右对称。
            v.pivotY = if (rel == 0f) v.height / 2f else 0f
            // 前卡按拖动方向平出画外；后两张只顺着同一个方向往中心补位。
            val slot = if (rel == 0f) (if (progress < 0f) t else -t) else rel - t
            var pose = deckPose(slot, width, leavingRight = rel == 0f && progress < 0f)
            if (rightPrevView === v) {
                // 上一张提到最上层后，从屏幕左侧外沿整张滑回前卡位；
                // 不是躲在当前卡下面只露出一条边。
                val rt = abs(progress).coerceIn(0f, 1f)
                pose = DeckPose(
                    x = -width * 1.06f * (1f - rt),
                    y = 0f,
                    scale = 1f,
                    rotationY = 0f,
                    alpha = 1f,
                    z = 120f
                )
            } else if (deckRightPrepared && progress < 0f && rel == 1f) {
                // 旧当前卡留在原位，只轻微让开、压暗，形成“被上一张从左侧压回来”的层次；
                // 不能整张往右抽走，否则看起来是把 B 拿走、两张并排，而不是 A 滑回来。
                val rt = abs(progress).coerceIn(0f, 1f)
                pose = pose.copy(
                    x = width * 0.04f * rt,
                    y = 0f,
                    scale = 1f - 0.02f * rt,
                    alpha = 1f - 0.10f * rt
                )
            }

            if (animate) {
                v.animate()
                    .translationX(pose.x)
                    .translationY(pose.y)
                    .scaleX(pose.scale).scaleY(pose.scale)
                    .rotationY(pose.rotationY)
                    .alpha(pose.alpha)
                    .setInterpolator(deckEase)
                    .setDuration(300).start()
            } else {
                v.translationX = pose.x
                v.translationY = pose.y
                v.scaleX = pose.scale
                v.scaleY = pose.scale
                v.rotationY = pose.rotationY
                v.alpha = pose.alpha
            }
            v.isClickable = rel == 0f && abs(progress) < 0.03f
            (v.tag as? View)?.visibility = if (v.isClickable) View.GONE else View.VISIBLE
        }

        // 层级顺序只在卡片增删/换序时更新；普通拖动帧不再重排。
        if (deckZOrderDirty) {
            deckZOrderDirty = false
            // 按 cards 顺序逐个提到最前，最后一张（前卡）自然在最上层。
            cards.forEach { overlay.bringChildToFront(it.view) }
        }
    }

    private fun restackCards() {
        deckAnimator?.let {
            deckAnimator = null
            it.cancel()
        }
        if (cards.isEmpty()) return
        // 窗口变化后新卡和旧卡可能拿到不同尺寸；先统一回同一个舞台尺寸，
        // 再重排，牌堆顶边才不会一张高一张矮。
        val (w, h) = smartCardSize()
        for (entry in cards) {
            val lp = entry.view.layoutParams
            if (lp.width != w || lp.height != h) {
                lp.width = w
                lp.height = h
                entry.view.layoutParams = lp
                (entry.view as? GlassPanel)?.maxHeightPx = h
                entry.view.requestLayout()
            }
        }
        cancelDeckRight()
        deckProgress = 0f
        renderDeck(0f, animate = true)
    }

    private fun commitDeck(target: Float) {
        val rightWasPrepared = deckRightPrepared
        deckProgress = 0f
        deckRightPrepared = false
        deckRightPrev = null
        if (cards.size >= 2) {
            val top = cards.removeAt(cards.size - 1)
            if (target > 0f) {
                // 左滑翻到下一张：把刚划走的当前前卡压到牌堆最底下，
                // 同时记进返回栈，右滑才能准确找回来。
                deckBackStack.add(top)
                cards.add(0, top)
            } else {
                if (deckBackStack.isNotEmpty()) deckBackStack.removeAt(deckBackStack.lastIndex)
                if (rightWasPrepared) {
                    // prepare 已经把上一张提到最上层；这里保持 [.., 上一张] 的层级，
                    // 只把刚划走的当前卡留在它下面，不再交换尾两张。
                    cards.add(top)
                } else {
                    // 没有 prepare 的兜底：交换尾两张，让上一张成为前卡。
                    val prev = cards.removeAt(cards.size - 1)
                    cards.add(top)
                    cards.add(prev)
                }
            }
        }
        deckZOrderDirty = true
        renderDeck(0f, animate = false)
    }

    private fun settleDeck(target: Float) {
        deckAnimator?.let {
            deckAnimator = null
            it.cancel()
        }
        if (cards.size < 2) {
            cancelDeckRight()
            deckProgress = 0f
            renderDeck(0f, animate = false)
            return
        }
        if (target >= 0f) cancelDeckRight()
        else if (deckBackStack.isEmpty()) {
            cancelDeckRight()
            deckProgress = 0f
            renderDeck(0f, animate = false)
            return
        } else {
            if (!deckRightPrepared) prepareDeckForRight()
            if (!deckRightPrepared) {
                deckProgress = 0f
                renderDeck(0f, animate = false)
                return
            }
        }

        val from = deckProgress
        if (target == 0f && abs(from) < 0.01f) {
            deckProgress = 0f
            renderDeck(0f, animate = false)
            return
        }
        if (target != 0f && abs(target - from) < 0.01f) {
            commitDeck(target)
            return
        }
        val anim = ValueAnimator.ofFloat(from, target)
        anim.duration = maxOf(220L, (320f * abs(target - from)).toLong())
        anim.interpolator = DecelerateInterpolator(3f)
        anim.addUpdateListener {
            deckProgress = it.animatedValue as Float
            renderDeck(deckProgress, animate = false)
        }
        anim.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (deckAnimator !== anim) return
                deckAnimator = null
                if (target == 0f) {
                    cancelDeckRight()
                    deckProgress = 0f
                    renderDeck(0f, animate = false)
                } else {
                    commitDeck(target)
                }
            }
        })
        deckAnimator = anim
        anim.start()
    }

    /** 点空白：所有卡片缩回星芒球，球重新露出来。 */
    private fun collapseAll() {
        if (cards.isEmpty()) return
        // 从点击空白那一刻起就算“整副牌已隐藏”，不等 300ms 动画结束；
        // 否则用户收起后立刻切页，go() 仍会把它强行恢复。
        deckDismissed = true
        morph.cancel()
        deckAnimator?.let {
            deckAnimator = null
            it.cancel()
        }
        deckProgress = 0f
        deckBackStack.clear()
        deckRightPrev = null
        val ball = dock.ballCenterOnScreen()
        cards.forEach { entry ->
            val loc = IntArray(2)
            entry.view.getLocationOnScreen(loc)
            if (loc[0] != 0 || loc[1] != 0) {
                entry.view.pivotX = ball.x - loc[0]
                entry.view.pivotY = ball.y - loc[1]
            }
            entry.view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
            // 所有卡同一时长、同一缓动收向星芒球，不再错峰 delay 造成“散开”。
            entry.view.animate().scaleX(0.10f).scaleY(0.10f).alpha(0f)
                .setDuration(280)
                .setInterpolator(DecelerateInterpolator(2.2f)).start()
        }
        collapsing = true
        val finish = Runnable {
            if (!collapsing) return@Runnable
            cards.forEach { it.view.setLayerType(View.LAYER_TYPE_NONE, null) }
            overlay.visibility = View.GONE
            collapsed = true
            deckDismissed = true
            collapsing = false
            collapseRunnable = null
            // 球在卡片收拢完成后再出现，避免卡片缩到一半时球先亮起来。
            dock.ballHidden = false
            dock.resetBar()
        }
        collapseRunnable?.let { overlay.removeCallbacks(it) }
        collapseRunnable = finish
        overlay.postDelayed(finish, 320)
    }

    /** 再点星芒球：卡片从球里重新展开。 */
    private fun restoreCards() {
        if (cards.isEmpty()) return
        collapseRunnable?.let { overlay.removeCallbacks(it) }
        collapseRunnable = null
        collapsing = false
        collapsed = false
        deckDismissed = false
        deckBackStack.clear()
        deckRightPrev = null
        overlay.visibility = View.VISIBLE
        deckZOrderDirty = true
        dock.ballHidden = true
        val ball = dock.ballCenterOnScreen()
        cards.forEach { entry ->
            val v = entry.view
            v.animate().cancel()
            v.setLayerType(View.LAYER_TYPE_NONE, null)
            val loc = IntArray(2)
            v.getLocationOnScreen(loc)
            v.pivotX = ball.x - loc[0]
            v.pivotY = ball.y - loc[1]
            v.scaleX = 0.12f; v.scaleY = 0.12f; v.alpha = 0f
            v.animate().scaleX(1f).scaleY(1f).alpha(1f)
                // 从球展开时也统一开始，不要一张接一张错峰“散”出来。
                .setDuration(320).start()
        }
        overlay.postDelayed({
            restackCards()
        }, 360)
    }

    private fun closeTop() {
        if (cards.isEmpty()) return
        morph.cancel()
        deckAnimator?.let {
            deckAnimator = null
            it.cancel()
        }
        deckProgress = 0f
        deckLocked = false
        deckBackStack.clear()
        deckRightPrev = null
        val top = cards.removeAt(cards.size - 1)
        deckZOrderDirty = true
        val ball = dock.ballCenterOnScreen()
        val loc = IntArray(2)
        top.view.getLocationOnScreen(loc)
        if (loc[0] != 0 || loc[1] != 0) {
            top.view.pivotX = ball.x - loc[0]
            top.view.pivotY = ball.y - loc[1]
        }
        top.view.setLayerType(View.LAYER_TYPE_HARDWARE, null)
        top.view.animate().scaleX(0.10f).scaleY(0.10f).alpha(0f)
            .setDuration(280)
            .setInterpolator(DecelerateInterpolator(2.2f))
            .withEndAction {
                overlay.removeView(top.view)
                top.view.setLayerType(View.LAYER_TYPE_NONE, null)
                if (cards.isEmpty()) {
                    deckDismissed = true
                    overlay.visibility = View.GONE
                    // 同一套收卡节奏：等前卡贴到球位，再露出星芒球。
                    dock.ballHidden = false
                    dock.resetBar()
                } else {
                    restackCards()
                }
            }.start()
    }

    private fun closeAll() {
        collapseRunnable?.let { overlay.removeCallbacks(it) }
        collapseRunnable = null
        collapsing = false
        morph.cancel()
        deckAnimator?.let {
            deckAnimator = null
            it.cancel()
        }
        deckProgress = 0f
        deckLocked = false
        cards.forEach { overlay.removeView(it.view) }
        cards.clear()
        deckBackStack.clear()
        deckRightPrev = null
        overlay.visibility = View.GONE
        dock.ballHidden = false
        dock.resetBar()
        collapsed = false
        deckDismissed = true
    }

    private fun removeCard(v: View) {
        val i = cards.indexOfFirst { it.view === v }
        if (i >= 0) cards.removeAt(i)
        deckZOrderDirty = true
        deckBackStack.clear()
        deckRightPrev = null
        overlay.removeView(v)
        if (cards.isEmpty()) {
            deckDismissed = true
            overlay.visibility = View.GONE
            dock.ballHidden = false
        } else {
            // 子卡被移除后，父卡从后层回到第一页：必须把它的内容透明度恢复，
            // 否则父卡只剩一块空玻璃，看起来就是“透明空卡片”。
            restackCards()
        }
    }

    // ---------- 小部件 ----------

    private fun ruleGroupCard(key: String, list: List<Rule>): View {
        val enabledCount = list.count { it.enabled }
        val anyPicked = list.any { selected.contains(it.id) }
        // 管理态只改变“点了是选中还是编辑”，不强行收起已经展开的长条。
        val expanded = expandedRuleGroups.contains(key)
        val (header, _) = groupHeader(
            if (enabledCount > 0) skin.accent else skin.faint,
            ruleGroupLabel(list),
            showHint = true
        )
        header.contentDescription = "规则组，${list.size} 条，$enabledCount 条启用" +
            if (managing) "，点击展开" else "，点击展开，长按整组启停"

        val childBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val split = SplitGroupView(
            this,
            skin,
            header,
            childBox,
            expanded
        ) { open ->
            if (open) expandedRuleGroups.add(key) else expandedRuleGroups.remove(key)
        }
        pageGlass.add(split.headerCard)

        list.forEachIndexed { index, r ->
            val child = ruleChildCard(
                r = r,
                managing = managing,
                selectedNow = selected.contains(r.id),
                onEditRule = { openRuleEditor(r) },
                onCollapse = { split.collapse() },
                onSelect = {
                    if (selected.contains(r.id)) selected.remove(r.id) else selected.add(r.id)
                    renderPage(true)
                }
            )
            childBox.addView(child, LinearLayout.LayoutParams(-1, -2).apply {
                if (index != list.lastIndex) bottomMargin = dp(10f)
            })
        }
        split.alpha = if (enabledCount > 0) 1f else 0.56f
        if (managing && anyPicked) split.headerCard.foreground = selectionWash()

        // 组头只负责展开；管理态展开后逐条选择子条，不再用组头整组选中。
        header.setOnClickListener {
            if (!split.isAnimating) split.expand()
        }
        header.setOnLongClickListener {
            if (!managing && !split.isAnimating) {
                header.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                toggleRuleGroup(list)
            }
            true
        }
        return split
    }

    /**
     * 规则子条固定三段：左侧状态点、中间规则描述、右侧动作。
     * 普通态右侧是「触发」，点一次直接拉起目标；条身点击收起整组，
     * 左滑进入编辑，长按只切换该条启用。管理态点整条只切换选中。
     */
    private fun ruleChildCard(
        r: Rule,
        managing: Boolean,
        selectedNow: Boolean,
        onEditRule: () -> Unit,
        onCollapse: () -> Unit,
        onSelect: () -> Unit
    ): View {
        val sourceLabel = r.sourceLabel.ifBlank { r.sourceValue }
        val targetLabel = r.targetLabel.ifBlank { r.targetValue }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72f)
            setPadding(dp(18f), dp(10f), dp(16f), dp(10f))
        }
        row.addView(dot(if (r.enabled) skin.accent else skin.faint),
            LinearLayout.LayoutParams(dp(9f), dp(9f)).apply { rightMargin = dp(12f) })

        val textCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(TextView(this).apply {
            text = sourceLabel
            setTextSize(15f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        textCol.addView(TextView(this).apply {
            text = "→ $targetLabel"
            setTextSize(12.5f)
            setTextColor(skin.soft)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2f), 0, 0)
        })
        row.addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))

        val action = TextView(this).apply {
            text = if (managing) (if (selectedNow) "已选" else "选择") else "触发"
            setTextSize(11.5f)
            setTextColor(
                if (selectedNow) skin.accent
                else if (managing) skin.soft
                else if (r.enabled) skin.accent else skin.faint
            )
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10f), dp(6f), dp(2f), dp(6f))
            isClickable = true
            isFocusable = true
            contentDescription = if (managing) text else if (r.enabled) "触发这条规则" else "规则已禁用"
        }
        row.addView(action, LinearLayout.LayoutParams(-2, -2).apply {
            leftMargin = dp(8f)
        })

        val card = GlassPanel(this, 24f, 2f).apply {
            skin = this@HomeActivity.skin
            addView(row, FrameLayout.LayoutParams(-1, -1))
            minimumHeight = dp(72f)
            alpha = if (r.enabled) 1f else 0.56f
            if (selectedNow) foreground = selectionWash()
            isClickable = managing
            isFocusable = managing
            contentDescription = ruleLine(r).toString() + "，" + when {
                managing && selectedNow -> "已选中，点击取消选择"
                managing -> "未选中，点击选择"
                r.enabled -> "点击条身收起，左滑编辑，右侧触发，长按禁用"
                else -> "点击条身收起，左滑编辑，长按启用"
            }
        }
        pageGlass.add(card)

        // 普通态由 SwipeEditRow 统一接管条身点击 / 长按 / 左滑编辑；
        // 管理态不套手势壳，点条身只切换选中。右侧按钮普通态只负责触发。
        action.setOnClickListener {
            if (managing) {
                onSelect()
            } else if (r.enabled) {
                triggerRule(r)
            } else {
                Toast.makeText(this@HomeActivity, "规则已禁用，先长按启用", Toast.LENGTH_SHORT).show()
            }
        }
        if (managing) {
            card.setOnClickListener { onSelect() }
            card.setOnLongClickListener {
                onSelect()
                true
            }
            return card
        }
        return SwipeEditRow(this).apply {
            contentDescription = ruleLine(r).toString() +
                "，点击收起，左滑编辑，右侧触发，" +
                if (r.enabled) "长按禁用" else "长按启用"
            onTap = onCollapse
            onLongPress = { toggleRuleEnabled(r) }
            onEdit = onEditRule
            bind(card)
        }
    }

    private fun groupHeader(
        dotColor: Int,
        title: String,
        showHint: Boolean
    ): Pair<LinearLayout, TextView> {
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(70f)
            setPadding(dp(18f), dp(14f), dp(16f), dp(14f))
            isClickable = true
            isFocusable = true
        }
        header.addView(dot(dotColor), LinearLayout.LayoutParams(dp(8f), dp(8f)).apply {
            rightMargin = dp(12f)
        })
        header.addView(TextView(this).apply {
            text = title
            setTextSize(16f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))

        val hint = TextView(this).apply {
            text = "展开"
            setTextSize(11.5f)
            setTextColor(skin.accent)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10f), 0, 0, 0)
            isClickable = false
            isFocusable = false
        }
        if (showHint) header.addView(hint, LinearLayout.LayoutParams(-2, -2))
        return header to hint
    }

    /**
     * 组条展开/收起只改这一条的高度，不整页重建，点击和长按的手感才一致。
     * 展开态由页面字段记住，子项启停后 renderPage 不会把组条收回。
     */
    private fun applyGroupOpen(
        childBox: LinearLayout,
        hint: TextView?,
        open: Boolean,
        animate: Boolean
    ) {
        hint?.text = if (open) "收起" else "展开"
        (childBox.tag as? ValueAnimator)?.cancel()
        childBox.tag = null

        if (!animate) {
            childBox.visibility = if (open) View.VISIBLE else View.GONE
            childBox.layoutParams = childBox.layoutParams.apply {
                height = if (open) ViewGroup.LayoutParams.WRAP_CONTENT else 0
            }
            childBox.alpha = 1f
            childBox.translationY = 0f
            return
        }

        val w = childBox.width.takeIf { it > 0 }
            ?: childBox.measuredWidth.takeIf { it > 0 }
            ?: (childBox.parent as? View)?.width
            ?: dp(300f)
        childBox.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
        )
        val full = childBox.measuredHeight
        val from = if (open) 0 else childBox.height.takeIf { it > 0 } ?: full
        val to = if (open) full else 0
        childBox.visibility = View.VISIBLE
        childBox.layoutParams = childBox.layoutParams.apply { height = from }
        childBox.alpha = if (open) 0.72f else 1f
        childBox.translationY = if (open) -dp(4f).toFloat() else 0f
        childBox.requestLayout()

        val anim = ValueAnimator.ofInt(from, to).apply {
            duration = 260
            interpolator = PathInterpolator(0.2f, 0.9f, 0.1f, 1f)
            addUpdateListener { va ->
                childBox.layoutParams = childBox.layoutParams.apply {
                    height = va.animatedValue as Int
                }
                childBox.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (childBox.tag === animation) {
                        if (open) {
                            childBox.layoutParams = childBox.layoutParams.apply {
                                height = ViewGroup.LayoutParams.WRAP_CONTENT
                            }
                        } else {
                            childBox.visibility = View.GONE
                            childBox.layoutParams = childBox.layoutParams.apply { height = 0 }
                        }
                        childBox.alpha = 1f
                        childBox.translationY = 0f
                        childBox.tag = null
                    }
                }
            })
        }
        childBox.tag = anim
        anim.start()
    }

    private fun appIconView(pkg: String, label: String): View {
        val drawable = runCatching { packageManager.getApplicationIcon(pkg) }.getOrNull()
        if (drawable != null) {
            return ImageView(this).apply {
                setImageDrawable(drawable)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        }
        return TextView(this).apply {
            text = label.take(1).ifBlank { "?" }
            setTextSize(9f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = softBg()
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    private fun ruleLine(r: Rule): CharSequence {
        val b = SpannableStringBuilder()
        fun part(text: String, color: Int, scale: Float, bold: Boolean = false) {
            if (text.isEmpty()) return
            val start = b.length
            b.append(text)
            b.setSpan(ForegroundColorSpan(color), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            b.setSpan(RelativeSizeSpan(scale), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (bold) b.setSpan(StyleSpan(Typeface.BOLD), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        // 类型放大加粗，具体应用名缩小；整条只占一行。
        part(kindLabel(r.sourceKind), skin.ink, 1f, true)
        part(" ", skin.faint, 0.72f)
        part(r.sourceLabel.orElse(r.sourceValue), skin.soft, 0.76f)
        part("  →  ", skin.faint, 0.8f)
        part(kindLabel(r.targetKind), skin.ink, 1f, true)
        part(" ", skin.faint, 0.72f)
        part(r.targetLabel.orElse(r.targetValue), skin.soft, 0.76f)
        return b
    }

    /** 规则卡上的手动触发：不等来源前台和标记，直接试一次目标。 */
    private fun triggerRule(r: Rule) {
        if (r.targetValue.isEmpty()) return

        // 去重：同一目标（类型 + 值）在 1s 窗口内只拉起一次，重复点击直接忽略，
        // 避免连点 5 次开出多个实例 / 多个标签页。
        val key = "${r.targetKind}|${r.targetValue}"
        if (!triggerThrottle.allow(key)) {
            Log.add("Manual trigger ignored (dedupe): $key")
            Toast.makeText(this, "刚触发过，等一下再点", Toast.LENGTH_SHORT).show()
            return
        }

        Log.add("Manual trigger: ${r.sourceValue} -> ${r.targetValue}")
        fun notifyOutcome(outcome: Actions.LaunchOutcome) {
            Log.add("Manual launch ${outcome.name}: ${r.targetValue}")
            val previewOnly = !BuildConfig.PREVIEW &&
                (r.targetKind == "cmd" || r.targetKind == "broadcast" || r.targetKind == "wxmp")
            val message = when {
                outcome == Actions.LaunchOutcome.OK -> "已触发一次"
                previewOnly && outcome == Actions.LaunchOutcome.SKIPPED -> "该目标类型仅在预览版提供"
                // 库里没有这条快捷方式：引导去临时桌面读一次，而不是报「打不开」。
                outcome == Actions.LaunchOutcome.NOT_FOUND && r.targetKind == "shortcut" ->
                    "这条快捷方式还没读到，先去诊断页的临时桌面读一次"
                outcome == Actions.LaunchOutcome.NOT_FOUND -> "目标应用没装或已失效"
                outcome == Actions.LaunchOutcome.SKIPPED -> "这条快捷方式已禁用，先到识别页启用"
                r.targetKind == "cmd" -> "Shell 失败：需要 Root 或命令有误，详情见日志"
                else -> "触发失败，目标打不开"
            }
            Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
        }
        if (r.targetKind == "cmd" || r.targetKind == "broadcast") {
            // 命令目标可能等待 su 最长 1.5s：不要占主线程。
            Thread({
                val outcome = Actions.launchOutcome(applicationContext, r.targetKind, r.targetValue)
                runOnUiThread {
                    if (!isFinishing && !isDestroyed) notifyOutcome(outcome)
                }
            }, "manual-cmd").start()
        } else {
            notifyOutcome(Actions.launchOutcome(this, r.targetKind, r.targetValue))
        }
    }

    private fun toggleRuleEnabled(r: Rule) {
        r.enabled = !r.enabled
        Store.saveRules(this, rules)
        Log.add((if (r.enabled) "Rule enabled: " else "Rule disabled: ") + r.sourceValue)
        Toast.makeText(
            this,
            if (r.enabled) "规则已启用" else "规则已禁用",
            Toast.LENGTH_SHORT
        ).show()
        renderPage(true)
    }

    /** 长按来源组条：这一组规则整组启用 / 禁用，混合状态先全部启用。 */
    private fun toggleRuleGroup(list: List<Rule>) {
        val target = list.any { !it.enabled }
        list.forEach { it.enabled = target }
        Store.saveRules(this, rules)
        Log.add((if (target) "Rule group enabled: " else "Rule group disabled: ") +
            (list.firstOrNull()?.sourceValue ?: ""))
        Toast.makeText(
            this,
            if (target) "这一组规则已启用" else "这一组规则已禁用",
            Toast.LENGTH_SHORT
        ).show()
        renderPage(true)
    }

    private fun identifyAppCard(
        pkg: String,
        list: List<Mark>,
        shortcutList: List<SavedShortcut>,
        activityList: List<ActivityPage>
    ): View {
        val anyPicked = list.any { selected.contains(it.id) } ||
            shortcutList.any { selected.contains(shortcutSelectionKey(it)) }
        val enabledCount = list.count { it.enabled } + shortcutList.count { it.enabled }
        val label = list.firstOrNull()?.appLabel?.takeIf { it.isNotBlank() }
            ?: shortcutList.firstOrNull()?.appLabel?.takeIf { it.isNotBlank() }
            ?: appLabelForPackage(pkg)
        // 管理态保留用户已经展开的组，不把长条收回去。
        val expanded = expandedMarkGroups.contains(pkg)
        // 收起态显示应用名 + 分类型数量，口径见 identifyGroupTitle。
        val title = identifyGroupTitle(label, list.size, shortcutList.size, activityList.size)
        // 活动页没有启用开关，只有活动页的组也要用正常亮度显示。
        val visuallyActive = enabledCount > 0 || activityList.isNotEmpty()
        val (header, _) = groupHeader(
            if (visuallyActive) skin.accent else skin.faint,
            title,
            showHint = true
        )
        val longHint = if (list.isNotEmpty() || shortcutList.isNotEmpty())
            "，点击展开，长按整组启停" else "，点击展开"
        header.contentDescription = "识别组，$label（$pkg），${list.size} 个文字标记，${shortcutList.size} 个快捷方式，${activityList.size} 个活动页，$enabledCount 个启用" +
            if (managing) "，点击展开" else longHint

        val childBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val split = SplitGroupView(
            this,
            skin,
            header,
            childBox,
            expanded
        ) { open ->
            if (open) expandedMarkGroups.add(pkg) else expandedMarkGroups.remove(pkg)
        }
        pageGlass.add(split.headerCard)

        var childCount = 0
        val totalChildren = list.size + shortcutList.size + activityList.size
        fun addChild(child: View) {
            childBox.addView(child, LinearLayout.LayoutParams(-1, -2).apply {
                if (childCount != totalChildren - 1) bottomMargin = dp(10f)
            })
            childCount++
        }

        fun addSection(text: String) {
            val section = groupLabel(text)
            childBox.addView(section, LinearLayout.LayoutParams(-1, -2).apply {
                if (childBox.childCount > 1) topMargin = dp(10f)
            })
        }

        if (list.isNotEmpty()) {
            addSection("标记 · ${list.size}")
            list.forEach { m ->
                addChild(markChildCard(
                    m = m,
                    managing = managing,
                    selectedNow = selected.contains(m.id),
                    onCollapse = { split.collapse() },
                    onSelect = {
                        if (selected.contains(m.id)) selected.remove(m.id) else selected.add(m.id)
                        renderPage(true)
                    }
                ))
            }
        }
        if (shortcutList.isNotEmpty()) {
            addSection("快捷方式 · ${shortcutList.size}")
            shortcutList.forEach { s ->
                addChild(shortcutChildCard(
                    entry = s,
                    managing = managing,
                    selectedNow = selected.contains(shortcutSelectionKey(s)),
                    onOpen = { openShortcut(s) },
                    onCollapse = { split.collapse() },
                    onSelect = {
                        val key = shortcutSelectionKey(s)
                        if (selected.contains(key)) selected.remove(key) else selected.add(key)
                        renderPage(true)
                    }
                ))
            }
        }
        // 失效条目在组内给一条清理入口：卸载应用后不用逐条长按删除。
        val staleCount = shortcutList.count { it.stale }
        if (staleCount > 0) {
            childBox.addView(TextView(this).apply {
                text = "清理失效 · $staleCount"
                setTextSize(12f)
                setTextColor(skin.accent)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(10f), dp(10f), dp(10f), dp(10f))
                isClickable = true
                setOnClickListener {
                    val removed = ShortcutStore(this@HomeActivity).removeStale()
                    shortcuts = ShortcutStore(this@HomeActivity).load()
                    Log.add("Stale shortcuts removed: $removed")
                    Toast.makeText(this@HomeActivity, "已清理 $removed 条失效快捷方式", Toast.LENGTH_SHORT).show()
                    renderPage(true)
                }
            }, LinearLayout.LayoutParams(-1, -2).apply {
                if (activityList.isNotEmpty()) bottomMargin = dp(10f)
            })
        }
        if (activityList.isNotEmpty()) {
            addSection("活动页 · ${activityList.size}")
            activityList.forEach { page ->
                addChild(activityChildCard(page, managing) { split.collapse() })
            }
        }
        split.alpha = if (visuallyActive) 1f else 0.56f
        if (managing && anyPicked) split.headerCard.foreground = selectionWash()

        // 组头只展开；展开后逐条选择子条。
        header.setOnClickListener {
            if (!split.isAnimating) split.expand()
        }
        header.setOnLongClickListener {
            if (!managing && !split.isAnimating && (list.isNotEmpty() || shortcutList.isNotEmpty())) {
                header.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                toggleIdentifyGroup(list, shortcutList)
            }
            true
        }
        return split
    }

    /**
     * 标记子条：左点、中标记文本、右侧状态；管理态右侧「选择 / 已选」。
     * 普通态只读展示，点条身收起整组，长按启停；不再提供编辑卡入口。
     */
    private fun markChildCard(
        m: Mark,
        managing: Boolean,
        selectedNow: Boolean,
        onCollapse: () -> Unit,
        onSelect: () -> Unit
    ): View {
        val markText = m.text.orElse(m.note).ifBlank { "标记" }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72f)
            setPadding(dp(18f), dp(10f), dp(16f), dp(10f))
        }
        row.addView(dot(if (m.enabled) skin.accent else skin.faint),
            LinearLayout.LayoutParams(dp(9f), dp(9f)).apply { rightMargin = dp(12f) })
        row.addView(TextView(this).apply {
            text = markText
            setTextSize(15f)
            setTextColor(if (m.enabled) skin.ink else skin.soft)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, -2, 1f))

        if (managing) {
            val action = TextView(this).apply {
                text = if (selectedNow) "已选" else "选择"
                setTextSize(11.5f)
                setTextColor(if (selectedNow) skin.accent else skin.soft)
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setPadding(dp(10f), dp(6f), dp(2f), dp(6f))
                isClickable = true
                isFocusable = true
                contentDescription = text
            }
            row.addView(action, LinearLayout.LayoutParams(-2, -2).apply {
                leftMargin = dp(8f)
            })
            action.setOnClickListener { onSelect() }
        } else {
            row.addView(TextView(this).apply {
                text = if (m.enabled) "已启用" else "已禁用"
                setTextSize(10.5f)
                setTextColor(if (m.enabled) skin.accent else skin.faint)
                setPadding(dp(8f), 0, 0, 0)
            })
        }

        val card = GlassPanel(this, 24f, 2f).apply {
            skin = this@HomeActivity.skin
            addView(row, FrameLayout.LayoutParams(-1, -1))
            minimumHeight = dp(72f)
            alpha = if (m.enabled) 1f else 0.56f
            if (selectedNow) foreground = selectionWash()
            isClickable = true
            isFocusable = true
            contentDescription = "$markText，" + when {
                managing && selectedNow -> "已选中，点击取消选择"
                managing -> "未选中，点击选择"
                m.enabled -> "已启用，点击收起，长按禁用"
                else -> "已禁用，点击收起，长按启用"
            }
        }
        pageGlass.add(card)

        // 普通态条身只收起；管理态点条身切换选中；普通态长按启停。
        card.setOnClickListener { if (managing) onSelect() else onCollapse() }
        card.setOnLongClickListener {
            if (managing) {
                onSelect()
            } else {
                card.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                toggleMark(m)
            }
            true
        }
        return card
    }

    private fun shortcutSelectionKey(entry: SavedShortcut): String = "sc:" + entry.key

    /**
     * 识别页里的快捷方式子条：点条身直接打开一次，右侧“启动”；管理态只做选择。
     */
    private fun shortcutChildCard(
        entry: SavedShortcut,
        managing: Boolean,
        selectedNow: Boolean,
        onOpen: () -> Unit,
        onCollapse: () -> Unit,
        onSelect: () -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(72f)
            setPadding(dp(18f), dp(10f), dp(16f), dp(10f))
        }
        row.addView(dot(if (entry.enabled && !entry.stale) skin.accent else skin.faint),
            LinearLayout.LayoutParams(dp(9f), dp(9f)).apply { rightMargin = dp(12f) })
        val textBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textBox.addView(TextView(this).apply {
            text = entry.label.ifBlank { "快捷方式" } + if (entry.stale) "（已失效）" else ""
            setTextSize(15f)
            setTextColor(if (entry.enabled && !entry.stale) skin.ink else skin.soft)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        textBox.addView(TextView(this).apply {
            text = entry.sourceLabel + " · " + entry.packageName
            setTextSize(10.5f)
            setTextColor(skin.soft)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2f), 0, 0)
        })
        row.addView(textBox, LinearLayout.LayoutParams(0, -2, 1f))

        val action = TextView(this).apply {
            text = if (managing) (if (selectedNow) "已选" else "选择") else "启动"
            setTextSize(11.5f)
            setTextColor(if (selectedNow) skin.accent else if (managing) skin.soft else skin.accent)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10f), dp(6f), dp(2f), dp(6f))
            isClickable = true
            isFocusable = true
            contentDescription = text
        }
        row.addView(action, LinearLayout.LayoutParams(-2, -2).apply {
            leftMargin = dp(8f)
        })

        val card = GlassPanel(this, 24f, 2f).apply {
            skin = this@HomeActivity.skin
            addView(row, FrameLayout.LayoutParams(-1, -1))
            minimumHeight = dp(72f)
            alpha = if (entry.enabled) 1f else 0.56f
            if (selectedNow) foreground = selectionWash()
            isClickable = true
            isFocusable = true
            contentDescription = entry.label + "，" + when {
                managing && selectedNow -> "已选中，点击取消选择"
                managing -> "未选中，点击选择"
                else -> "快捷方式，点击打开，长按启用或禁用"
            }
        }
        pageGlass.add(card)

        card.setOnClickListener { if (managing) onSelect() else onCollapse() }
        action.setOnClickListener { if (managing) onSelect() else onOpen() }
        card.setOnLongClickListener {
            if (managing) {
                onSelect()
            } else {
                card.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                toggleShortcut(entry)
            }
            true
        }
        return card
    }

    /**
     * 识别页里的活动页子条：只展示记录，不参与启用 / 选择 / 删除。
     * 点条身和标记 / 快捷方式一样收起整组，右侧固定「活动」标签。
     */
    private fun activityChildCard(
        page: ActivityPage,
        managing: Boolean,
        onCollapse: () -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64f)
            setPadding(dp(18f), dp(9f), dp(16f), dp(9f))
        }
        row.addView(dot(skin.accent),
            LinearLayout.LayoutParams(dp(9f), dp(9f)).apply { rightMargin = dp(12f) })
        val textBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        textBox.addView(TextView(this).apply {
            text = page.simpleName()
            setTextSize(15f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        textBox.addView(TextView(this).apply {
            text = page.value
            setTextSize(10.5f)
            setTextColor(skin.soft)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2f), 0, 0)
        })
        row.addView(textBox, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = "活动"
            setTextSize(11.5f)
            setTextColor(skin.accent)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(10f), dp(6f), dp(2f), dp(6f))
            isClickable = false
            isFocusable = false
            contentDescription = "活动页标签"
        }, LinearLayout.LayoutParams(-2, -2).apply {
            leftMargin = dp(8f)
        })

        val card = GlassPanel(this, 24f, 2f).apply {
            skin = this@HomeActivity.skin
            addView(row, FrameLayout.LayoutParams(-1, -1))
            minimumHeight = dp(64f)
            isClickable = true
            isFocusable = true
            contentDescription = "活动页，${page.value}" +
                if (managing) "，管理态不参与选择" else "，点击收起"
        }
        pageGlass.add(card)
        card.setOnClickListener { onCollapse() }
        return card
    }

    private fun openShortcut(entry: SavedShortcut) {
        if (!entry.enabled) {
            Toast.makeText(this, "先启用这个快捷方式", Toast.LENGTH_SHORT).show()
            return
        }
        val ok = ShortcutAccess.launch(this, entry)
        Toast.makeText(
            this,
            if (ok) "已打开 ${entry.label}" else "这个快捷方式现在打不开",
            Toast.LENGTH_SHORT
        ).show()
        if (!ok) Log.add("Shortcut open failed: ${entry.key}")
    }

    private fun toggleShortcut(entry: SavedShortcut) {
        val store = ShortcutStore(this)
        val list = store.load()
        val i = list.indexOfFirst { it.key == entry.key }
        if (i < 0) return
        val next = !list[i].enabled
        list[i] = list[i].copy(enabled = next)
        store.save(list)
        shortcuts = list
        Log.add((if (next) "Shortcut enabled: " else "Shortcut disabled: ") + entry.key)
        Toast.makeText(
            this,
            if (next) "快捷方式已启用" else "快捷方式已禁用",
            Toast.LENGTH_SHORT
        ).show()
        renderPage(true)
    }

    private fun toggleIdentifyGroup(list: List<Mark>, shortcutList: List<SavedShortcut>) {
        // 只有活动页的组没有启用开关，长按不做任何事。
        if (list.isEmpty() && shortcutList.isEmpty()) return
        val target = list.any { !it.enabled } || shortcutList.any { !it.enabled }
        list.forEach { it.enabled = target }
        Store.saveMarks(this, marks)
        val store = ShortcutStore(this)
        val updated = store.load().map { s ->
            if (shortcutList.any { it.key == s.key }) s.copy(enabled = target) else s
        }.toMutableList()
        store.save(updated)
        shortcuts = updated
        Log.add((if (target) "Identify group enabled: " else "Identify group disabled: ") +
            (list.firstOrNull()?.pkg ?: shortcutList.firstOrNull()?.packageName.orEmpty()))
        Toast.makeText(
            this,
            if (target) "这一组识别已启用" else "这一组识别已禁用",
            Toast.LENGTH_SHORT
        ).show()
        renderPage(true)
    }

    private fun toggleMark(m: Mark) {
        m.enabled = !m.enabled
        Store.saveMarks(this, marks)
        Log.add((if (m.enabled) "Mark enabled: " else "Mark disabled: ") + m.id)
        Toast.makeText(
            this,
            if (m.enabled) "标记已启用" else "标记已禁用",
            Toast.LENGTH_SHORT
        ).show()
        renderPage(true)
    }

    /** 只给清空日志这类真正的破坏性动作使用；长按规则 / 标记不再弹这个。 */
    private fun confirmCard(title: String, desc: String, action: String, onOk: () -> Unit) {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22f), dp(18f), dp(22f), dp(20f))
        }
        body.addView(cardHeader(title, desc, close = { closeTop() }))
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(20f), 0, 0)
        }
        row.addView(GhostButton(this).apply {
            skin = this@HomeActivity.skin
            text = "取消"
            setOnClickListener { closeTop() }
        })
        row.addView(AccentButton(this).apply {
            skin = this@HomeActivity.skin
            text = action
            setOnClickListener { onOk() }
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10f) })
        body.addView(row)
        pushCard(body)
    }

    // ---------- 动作 ----------

    private fun ballTapped() {
        // 主动点球才解除“整副牌已隐藏”的静止状态。
        deckDismissed = false
        // 隐藏期间可能已经切页；恢复前先把每张卡的玻璃底换成当前页面。
        dock.backdrop = captureBackdrop()
        refreshCardBackdrops()
        if (managing) {
            managing = false
            selected.clear()
            dock.setManageAnimated(false, notify = false)
            dock.index = page
            renderPage(false)
        }
        // 旧牌堆被收起时，先恢复，再把当前页主卡置顶；不能恢复完就直接 return。
        if (overlay.visibility != View.VISIBLE && cards.isNotEmpty()) {
            restoreCards()
        }
        ensurePageCard(page, bringToTop = true)
    }

    /**
     * 三页唯一的“本页主卡”入口：
     * 已有本页主卡就置顶，没有才创建。球短按、切页、恢复牌堆都走这里。
     */
    private fun ensurePageCard(page: Int, bringToTop: Boolean) {
        if (collapsing) restoreCards()
        val existing = cards.lastOrNull { it.page == page && it.primary }
        if (existing != null) {
            if (bringToTop && cards.lastOrNull() !== existing) {
                deckBackStack.clear()
                deckRightPrev = null
                cards.remove(existing)
                cards.add(existing)
                deckZOrderDirty = true
                restackCards()
            }
            return
        }
        if (overlay.visibility != View.VISIBLE && cards.isNotEmpty()) restoreCards()
        when (page) {
            0 -> openRuleEditor(null)
            1 -> openIdentifyAddCard()
            else -> diagSettingsCard()
        }
    }

    /** 自绘小开关，配色跟玻璃一套，也不受厂商主题影响。 */
    private fun themedSwitch(checked: Boolean, onChange: (Boolean) -> Unit): Toggle = Toggle(this).apply {
        skin = this@HomeActivity.skin
        setChecked(checked)
        this.onChange = onChange
    }

    /**
     * 设置卡里的开关长条：和权限卡同一套结构——左侧状态点、中间名称、
     * 右侧“已开启 / 未开启”。整条点击或长按都能切换，不再画独立开关；
     * 状态点和右侧文字实时更新，不用等整卡重建。
     */
    private fun toggleSettingRow(
        title: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit
    ): View {
        var on = checked
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), 0, dp(16f), 0)
            isClickable = true
            isFocusable = true
            layoutParams = settingsRowParams()
        }
        val statusDot = dot(if (checked) skin.accent else skin.faint)
        row.addView(statusDot, LinearLayout.LayoutParams(dp(8f), dp(8f)).apply { rightMargin = dp(12f) })
        row.addView(TextView(this).apply {
            text = title
            setTextSize(14.5f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, -2, 1f))

        val status = TextView(this).apply {
            setTextSize(10.5f)
            gravity = Gravity.END
        }
        row.addView(status, LinearLayout.LayoutParams(-2, -2))

        fun applyState() {
            statusDot.background = ovalBackground(if (on) skin.accent else skin.faint)
            status.text = if (on) "已开启" else "未开启"
            status.setTextColor(if (on) skin.accent else skin.faint)
            row.contentDescription = "$title，${if (on) "已开启" else "未开启"}"
        }

        fun toggle() {
            on = !on
            applyState()
            onChange(on)
        }

        row.setOnClickListener { toggle() }
        row.setOnLongClickListener {
            row.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            toggle()
            true
        }
        applyState()
        return row
    }

    private fun themeChip(label: String, mode: String): TextView {
        val selected = Store.themeMode(this) == mode
        return TextView(this).apply {
            text = label
            setTextSize(11.5f)
            gravity = Gravity.CENTER
            typeface = if (selected) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setTextColor(if (selected) skin.accent else skin.soft)
            background = GradientDrawable().apply {
                cornerRadius = dp(13f).toFloat()
                setColor(if (selected) {
                    if (skin.night) 0x24FFFFFF else 0x14000000
                } else if (skin.night) 0x0DFFFFFF else 0x0AF4F4F6.toInt())
            }
            setPadding(dp(12f), 0, dp(12f), 0)
            layoutParams = LinearLayout.LayoutParams(-2, dp(32f)).apply { leftMargin = dp(6f) }
            setOnClickListener {
                if (Store.themeMode(this@HomeActivity) == mode) return@setOnClickListener
                Store.setThemeMode(this@HomeActivity, mode)
                Log.add("Theme: $mode")
                recreate()
            }
        }
    }


    // ---------- 小部件 ----------

    private fun cardHeader(title: String, subtitle: String?, close: () -> Unit): View {
        val wrap = FrameLayout(this)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, dp(40f), 0)
        }
        row.addView(dot(skin.accent), LinearLayout.LayoutParams(dp(9f), dp(9f)).apply { rightMargin = dp(10f) })
        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(TextView(this).apply {
            text = title
            setTextSize(17f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (!subtitle.isNullOrEmpty()) titles.addView(TextView(this).apply {
            text = subtitle
            setTextSize(11.5f)
            setTextColor(skin.soft)
            setPadding(0, dp(3f), 0, 0)
            maxLines = 2
        })
        row.addView(titles, LinearLayout.LayoutParams(0, -2, 1f))
        wrap.addView(row, FrameLayout.LayoutParams(-1, -2))
        wrap.addView(
            GlassCloseButton(this, skin, close),
            FrameLayout.LayoutParams(dp(30f), dp(30f), Gravity.TOP or Gravity.END)
        )
        return wrap
    }

    private fun sectionLabel(text: String): View = TextView(this).apply {
        this.text = text
        setTextSize(11.5f)
        setTextColor(skin.soft)
        letterSpacing = 0.12f
        setPadding(0, dp(13f), 0, dp(5f))
    }

    private fun dot(color: Int): View = View(this).apply {
        background = ovalBackground(color)
    }

    private fun ovalBackground(color: Int): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
    }

    private fun roundedBg(radius: Float, color: Int): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
    }

    private fun softBg(): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(23f).toFloat()
        setColor(if (skin.night) 0x0FFFFFFF else 0xFFF4F4F6.toInt())
    }

    /** 统一按钮底：透明液态玻璃，只有轻微折射填充，不做绿色描边。 */
    private fun liquidButtonBg(emphasized: Boolean = false): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(16f).toFloat()
        setColor(
            if (skin.night) {
                if (emphasized) 0x24FFFFFF else 0x16FFFFFF
            } else {
                if (emphasized) 0x16000000 else 0x0C000000
            }
        )
    }

    /** 设置卡里的一行操作；不另做设置页，也不引第三方浏览器组件。 */
    private fun settingsActionRow(
        title: String,
        detail: String?,
        action: String,
        topMargin: Float = 0f,
        onTap: () -> Unit
    ): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), 0, dp(16f), 0)
            background = rowBg()
            isClickable = true
            isFocusable = true
            contentDescription = "$title，$action"
            layoutParams = settingsRowParams(top = topMargin)
            setOnClickListener { onTap() }
        }
        row.addView(dot(skin.accent), LinearLayout.LayoutParams(dp(8f), dp(8f)).apply {
            rightMargin = dp(12f)
        })
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        labels.addView(TextView(this).apply {
            text = title
            setTextSize(14.5f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
        })
        if (!detail.isNullOrBlank()) {
            labels.addView(TextView(this).apply {
                text = detail
                setTextSize(10.5f)
                setTextColor(skin.faint)
                setPadding(0, dp(4f), 0, 0)
            })
        }
        row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        row.addView(TextView(this).apply {
            text = action
            setTextSize(11.5f)
            setTextColor(skin.accent)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12f), dp(4f), 0, dp(4f))
        })
        return row
    }

    /** 清应用 cacheDir + WebView 磁盘缓存；不碰 filesDir/updates 和用户数据。 */
    private fun clearAppCache() {
        runCatching {
            WebView(this).apply {
                clearCache(true)
                destroy()
            }
        }
        Thread {
            listOfNotNull(cacheDir, externalCacheDir).forEach { dir ->
                dir.listFiles()?.forEach { it.deleteRecursively() }
            }
            runOnUiThread {
                Log.add("Clear app and WebView cache")
                Toast.makeText(this, "缓存已清除", Toast.LENGTH_SHORT).show()
            }
        }.start()
    }

    /**
     * 预览专属配置桥：正式版不编译 ConfigTransfer / ConfigTransferFacade，
     * 这里只通过类名反射调用，未命中时安全失败。
     */
    private object PreviewConfigBridge {
        private const val FACADE = "com.appreplacer.app.ConfigTransferFacade"
        const val MIME = "application/json"

        fun exportText(ctx: Context): String? = runCatching {
            val cls = Class.forName(FACADE)
            cls.getMethod("exportText", Context::class.java).invoke(null, ctx) as? String
        }.getOrNull()

        fun defaultFileName(): String = runCatching {
            val cls = Class.forName(FACADE)
            cls.getMethod("defaultFileName").invoke(null) as? String
        }.getOrNull()?.takeIf { it.isNotBlank() } ?: "appreplacer-config.json"

        fun importText(ctx: Context, text: String): String? {
            val cls = Class.forName(FACADE)
            return cls.getMethod("importText", Context::class.java, String::class.java)
                .invoke(null, ctx, text) as? String
        }
    }

    /** 导出当前规则、标记、快捷方式、活动页与偏好在 SAF 文档选择器里另存为 JSON。 */
    private fun exportConfig() {
        if (!BuildConfig.PREVIEW) return
        val app = applicationContext
        Thread {
            val text = PreviewConfigBridge.exportText(app)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (text == null) {
                    pendingExportText = null
                    Toast.makeText(this, "读取配置失败，请重试", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                pendingExportText = text
                runCatching {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = PreviewConfigBridge.MIME
                        putExtra(Intent.EXTRA_TITLE, PreviewConfigBridge.defaultFileName())
                    }
                    startActivityForResult(intent, EXPORT_CONFIG_REQUEST)
                }.onFailure {
                    pendingExportText = null
                    Toast.makeText(this, "打不开文档选择器", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    /** 从 SAF 选择一个配置 JSON；先完整解析校验，通过后才覆盖存储。 */
    private fun importConfig() {
        if (!BuildConfig.PREVIEW) return
        runCatching {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = PreviewConfigBridge.MIME
            }
            startActivityForResult(intent, IMPORT_CONFIG_REQUEST)
        }.onFailure {
            Toast.makeText(this, "打不开文档选择器", Toast.LENGTH_SHORT).show()
        }
    }

    private fun handleExportConfig(uri: Uri) {
        val text = pendingExportText
        pendingExportText = null
        if (text == null) return
        val app = applicationContext
        Thread {
            val ok = runCatching {
                app.contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(text.toByteArray(Charsets.UTF_8))
                } ?: error("no output stream")
            }.isSuccess
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    if (ok) "配置已导出" else "导出失败，请重试",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }.start()
    }

    /** 读取上限内的配置文本；超过上限返回 null，避免把超大文件整块读进内存。 */
    private fun readConfigText(uri: Uri): String? = runCatching {
        val input = contentResolver.openInputStream(uri) ?: return null
        input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n < 0) break
                total += n
                if (total > CONFIG_FILE_MAX_BYTES) return null
                out.write(buf, 0, n)
            }
            out.toString(Charsets.UTF_8.name())
        }
    }.getOrNull()

    private fun handleImportConfig(uri: Uri) {
        val app = applicationContext
        val resolver = contentResolver
        Thread {
            val text = runCatching {
                resolver.openInputStream(uri)?.use { stream ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = stream.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > CONFIG_FILE_MAX_BYTES) return@use null
                        out.write(buf, 0, n)
                    }
                    out.toString(Charsets.UTF_8.name())
                }
            }.getOrNull()
            if (text == null) {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    Toast.makeText(this, "读取配置文件失败或文件超过 2 MB", Toast.LENGTH_LONG).show()
                }
                return@Thread
            }
            val error = runCatching { PreviewConfigBridge.importText(app, text) }
                .getOrElse { "读取配置失败，请重试" }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (error != null) {
                    Log.add("Config import rejected: $error")
                    Toast.makeText(this, error, Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                Log.add("Config imported")
                Toast.makeText(this, "配置已导入", Toast.LENGTH_SHORT).show()
                // 主题、隐藏最近任务、规则/标记/快捷方式都可能变化：整页重建读取新配置。
                recreate()
            }
        }.start()
    }

    /** Cookie、WPS 登录态和 WebView 本地存储一起清掉。 */
    private fun clearBrowserCookies() {
        val cookies = CookieManager.getInstance()
        cookies.removeAllCookies {
            cookies.flush()
            WebStorage.getInstance().deleteAllData()
            runOnUiThread {
                Log.add("Clear WebView cookies and storage")
                Toast.makeText(this, "Cookie 和网页存储已清除", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun rowBg(): GradientDrawable = GradientDrawable().apply {
        cornerRadius = dp(16f).toFloat()
        setColor(if (skin.night) 0x0DFFFFFF else 0xFFF4F4F6.toInt())
    }

    /** 设置卡所有长条共用同一外形：整行宽度、固定 52dp 高；有没有绿点都不改变外框。 */
    private fun settingsRowParams(top: Float = 0f): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, dp(52f)).apply {
            topMargin = dp(top)
        }

    private fun linearParams(bottom: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(-1, -2).apply {
            leftMargin = dp(22f)
            rightMargin = dp(22f)
            bottomMargin = dp(bottom.toFloat())
        }

    /** 管理态选中不画勾选框，只给整张卡罩一层很淡的绿色前景。 */
    private fun selectionWash(): Drawable = GradientDrawable().apply {
        cornerRadius = dp(24f).toFloat()
        setColor(withAlpha(skin.accent, 0.10f))
    }

    private fun glassCard(content: LinearLayout): GlassPanel =
        GlassPanel(this, 24f, 2f).apply {
            skin = this@HomeActivity.skin
            addView(content, FrameLayout.LayoutParams(-1, -2))
            pageGlass.add(this)
        }

    private fun divider(ctx: Context, skin: Skin): View = View(ctx).apply {
        background = GradientDrawable().apply { setColor(skin.hair) }
        layoutParams = LinearLayout.LayoutParams(-1, dpi(0.6f)).apply {
            leftMargin = dp(18f)
            rightMargin = dp(18f)
        }
    }

    private fun emptyBlock(kind: String, title: String, desc: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(40f), dp(56f), dp(40f), 0)
        }
        box.addView(IconView(this, kind).apply { color = skin.soft; setNight(skin.night) },
            LinearLayout.LayoutParams(dp(74f), dp(74f)))
        box.addView(TextView(this).apply {
            text = title
            setTextSize(17f)
            setTextColor(skin.ink)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(0, dp(24f), 0, 0)
        })
        box.addView(TextView(this).apply {
            text = desc
            setTextSize(13.5f)
            setTextColor(skin.soft)
            gravity = Gravity.CENTER
            setLineSpacing(dp(3f).toFloat(), 1f)
            setPadding(dp(8f), dp(12f), dp(8f), 0)
        })
        return box
    }

    private fun diagRow(label: String, value: String, ok: Boolean, hint: String?,
                       onTap: (() -> Unit)?, switch: Boolean = false): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(15f), dp(18f), dp(15f))
        }
        row.addView(dot(if (ok) skin.accent else skin.faint), LinearLayout.LayoutParams(dp(6f), dp(6f)).apply { rightMargin = dp(11f) })
        row.addView(TextView(this).apply {
            text = label
            setTextSize(14f)
            setTextColor(skin.ink)
        })
        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
        if (switch) {
            row.addView(themedSwitch(Store.hideRecents(this)) { v ->
                Store.setHideRecents(this@HomeActivity, v)
                RecentsVisibility.sync(this@HomeActivity)
                renderPage(true)
            })
        } else {
            row.addView(TextView(this).apply {
                text = value
                setTextSize(12.5f)
                setTextColor(if (ok) skin.soft else skin.faint)
            })
            if (hint != null) row.addView(TextView(this).apply {
                text = hint
                setTextSize(12.5f)
                setTextColor(skin.accent)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(8f), 0, 0, 0)
            })
        }
        if (onTap != null) row.setOnClickListener { onTap() }
        return row
    }

    /** 拉起 su：Magisk / KernelSU 会弹授权框。 */
    private fun requestSu() {
        Log.add("Root permission requested")
        Toast.makeText(this, "正在请求 Root 授权；如已授权会直接通过", Toast.LENGTH_LONG).show()
        Thread {
            runCatching {
                val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
                p.waitFor(6, java.util.concurrent.TimeUnit.SECONDS)
            }
            runCatching { RootCheck.forcedUpdate(this) }
            runOnUiThread {
                if (!isFinishing && !isDestroyed) refreshState("root probe", force = true)
            }
        }.start()
    }

    private fun openShizuku(installed: Boolean) {
        if (installed) {
            val i = packageManager.getLaunchIntentForPackage(SHIZUKU_PACKAGE)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            } ?: Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
                setPackage(SHIZUKU_PACKAGE)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { startActivity(i) }.onFailure {
                Toast.makeText(this, "没能打开 Shizuku", Toast.LENGTH_SHORT).show()
            }
        } else {
            runCatching {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    private fun manageAction(i: Int) {
        if (page == 2) {
            // 诊断管理栏：反馈 / 导出 / 清空，不涉及多选和删除。
            when (i) {
                0 -> openFeedback()
                1 -> exportLog()
                2 -> confirmClearLog()
            }
            return
        }
        val ids = if (page == 0) rules.map { it.id }
        else marks.map { it.id } + shortcuts.map { shortcutSelectionKey(it) }
        when (i) {
            0 -> selected.addAll(ids)
            1 -> selected.clear()
            2 -> {
                if (selected.isEmpty()) {
                    Toast.makeText(this, "先选几条再删", Toast.LENGTH_SHORT).show()
                    return
                }
                if (page == 0) {
                    rules.removeAll { selected.contains(it.id) }
                    Store.saveRules(this, rules)
                } else {
                    marks.removeAll { selected.contains(it.id) }
                    Store.saveMarks(this, marks)
                    val store = ShortcutStore(this)
                    val kept = store.load().filterNot { selected.contains(shortcutSelectionKey(it)) }
                    store.save(kept)
                    shortcuts = kept.toMutableList()
                }
                managing = false
                selected.clear()
                dock.setManageAnimated(false, notify = false)
            }
        }
        renderPage(true)
    }

    private fun exportLog() {
        val now = Date()
        // Date-coded filename so repeated exports do not overwrite each other.
        val name = "替换应用-日志-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(now) + ".txt"
        val version = runCatching {
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrDefault("?")
        val entries = Log.recent(4096)
        val text = buildString {
            append("# Log core: EGLC ").append(Log.EGLC_VERSION).append("\n")
            append("# Export time: ").append(SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(now)).append("\n")
            append("# Device: ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            append(" / Android ").append(Build.VERSION.RELEASE).append("\n")
            append("# Version: ").append(version).append("\n")
            append("# Accessibility: ").append(if (SwapService.isOn(this@HomeActivity)) "enabled" else "disabled").append("\n")
            append("# Entries: ").append(entries.size).append("\n")
            append("# Format: yyyy-MM-dd HH:mm:ss  #NNNN  MESSAGE\n")
            append("# ---\n")
            if (entries.isEmpty()) append("(no entries)\n") else append(Log.all())
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Keep exactly one latest export. This also removes the old
                // fixed-name "替换应用-日志.txt" from previous versions.
                runCatching {
                    contentResolver.delete(
                        android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        "${android.provider.MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND ${android.provider.MediaStore.MediaColumns.RELATIVE_PATH}=?",
                        arrayOf("替换应用-日志%.txt", android.os.Environment.DIRECTORY_DOWNLOADS + "/替换应用/")
                    )
                }
                val values = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_DOWNLOADS + "/替换应用")
                }
                val uri = contentResolver.insert(
                    android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values
                ) ?: throw IllegalStateException("No writable download location")
                contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                Toast.makeText(this, "已保存到 下载/替换应用/$name", Toast.LENGTH_LONG).show()
            } else {
                val dir = File(getExternalFilesDir(null), "logs").apply { mkdirs() }
                val f = File(dir, name)
                f.writeText(text)
                Toast.makeText(this, "已导出到 ${f.absolutePath}", Toast.LENGTH_LONG).show()
            }
        }.onFailure {
            Toast.makeText(this, "导出失败：${it.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadApps(): List<AppInfo> {
        val pm = packageManager
        val out = LinkedHashMap<String, AppInfo>()

        fun put(pkg: String, label: String, system: Boolean) {
            if (pkg == packageName) return
            val old = out[pkg]
            if (old == null || (old.label.isBlank() && label.isNotBlank())) out[pkg] = AppInfo(pkg, label, system)
        }

        // 1) 有启动图标的
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        for (r in pm.queryIntentActivities(launcher, 0)) {
            val ai = r.activityInfo.applicationInfo
            put(ai.packageName, runCatching { r.loadLabel(pm).toString() }.getOrDefault(ai.packageName), (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0)
        }

        // 2) 桌面：有些 ROM 的 Launcher 只声明 HOME，不声明 LAUNCHER。
        //    第三方 Launcher（Niagara / Nova 等）也走这里，必须按真实 system
        //    flag 分组，不能一律标成“系统应用”，否则第三方筛选里看不到。
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        for (r in pm.queryIntentActivities(home, 0)) {
            val ai = r.activityInfo.applicationInfo
            val system = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (ai.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            put(ai.packageName, runCatching { r.loadLabel(pm).toString() }.getOrDefault(ai.packageName), system)
        }

        // 3) 其余系统应用：设置、电话、系统界面等
        for (ai in pm.getInstalledApplications(android.content.pm.PackageManager.MATCH_ALL)) {
            val system = (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 ||
                (ai.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            if (!system) continue
            put(ai.packageName, runCatching { ai.loadLabel(pm).toString() }.getOrDefault(ai.packageName), true)
        }

        // 用户应用在前，系统应用在后，同组按名字
        return out.values.sortedWith(compareBy({ it.system }, { it.label.lowercase() }))
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(24f)
    }

    private fun dp(v: Float): Int = dpi(v)

    private fun withAlpha(c: Int, f: Float): Int =
        Color.argb((Color.alpha(c) * f).toInt(), Color.red(c), Color.green(c), Color.blue(c))

    private fun valueLabel(kind: String, value: String): String {
        if (value.isEmpty()) return ""
        return when (kind) {
            "app" -> value
            "activity", "url", "wxmp", "alimp", "cmd", "broadcast", "intent" ->
                TargetDetect.label(kind, value)
            else -> value
        }
    }

    /** 顶层只有“应用”和“智能识别”；活动、链接、Intent、命令都属于后者。 */
    private fun topKind(k: String): String = when (k) {
        "app" -> "app"
        "shortcut" -> "shortcut"
        else -> "input"
    }

    private fun kindLabel(k: String) = TargetDetect.typeName(k)

    private fun String.orElse(fallback: String): String = if (isEmpty()) fallback else this

    override fun onResume() {
        super.onResume()
        RecentsVisibility.sync(this)
        // 用户回到替换应用本身，上一段取标记就视为结束，别让球留在自己界面上。
        MarkPick.clear()
        MarkOverlay.forceDismiss()
        consumeRoleCallback()

        // 诊断页停留期间 Root 可能在外部被授权 / 撤销；回来时重新探一次。
        if (page == 2) RootCheck.refreshAsync()
        // 规则 / 标记新增、权限从系统设置返回，统一走这一处刷新。
        refreshState("resume")
        // 无障碍服务有时比 Activity 晚一拍才真正连上；过 550ms 再询问一次，
        // 状态没变就什么也不做。
        window.decorView.postDelayed({
            if (!isFinishing && !isDestroyed) refreshState("resume-settle")
        }, 550)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            SHORTCUT_ROLE_REQUEST -> {
                Log.add("Shortcut role result: $resultCode held=${ShortcutAccess.hasHostPermission(this)}")
                if (!ShortcutAccess.hasHostPermission(this)) {
                    pendingRoleCallback = null
                } else {
                    consumeRoleCallback()
                }
                refreshState("shortcut role result", force = true)
            }
            EXPORT_CONFIG_REQUEST -> {
                if (!BuildConfig.PREVIEW) return
                if (resultCode == RESULT_OK) data?.data?.let(::handleExportConfig)
                else pendingExportText = null
            }
            IMPORT_CONFIG_REQUEST -> {
                if (!BuildConfig.PREVIEW) return
                if (resultCode == RESULT_OK) data?.data?.let(::handleImportConfig)
            }
        }
    }

    private fun requestHomeRole(onGranted: () -> Unit) {
        if (ShortcutAccess.hasHostPermission(this)) {
            onGranted()
            return
        }
        pendingRoleCallback = onGranted
        val request = ShortcutAccess.requestIntent(this)
        if (request == null) {
            // Android 9 及以下没有 RoleManager；只能让用户去系统桌面设置里手动切换。
            Log.add("Shortcut role intent unavailable, open home settings")
            Toast.makeText(this, "请在系统桌面上选择「替换应用」，再回来读取", Toast.LENGTH_LONG).show()
            runCatching { startActivity(ShortcutAccess.settingsIntent()) }.onFailure {
                Toast.makeText(this, "打不开桌面设置", Toast.LENGTH_SHORT).show()
                pendingRoleCallback = null
            }
            return
        }
        Log.add("Shortcut role requested")
        runCatching { startActivityForResult(request, SHORTCUT_ROLE_REQUEST) }.onFailure {
            Log.add("Shortcut role request failed: ${it.message}")
            pendingRoleCallback = null
            Toast.makeText(this, "打不开桌面选择器", Toast.LENGTH_SHORT).show()
        }
    }

    private fun consumeRoleCallback() {
        if (pendingRoleCallback == null) return
        if (!ShortcutAccess.hasHostPermission(this)) return
        val cb = pendingRoleCallback ?: return
        pendingRoleCallback = null
        Log.add("Shortcut role granted")
        runCatching { cb() }.onFailure {
            Log.add("Shortcut role callback failed: ${it.message}")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("page", page)
        super.onSaveInstanceState(outState)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (Store.themeMode(this) == "system") recreate()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // Root / Shizuku 的授权页返回时，窗口焦点通常比 onResume 更可靠；
        // 只在诊断页由失焦回到聚焦时重查，避免普通点击反复探测。
        if (hasFocus && !hadWindowFocus && page == 2) {
            RootCheck.refreshAsync()
            refreshState("diagnostics focus")
        }
        hadWindowFocus = hasFocus
    }

    override fun onDestroy() {
        RootCheck.removeObserver(rootCheckListener)
        runCatching { window.decorView.removeCallbacks(null) }
        runCatching { overlay.removeCallbacks(null) }
        collapseRunnable?.let { runCatching { overlay.removeCallbacks(it) } }
        collapseRunnable = null
        pendingRoleCallback = null
        runCatching {
            Shizuku.removeBinderReceivedListener(shizukuBinderListener)
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        }
        super.onDestroy()
    }

    override fun onBackPressed() {
        when {
            cards.isNotEmpty() && overlay.visibility == View.VISIBLE -> closeTop()
            cards.isNotEmpty() -> { closeAll(); return }
            managing -> {
                managing = false
                selected.clear()
                dock.setManageAnimated(false, notify = false)
                renderPage(true)
            }
            else -> super.onBackPressed()
        }
    }
}

/** 空态里的三个线条图标，自己画，不引图标库。 */
class IconView(context: android.content.Context, private val kind: String) : View(context) {
    var color: Int = Color.GRAY

    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = this@IconView.color
            style = Paint.Style.STROKE
            strokeWidth = context.dp(1.4f)
        }
        val cx = width / 2f
        val cy = height / 2f
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = if (isNightBg) 0x0FFFFFFF else 0x0A000000
        }
        canvas.drawCircle(cx, cy, r, bg)

        val s = r * 0.5f
        when (kind) {
            "swap" -> {
                canvas.drawLine(cx - s, cy - s * 0.35f, cx + s, cy - s * 0.35f, p)
                canvas.drawLine(cx - s, cy + s * 0.35f, cx + s, cy + s * 0.35f, p)
                arrow(canvas, p, cx + s, cy - s * 0.35f, false)
                arrow(canvas, p, cx - s, cy + s * 0.35f, true)
            }
            "mark" -> {
                val path = Path()
                path.moveTo(cx - s * 0.55f, cy - s)
                path.lineTo(cx + s * 0.55f, cy - s)
                path.lineTo(cx + s * 0.55f, cy + s)
                path.lineTo(cx, cy + s * 0.45f)
                path.lineTo(cx - s * 0.55f, cy + s)
                path.close()
                canvas.drawPath(path, p)
            }
            else -> {
                val path = Path()
                path.moveTo(cx - s, cy)
                path.lineTo(cx - s * 0.4f, cy)
                path.lineTo(cx - s * 0.15f, cy - s * 0.55f)
                path.lineTo(cx + s * 0.15f, cy + s * 0.55f)
                path.lineTo(cx + s * 0.4f, cy)
                path.lineTo(cx + s, cy)
                canvas.drawPath(path, p)
            }
        }
    }

    private var isNightBg = false

    fun setNight(n: Boolean) { isNightBg = n }

    private fun arrow(canvas: Canvas, p: Paint, x: Float, y: Float, left: Boolean) {
        val k = context.dp(4f)
        if (left) {
            canvas.drawLine(x, y, x + k, y - k, p)
            canvas.drawLine(x, y, x + k, y + k, p)
        } else {
            canvas.drawLine(x, y, x - k, y - k, p)
            canvas.drawLine(x, y, x - k, y + k, p)
        }
    }
}

/**
 * 规则组条的键：来源应用包名。activity 来源取 `包名/活动` 的包名部分。
 * 来源值缺失时退到来源显示名（同来源的旧规则仍合成一条），两样都空才按规则 id 单列。
 */
internal fun ruleGroupKeyOf(
    sourceKind: String,
    sourceValue: String,
    sourceLabel: String,
    ruleId: String
): String {
    val base = when (sourceKind) {
        "activity" -> sourceValue.substringBefore("/")
        else -> sourceValue
    }.trim()
    if (base.isNotEmpty()) return base
    val label = sourceLabel.substringBefore(" · ").trim()
    if (label.isNotEmpty()) return "label:$label"
    return "rule:$ruleId"
}

/**
 * 手动触发的去重：同一目标（类型 + 值）在窗口内只放行一次。
 * 口径 1s：窗口内的重复点击直接忽略，不排队，也不启动第二个实例。
 */
internal class TriggerThrottle(private val windowMs: Long = 1_000L) {
    private var lastKey: String? = null
    private var lastAt = 0L

    fun allow(key: String, now: Long = SystemClock.uptimeMillis()): Boolean {
        if (lastKey != key || now - lastAt >= windowMs) {
            lastKey = key
            lastAt = now
            return true
        }
        return false
    }
}
