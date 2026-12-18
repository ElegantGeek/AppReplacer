package com.elegantgeek.appreplacer

import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo

/**
 * 一棵可测试的原始节点树。
 *
 * Android 侧由 [AndroidRawNode] 适配 AccessibilityNodeInfo；单测可以直接
 * 用 [RawNodeData] 造树，不需要 Robolectric 或真实无障碍服务。
 */
interface RawNode {
    val packageName: String
    val className: String
    val viewId: String
    val text: String
    val contentDescription: String

    /** `[left, top, right, bottom]`，未知时为空列表。 */
    val bounds: List<Int>
    val clickable: Boolean
    val visible: Boolean
    val indexInParent: Int
    val childCount: Int

    fun child(index: Int): RawNode?

    /** 释放底层原生节点；纯数据实现为空操作。 */
    fun release() {}
}

/** 纯数据节点，供单测和后续离线分析使用。 */
data class RawNodeData(
    override val packageName: String = "",
    override val className: String = "",
    override val viewId: String = "",
    override val text: String = "",
    override val contentDescription: String = "",
    override val bounds: List<Int> = emptyList(),
    override val clickable: Boolean = false,
    override val visible: Boolean = true,
    override val indexInParent: Int = -1,
    val children: List<RawNodeData> = emptyList()
) : RawNode {
    override val childCount: Int get() = children.size
    override fun child(index: Int): RawNode? = children.getOrNull(index)
}

/**
 * 一次界面快照。
 *
 * 只保留目标包节点；自身包和 `com.android.systemui` 不进入快照。过滤时
 * 仍然向下遍历被过滤节点的子树，以接住悬浮窗 / 系统面板里跨包的目标节点。
 */
