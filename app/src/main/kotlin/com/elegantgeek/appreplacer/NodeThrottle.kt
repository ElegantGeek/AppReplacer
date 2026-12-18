package com.elegantgeek.appreplacer

/**
 * 桌面快照的事件合并与慢日志分级。纯函数，不接触无障碍框架，便于单测。
 *
 * 策略：同一窗口的节点事件在合并窗口内只重建一次快照；上一次快照偏慢时
 * 合并窗口自适应拉长，避免 20ms 节拍反复遍历大窗口。规则始终用最新快照
 * 评估，允许短暂合并延迟，但不跳过任何判定。
 */
internal object NodeThrottle {

    /** 常规合并窗口。 */
    const val BASE_MERGE_MS = 150L

    /** 上一次快照偏慢时拉到的合并窗口上限。 */
    const val SLOW_MERGE_MS = 600L

    /** 超过该耗时判定为“慢快照”，触发自适应拉长。 */
    const val SLOW_SNAPSHOT_MS = 400L

    /** 慢日志阈值下限；按窗口节点数线性放宽，大窗口不再每次刷 slow。 */
    const val SLOW_THRESHOLD_FLOOR_MS = 80L
    const val SLOW_THRESHOLD_PER_NODE_MS = 3L

    /** 最近一次快照耗时 >400ms 时合并窗口拉到 600ms，否则 150ms。 */
    fun mergeWindow(lastElapsedMs: Long): Long =
        if (lastElapsedMs > SLOW_SNAPSHOT_MS) SLOW_MERGE_MS else BASE_MERGE_MS

    /** 缓存快照是否仍在合并窗口内可复用。 */
    fun cachedSnapshotFresh(now: Long, cachedAt: Long, lastElapsedMs: Long): Boolean {
        if (cachedAt == 0L) return false
        return now - cachedAt < mergeWindow(lastElapsedMs)
    }

    /** 慢日志阈值：max(80ms, nodes * 3ms)。 */
    fun slowThresholdMs(nodes: Int): Long =
        SLOW_THRESHOLD_FLOOR_MS.coerceAtLeast(nodes * SLOW_THRESHOLD_PER_NODE_MS.toLong())

    fun shouldLogSlow(elapsedMs: Long, nodes: Int): Boolean =
        elapsedMs > slowThresholdMs(nodes)
}
