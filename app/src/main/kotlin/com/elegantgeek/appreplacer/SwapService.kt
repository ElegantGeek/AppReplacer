package com.elegantgeek.appreplacer

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.elegantgeek.appreplacer.engine.ReplacementEngine
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** 抓取/匹配工具：把窗口或事件给出的类名归一成可记录、可比较的 Activity 类名。 */
internal fun normalizeCaptureActivityClass(pkg: String, raw: String?): String? {
    val cleanPkg = pkg.trim()
    val cls = raw?.trim().orEmpty()
    if (cls.isEmpty()) return null
    // root className 经常是 FrameLayout / TextView / ComposeView 等视图容器，
    // 不是 Activity；框架 / 容器类名不冒充活动页，交给事件类名 / 探针继续找。
    val framework = listOf(
        "android.", "androidx.", "com.google.android.material.",
        "kotlin.", "java.", "javax."
    )
    if (framework.any { cls.startsWith(it) }) return null
    val simple = cls.substringAfterLast('.').substringAfterLast('$')
    if (simple.isEmpty()) return null
    if (simple.endsWith("View") || simple.endsWith("Layout") ||
        simple.endsWith("Container") || simple.endsWith("Window") ||
        simple.endsWith("Panel") || simple.endsWith("DecorView")
    ) return null
    return when {
        cls.startsWith(".") -> cleanPkg + cls
        cls.startsWith(cleanPkg) -> cls
        cls.contains(".") -> cls
        else -> "$cleanPkg.$cls"
    }
}

/**
 * 引擎只做一件事：前台变了 → 看规则 → 命中就拉起目标。
 * 目标只认应用 / 链接 / Intent / 快捷方式 / shell 命令；活动页仅作来源识别条件。
 */
class SwapService : AccessibilityService() {

    companion object {
        // 诊断日志节流：状态变化立即写，静止时只有低频心跳。
        private const val WATCH_DIAG_HEARTBEAT_MS = 60_000L
        private const val WINDOW_DIAG_HEARTBEAT_MS = 60_000L
        private const val WATCH_DIAG_CHECK_MS = 1_500L
        private const val WATCH_DIAG_MIN_GAP_MS = 5_000L
        private const val WINDOW_DIAG_CHECK_MS = 2_000L
        private const val WINDOW_FOCUS_DEDUP_MS = 5_000L
        private const val USAGE_DIAG_CHECK_MS = 3_000L

        @Volatile
        var instance: SwapService? = null
            private set

        fun isOn(ctx: Context): Boolean {
            // 服务已经连上，就是最可靠的“已开启”证据；有些 ROM 会改写
            // ENABLED_ACCESSIBILITY_SERVICES 的组件字符串，拿扁平字符串直接比会误判。
            if (instance != null) return true
            val expected = ComponentName(ctx, SwapService::class.java)
            val enabled = android.provider.Settings.Secure.getString(
                ctx.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            val wanted = setOf(
                expected.flattenToString(),
                "${ctx.packageName}/${SwapService::class.java.name}",
                "${ctx.packageName}/.SwapService"
            )
            if (enabled.split(':').any { raw ->
                    wanted.any { it.equals(raw.trim(), true) } ||
                        runCatching {
                            val cn = ComponentName.unflattenFromString(raw.trim())
                            cn != null && cn.packageName == ctx.packageName &&
                                (cn.className == SwapService::class.java.name ||
                                    cn.className.endsWith(".SwapService"))
                        }.getOrDefault(false)
                }) return true

            // 再兜一层系统 AccessibilityManager 的已启用服务列表
            val am = ctx.getSystemService(Context.ACCESSIBILITY_SERVICE) as? android.view.accessibility.AccessibilityManager
            return am?.getEnabledAccessibilityServiceList(
                AccessibilityServiceInfo.FEEDBACK_ALL_MASK
            )?.any { info ->
                val si = info.resolveInfo?.serviceInfo
                si?.packageName == ctx.packageName && si.name == SwapService::class.java.name
            } ?: false
        }

        fun connected(): Boolean = instance != null
    }

    private val gate = SwitchGate()
    private val engine = ReplacementEngine()
    private val handler = Handler(Looper.getMainLooper())

    // 来源前台期间常驻扫描；扫描线程不占无障碍事件主线程。
    @Volatile private var watchRunning = false
    private var watchThread: HandlerThread? = null
    private var watchHandler: Handler? = null
    @Volatile private var pendingLaunchKey: String? = null
    private var lastWatchAttemptKey: String? = null
    private var lastWatchAttemptAt = 0L
    // 整组启动全部失败后的指数退避：500ms → 1s → 2s → 4s → 8s，避免 20ms 节拍下每 500ms 重走启动链。
    private var failBackoffKey: String? = null
    private var failBackoffCount = 0
    private var failBackoffUntil = 0L
    private val launchGateLock = Any()

    // 桌面来源在目标真正出现过之后要重新武装；这里缓存所有 HOME 应用包名。
    private var homePkgSet: Set<String>? = null

    // 标记、活动类名都缓存很短时间，避免 20ms 循环反复读 SharedPreferences / UsageStats。
    @Volatile private var markCache: List<Mark> = emptyList()
    @Volatile private var markCacheAt = 0L

    // 运行时节点匹配快照：同一包 800ms 内复用；窗口变化 / 标记变更立即失效。
    @Volatile private var nodeSnapPkg = ""
    @Volatile private var nodeSnapAt = 0L
    @Volatile private var nodeSnap: NodeSnapshot? = null
    private var lastWatchActivityPkg: String? = null
    private var lastWatchActivityClass: String? = null
    private var lastWatchActivitySource: String? = null
    private var lastWatchActivityAt = 0L
    private var lastUsageProbeAt = 0L
    private var lastUsageProbePkg: String? = null

    private var lastContentKey: String? = null
    private var lastContentAt = 0L
    @Volatile private var lastForegroundPkg: String? = null
    // A11y state / windows 的纯签名去重：同签名不再输出，签名变化才记一条。
    private val seenA11yKeys = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private var lastEngineLogKey: String? = null
    private var lastEngineLogAt = 0L

    // 诊断脚本：无障碍事件类名、顶层 Activity 探针、窗口列表和 UsageStats
    // 原始事件都记录，但只在状态变化或低频心跳时输出，避免 20ms 轮询把日志刷爆。
    private data class EventClass(val cls: String, val at: Long)
    private val eventClasses = ConcurrentHashMap<String, EventClass>()
    private var lastActivityProbeAt = 0L

    // Watch diag / Windows 的“状态签名 + 心跳”节流：
    //   lastXxxDiagSig  上一次写日志时的状态签名；
    //   lastXxxDiagAt   最后一次真正写出日志的时间（心跳锚点）；
    //   lastXxxDiagCheckAt 最后一次采样时间，用来限制签名计算（Windows 还含 IPC）的频率。
    //   lastWatchDiagFg 上一次写出时的前台包名，前台包真的换了要绕过 5 秒合并立即写。
    private var lastWatchDiagSig: String? = null
    private var lastWatchDiagFg: String? = null
    private var lastWatchDiagAt = 0L
    private var lastWatchDiagCheckAt = 0L
    private var lastWindowDiagSig: String? = null
    private var lastWindowDiagAt = 0L
    private var lastWindowDiagCheckAt = 0L
    private var lastWindowWins: List<WindowDiag.Win> = emptyList()
    // focused 窗口身份：lastFocusObservedKey 记录采样看到的最新 key（防止静止时重复写）；
    // focusLogAtByKey 记录每个 key 上次写出的时间，用来做 5 秒回切去重。
    private var lastFocusObservedKey: String? = null
    private val focusLogAtByKey = ConcurrentHashMap<String, Long>()

    // 通用会话级签名去重：Hit / Watch jump / NodeMatch rule / snapshot 共用，
    // key 带类别前缀，状态未变（同签名）不再重复写。
    private val diagOnce = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()

    // UsageStats 没有心跳：3 秒只做一次采样，按包记“上一批事件”的签名，
    // 只有出现新事件时才写；切回旧包时事件没变也不会重打整批。
    private var lastUsageDiagAt = 0L
    private val usageDiagSigByPkg = ConcurrentHashMap<String, String>()
    private var usageDeniedLogged = false
    private val diagStamp = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    override fun onServiceConnected() {
        super.onServiceConnected()
        serviceInfo = AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOWS_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED or
                AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            notificationTimeout = 20
            flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        }
        instance = this
        refreshRuleCache(force = true)
        startEngineWatch()
        Log.add("Engine started (usage=${UsageAccess.granted(this)})")
    }

