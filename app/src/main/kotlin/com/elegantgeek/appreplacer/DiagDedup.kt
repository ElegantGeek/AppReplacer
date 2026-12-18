package com.elegantgeek.appreplacer

/**
 * 诊断日志的“签名 + 心跳”去重闸门。纯函数，状态由调用方持有，便于单测与离线回放对齐。
 *
 * 同一签名在心跳窗口内只写一次；签名首次出现或超过心跳才放行。签名只取身份字段，
 * 不带 age / elapsed / 时间戳这类每拍抖动值。
 */
internal object DiagDedup {

    /** 同签名默认心跳：静止状态最多 60 秒一条。 */
    const val HEARTBEAT_MS = 60_000L

    /**
     * @param last 调用方持有的「签名 -> 上次写出时间」表。
     * @return 第一分量：是否应写出；第二分量：更新后的时间戳表（未放行时原样返回）。
     */
    fun shouldEmit(
        last: Map<String, Long>,
        sig: String,
        now: Long,
        heartbeatMs: Long = HEARTBEAT_MS
    ): Pair<Boolean, Map<String, Long>> {
        val lastAt = last[sig]
        if (lastAt != null && now - lastAt < heartbeatMs) return false to last
        val next = HashMap(last)
        next[sig] = now
        return true to next
    }

    /**
     * 会话级签名去重：同一签名只写一次，状态未变不再重复；签名变化才放行。
     * @return 第一分量：是否应写出；第二分量：更新后的签名表。
     */
    fun shouldEmitOnce(last: Set<String>, sig: String): Pair<Boolean, Set<String>> {
        if (sig in last) return false to last
        return true to last + sig
    }

    /** 拼接去重签名；null 归一为 "null"，避免不同空值产生不同签名。 */
    fun signature(vararg parts: Any?): String =
        parts.joinToString("|") { it?.toString() ?: "null" }
}
