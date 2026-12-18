package com.elegantgeek.appreplacer

import org.json.JSONObject

/**
 * 一条活动页记录。只描述“哪个包的哪个 Activity 出现过”，不承担
 * “当前应用过滤”或 UI 排序；过滤由调用方按 [pkg] 做。
 */
data class ActivityPage(
    val pkg: String,
    val cls: String,
    val label: String = "",
    val firstAt: Long = 0L,
    val lastAt: Long = 0L,
    val count: Int = 1
) {
    val value: String get() = "$pkg/$cls"

    fun simpleName(): String = cls.substringAfterLast('.').substringAfterLast('$').ifEmpty { cls }

    fun json(): JSONObject = JSONObject().apply {
        put("pkg", pkg)
        put("cls", cls)
        put("label", label)
        put("firstAt", firstAt)
        put("lastAt", lastAt)
        put("count", count)
    }

    companion object {
        fun from(o: JSONObject?): ActivityPage? {
            if (o == null) return null
            val pkg = o.optString("pkg", "").trim()
            val cls = o.optString("cls", "").trim()
            if (pkg.isEmpty() || cls.isEmpty()) return null
            val label = o.optString("label", "").trim()
            return ActivityPage(
                pkg = pkg,
                cls = cls,
                label = label.ifEmpty { cls.substringAfterLast('.') },
                firstAt = o.optLong("firstAt", 0L).coerceAtLeast(0L),
                lastAt = o.optLong("lastAt", 0L).coerceAtLeast(0L),
                count = o.optInt("count", 1).coerceAtLeast(1)
            )
        }
    }
}
