package com.elegantgeek.appreplacer

/**
 * 诊断窗口列表的差集计算。纯函数：输入上一轮与本轮窗口身份，
 * 输出新增 / 移除 / 变更；变更只比较身份字段，不进 bounds / viewId / title。
 */
internal object WindowDiag {

    data class Win(
        val type: Int,
        val layer: Int,
        val pkg: String,
        val rootCls: String,
        val focused: Boolean
    )

    data class Diff(
        val added: List<Win>,
        val removed: List<Win>,
        val changed: List<Win>
    ) {
        fun isEmpty(): Boolean = added.isEmpty() && removed.isEmpty() && changed.isEmpty()
    }

    fun key(win: Win): String = "${win.type}/${win.layer}/${win.pkg}/${win.rootCls}"

    fun diff(prev: List<Win>, current: List<Win>): Diff {
        val prevByKey = prev.associateBy { key(it) }
        val currentByKey = current.associateBy { key(it) }
        val added = current.filter { !prevByKey.containsKey(key(it)) }
        val removed = prev.filter { !currentByKey.containsKey(key(it)) }
        val changed = current.mapNotNull { win ->
            val old = prevByKey[key(win)] ?: return@mapNotNull null
            if (old.focused != win.focused) win else null
        }
        return Diff(added, removed, changed)
    }

    fun describe(win: Win): String =
        "type=${win.type} layer=${win.layer} focused=${win.focused}" +
            " pkg=${win.pkg.ifBlank { "null" }}" +
            " rootCls=${win.rootCls.ifBlank { "null" }}"
}
