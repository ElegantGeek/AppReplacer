package com.elegantgeek.appreplacer

/**
 * 控件标记匹配：只按节点选择器命中，不再有文字匹配路径。
 * 旧纯文字标记已在读取时过滤，不会进入这里。
 */
object MarkMatch {

    /** 节点标记入口：只返回启用、属于当前来源应用、且带 selector 的控件。 */
    fun nodeMarks(marks: List<Mark>, ids: List<String>, pkg: String? = null): List<Mark> {
        if (ids.isEmpty()) return emptyList()
        val byId = marks.associateBy { it.id }
        return ids.asSequence()
            .mapNotNull { byId[it] }
            .filter { it.enabled && (pkg == null || it.pkg == pkg) && it.selector != null }
            .distinctBy { it.id }
            .toList()
    }

    /** 来源应用下全部启用且有效的控件。 */
    fun enabledNodeMarks(marks: List<Mark>, pkg: String): List<Mark> =
        marks.filter { it.enabled && it.pkg == pkg && it.selector != null }

    /** 按 ids 顺序尝试节点匹配；返回第一个命中的标记和节点。 */
    fun firstNodeHit(
        marks: List<Mark>,
        ids: List<String>,
        snapshot: NodeSnapshot,
        pkg: String? = null,
        density: Float = 1f,
        currentActivity: String? = null
    ): NodeHit? {
        for (mark in nodeMarks(marks, ids, pkg)) {
            val match = NodeMatcher.match(mark.selector, snapshot, density, currentActivity) ?: continue
            return NodeHit(mark, match)
        }
        return null
    }
}

/** 节点命中结果；mark 用于日志和规则回传，match 带策略、置信度与节点信息。 */
data class NodeHit(val mark: Mark, val match: NodeMatcher.Match)
