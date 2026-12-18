package com.elegantgeek.appreplacer

import android.content.Context
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 诊断用的顶层 Activity 探针。
 *
 * 无障碍事件经常只给包名，UsageStats 的 className 也可能为空或过期；
 * Shizuku / Root 下的 `dumpsys activity activities` 能给出当前 resumed
 * Activity 的完整组件名，用来补上“同包页面到底是目标页还是来源页”的证据。
 *
 * 这里只做异步采样，绝不阻塞 20ms 的引擎轮询；结果按包缓存，失败也缓存，
 * 避免同一秒内反复起 shell。
 */
object ActivityProbe {
    data class Snapshot(
        val pkg: String,
        val top: String?,
        val raw: String,
        val source: String,
        val at: Long
    )

    private const val REQUEST_THROTTLE_MS = 3_000L
    private const val SUCCESS_CACHE_MS = 8_000L
    private const val FAILURE_CACHE_MS = 30_000L
    private const val FAILURE_MERGE_WINDOW_MS = 3_000L
    private const val FAILURE_MERGE_MAX_PKGS = 5
    private const val COMMAND =
        "dumpsys activity activities | grep -E 'topResumedActivity|mResumedActivity|ResumedActivity' | head -n 8"

    private val cache = ConcurrentHashMap<String, Snapshot>()
    private val running = ConcurrentHashMap<String, Boolean>()
    private val failures = ConcurrentHashMap<String, Long>()
    @Volatile private var lastFailureMergeAt = 0L
    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "AppReplacer-activity-probe").apply { isDaemon = true }
    }

    internal fun isFailureSource(source: String): Boolean =
        source == "unavailable" || source == "error"

    /** 成功快照 8s；失败快照 30s，避免无权限状态下每 3 秒刷一条 unavailable。 */
    internal fun cacheTtl(source: String): Long =
        if (isFailureSource(source)) FAILURE_CACHE_MS else SUCCESS_CACHE_MS

    /** 节流按快照来源区分：失败快照在 30s 退避窗口内不再发请求，成功快照仍走 3s 节流。 */
    internal fun shouldThrottle(last: Snapshot?, now: Long): Boolean {
        if (last == null) return false
        val age = now - last.at
        val ttl = if (isFailureSource(last.source)) FAILURE_CACHE_MS else REQUEST_THROTTLE_MS
        return age in 0..ttl
    }

    /** 批量失败合并行：数量 + 包名列表，超长截断。纯函数便于单测。 */
    internal fun mergeFailureMessage(pkgs: List<String>, maxShown: Int = FAILURE_MERGE_MAX_PKGS): String {
        val shown = pkgs.take(maxShown)
        val suffix = if (pkgs.size > maxShown) "…" else ""
        return "Activity probe unavailable: ${pkgs.size} 包 (${shown.joinToString(", ")})$suffix"
    }

    /** 最近一次探针结果；超过来源对应 TTL 视为过期，不再参与判断。 */
    fun cached(pkg: String, maxAgeMs: Long = 0L): Snapshot? {
        val snap = cache[pkg] ?: return null
        val age = System.currentTimeMillis() - snap.at
        val ttl = if (maxAgeMs > 0L) maxAgeMs else cacheTtl(snap.source)
        return if (age in 0..ttl) snap else null
    }

    fun cachedClass(pkg: String, maxAgeMs: Long = 0L): String? =
        cached(pkg, maxAgeMs)?.top
            ?.takeIf { it.substringBefore("/", "") == pkg }
            ?.substringAfter("/", "")
            ?.takeIf { it.isNotBlank() }

    /** 异步请求一次探针；失败快照 30s 内退避，成功快照 3s 内节流。 */
    fun request(ctx: Context, pkg: String) {
        val clean = pkg.trim()
        if (clean.isEmpty()) return
        val now = System.currentTimeMillis()
        if (shouldThrottle(cache[clean], now)) return
        if (running.putIfAbsent(clean, true) != null) return
        val app = ctx.applicationContext
        executor.execute {
            try {
                val result = PrivilegeLaunch.shell(app, COMMAND, 2_500L)
                val stamp = System.currentTimeMillis()
                if (result == null || result.output.isBlank()) {
                    cache[clean] = Snapshot(clean, null, "", "unavailable", stamp)
                    recordFailure(clean, stamp)
                    return@execute
                }
                val top = parseTopActivity(result.output, clean)
                val raw = result.output.lineSequence()
                    .filter { it.isNotBlank() && (it.contains("ActivityRecord") || it.contains("ResumedActivity")) }
                    .take(6)
                    .joinToString(" || ")
                cache[clean] = Snapshot(clean, top, raw, result.source, stamp)
                Log.add(
                    "Activity probe[$clean] (${result.source}): top=${top ?: "null"}" +
                        if (raw.isBlank()) "" else " raw=${raw.take(260)}"
                )
            } catch (t: Throwable) {
                val stamp = System.currentTimeMillis()
                cache[clean] = Snapshot(clean, null, "", "error", stamp)
                recordFailure(clean, stamp)
            } finally {
                running.remove(clean)
            }
        }
    }

    /** 失败包名先入合并批；跨过合并窗口就把本批失败合成一条日志写出。 */
    private fun recordFailure(pkg: String, now: Long) {
        failures[pkg] = now
        if (now - lastFailureMergeAt >= FAILURE_MERGE_WINDOW_MS) {
            drainFailures(now)
        }
    }

    private fun drainFailures(now: Long) {
        if (failures.isEmpty()) return
        val pkgs = failures.keys.sorted()
        failures.clear()
        lastFailureMergeAt = now
        Log.add(mergeFailureMessage(pkgs))
    }

    /**
     * 从 `dumpsys activity activities` 的相关行里取当前顶部 Activity。
     * 优先 topResumedActivity，其次 mResumedActivity / ResumedActivity；
     * 有目标包时优先取该包，避免多窗口下取到系统弹窗的 Activity。
     */
    internal fun parseTopActivity(output: String, wantedPkg: String? = null): String? {
        val records = output.lineSequence().mapNotNull { line ->
            val trimmed = line.trim()
            val rank = when {
                trimmed.contains("topResumedActivity") -> 0
                trimmed.contains("mResumedActivity") -> 1
                trimmed.contains("ResumedActivity") -> 2
                else -> 3
            }
            val match = ACTIVITY_RECORD.find(trimmed) ?: return@mapNotNull null
            val pkg = match.groupValues[1].trim()
            val cls = normalizeClass(pkg, match.groupValues[2].trim())
            if (pkg.isBlank() || cls.isBlank()) return@mapNotNull null
            Triple("$pkg/$cls", pkg, rank)
        }.toList()

        val preferred = if (wantedPkg.isNullOrBlank()) records
        else records.filter { it.second == wantedPkg }
        return (preferred.ifEmpty { records }).minByOrNull { it.third }?.first
    }

    private fun normalizeClass(pkg: String, cls: String): String = when {
        cls.startsWith(".") -> pkg + cls
        cls.startsWith(pkg) -> cls
        cls.contains(".") -> cls
        else -> "$pkg.$cls"
    }

    private val ACTIVITY_RECORD =
        Regex("ActivityRecord\\{[^}]*\\s(?:u\\d+\\s+)?([A-Za-z0-9_.]+)/([A-Za-z0-9_.$]+)")
}
