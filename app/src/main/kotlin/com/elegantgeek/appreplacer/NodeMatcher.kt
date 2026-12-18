package com.elegantgeek.appreplacer

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 节点选择器的纯函数匹配器。
 *
 * 策略优先级固定：viewId 全等 → text 全等 → text 包含 → contentDescription
 * 全等 → className + bounds 近似（±8dp）。同一策略内优先取第一个可见且
 * clickable 的节点；没有 clickable 再取第一个可见节点。空 selector / 空快照
 * 返回 null，不抛异常。
 */
object NodeMatcher {
    const val BOUNDS_TOLERANCE_DP = 8f

    enum class Strategy {
        VIEW_ID,
        TEXT_EXACT,
        TEXT_CONTAINS,
        CONTENT_DESCRIPTION,
        CLASS_BOUNDS
    }

    data class Match(
        val index: Int,
        val strategy: Strategy,
        val confidence: Float,
        val visible: Boolean,
        val clickable: Boolean,
        val node: NodeSnapshot.Node
    )

    /**
     * @param density 像素 / dp 比例；Android 调用方传 `resources.displayMetrics.density`。
     *                默认 1f 只适合纯逻辑测试，不能直接代表真机 dp。
     */
    fun match(
        selector: NodeSelector?,
        snapshot: NodeSnapshot?,
        density: Float = 1f,
        currentActivity: String? = null
    ): Match? {
        if (selector == null || snapshot == null || !selector.isUsable()) return null
        if (snapshot.nodes.isEmpty()) return null
        if (selector.packageName.isNotBlank() && snapshot.nodes.none { it.pkg == selector.packageName }) {
            return null
        }
        // selector 抓自哪个 Activity，就只在那个 Activity 里匹配；旧数据或读不到
        // 当前类名（null / 空）时保持放宽，避免整条规则静默失效。
        val expectedActivity = selector.activityKey()
        val actualActivity = NodeSelector.normalizeActivity(selector.packageName, currentActivity)
        if (expectedActivity.isNotBlank() && actualActivity.isNotBlank() &&
            expectedActivity != actualActivity
        ) return null

        val nodes = snapshot.nodes
        pick(
            nodes.filter { selector.viewId.isNotBlank() && it.viewId == selector.viewId },
            Strategy.VIEW_ID,
            1.0f
        )?.let { return it }

        pick(
            nodes.filter { selector.text.isNotBlank() && it.text == selector.text },
            Strategy.TEXT_EXACT,
            0.92f
        )?.let { return it }

        pick(
            nodes.filter {
                selector.text.isNotBlank() &&
                    it.text != selector.text &&
                    it.text.contains(selector.text, ignoreCase = true)
            },
            Strategy.TEXT_CONTAINS,
            0.74f
        )?.let { return it }

        pick(
            nodes.filter {
                selector.contentDescription.isNotBlank() &&
                    it.desc == selector.contentDescription
            },
            Strategy.CONTENT_DESCRIPTION,
            0.66f
        )?.let { return it }

        val tolerance = (BOUNDS_TOLERANCE_DP * density).roundToInt().coerceAtLeast(0)
        pick(
            nodes.filter { node ->
                selector.className.isNotBlank() &&
                    selector.bounds.size == 4 &&
                    node.className == selector.className &&
                    node.bounds.size == 4 &&
                    boundsApprox(node.bounds, selector.bounds, tolerance)
            },
            Strategy.CLASS_BOUNDS,
            0.45f
        )?.let { return it }

        return null
    }

    private fun pick(
        candidates: List<NodeSnapshot.Node>,
        strategy: Strategy,
        confidence: Float
    ): Match? {
        if (candidates.isEmpty()) return null
        val visible = candidates.filter { it.visible }.sortedBy { it.index }
        if (visible.isEmpty()) return null
        val node = visible.firstOrNull { it.clickable } ?: visible.first()
        return Match(
            index = node.index,
            strategy = strategy,
            confidence = confidence,
            visible = node.visible,
            clickable = node.clickable,
            node = node
        )
    }

    private fun boundsApprox(a: List<Int>, b: List<Int>, tolerance: Int): Boolean =
        a.size == 4 && b.size == 4 &&
            abs(a[0] - b[0]) <= tolerance &&
            abs(a[1] - b[1]) <= tolerance &&
            abs(a[2] - b[2]) <= tolerance &&
            abs(a[3] - b[3]) <= tolerance
}
