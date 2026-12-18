package com.appreplacer.app

/**
 * Mark matching is intentionally pure: the service collects page text and this
 * object decides which marks can match.  Keeping it here makes the disabled /
 * missing-mark behaviour testable without an AccessibilityService.
 */
object MarkMatch {

    fun wanted(marks: List<Mark>, ids: List<String>, pkg: String? = null): List<String> {
        if (ids.isEmpty()) return emptyList()
        val byId = marks.associateBy { it.id }
        return ids.asSequence()
            .mapNotNull { byId[it] }
            .filter { it.enabled && (pkg == null || it.pkg == pkg) }
            // node-only 标记只按控件命中，哪怕它保留了节点文字，也不能进入
            // 旧的全页文字匹配；both 标记仍保留文字兜底。
            .filter { it.normalizedMarkKind() != Mark.KIND_NODE }
            .map { it.text.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
    }

    fun contains(wanted: List<String>, page: String): Boolean {
        if (wanted.isEmpty() || page.isBlank()) return false
        val normalized = page.lowercase()
        return wanted.any { normalized.contains(it) }
    }

    /** 返回第一个命中的标记文字；没有命中返回 null。 */
    fun firstHit(marks: List<Mark>, ids: List<String>, page: String, pkg: String? = null): String? {
        val wanted = wanted(marks, ids, pkg)
        if (wanted.isEmpty() || page.isBlank()) return null
        val normalized = page.lowercase()
        return wanted.firstOrNull { normalized.contains(it) }
    }

    /** 自动跳转唯一门闩：必须选了标记、标记仍启用、属于当前来源应用、且当前页文字命中。 */
    fun allows(marks: List<Mark>, ids: List<String>, page: String, pkg: String? = null): Boolean =
        firstHit(marks, ids, page, pkg) != null

    /** 节点标记入口：只返回启用、属于当前来源应用、且带 selector 的 node/both 标记。 */
    fun nodeMarks(marks: List<Mark>, ids: List<String>, pkg: String? = null): List<Mark> {
        if (ids.isEmpty()) return emptyList()
        val byId = marks.associateBy { it.id }
        return ids.asSequence()
            .mapNotNull { byId[it] }
            .filter {
                it.enabled &&
                    (pkg == null || it.pkg == pkg) &&
                    it.normalizedMarkKind() != Mark.KIND_TEXT &&
                    it.selector != null
            }
            .toList()
    }

    /** 按 ids 顺序尝试节点匹配；返回第一个命中的标记和节点。 */
    fun firstNodeHit(
        marks: List<Mark>,
        ids: List<String>,
        snapshot: NodeSnapshot,
        pkg: String? = null,
        density: Float = 1f
    ): NodeHit? {
        for (mark in nodeMarks(marks, ids, pkg)) {
            val match = NodeMatcher.match(mark.selector, snapshot, density) ?: continue
            return NodeHit(mark, match)
        }
        return null
    }
}

/** 节点命中结果；mark 用于日志和规则回传，match 带策略、置信度与节点信息。 */
data class NodeHit(val mark: Mark, val match: NodeMatcher.Match)