data class NodeSnapshot(
    val nodes: List<Node>,
    val stats: Stats
) {

    data class Node(
        val index: Int,
        val parent: Int,
        val depth: Int,
        val className: String,
        val viewId: String,
        val text: String,
        val desc: String,
        /** `[left, top, right, bottom]`，屏幕像素。 */
        val bounds: List<Int>,
        val clickable: Boolean,
        val visible: Boolean,
        val pkg: String,
        val indexInParent: Int = -1,
        val childCount: Int = 0,
        val children: List<Int> = emptyList()
    )

    data class Stats(
        val maxDepth: Int = 0,
        val droppedSelf: Int = 0,
        val droppedSystemUi: Int = 0,
        val droppedOther: Int = 0,
        val truncated: Boolean = false,
        val elapsedMs: Long = 0L
    )

    companion object {
        const val DEFAULT_MAX_NODES = 3000
        const val DEFAULT_MAX_DEPTH = 60
        const val SYSTEM_UI_PACKAGE = "com.android.systemui"

        fun empty(elapsedMs: Long = 0L): NodeSnapshot =
            NodeSnapshot(emptyList(), Stats(elapsedMs = elapsedMs))

        /**
         * 纯树构建入口。根为 null、根字段不可读或构建中遇到异常时返回空快照。
         */
        fun build(
            root: RawNode?,
            targetPkg: String,
            selfPkg: String,
            systemUiPkg: String = SYSTEM_UI_PACKAGE,
            maxNodes: Int = DEFAULT_MAX_NODES,
            maxDepth: Int = DEFAULT_MAX_DEPTH,
            elapsedMs: Long = 0L
        ): NodeSnapshot {
            if (root == null) return empty(elapsedMs)

            val out = ArrayList<Node>()
            var droppedSelf = 0
            var droppedSystemUi = 0
            var droppedOther = 0
            var maxDepthSeen = 0
            var truncated = false

            fun walk(raw: RawNode?, depth: Int, parentIndex: Int, indexInParent: Int, walkDepth: Int) {
                if (raw == null) return
                try {
                    // walkDepth 是绝对遍历深度，即使中间节点被包过滤也递增；
                    // depth 仍是进入快照后的相对深度，保持现有 UI / 测试语义。
                    if (walkDepth > maxDepth) {
                        truncated = true
                        return
                    }
                    if (out.size >= maxNodes) {
                        truncated = true
                        return
                    }

                    val pkg = safeString { raw.packageName }
                    val include = pkg == targetPkg && pkg != selfPkg && pkg != systemUiPkg
                    if (!include) {
                        when (pkg) {
                            selfPkg -> droppedSelf++
                            systemUiPkg -> droppedSystemUi++
                            else -> droppedOther++
                        }
                        repeat(safeInt({ raw.childCount }, 0)) { i ->
                            walk(raw.child(i), depth, parentIndex, i, walkDepth + 1)
                        }
                        return
                    }

                    val itemIndex = out.size
                    val item = Node(
                        index = itemIndex,
                        parent = parentIndex,
                        depth = depth,
                        className = safeString { raw.className },
                        viewId = safeString { raw.viewId },
                        text = safeString { raw.text },
                        desc = safeString { raw.contentDescription },
                        bounds = safeBounds { raw.bounds },
                        clickable = safeBool { raw.clickable },
                        visible = safeBool { raw.visible },
                        pkg = pkg,
                        indexInParent = safeInt({ raw.indexInParent }, indexInParent).takeIf { it >= 0 } ?: indexInParent,
                        childCount = safeInt({ raw.childCount }, 0),
                        children = emptyList()
                    )
                    out.add(item)
                    if (depth > maxDepthSeen) maxDepthSeen = depth

                    val childIndexes = ArrayList<Int>()
                    repeat(safeInt({ raw.childCount }, 0)) { i ->
                        val before = out.size
                        walk(raw.child(i), depth + 1, itemIndex, i, walkDepth + 1)
                        if (out.size > before) childIndexes.add(before)
                    }
                    if (childIndexes.isNotEmpty()) {
                        out[itemIndex] = item.copy(children = childIndexes.toList())
                    }
                } finally {
                    raw.release()
                }
            }

            try {
                walk(root, 0, -1, -1, 0)
            } catch (_: Throwable) {
                // 无障碍树在窗口销毁 / 服务断开时可能随时抛异常；快照失败不能
                // 把调用方主线程带崩，返回已收集到的部分节点即可。
                return NodeSnapshot(
                    nodes = out.toList(),
                    stats = Stats(
                        maxDepth = maxDepthSeen,
                        droppedSelf = droppedSelf,
                        droppedSystemUi = droppedSystemUi,
                        droppedOther = droppedOther,
                        truncated = true,
                        elapsedMs = elapsedMs
                    )
                )
            }

            return NodeSnapshot(
                nodes = out.toList(),
                stats = Stats(
                    maxDepth = maxDepthSeen,
                    droppedSelf = droppedSelf,
                    droppedSystemUi = droppedSystemUi,
                    droppedOther = droppedOther,
                    truncated = truncated,
                    elapsedMs = elapsedMs
                )
            )
        }

        /**
         * Android 入口：根不可读（null / 包名读取异常）时返回空快照，不抛异常。
         * 调用方负责选择目标窗口，这里只做快照，不参与前台判断。
         */
        fun fromRoot(
            root: AccessibilityNodeInfo?,
            targetPkg: String,
            selfPkg: String,
            systemUiPkg: String = SYSTEM_UI_PACKAGE,
            maxNodes: Int = DEFAULT_MAX_NODES,
            maxDepth: Int = DEFAULT_MAX_DEPTH
        ): NodeSnapshot {
            val started = SystemClock.elapsedRealtime()
            if (root == null) return empty(SystemClock.elapsedRealtime() - started)
            val rootPkg = try {
                root.packageName?.toString()
            } catch (_: Throwable) {
                null
            }
            if (rootPkg.isNullOrBlank()) {
                @Suppress("DEPRECATION")
                runCatching { root.recycle() }
                return empty(SystemClock.elapsedRealtime() - started)
            }
            return try {
                val snapshot = build(
                    AndroidRawNode(root),
                    targetPkg,
                    selfPkg,
                    systemUiPkg,
                    maxNodes,
                    maxDepth
                )
                snapshot.copy(stats = snapshot.stats.copy(elapsedMs = SystemClock.elapsedRealtime() - started))
            } catch (_: Throwable) {
                empty(SystemClock.elapsedRealtime() - started)
            }
        }

        private inline fun safeString(block: () -> String?): String =
            try {
                block().orEmpty()
            } catch (_: Throwable) {
                ""
            }

        private inline fun safeInt(block: () -> Int, fallback: Int): Int =
            try {
                block()
            } catch (_: Throwable) {
                fallback
            }

        private inline fun safeBool(block: () -> Boolean): Boolean =
            try {
                block()
            } catch (_: Throwable) {
                false
            }

        private inline fun safeBounds(block: () -> List<Int>): List<Int> =
            try {
                block().toList().takeIf { it.size == 4 } ?: emptyList()
            } catch (_: Throwable) {
                emptyList()
            }
    }
}

/** 把 AccessibilityNodeInfo 适配成 [RawNode]；所有读取失败都降级为空值。 */
private class AndroidRawNode(private val node: AccessibilityNodeInfo) : RawNode {
    override val packageName: String get() = read({ node.packageName?.toString().orEmpty() }, "")
    override val className: String get() = read({ node.className?.toString().orEmpty() }, "")
    override val viewId: String get() = read({ node.viewIdResourceName.orEmpty() }, "")
    override val text: String get() = read({ node.text?.toString().orEmpty() }, "")
    override val contentDescription: String get() = read({ node.contentDescription?.toString().orEmpty() }, "")
    override val bounds: List<Int>
        get() = read({
            val r = Rect()
            node.getBoundsInScreen(r)
            listOf(r.left, r.top, r.right, r.bottom)
        }, emptyList())
    override val clickable: Boolean get() = read({ node.isClickable }, false)
    override val visible: Boolean get() = read({ node.isVisibleToUser }, false)
    override val indexInParent: Int get() = -1
    override val childCount: Int get() = read({ node.childCount }, 0)

    override fun child(index: Int): RawNode? = try {
        node.getChild(index)?.let { AndroidRawNode(it) }
    } catch (_: Throwable) {
        null
    }

    override fun release() {
        @Suppress("DEPRECATION")
        runCatching { node.recycle() }
    }

    private inline fun <T> read(block: () -> T, fallback: T): T =
        try {
            block()
        } catch (_: Throwable) {
            fallback
        }
}
