package com.elegantgeek.appreplacer

import android.content.Context
import android.os.Handler
import android.os.Looper

/**
 * 抓取会话的唯一状态机。UI 入口由 G3 调 armNode/armActivity；真正的
 * 悬浮球只在目标包到达前台后延迟出现，不在 AppReplacer 自己的页面上出现。
 *
 * 同一时间只允许一个会话；新 arm 覆盖旧会话并先清理旧窗口。
 */
object CaptureSession {

    enum class Mode { NODE, ACTIVITY }

    internal const val TRIGGER_DELAY_MS = 900L
    internal const val SESSION_TIMEOUT_MS = 60_000L
    internal const val SESSION_MAX_MS = 5 * 60_000L

    private val main = Handler(Looper.getMainLooper())

    @Volatile private var active = false
    @Volatile private var currentMode: Mode? = null
    @Volatile private var currentPkg = ""
    @Volatile private var currentLabel = ""
    @Volatile private var currentActivity = ""
    @Volatile private var armedAt = 0L

    private var foregroundRequested = false
    private var triggerShown = false
    private var timeout: Runnable? = null
    private var pendingTrigger: Runnable? = null
    private var sessionCap: Runnable? = null

    fun armNode(ctx: Context, pkg: String, appLabel: String): Boolean =
        arm(ctx, Mode.NODE, pkg, appLabel)

    fun armActivity(ctx: Context, pkg: String, appLabel: String): Boolean =
        arm(ctx, Mode.ACTIVITY, pkg, appLabel)

    private fun arm(ctx: Context, mode: Mode, pkg: String, appLabel: String): Boolean {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            Log.add("Capture: arm rejected (off-main) pkg=${pkg.take(80)}")
            return false
        }
        if (SwapService.instance == null) {
            Log.add("Capture: arm rejected (accessibility service not connected)")
            return false
        }
        val cleanPkg = pkg.trim()
        if (cleanPkg.isEmpty()) {
            Log.add("Capture: arm rejected (empty package)")
            return false
        }
        if (cleanPkg == ctx.packageName) {
            Log.add("Capture: arm rejected (target is AppReplacer itself)")
            return false
        }

        // 新会话覆盖旧会话；先撤销旧窗口，避免残留两个球/两个面板。
        cancelNow("replace")

        active = true
        currentMode = mode
        currentPkg = cleanPkg
        currentLabel = appLabel.trim()
        currentActivity = ""
        armedAt = System.currentTimeMillis()
        foregroundRequested = false
        triggerShown = false
        armTimeout(cleanPkg)

