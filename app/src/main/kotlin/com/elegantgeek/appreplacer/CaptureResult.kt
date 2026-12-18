package com.elegantgeek.appreplacer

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

    /** 生成控件识别：只按节点选择器匹配；text 仅作界面展示标签。 */
    fun toMark(
        id: String,
        appLabel: String,
        note: String = "",
        enabled: Boolean = true
    ): Mark = Mark(
        id = id,
        pkg = pkg,
        appLabel = appLabel,
        text = node.text.ifBlank { node.desc }.ifBlank { node.className.substringAfterLast('.') },
        note = note,
        enabled = enabled,
        selector = selector
    )

    companion object {
        /** 保存前去重：同一应用、同一页面与同一组可匹配字段视为同一控件。 */
        fun sameSelector(a: NodeSelector?, b: NodeSelector?): Boolean =
            a != null && b != null && a.fingerprint() == b.fingerprint()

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
