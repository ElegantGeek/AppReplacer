package com.appreplacer.app

/**
 * 一次抓取会话的结果，供 UI 确认后转成 Mark。
 *
 * selector 与 node 都保留：node 用于确认页展示完整信息，selector 是真正写入
 * Store 的匹配数据。
 */
data class CaptureResult(
    val pkg: String,
    val activity: String?,
    val node: NodeSnapshot.Node,
    val selector: NodeSelector,
    val exportedAt: Long
) {

    /**
     * 生成节点标记：
     * - 节点本身有文字 → `both`，旧文字匹配仍可用，节点匹配优先；
     * - 节点没有文字 → `node`，不能让空字符串进入旧的 wanted 列表。
     */
    fun toMark(
        id: String,
        appLabel: String,
        note: String = "",
        enabled: Boolean = true
    ): Mark {
        val kind = if (node.text.isNotBlank()) Mark.KIND_BOTH else Mark.KIND_NODE
        return Mark(
            id = id,
            pkg = pkg,
            appLabel = appLabel,
            text = node.text,
            note = note,
            enabled = enabled,
            markKind = kind,
            selector = selector
        )
    }

    companion object {
        fun from(
            pkg: String,
            activity: String?,
            node: NodeSnapshot.Node,
            capturedAt: Long = System.currentTimeMillis()
        ): CaptureResult = CaptureResult(
            pkg = pkg,
            activity = activity,
            node = node,
            selector = NodeSelector.fromSnapshot(node, activity, capturedAt).copy(packageName = pkg),
            exportedAt = capturedAt
        )
    }
}