        Log.add(
            "Capture: arm mode=${mode.name.lowercase()} pkg=$cleanPkg" +
                " label=${currentLabel.ifBlank { "-" }}"
        )
        return true
    }

    private fun armTimeout(pkg: String) {
        timeout?.let { main.removeCallbacks(it) }
        val task = Runnable {
            if (active && currentPkg == pkg && !triggerShown) {
                Log.add("Capture: timeout waiting for $pkg")
                cancelNow("timeout")
            }
        }
        timeout = task
        main.postDelayed(task, SESSION_TIMEOUT_MS)
    }

    /** 球出现后的硬上限；避免用户忘记关闭，导致悬浮球长期驻留。 */
    private fun startSessionCap(pkg: String) {
        sessionCap?.let { main.removeCallbacks(it) }
        val task = Runnable {
            if (active && currentPkg == pkg && triggerShown) {
                Log.add("Capture: hard timeout pkg=$pkg")
                cancelNow("hard-timeout")
            }
        }
        sessionCap = task
        main.postDelayed(task, SESSION_MAX_MS)
    }

    fun cancel() {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cancelNow("cancel")
        } else {
            main.post { cancelNow("cancel") }
        }
    }

    /** 窗口确认/关闭/服务销毁都走这里；reason 只进日志，不写页面内容。 */
    internal fun cancel(reason: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            cancelNow(reason)
        } else {
            main.post { cancelNow(reason) }
        }
    }

    fun isActive(): Boolean = active

    fun mode(): Mode? = currentMode

    fun targetPkg(): String = currentPkg

    internal fun targetLabel(): String = currentLabel

    internal fun targetActivity(): String = currentActivity

    /**
     * 由 SwapService 的窗口状态分支调用。只在目标包确实到达前台后请求
     * 延迟显示触发球；重复的窗口事件不会重复排程。
     */
    internal fun onTargetForeground(service: SwapService, pkg: String, cls: String) {
        if (!active || pkg != currentPkg) return
        if (foregroundRequested || triggerShown) return
        foregroundRequested = true
        // 目标包已经到了，60 秒“等不到目标”的兜底不再适用。
        timeout?.let { main.removeCallbacks(it) }
        timeout = null
        val expectedPkg = currentPkg
        val expectedMode = currentMode
        Log.add(
            "Capture: target foreground pkg=$pkg cls=${cls.ifBlank { "-" }} mode=${expectedMode?.name?.lowercase() ?: "-"}"
        )

        val task = Runnable {
            if (!active || currentPkg != expectedPkg || !foregroundRequested) return@Runnable
            try {
                val root = service.captureRoot(expectedPkg)
                if (root == null) {
                    Log.add("Capture: target foreground but root unreadable pkg=$expectedPkg")
                    foregroundRequested = false
                    // 等到了目标包但窗口还没稳定：保留一个兜底，避免会话永久挂着。
                    armTimeout(expectedPkg)
                    return@Runnable
                }
                @Suppress("DEPRECATION")
                runCatching { root.recycle() }
                currentActivity = service.captureActivityClass(expectedPkg)
                    ?: service.normalizeCaptureActivity(expectedPkg, cls).orEmpty()
                if (!CaptureOverlay.showTrigger(service, expectedPkg, currentLabel)) {
                    Log.add("Capture: trigger show failed pkg=$expectedPkg")
                    cancelNow("trigger-show-failed")
                    return@Runnable
                }
                triggerShown = true
                startSessionCap(expectedPkg)
                Log.add("Capture: trigger shown pkg=$expectedPkg")
            } catch (e: Throwable) {
                Log.add("Capture: trigger failed pkg=$expectedPkg error=${e.javaClass.simpleName}")
                cancelNow("trigger-error")
            }
        }
        pendingTrigger = task
        main.postDelayed(task, TRIGGER_DELAY_MS)
    }

    /** 用户点“抓”球：打开查看器或活动面板。 */
    internal fun onTriggerTapped(service: SwapService) {
        if (!active) return
        val mode = currentMode ?: return
        val pkg = currentPkg
        if (pkg.isEmpty()) return
        Log.add("Capture: open ${mode.name.lowercase()} pkg=$pkg")
        try {
            val opened = when (mode) {
                Mode.NODE -> {
                    val activity = service.captureActivityClass(pkg) ?: currentActivity
                    currentActivity = activity
                    CaptureOverlay.showControl(service, pkg, currentLabel, activity)
                }
                Mode.ACTIVITY -> ActivityCaptureOverlay.showControl(service, pkg, currentLabel)
            }
            if (!opened) {
                Log.add("Capture: open failed pkg=$pkg mode=${mode.name.lowercase()}")
                finish("open_failed")
            }
        } catch (e: Throwable) {
            Log.add("Capture: open failed pkg=$pkg error=${e.javaClass.simpleName}")
            cancelNow("open-error")
        }
    }

    /** 确认完成后由浮层调用；等价于正常 session 结束。 */
    internal fun finish(reason: String = "confirm") {
        cancelNow(reason)
    }

    private fun cancelNow(reason: String) {
        if (!active && currentPkg.isEmpty()) {
            // 即使状态已经清空，也保证窗口被收掉，避免 show/hide 重入残留。
            CaptureOverlay.hideAll()
            ActivityCaptureOverlay.hideAll()
            return
        }
        val hadSession = active
        val pkg = currentPkg
        val mode = currentMode
        main.removeCallbacksAndMessages(null)
        timeout = null
        pendingTrigger = null
        sessionCap = null
        foregroundRequested = false
        triggerShown = false
        active = false
        currentMode = null
        currentPkg = ""
        currentLabel = ""
        currentActivity = ""
        armedAt = 0L

        CaptureOverlay.hideAll()
        ActivityCaptureOverlay.hideAll()
        if (hadSession) {
            Log.add(
                "Capture: end reason=$reason mode=${mode?.name?.lowercase() ?: "-"}" +
                    " pkg=${pkg.ifBlank { "-" }}"
            )
        }
    }
}
