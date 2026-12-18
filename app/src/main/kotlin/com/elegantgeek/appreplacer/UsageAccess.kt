package com.elegantgeek.appreplacer

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process
import android.provider.Settings

/**
 * “使用情况访问”是特殊应用权限，不是运行时权限：
 * 只能由用户在系统设置里手动授予，不能靠 requestPermissions 弹窗。
 *
 * 这里只做两件事：
 * 1. 检查当前是否已授权；
 * 2. 在需要活动页来源时，从 UsageEvents 里补当前 Activity 类名。
 *
 * 无障碍事件里的 className 经常是容器类，不能稳定代表 Activity；
 * UsageEvents 是补充来源，不是替代品。
 */
object UsageAccess {
    data class ActivityEvent(
        val time: Long,
        val type: Int,
        val typeName: String,
        val pkg: String,
        val cls: String
    )

    fun granted(context: Context): Boolean = try {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as? AppOpsManager
            ?: return false
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        mode == AppOpsManager.MODE_ALLOWED
    } catch (_: Throwable) {
        false
    }

    fun openSettings(context: Context) {
        val direct = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { context.startActivity(direct); true }.getOrDefault(false)) return
        runCatching {
            context.startActivity(
                Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /**
     * 查询最近 3 分钟，取该包最后一次进入前台的 Activity 类名。
     * 目标页停留超过 60 秒时也不会立刻丢掉类名；更久则交给 ActivityProbe。
     * API 29 以下 UsageEvents 不暴露 className，返回 null，让调用方回退到无障碍事件。
     */
    /**
     * 诊断日志用：返回指定包最近一段时间的 UsageEvents 原始活动记录。
     * 不参与判断，只在日志里展示，方便对比“无障碍类名”和“UsageStats 类名”。
     */
    fun recentActivityEvents(
        context: Context,
        pkg: String,
        sinceMs: Long = 180_000L,
        limit: Int = 8
    ): List<ActivityEvent> {
        if (pkg.isBlank() || !granted(context)) return emptyList()
        return try {
            val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return emptyList()
            val end = System.currentTimeMillis()
            val events = manager.queryEvents(end - sinceMs.coerceAtLeast(0L), end)
            val event = UsageEvents.Event()
            val out = ArrayList<ActivityEvent>()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.packageName != pkg) continue
                val cls = event.className?.trim().orEmpty()
                out.add(
                    ActivityEvent(
                        time = event.timeStamp,
                        type = event.eventType,
                        typeName = eventTypeName(event.eventType),
                        pkg = event.packageName,
                        cls = cls
                    )
                )
            }
            out.takeLast(limit.coerceIn(1, 24))
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun eventTypeName(type: Int): String = when (type) {
        1 -> "MOVE_TO_FOREGROUND/ACTIVITY_RESUMED"
        2 -> "MOVE_TO_BACKGROUND/ACTIVITY_PAUSED"
        23 -> "ACTIVITY_STOPPED"
        24 -> "ACTIVITY_DESTROYED"
        25 -> "FLUSH_TO_DISK"
        26 -> "DEVICE_SHUTDOWN"
        else -> "TYPE_$type"
    }

    fun currentActivityClass(context: Context, pkg: String): String? {
        if (pkg.isBlank() || !granted(context) || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        return try {
            val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return null
            val end = System.currentTimeMillis()
            val events = manager.queryEvents(end - 180_000L, end)
            val event = UsageEvents.Event()
            var best: String? = null
            var bestAt = 0L
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.packageName != pkg) continue
                if (event.eventType != UsageEvents.Event.MOVE_TO_FOREGROUND) continue
                val className = event.className?.trim().orEmpty()
                if (className.isNotEmpty() && event.timeStamp >= bestAt) {
                    best = className
                    bestAt = event.timeStamp
                }
            }
            best
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * 无障碍拿不到 rootInActiveWindow 时的最后兜底。只看最近 10 秒，避免
     * 一分钟前的旧前台包把当前页面误判成来源页。
     */
    fun currentForegroundPackage(context: Context): String? {
        if (!granted(context)) return null
        return try {
            val manager = context.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
                ?: return null
            val end = System.currentTimeMillis()
            val events = manager.queryEvents(end - 10_000L, end)
            val event = UsageEvents.Event()
            var best: String? = null
            var bestAt = 0L
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND &&
                    event.timeStamp >= bestAt && event.packageName.isNotBlank()
                ) {
                    best = event.packageName
                    bestAt = event.timeStamp
                }
            }
            best
        } catch (_: Throwable) {
            null
        }
    }
}
