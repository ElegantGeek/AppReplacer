package com.elegantgeek.appreplacer

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONArray
import org.json.JSONObject

/**
 * 一个可持久化的控件选择器。
 *
 * 这是 Mark 的节点匹配数据，独立于 Android 对象，方便 Store 直接读写 JSON，
 * 也方便后续 UI / 引擎在没有 AccessibilityNodeInfo 时做纯逻辑测试。
 *
 * bounds 固定为 `[left, top, right, bottom]`，坐标为屏幕像素。
 */
data class NodeSelector(
    val schema: Int = SCHEMA,
    val packageName: String = "",
    val activity: String = "",
    val className: String = "",
    val viewId: String = "",
    val text: String = "",
    val contentDescription: String = "",
    val bounds: List<Int> = emptyList(),
    val capturedAt: Long = 0L
) {

    /** 是否有任何可用于节点匹配的字段。空 selector 不应命中任何节点。 */
    fun isUsable(): Boolean =
        viewId.isNotBlank() ||
            text.isNotBlank() ||
            contentDescription.isNotBlank() ||
            (className.isNotBlank() && bounds.size == 4)

    /** 归一成完整 Activity 类名；支持全类名、`pkg/.Cls`、`pkg/Cls`、短名。 */
    fun activityKey(pkg: String = packageName): String = normalizeActivity(pkg, activity)

    /** 同一控件的指纹：忽略抓取时间，仅按归属与可匹配字段判重。 */
    fun fingerprint(): String =
        listOf(packageName, activityKey(), className, viewId, text, contentDescription, bounds.joinToString(","))
            .joinToString("|")

    fun json(): JSONObject = JSONObject().apply {
        // schema 是版本锚点，始终写出；其余字段无值时不写，避免老标记被无意义字段撑大。
        put("schema", schema)
        if (packageName.isNotEmpty()) put("packageName", packageName)
        if (activity.isNotEmpty()) put("activity", activity)
        if (className.isNotEmpty()) put("className", className)
        if (viewId.isNotEmpty()) put("viewId", viewId)
        if (text.isNotEmpty()) put("text", text)
        if (contentDescription.isNotEmpty()) put("contentDescription", contentDescription)
        if (bounds.size == 4) put("bounds", JSONArray(bounds))
        if (capturedAt > 0L) put("capturedAt", capturedAt)
    }

    companion object {
        const val SCHEMA = 1

        fun normalizeActivity(pkg: String, raw: String?): String {
            val cleanPkg = pkg.trim()
            val value = raw?.trim().orEmpty()
            if (value.isEmpty()) return ""
            val cls = value.substringAfter("/").trim()
            if (cls.isEmpty()) return ""
            return when {
                cls.startsWith(".") -> cleanPkg + cls
                cls.contains(".") -> cls
                cleanPkg.isNotEmpty() -> "$cleanPkg.$cls"
                else -> cls
            }
        }

        fun from(o: JSONObject?): NodeSelector? {
            if (o == null) return null
            val bounds = o.optJSONArray("bounds")?.let { arr ->
                if (arr.length() != 4) emptyList() else List(4) { i -> arr.optInt(i) }
            } ?: emptyList()
            return NodeSelector(
                schema = o.optInt("schema", SCHEMA),
                packageName = o.optString("packageName"),
                activity = o.optString("activity"),
                className = o.optString("className"),
                viewId = o.optString("viewId"),
                text = o.optString("text"),
                contentDescription = o.optString("contentDescription"),
                bounds = bounds,
                capturedAt = o.optLong("capturedAt", 0L)
            )
        }

        /**
         * 从运行时节点抓取。packageName / activity 由抓取会话提供，因为
         * AccessibilityNodeInfo 本身只带包名、不带当前 Activity 类名。
         * 节点不可读或为 null 时返回 null，不抛异常。
         */
        fun fromNode(
            node: AccessibilityNodeInfo?,
            packageName: String,
            activity: String? = null,
            capturedAt: Long = System.currentTimeMillis()
        ): NodeSelector? {
            if (node == null) return null
            return try {
                val rect = Rect()
                node.getBoundsInScreen(rect)
                NodeSelector(
                    packageName = packageName,
                    activity = normalizeActivity(packageName, activity),
                    className = node.className?.toString().orEmpty(),
                    viewId = node.viewIdResourceName.orEmpty(),
                    text = node.text?.toString().orEmpty(),
                    contentDescription = node.contentDescription?.toString().orEmpty(),
                    bounds = listOf(rect.left, rect.top, rect.right, rect.bottom),
                    capturedAt = capturedAt
                )
            } catch (_: Throwable) {
                null
            }
        }

        /** 从已经构建好的快照节点抓取，后续抓取会话和单测共用这一入口。 */
        fun fromSnapshot(
            node: NodeSnapshot.Node,
            activity: String? = null,
            capturedAt: Long = System.currentTimeMillis()
        ): NodeSelector = NodeSelector(
            packageName = node.pkg,
            activity = normalizeActivity(node.pkg, activity),
            className = node.className,
            viewId = node.viewId,
            text = node.text,
            contentDescription = node.desc,
            bounds = node.bounds,
            capturedAt = capturedAt
        )
    }
}