    override fun onDestroy() {
        stopEngineWatch()
        if (BuildConfig.PREVIEW) {
            CaptureSession.cancel("service destroyed")
            runCatching { CaptureOverlay.hideAll() }
            runCatching { ActivityCaptureOverlay.hideAll() }
        }
        handler.removeCallbacksAndMessages(null)
        gate.clear()
        engine.reset()
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val type = event.eventType
        if (type != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOWS_CHANGED &&
            type != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            type != AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED
        ) return
        val eventPkg = event.packageName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        val foreground = foregroundPackage()
        if (foreground == null && eventPkg != null) lastForegroundPkg = eventPkg
        val pkg = if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            foreground ?: eventPkg
        } else {
            eventPkg ?: foreground
        }
        if (pkg.isNullOrBlank()) return
        val cls = event.className?.toString() ?: ""
        if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        ) {
            rememberEventClass(eventPkg ?: pkg, cls)
            logWindowEvent(type, eventPkg, pkg, foreground, cls)
        }

        // 顺序硬门闩：已知前台不是来源包，就丢弃这条事件。Xiaomi 的
        // rootInActiveWindow 有时会返回 null；这时继续用事件包名判断，不能
        // 像旧版那样把“无法读取前台”直接当成“来源不在前台”，否则整台机器
        // 会一条规则都不触发。
        if (pkg == packageName) return
        if (foreground != null && foreground != pkg) return

        // 抓取会话只服务于目标包：目标包前台事件先交给 CaptureSession，
        // 并在这段时间内跳过替换规则，避免查看器刚打开页面就被换走。
        if (BuildConfig.PREVIEW && CaptureSession.isActive()) {
            val capturePkg = CaptureSession.targetPkg()
            if (pkg == capturePkg) {
                if (type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
                    type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
                ) {
                    if (foreground == capturePkg || eventPkg == capturePkg) {
                        CaptureSession.onTargetForeground(this, pkg, cls)
                    }
                }
                return
            }
        }

        val now = System.currentTimeMillis()
        val layoutChanged = type == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED ||
            type == AccessibilityEvent.TYPE_WINDOWS_CHANGED
        // 页面内容变化（列表刷新 / 文案替换）同样会让旧快照过期；150ms 限流，
        // 避免动画界面每帧清缓存导致反复重建节点树。
        val contentChanged = type == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED &&
            now - lastContentCacheClearAt >= 150L
        if (layoutChanged || contentChanged) {
            if (contentChanged) lastContentCacheClearAt = now
            // 页面层级 / 前台窗口 / 内容变化后旧快照不再可信；下一次节点匹配重建。
            // 规则判定统一交给常驻 watcher，事件路径不再维护第二套触发逻辑。
            clearNodeSnapshotCache()
        }
    }

    private var lastContentCacheClearAt = 0L

    // 规则缓存：常驻 watcher 和旧来源事件路径共用，3 秒续一次；规则保存立即失效。
    @Volatile private var ruleCache: List<Rule> = emptyList()
    @Volatile private var ruleCacheAt = 0L

    private fun currentRules(): List<Rule> {
        val now = System.currentTimeMillis()
        if (ruleCacheAt != 0L && now - ruleCacheAt < 3000L) return ruleCache
        return refreshRuleCache()
    }

    @Synchronized
    private fun refreshRuleCache(force: Boolean = false): List<Rule> {
        val now = System.currentTimeMillis()
        if (!force && ruleCacheAt != 0L && now - ruleCacheAt < 3000L) return ruleCache
        ruleCache = Store.rules(this)
        ruleCacheAt = now
        return ruleCache
    }

    fun invalidateRuleCache() {
        ruleCacheAt = 0L
    }

    private fun isInteractive(): Boolean = runCatching {
        (getSystemService(POWER_SERVICE) as PowerManager).isInteractive
    }.getOrDefault(true)

    fun invalidateMarkCache() {
        markCacheAt = 0L
        clearNodeSnapshotCache()
    }

    private fun clearNodeSnapshotCache() {
        nodeSnapPkg = ""
        nodeSnapAt = 0L
        nodeSnap = null
    }

    /**
     * 来源应用在前台期间常驻扫描：每 20ms 重新读一次当前页文字，命中标记
     * 的下一拍直接拉起目标。不靠窗口事件补发，也不再等 600ms / 800ms 重试。
     * 扫描放在独立 HandlerThread，避免占用无障碍事件主线程。
     */
    private val watchTick = object : Runnable {
        override fun run() {
            if (!watchRunning) return
            try {
                watchOnce()
            } catch (t: Throwable) {
                Log.add("Engine watch error: ${t.javaClass.simpleName}")
            }
            if (watchRunning) watchHandler?.postDelayed(this, ReplacementEngine.INTERVAL_MS)
        }
    }

    private fun startEngineWatch() {
        stopEngineWatch()
        watchRunning = true
        val thread = HandlerThread("AppReplacer-engine-watch").apply { start() }
        watchThread = thread
        watchHandler = Handler(thread.looper)
        watchHandler?.post(watchTick)
    }

    private fun stopEngineWatch() {
        watchRunning = false
        pendingLaunchKey = null
        watchHandler?.removeCallbacksAndMessages(null)
        watchThread?.quitSafely()
        watchHandler = null
        watchThread = null
    }

    private fun watchOnce() {
        if (!watchRunning || !isInteractive()) return
        val fg = watchForeground() ?: return
        // 抓取会话期间目标包不跑替换规则，保证查看器打开时页面不会被换走。
        if (BuildConfig.PREVIEW && CaptureSession.isActive() && CaptureSession.targetPkg() == fg) return
        val rules = currentRules()
        // 同应用活动目标必须知道当前 Activity 类名；有替换会话时也要靠它
        // 判断“还在目标页”还是“已经切到来源应用其他页”。
        val needClass = engine.hasSession() || rules.any {
            it.enabled && (
                (it.sourceKind == "activity" && it.sourceValue.substringBefore("/") == fg) ||
                    (it.sourceKind == "app" && it.sourceValue == fg && it.activityIds.isNotEmpty())
                )
        }
        val probeNow = System.currentTimeMillis()
        if (probeNow - lastActivityProbeAt >= 3_000L) {
            lastActivityProbeAt = probeNow
            ActivityProbe.request(this, fg)
        }
        val fgClass = if (needClass) {
            watchActivityClass(fg)
        } else {
            recentEventClass(fg) ?: ActivityProbe.cachedClass(fg)
        }
        val candidates = engine.candidates(rules, fg, fgClass)
        val marks = currentMarks()
        val needNodes = candidates.any { r ->
            r.markIds.isNotEmpty() ||
                (r.markIds.isEmpty() && r.activityIds.isEmpty() && r.sourceKind == "app")
        }
        val nodeHits = if (needNodes) nodeHitsForRules(marks, candidates, fg, fgClass) else emptyMap()
        val homeSource = isHomeSource(fg)
        val outcome = engine.evaluate(
            rules = rules, marks = marks, foregroundPkg = fg, foregroundClass = fgClass,
            sourceIsHome = homeSource,
            nodeHitIds = nodeHits.keys
        )
        maybeLogWatchDiag(fg, fgClass, needClass, outcome)
        if (outcome.action != ReplacementEngine.Action.JUMP) {
            if (outcome.action == ReplacementEngine.Action.BLOCKED) logEngineOutcome(outcome, fg, fgClass)
            return
        }

        val targets = outcome.rules
        if (targets.isEmpty()) return
        val bundleKey = (outcome.pageKey ?: engine.pageKey(fg, fgClass)) +
            "|" + targets.joinToString(",") { it.id }
        if (!watchRunning || pendingLaunchKey == bundleKey) return

        val now = System.currentTimeMillis()
        if (lastWatchAttemptKey == bundleKey && now - lastWatchAttemptAt < 500L) return
        if (failBackoffKey == bundleKey && now < failBackoffUntil) return
        lastWatchAttemptKey = bundleKey
        lastWatchAttemptAt = now
        pendingLaunchKey = bundleKey
        val jumpSig = DiagDedup.signature(outcome.reason, outcome.matchedMark, fg, fgClass)
        if (diagOnce("jump", jumpSig)) {
            Log.add(
                "Watch jump ${outcome.reason}${outcome.matchedMark?.let { " [$it]" }.orEmpty()}" +
                    " $fg cls=${fgClass ?: "null"} home=$homeSource -> ${targets.size} target(s)"
            )
        }

        val launched = ArrayList<ReplacementEngine.TargetRef>(targets.size)
        try {
            for (r in targets) {
                if (!watchRunning) break
                if (launchRule(
                        r, fg, now,
                        bundleGate = true,
                        skipForegroundCheck = true
                    )
                ) {
                    launched += engineTargetRef(r)
                }
            }
            if (launched.isNotEmpty()) {
                failBackoffKey = null
                failBackoffCount = 0
                failBackoffUntil = 0L
                engine.onLaunch(
                    sourcePkg = fg,
                    targets = launched,
                    at = now,
                )
            } else {
                failBackoffCount = if (failBackoffKey == bundleKey) {
                    (failBackoffCount + 1).coerceAtMost(5)
                } else {
                    failBackoffKey = bundleKey
                    1
                }
                val wait = 500L shl (failBackoffCount - 1).coerceIn(0, 4)
                failBackoffUntil = now + wait
                Log.add("Watch jump all targets failed, backoff ${wait}ms: $bundleKey")
            }
        } finally {
            if (pendingLaunchKey == bundleKey) pendingLaunchKey = null
        }
    }

    private fun engineTargetRef(r: Rule): ReplacementEngine.TargetRef =
        ReplacementEngine.TargetRef(guardTargetPackage(r), guardTargetClass(r))

    /**
     * Watch diag 只在“状态签名变化”或 60 秒心跳时写一条，其余轮询拍子直接返回。
     * 20ms 轮询下同一页面每拍产出的状态完全相同，按签名去重后静止时最多
     * 60 秒一条；去重签名只取前台包 / 类 / 判定结果，probeTop、a11yCls、session
     * 每拍抖动，不进签名。
     * focused 抖动会让 cls / a11yCls 反复变，这类非前台包变化额外按 5 秒最小
     * 间隔合并；fg 包名真的换了则不受 5 秒限制，立即写一条。
     */
    private fun maybeLogWatchDiag(
        fg: String,
        fgClass: String?,
        needClass: Boolean,
        outcome: ReplacementEngine.Outcome
    ) {
        val now = System.currentTimeMillis()
        // Usage / Windows 有自己的采样节流，放在下面所有早退之前，
        // 避免 Watch diag 不写日志时把另外两类日志一起吞掉。
        maybeLogUsageDiag(fg)
        maybeLogWindowDiag()

        val heartbeat = now - lastWatchDiagAt >= WATCH_DIAG_HEARTBEAT_MS
        if (!heartbeat && now - lastWatchDiagCheckAt < WATCH_DIAG_CHECK_MS) return
        lastWatchDiagCheckAt = now
        val probe = ActivityProbe.cached(fg)
        val eventCls = recentEventClass(fg)
        val clsSrc = if (needClass) lastWatchActivitySource ?: "none" else "optional"
        // 去重签名只取前台包 / 类 / 判定结果；a11yCls、probeTop、session 每拍抖动，
        // 不进签名，否则静止页面会被抖动字段反复判为变化。
        val sig = DiagDedup.signature(fg, fgClass, outcome.action, outcome.reason)
        val changed = sig != lastWatchDiagSig
        if (!changed && !heartbeat) return
        val fgChanged = lastWatchDiagFg != null && fg != lastWatchDiagFg
        if (!heartbeat && !fgChanged && now - lastWatchDiagAt < WATCH_DIAG_MIN_GAP_MS) return
        lastWatchDiagSig = sig
        lastWatchDiagFg = fg
        lastWatchDiagAt = now
        Log.add(
            "Watch diag: fg=$fg cls=${fgClass ?: "null"} needClass=$needClass" +
                " clsSrc=$clsSrc" +
                " a11yCls=${eventCls ?: "null"} probeTop=${probe?.top ?: "null"}" +
                " probeAt=${probe?.let { diagStamp.format(Date(it.at)) } ?: "null"}" +
                " outcome=${outcome.action}/${outcome.reason}" +
                " session=${engine.snapshotSummary(now)}" +
                " cause=${if (changed) "change" else "heartbeat"}"
        )
    }

    /**
     * UsageStats 只在“出现新事件”时写：同一批事件不再每 3 秒重打一遍。
     * 3 秒只是采样间隔，不是输出间隔；180 秒窗口里没有新事件就一条都不写。
     * 签名只取最新一条事件（time/type/cls），旧事件滑出窗口不算新事件。
     */
    private fun maybeLogUsageDiag(pkg: String) {
        val now = System.currentTimeMillis()
        if (now - lastUsageDiagAt < USAGE_DIAG_CHECK_MS) return
        lastUsageDiagAt = now
        if (!UsageAccess.granted(this)) {
            if (usageDeniedLogged) return
            usageDeniedLogged = true
            usageDiagSigByPkg.clear()
            Log.add("Usage activity events[$pkg]: access denied")
            return
        }
        val events = UsageAccess.recentActivityEvents(this, pkg, 180_000L, 8)
        val latest = events.lastOrNull()
        val sig = latest?.let { "${it.time}:${it.type}:${it.cls}" } ?: "none"
        if (usageDiagSigByPkg[pkg] == sig) return
        // 正常只会命中几十个前台包；上限只是防止长期运行无限增长。
        if (usageDiagSigByPkg.size > 64) usageDiagSigByPkg.clear()
        usageDiagSigByPkg[pkg] = sig
        if (events.isEmpty()) {
            Log.add("Usage activity events[$pkg]: none")
            return
        }
        // 默认只出摘要：包名 + 数量 + 最新类名；同包同签名已在上面拦截，不再逐条展开子行。
        Log.add(
            "Usage activity events[$pkg]: count=${events.size} (last 180s)" +
                " latest=${latest?.cls?.ifBlank { "null" } ?: "null"}"
        )
    }

    /**
     * Windows 全量 dump 只在“窗口集合签名变化”或 60 秒心跳时输出。
     * 签名 = 窗口数量 + 每个窗口 type/layer + root 包名/根类名；
     * focused 切换本身不进签名，包名和根类名交给 “Windows focus” 单独一行。
     * 这样 app / 设置弹窗 / systemui 来回抢焦点不会再每 2 秒重打整组窗口；
     * 标题、bounds 这类容易抖动的字段只进日志正文，不进签名。
     * 2 秒只是采样间隔：窗口列表是 IPC，不能 20ms 读一次。
     */
    private fun maybeLogWindowDiag() {
        val now = System.currentTimeMillis()
        val heartbeat = now - lastWindowDiagAt >= WINDOW_DIAG_HEARTBEAT_MS
        if (!heartbeat && now - lastWindowDiagCheckAt < WINDOW_DIAG_CHECK_MS) return
        lastWindowDiagCheckAt = now
        val ws = runCatching { windows }.getOrNull()
        if (ws == null) {
            // 读不到窗口列表时把心跳锚点也往前推，避免 20ms 轮询反复 IPC。
            if (heartbeat) lastWindowDiagAt = now
            return
        }
        // 一次采样只读一遍 root：签名、focus 行和正文共用同一份快照。
        val roots = ws.map { runCatching { it.root }.getOrNull() }
        maybeLogWindowFocus(ws, roots, now)
        val wins = ws.mapIndexed { index, w ->
            val root = roots[index]
            WindowDiag.Win(
                type = w.type,
                layer = w.layer,
                pkg = root?.packageName?.toString().orEmpty(),
                rootCls = root?.className?.toString().orEmpty(),
                focused = w.isFocused
            )
        }
        val diff = WindowDiag.diff(lastWindowWins, wins)
        val changed = !diff.isEmpty()
        if (!changed && !heartbeat) return
        lastWindowWins = wins
        lastWindowDiagSig = wins.joinToString("|") { WindowDiag.key(it) }
        lastWindowDiagAt = now
        if (diff.isEmpty()) return
        Log.add("Windows: count=${ws.size} cause=${if (changed) "change" else "heartbeat"}")
        diff.added.forEach { Log.add("Window[+] ${WindowDiag.describe(it)}") }
        diff.removed.forEach { Log.add("Window[-] ${WindowDiag.describe(it)}") }
        diff.changed.forEach { Log.add("Window[~] ${WindowDiag.describe(it)}") }
    }

    /**
     * focused 窗口的身份单独一行：只有焦点真的换到另一个 pkg/cls 才写。
     * 同一个 key 5 秒内再切回来只写一次，避免两三个窗口来回抢焦点刷屏；
     * root 读不到时直接跳过，不写 pkg=null 的伪变化。
     */
    private fun maybeLogWindowFocus(
        ws: List<AccessibilityWindowInfo>,
        roots: List<AccessibilityNodeInfo?>,
        now: Long
    ) {
        val index = ws.indexOfFirst { it.isFocused }
        if (index < 0) return
        val root = roots[index] ?: return
        val pkg = root.packageName?.toString().orEmpty()
        val cls = root.className?.toString().orEmpty()
        if (pkg.isBlank()) return
        val key = "$pkg|$cls"
        if (key == lastFocusObservedKey) return
        lastFocusObservedKey = key
        val last = focusLogAtByKey[key]
        if (last != null && now - last < WINDOW_FOCUS_DEDUP_MS) return
        // focused key 数量很少；超过上限先清过期项，仍超限就整体清空。
        if (focusLogAtByKey.size > 16) {
            val entries = focusLogAtByKey.entries.iterator()
            while (entries.hasNext()) {
                if (now - entries.next().value >= WINDOW_FOCUS_DEDUP_MS) entries.remove()
            }
            if (focusLogAtByKey.size > 16) focusLogAtByKey.clear()
        }
        focusLogAtByKey[key] = now
        Log.add("Windows focus: pkg=$pkg cls=${cls.ifBlank { "null" }}")
    }

    private fun diagOnce(kind: String, sig: String): Boolean {
        val key = DiagDedup.signature(kind, sig)
        if (key in diagOnce) return false
        diagOnce.add(key)
        return true
    }

    private fun logEngineOutcome(outcome: ReplacementEngine.Outcome, fg: String, fgClass: String?) {
        val now = System.currentTimeMillis()
        val key = "${outcome.action}|${outcome.reason}|${outcome.rules.firstOrNull()?.id.orEmpty()}|$fg|$fgClass"
        if (key == lastEngineLogKey && now - lastEngineLogAt < 1500L) return
        lastEngineLogKey = key
        lastEngineLogAt = now
        Log.add(
            "Engine blocked: ${outcome.reason} $fg cls=${fgClass ?: "null"}" +
                " session=${engine.snapshotSummary(now)}"
        )
    }

    /** 轮询专用的严格前台：root / windows 读不到时，UsageStats 只做 250ms 兜底，绝不拿旧缓存一直扫。 */
    private fun watchForeground(): String? {
        // 先认真正 focused 的应用窗口。部分 ROM 的 rootInActiveWindow 会短暂
        // 停留在上一个窗口（例如刚跳走时仍报来源桌面），只信 root 会导致
        // 目标已经在前台却继续按来源判断，形成反复拉起。
        val focused = focusedApplicationPackage()
        if (focused != null) {
            lastForegroundPkg = focused
            return focused
        }
        val rootPkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
            ?.takeIf { it.isNotBlank() }
        if (rootPkg != null) {
            lastForegroundPkg = rootPkg
            return rootPkg
        }
        val windowPkg = runCatching {
            (windows.firstOrNull { it.isFocused } ?: windows.firstOrNull { it.isActive })
                ?.root?.packageName?.toString()
        }.getOrNull()?.takeIf { it.isNotBlank() }
        if (windowPkg != null) {
            lastForegroundPkg = windowPkg
            return windowPkg
        }

        val now = System.currentTimeMillis()
        if (now - lastUsageProbeAt < 250L) return lastUsageProbePkg
        lastUsageProbeAt = now
        lastUsageProbePkg = runCatching {
            UsageAccess.currentForegroundPackage(this)
        }.getOrNull()?.takeIf { it.isNotBlank() }
        return lastUsageProbePkg
    }

    /** 当前 focused / 最上层的应用窗口包名；键盘 / 系统弹窗这类非应用窗口不算。 */
    private fun focusedApplicationPackage(): String? {
        val appWindows = runCatching {
            windows.filter {
                it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
            }
        }.getOrNull().orEmpty()
        // 有 focused 窗口就认它；没有（部分 ROM 不回报 isFocused）时按 layer
        // 取最上层的应用窗口，避免继续相信已经过期的 rootInActiveWindow。
        val chosen = appWindows.firstOrNull { it.isFocused }
            ?: appWindows.maxByOrNull { it.layer }
        return runCatching { chosen?.root?.packageName?.toString() }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private fun rememberEventClass(pkg: String, cls: String) {
        val cleanPkg = pkg.trim()
        val cleanCls = cls.trim()
        if (cleanPkg.isEmpty() || cleanCls.isEmpty() || cleanCls == cleanPkg) return
        if (!cleanCls.contains(".")) return
        eventClasses[cleanPkg] = EventClass(cleanCls, System.currentTimeMillis())
    }

    /** 无障碍事件里的 className 只在窗口切换时可信；5 秒后不再当 Activity。 */
    private fun recentEventClass(pkg: String, maxAgeMs: Long = 5_000L): String? {
        val item = eventClasses[pkg] ?: return null
        return item.cls.takeIf { System.currentTimeMillis() - item.at in 0..maxAgeMs }
    }

    private fun watchActivityClass(pkg: String): String? {
        val now = System.currentTimeMillis()
        if (pkg == lastWatchActivityPkg && now - lastWatchActivityAt < 250L) {
            return lastWatchActivityClass
        }
        lastWatchActivityPkg = pkg
        lastWatchActivityAt = now
        val usage = runCatching {
            UsageAccess.currentActivityClass(this, pkg)
        }.getOrNull()
        val probe = ActivityProbe.cachedClass(pkg)
        val event = recentEventClass(pkg)
        lastWatchActivityClass = probe ?: usage ?: event
        lastWatchActivitySource = when {
            probe != null -> "probe"
            usage != null -> "usage"
            event != null -> "a11y"
            else -> "none"
        }
        return lastWatchActivityClass
    }

    private fun currentMarks(): List<Mark> {
        val now = System.currentTimeMillis()
        if (markCacheAt != 0L && now - markCacheAt < 500L) return markCache
        markCache = Store.marks(this)
        markCacheAt = now
        return markCache
    }

    /**
     * 常驻 watcher 的节点命中集合。只为“当前候选规则确实选了 node/both 标记”
     * 的场景构建快照；没有节点标记时保持旧文字逻辑，不读树。
     */
    private fun nodeHitsForRules(
        marks: List<Mark>,
        candidates: List<Rule>,
        pkg: String,
        currentActivity: String?
    ): Map<String, NodeMatcher.Match> {
        val marked = candidates.filter { it.markIds.isNotEmpty() }
        val nodeMarks = if (marked.isEmpty()) {
            MarkMatch.enabledNodeMarks(marks, pkg)
        } else {
            marked.flatMap { MarkMatch.nodeMarks(marks, it.markIds, pkg) }
        }.distinctBy { it.id }
        if (nodeMarks.isEmpty()) return emptyMap()

        val snapshot = nodeSnapshotFor(pkg) ?: return emptyMap()
        val density = resources.displayMetrics.density
        val hits = LinkedHashMap<String, NodeMatcher.Match>()
        for (mark in nodeMarks) {
            val match = NodeMatcher.match(mark.selector, snapshot, density, currentActivity) ?: continue
            hits[mark.id] = match
            val ruleSig = DiagDedup.signature(
                pkg, mark.id, match.strategy.name.lowercase(),
                match.index, match.visible, match.clickable
            )
            if (diagOnce("rule", ruleSig)) {
                Log.add(
                    "NodeMatch: rule pkg=$pkg mark=${mark.id}" +
                        " strategy=${match.strategy.name.lowercase()}" +
                        " index=${match.index} visible=${match.visible}" +
                        " clickable=${match.clickable} elapsed=${snapshot.stats.elapsedMs}"
                )
            }
        }
        return hits
    }

    /**
     * A11y 窗口事件按 pkg/cls/fg 的完整 key 去重：同一个 key 5 秒内只写一次，
     * 不同 key（换包 / 换类 / 换前台）仍然立即写。
     * 原来的单槽 1.5 秒去重只比较上一条，state / windows 交替出现时几乎不生效。
     */
    private fun logWindowEvent(
        type: Int,
        eventPkg: String?,
        pkg: String,
        foreground: String?,
        cls: String
    ) {
        val name = if (type == AccessibilityEvent.TYPE_WINDOWS_CHANGED) "windows" else "state"
        val key = "$name|${eventPkg.orEmpty()}|$pkg|${foreground.orEmpty()}|$cls"
        // 纯签名去重：同签名不再输出，签名变化才记一条；集合超限整体清空兜底。
        if (seenA11yKeys.contains(key)) return
        if (seenA11yKeys.size > 128) seenA11yKeys.clear()
        seenA11yKeys.add(key)
        Log.add(
            "A11y $name: pkg=$pkg eventPkg=${eventPkg ?: "null"}" +
                " cls=${cls.ifBlank { "null" }} fg=${foreground ?: "null"}"
        )
    }

    private fun launchRule(
        r: Rule,
        pkg: String,
        now: Long,
        bundleGate: Boolean = false,
        skipForegroundCheck: Boolean = false
    ): Boolean {
        // 抓取器正在目标包上时，任何入口（事件 / watcher / 延迟重试）都不拉起。
        if (BuildConfig.PREVIEW && CaptureSession.isActive() && CaptureSession.targetPkg() == pkg) {
            return false
        }
        // 单条路径的执行前兜底：已知前台不是来源包就绝不拉起。整组目标在
        // 同一拍里连续启动时，第一发之后前台可能已经变成目标，因此后续发
        // 跳过这项检查；来源包已经由同一拍的引擎判断过。
        if (!skipForegroundCheck) {
            val foreground = foregroundPackage()
            if (foreground != null && foreground != pkg) return false
        }
        if (r.targetValue.isEmpty()) return false
        // 正式版不执行命令目标；旧命令规则保留数据但不触发。
        if (!BuildConfig.PREVIEW && r.targetKind == "cmd") {
            Log.add("Skip preview-only target kind: ${r.targetKind}")
            return false
        }
        if (TargetRules.isSameSourcePage("app", pkg, r.targetKind, r.targetValue, pkg)) {
            Log.add("Skip target is same source page: $pkg")
            return false
        }
        // 来源级总门闩已经决定“这一组全部执行”，就不再按单条规则重复
        // 过滤标记；单条旧路径仍保留原来的标记校验。
        val allowed = bundleGate || r.markIds.isEmpty() || screenContains(r.markIds, pkg)
        if (!allowed) {
            Log.add("Skip (marks not matched): $pkg")
            return false
        }

        // 只在锁内做 250ms 规则级去重占位，真正的 startActivity / Shizuku / su
        // 调用放到锁外，避免特权启动等待阻塞其它线程的规则判定与无障碍回调。
        val key = ruleKey(r)
        synchronized(launchGateLock) {
            if (gate.blocks(key, now)) return false
            gate.onLaunch(key, now)
        }

        if (!launch(r.targetKind, r.targetValue)) return false

        // 只有 startActivity 真正接受后才算 Hit，避免“日志说命中、实际没起来”。
        val hitWhy = if (bundleGate) "source gate" else if (r.markIds.isEmpty()) "no marks: direct" else "marks matched"
        val hitSig = DiagDedup.signature(pkg, r.targetValue, hitWhy)
        if (diagOnce("hit", hitSig)) {
            Log.add("Hit $pkg -> ${r.targetValue} ($hitWhy)")
        }
        return true
    }

    /** 同应用活动目标的前台判定必须精确到 Activity，不能只看包名。 */
    private fun guardTargetPackage(r: Rule): String? =
        Actions.targetPackage(r.targetKind, r.targetValue)
            .takeIf { it.isNotBlank() }

    private fun guardTargetClass(r: Rule): String? {
        if (r.targetKind != "activity") return null
        val pkg = r.targetValue.substringBefore("/").trim()
        val cls = r.targetValue.substringAfter("/", "").trim()
        if (pkg.isEmpty() || cls.isEmpty()) return null
        return when {
            cls.startsWith(".") -> pkg + cls
            cls.startsWith(pkg) -> cls
            cls.contains(".") -> cls
            else -> "$pkg.$cls"
        }
    }

    private fun ruleKey(r: Rule): String =
        "${r.id}|${r.sourceKind}|${r.sourceValue}|${r.targetKind}|${r.targetValue}"

    /** 控件标记只在“这一页”生效：节点选择器命中任意一个标记才放行。 */
    private fun screenContains(ids: List<String>, pkg: String): Boolean {
        if (ids.isEmpty()) return false
        val marks = Store.marks(this)
        val nodeMarks = MarkMatch.nodeMarks(marks, ids, pkg)
        if (nodeMarks.isEmpty()) return false
        val snapshot = nodeSnapshotFor(pkg) ?: return false
        val hit = MarkMatch.firstNodeHit(
            marks, ids, snapshot, pkg, resources.displayMetrics.density,
            currentActivity = watchActivityClass(pkg)
        ) ?: return false
        val ruleSig = DiagDedup.signature(
            pkg, hit.mark.id, hit.match.strategy.name.lowercase(),
            hit.match.index, hit.match.visible, hit.match.clickable
        )
        if (diagOnce("rule", ruleSig)) {
            Log.add(
                "NodeMatch: rule pkg=$pkg mark=${hit.mark.id}" +
                    " strategy=${hit.match.strategy.name.lowercase()}" +
                    " index=${hit.match.index} visible=${hit.match.visible}" +
                    " clickable=${hit.match.clickable} elapsed=${snapshot.stats.elapsedMs}"
            )
        }
        return true
    }

    /**
     * 同一来源包 800ms 内复用快照；窗口事件、标记变更会清空。
     * 快照只从 [captureRoot] 读取目标包应用窗口，不碰自身 / systemui / 其他包。
     */
    @Synchronized
    private fun nodeSnapshotFor(pkg: String): NodeSnapshot? {
        val clean = pkg.trim()
        if (clean.isEmpty()) return null
        val now = SystemClock.elapsedRealtime()
        val cachedAt = nodeSnapAt
        val lastElapsed = nodeSnap?.stats?.elapsedMs ?: 0L
        if (NodeThrottle.cachedSnapshotFresh(now, cachedAt, lastElapsed)) {
            if (nodeSnapPkg == clean) return nodeSnap
        }

        val root = runCatching { captureRoot(clean) }.getOrNull()
        if (root == null) {
            nodeSnapPkg = clean
            nodeSnapAt = now
            nodeSnap = null
            if (diagOnce("snap", clean)) {
                Log.add("NodeMatch: snapshot unavailable pkg=$clean")
            }
            return null
        }

        val snapshot = NodeSnapshot.fromRoot(root, clean, packageName)
        nodeSnapPkg = clean
        nodeSnapAt = now
        nodeSnap = snapshot
        if (NodeThrottle.shouldLogSlow(snapshot.stats.elapsedMs, snapshot.nodes.size)) {
            Log.add(
                "NodeMatch: slow snapshot pkg=$clean elapsed=${snapshot.stats.elapsedMs}ms" +
                    " nodes=${snapshot.nodes.size} truncated=${snapshot.stats.truncated}"
            )
        }
        return snapshot
    }

    /** 当前真正可见且在用的来源窗口根节点；找不到或焦点在别的应用就返回 null。 */
    private fun sourceWindowRoot(pkg: String): android.view.accessibility.AccessibilityNodeInfo? {
        // focused 的应用窗口才是当前用户看到的页面。rootInActiveWindow 在
        // 刚切换应用时可能还停留在上一个包，必须先用 focused 窗口校验。
        val focusedPkg = focusedApplicationPackage()
        if (focusedPkg != null && focusedPkg != pkg) return null

        val active = runCatching { rootInActiveWindow }.getOrNull()
        if (active?.packageName?.toString() == pkg) {
            // 没有 focused 应用窗口可参考时（ROM 不上报 isFocused），才信 root。
            return active
        }

        // IME / 系统弹窗会让 rootInActiveWindow 指向别的包；只在 active /
        // focused 的来源窗口里找，不再碰后台窗口。
        return runCatching { windows }.getOrNull()?.firstNotNullOfOrNull { w ->
            val focused = w.isFocused || w.isActive
            if (!focused) return@firstNotNullOfOrNull null
            val root = runCatching { w.root }.getOrNull()
            root?.takeIf { it.packageName?.toString() == pkg }
        }
    }

    /**
     * 抓取会话专用：只在根节点确实属于目标包时返回，避免把 AppReplacer
     * 自己或系统弹窗 / 输入法当成抓取目标。取不到时返回 null，不抛异常。
     */
    fun captureRoot(pkg: String): android.view.accessibility.AccessibilityNodeInfo? {
        val clean = pkg.trim()
        if (clean.isEmpty()) return null
        val root = sourceWindowRoot(clean) ?: return null
        val rootPkg = runCatching { root.packageName?.toString() }.getOrNull()
        return root.takeIf { rootPkg == clean }
    }

    /**
     * 当前目标 Activity 类名。顺序按约定：
     * windows 中该包 active TYPE_APPLICATION 的 root className → recentEventClass
     * → ActivityProbe.cachedClass。框架 View 类名不作为 Activity 返回，继续回退。
     */
    fun captureActivityClass(pkg: String): String? {
        val clean = pkg.trim()
        if (clean.isEmpty()) return null
        val windowClass = runCatching {
            windows.firstOrNull { w ->
                w.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
                    w.isActive &&
                    runCatching { w.root?.packageName?.toString() }.getOrNull() == clean
            }?.root?.className?.toString()
        }.getOrNull()
        return normalizeCaptureActivity(clean, windowClass)
            ?: normalizeCaptureActivity(clean, recentEventClass(clean))
            ?: normalizeCaptureActivity(clean, ActivityProbe.cachedClass(clean))
    }

    fun normalizeCaptureActivity(pkg: String, raw: String?): String? =
        normalizeCaptureActivityClass(pkg, raw)

    /** 只认真正 active / focused 的窗口；读取不到时再退回 UsageAccess 和上一次已知前台。 */
    private fun foregroundPackage(): String? {
        // 事件路径和 watch 路径必须用同一套前台定义，避免 root 缓存和 focused
        // 窗口不一致时一边认为还在来源、另一边已经跳到目标。
        val focused = focusedApplicationPackage()
        if (focused != null) {
            lastForegroundPkg = focused
            return focused
        }
        val rootPkg = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (!rootPkg.isNullOrBlank()) {
            lastForegroundPkg = rootPkg
            return rootPkg
        }
        val windowPkg = runCatching {
            (windows.firstOrNull { it.isFocused } ?: windows.firstOrNull { it.isActive })
                ?.root?.packageName?.toString()
        }.getOrNull()
        if (!windowPkg.isNullOrBlank()) {
            lastForegroundPkg = windowPkg
            return windowPkg
        }
        val usagePkg = runCatching { UsageAccess.currentForegroundPackage(this) }.getOrNull()
        if (!usagePkg.isNullOrBlank()) {
            lastForegroundPkg = usagePkg
            return usagePkg
        }
        return lastForegroundPkg
    }


    /** 来源包是不是 HOME / 桌面。缓存一次，避免 20ms 轮询反复查 PackageManager。 */
    private fun isHomeSource(pkg: String): Boolean {
        val cached = homePkgSet ?: runCatching {
            val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            val all = packageManager.queryIntentActivities(intent, 0)
                .mapNotNull { it.activityInfo?.packageName }
                .toSet()
            val default = packageManager.resolveActivity(
                intent, PackageManager.MATCH_DEFAULT_ONLY
            )?.activityInfo?.packageName
            if (default.isNullOrBlank()) all else all + default
        }.getOrElse { emptySet() }.also { homePkgSet = it }
        return pkg in cached
    }

    private fun launch(kind: String, target: String): Boolean =
        Actions.launch(this, kind, target)

    override fun onInterrupt() {}
}
