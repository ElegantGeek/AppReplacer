package com.appreplacer.app

import android.content.Context
import android.content.SharedPreferences
import com.elegantgeek.eglc.EgLog
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** 一条替换规则。字段和 Dart 版一一对应，换框架不丢数据。 */
data class Rule(
    var id: String = "",
    var sourceKind: String = "app",
    var sourceValue: String = "",
    var sourceLabel: String = "",
    var targetKind: String = "app",
    var targetValue: String = "",
    var targetLabel: String = "",
    var enabled: Boolean = true,
    var markIds: List<String> = emptyList()
) {
    fun json(): JSONObject = JSONObject().apply {
        put("id", id); put("sourceKind", sourceKind); put("sourceValue", sourceValue)
        put("sourceLabel", sourceLabel); put("targetKind", targetKind)
        put("targetValue", targetValue); put("targetLabel", targetLabel); put("enabled", enabled)
        put("markIds", org.json.JSONArray(markIds))
    }

    companion object {
        fun from(o: JSONObject) = Rule(
            id = o.optString("id"),
            sourceKind = o.optString("sourceKind", "app"),
            sourceValue = o.optString("sourceValue"),
            sourceLabel = o.optString("sourceLabel"),
            targetKind = o.optString("targetKind", "app"),
            targetValue = o.optString("targetValue"),
            targetLabel = o.optString("targetLabel"),
            enabled = o.optBoolean("enabled", true),
            markIds = o.optJSONArray("markIds")?.let { arr ->
                MutableList(arr.length()) { arr.optString(it) }
            } ?: emptyList()
        )
    }
}

/** 一个标记，绑在某个应用上。 */
data class Mark(
    var id: String = "",
    var pkg: String = "",
    var appLabel: String = "",
    var text: String = "",
    var note: String = "",
    var enabled: Boolean = true,
    /** text / node / both；旧数据默认 text。 */
    var markKind: String = KIND_TEXT,
    /** 节点标记的可持久化选择器；纯文字标记为 null。 */
    var selector: NodeSelector? = null
) {
    fun json(): JSONObject = JSONObject().apply {
        put("id", id); put("pkg", pkg); put("appLabel", appLabel); put("text", text); put("note", note)
        put("enabled", enabled)
        // 新字段按需写出：默认文字标记的 JSON 与 2.37.4 完全一致。
        val normalizedKind = normalizedMarkKind()
        if (normalizedKind != KIND_TEXT) put("markKind", normalizedKind)
        selector?.let { put("selector", it.json()) }
    }

    fun normalizedMarkKind(): String = when (markKind.trim().lowercase()) {
        KIND_NODE -> KIND_NODE
        KIND_BOTH -> KIND_BOTH
        else -> KIND_TEXT
    }

    companion object {
        const val KIND_TEXT = "text"
        const val KIND_NODE = "node"
        const val KIND_BOTH = "both"

        fun from(o: JSONObject) = Mark(
            id = o.optString("id"),
            pkg = o.optString("pkg"),
            appLabel = o.optString("appLabel"),
            text = o.optString("text"),
            note = o.optString("note"),
            // 旧数据没有这个字段，默认启用，不能把用户已有标记悄悄停掉。
            enabled = o.optBoolean("enabled", true),
            markKind = when (o.optString("markKind", KIND_TEXT).trim().lowercase()) {
                KIND_NODE -> KIND_NODE
                KIND_BOTH -> KIND_BOTH
                else -> KIND_TEXT
            },
            selector = NodeSelector.from(o.optJSONObject("selector"))
        )
    }
}

data class AppInfo(val pkg: String, val label: String, val system: Boolean)

/**
 * “智能识别”只做一件事：把用户输入的一段内容推断成 Rule.targetKind。
 *
 * 判定顺序固定，先命中先返回，避免“活动名 → 链接”这种兜底误判：
 * 1. intent:// 或 intent: URI；
 * 2. Shell 命令（su / adb / am / pm / settings / input / wm / dumpsys 等）；
 * 3. 显式活动组件：`包名/.Activity`、`包名/完整类名`；
 * 4. 裸 action：`android.intent.action.VIEW`；
 * 5. 包名：至少三段、全小写的 `com.xxx.yyy`；
 * 6. 完整活动类名：`com.xxx.yyy.MainActivity`；
 * 7. 单独活动类名：`MainActivity`、`Activity_xxx`、`LauncherUI`、`Home`；
 * 8. 链接：带 scheme、`www.` 开头、或域名；
 * 9. 其他内容一律“无法识别”，不再默认塞进链接。
 *
 * 小程序直达入口已从智能识别移除；微信 / 支付宝小程序改走识别页的快捷方式。
 *
 * 活动名可能只有 `MainActivity`，真正保存前由 [activityTarget] 结合来源包名
 * 或已安装应用补齐成 `包名/完整类名`；补不齐就提示用户写全，不猜。
 */
/** 智能识别的结果：kind 决定启动通道，value 是自动补全后的最终值。 */
data class TargetResolution(
    val kind: String,
    val value: String,
    val label: String,
    val note: String = "",
    val error: String? = null
)

object TargetDetect {
    private val packageName = Regex("^[a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+)+$")
    private val packageOnly = Regex("^[a-z][a-z0-9_]*(?:\\.[a-z0-9_]+){2,}$")
    private val simpleClass = Regex("^[A-Za-z_$][A-Za-z0-9_$]*$")
    private val classPath = Regex("^(?:[A-Za-z_$][A-Za-z0-9_$]*\\.)*[A-Za-z_$][A-Za-z0-9_$]*$")
    private val explicitComponent = Regex(
        "^([a-zA-Z][a-zA-Z0-9_]*(?:\\.[a-zA-Z0-9_]+)+)/(?:\\.)?(?:[A-Za-z_$][A-Za-z0-9_$]*\\.)*[A-Z_$][A-Za-z0-9_$]*$"
    )
    private val fullClass = Regex(
        "^(?:[A-Za-z_$][A-Za-z0-9_$]*\\.)+[A-Z_$][A-Za-z0-9_$]*$"
    )
    private val actionLike = Regex("^([a-zA-Z][a-zA-Z0-9_]*\\.)+[A-Z][A-Z0-9_]*$")
    private val domain = Regex(
        "^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?(?:\\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?)+(?:/.*)?$"
    )
    private val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
    private val commandPrefix = Regex(
        "^(su|sh|bash|adb|am|pm|cmd|settings|input|wm|dumpsys|service|logcat|getprop|" +
            "setprop|monkey|content|run-as|screencap|screenrecord|ime|appops|svc|media|" +
            "uiautomator|dalvikvm|toybox|busybox|magisk|resetprop|setenforce|getenforce|" +
            "id|whoami|ps|kill|cp|mv|rm|echo|cat|chmod|chown|mkdir|ln|mount|umount|" +
            "termux-[a-z0-9_-]+)(\\s|$)"
    )
    private val activityWords = setOf(
        "act", "activity", "page", "screen", "fragment", "dialog", "ui",
        "splash", "welcome", "index", "detail", "main", "home", "login", "launcher",
        "settings", "preferences", "about"
    )
    private val componentPrefix = Regex("^(?:activity|component|活动|页面)\\s*[:：]\\s*", RegexOption.IGNORE_CASE)
    private val actionPrefix = Regex("^(?:action|intent-action)\\s*[:：]\\s*", RegexOption.IGNORE_CASE)
    private val shellPrefix = Regex("^(?:shell|命令)\\s*[:：]\\s*", RegexOption.IGNORE_CASE)
    private val hostPort = Regex("^[a-zA-Z0-9][a-zA-Z0-9.-]*(?::\\d+)?$")
    private val httpLike = Regex("^(https?):/*(.*)$", RegexOption.IGNORE_CASE)
    private val httpMissingColon = Regex("^(https?)//(.*)$", RegexOption.IGNORE_CASE)

    private data class ActivityRef(val pkg: String, val cls: String) {
        val simple: String get() = cls.substringAfterLast('.').substringAfterLast('$')
    }

    private data class UrlResult(val value: String, val note: String, val error: String?)

    fun kindOf(raw: String, fallback: String = ""): String {
        val text = raw.trim()
        if (text.isEmpty()) return fallback
        val lower = text.lowercase()

        // 小程序直达已经从“智能识别”移除；这些输入不再自动归类。
        if (lower.startsWith("weixin://dl/business") ||
            lower.startsWith("alipays://platformapi/startapp") ||
            lower.startsWith("https://wxaurl.cn") ||
            lower.startsWith("https://wxmpurl.cn") ||
            lower.startsWith("#小程序://")
        ) return ""
        // 账号原始 ID 不再走小程序直达，也不能被域名兜底误判成链接。
        if (Regex("^gh_[0-9A-Za-z_-]{6,32}(@.*)?$").matches(text)) return ""

        // 1. Intent URI 不能落到命令或链接分支。
        if (lower.startsWith("intent:")) return "intent"

        // 2. Shell 命令先认，避免 `am start -n 包名/.Activity` 被当成组件。
        if (commandPrefix.containsMatchIn(text)) return "cmd"

        // 3. 显式活动组件；这是活动，不再是 Intent。
        if (explicitComponent.matches(text)) return "activity"
        // 包名/… 写成残缺或小写类名时，仍归到活动让识别层报错，
        // 不要落到链接分支变成 `https://包名/...`。
        if (text.contains("/") && packageOnly.matches(text.substringBefore("/"))) {
            return "activity"
        }

        // 4. 裸 action 仍然是 Intent；大小写写错也按 action 收口。
        if (actionLike.matches(text)) return "intent"
        if (lower.startsWith("android.intent.action.") ||
            lower.startsWith("android.intent.category.")
        ) return "intent"

        // 5. 三段以上全小写包名；`www.` 开头优先当网址。
        if (lower.startsWith("www.")) return "url"
        if (packageOnly.matches(text)) return "app"

        // 6. 完整活动类名，最后一段以大写开头。
        if (fullClass.matches(text)) return "activity"

        // 7. 单独活动类名：MainActivity / Activity_xxx / LauncherUI / Home。
        if (looksLikeSimpleActivity(text)) return "activity"

        // 8. 带 scheme、残缺 scheme、协议相对链接或域名。
        if (lower.startsWith("//")) return "url"
        if (httpMissingColon.matches(text)) return "url"
        if (scheme.containsMatchIn(text)) return "url"
        if (domain.matches(lower)) return "url"

        // 9. 不再把任意文本兜底成链接。
        return when (fallback) {
            "app", "activity", "url", "cmd", "broadcast", "intent", "shortcut" -> fallback
            else -> ""
        }
    }

    private fun looksLikeSimpleActivity(text: String): Boolean {
        if (!simpleClass.matches(text)) return false
        val lower = text.lowercase()
        if (lower.contains("activity")) return true
        return activityWords.any { lower.endsWith(it) }
    }

    /**
     * 把用户粘贴的内容统一成可直接保存 / 启动的目标。
     *
     * 这里承担原来“选择活动”那一步的全部工作：
     * - 活动类名 / 包名+类名 → 自动补成 `包名/完整类名`；
     * - 只写 `MainActivity`、`QzoneFriendFeedProActivity` → 先找来源应用，
     *   再在已安装应用里找同名 Activity，唯一命中才补；
     * - 链接缺 `https://` / `http://` → 默认补 `https://`；
     * - `http:/`、`https:/`、`//host` 这类残缺写法 → 修正为完整 scheme；
     * - `activity:` / `component:` / `action:` / `shell:` 前缀 → 去掉前缀后重新归类；
     * - 裸 action、intent://、shell 命令保持各自通道。
     */
    fun resolve(raw: String, sourcePkg: String?, ctx: Context? = null): TargetResolution {
        var text = clean(raw).removePrefix("\$ ").trim()
        if (text.isEmpty()) {
            return TargetResolution("", "", "", error = "先输入一段内容")
        }

        // 用户显式写的语义前缀，先剥掉再识别；避免 `activity:com.qq/.Main`
        // 被通用 scheme 分支当普通链接。
        componentPrefix.find(text)?.let {
            text = text.substring(it.range.last + 1).trim()
            return resolveActivity(text, sourcePkg, ctx)
        }
        shellPrefix.find(text)?.let {
            text = text.substring(it.range.last + 1).trim()
            if (text.isEmpty()) return TargetResolution("", "", "", error = "命令不能为空")
            return TargetResolution("cmd", text, "命令", "Root 命令")
        }
        actionPrefix.find(text)?.let {
            text = text.substring(it.range.last + 1).trim()
            if (text.isEmpty()) return TargetResolution("", "", "", error = "Action 不能为空")
            return TargetResolution("intent", text, "Intent", "Action")
        }

        val kind = kindOf(text)
        if (kind.isEmpty()) {
            return TargetResolution(
                "", "", "",
                error = "无法识别：请输入活动页、链接、Intent 或包名"
            )
        }
        // 命令目标依赖 Root 且需在主线程之外执行；正式版不提供创建/执行入口，
        // 旧规则数据仍保留在存储里，切回预览版即可继续使用。
        if (!BuildConfig.PREVIEW && (kind == "cmd" || kind == "broadcast")) {
            return TargetResolution("", "", "", error = "命令目标仅在预览版提供")
        }

        return when (kind) {
            "activity" -> resolveActivity(text, sourcePkg, ctx)
            "url" -> {
                val u = normalizeUrl(text)
                if (u.error != null) TargetResolution("url", u.value, label("url", u.value), u.note, u.error)
                else TargetResolution("url", u.value, label("url", u.value), u.note)
            }
            "app" -> TargetResolution("app", text, text, "整个应用")
            "intent" -> TargetResolution("intent", text, label("intent", text), "活动 / Intent")
            "cmd" -> TargetResolution("cmd", text, "命令", "Root 命令")
            "broadcast" -> TargetResolution(
                "cmd", text, "命令", "旧广播命令", "旧广播已并入命令"
            )
            else -> TargetResolution(kind, text, label(kind, text), typeName(kind))
        }
    }

    private fun resolveActivity(raw: String, sourcePkg: String?, ctx: Context?): TargetResolution {
        val text = clean(raw)
        if (text.isEmpty()) return TargetResolution("", "", "", error = "活动不能为空")
        val value = activityTarget(text, sourcePkg, ctx)
            ?: return TargetResolution(
                "", "", "",
                error = "活动页补不全：写成 包名/类名，或先选择来源应用；同名活动太多时请带上包名"
            )
        return TargetResolution("activity", value, label("activity", value), "已补全 Activity 组件")
    }

    /**
     * 把活动输入补成 `包名/完整类名`：
     * - `包名/.Activity`、`包名/类名`、`包名/完整类名` 直接规范化；
     * - 完整类名优先找真实声明它的已安装包（QQ 的 QZone 页就在 `com.qzone` 命名空间）；
     * - 只写 `MainActivity` 时优先来源应用里同名页面，其次全机唯一同名活动；
     * - 都找不到时，若已选来源应用，按 `来源包.类名` 兜底，交给保存后的三级启动链验证。
     */
    fun activityTarget(raw: String, sourcePkg: String?, ctx: Context? = null): String? {
        val text = clean(raw)
        if (text.isEmpty()) return null
        val preferred = sourcePkg?.substringBefore("/")?.trim().orEmpty()

        if (text.contains("/")) {
            val owner = text.substringBefore("/").trim()
            val ref = text.substringAfter("/").trim()
            if (!packageName.matches(owner) || ref.isEmpty() || ref.any { it.isWhitespace() }) return null
            val cls = when {
                ref.startsWith(".") -> owner + ref
                ref.contains(".") -> ref
                else -> "$owner.$ref"
            }
            return if (classPath.matches(cls)) "$owner/$cls" else null
        }

        if (text.startsWith(".")) {
            if (preferred.isEmpty()) return null
            val cls = preferred + text
            return if (classPath.matches(cls)) "$preferred/$cls" else null
        }

        if (fullClass.matches(text)) {
            val exactOwners = activityRefs(ctx).filter { it.cls == text }.map { it.pkg }.distinct()
            val owner = when {
                preferred.isNotEmpty() && exactOwners.contains(preferred) -> preferred
                exactOwners.size == 1 -> exactOwners[0]
                exactOwners.size > 1 -> return null
                preferred.isNotEmpty() && text.startsWith("$preferred.") -> preferred
                else -> installedOwner(ctx, text) ?: preferred.ifEmpty { return null }
            }
            return "$owner/$text"
        }

        if (!simpleClass.matches(text)) return null
        val matches = activityRefs(ctx).filter { it.simple == text }
        if (matches.isNotEmpty()) {
            val inSource = matches.firstOrNull { it.pkg == preferred }
            if (inSource != null) return "${inSource.pkg}/${inSource.cls}"
            if (matches.map { it.pkg }.distinct().size == 1) {
                val m = matches.first()
                return "${m.pkg}/${m.cls}"
            }
            // 同名活动分布在多个应用里，来源应用也帮不上忙；不猜。
            if (preferred.isEmpty()) return null
        } else if (preferred.isEmpty()) {
            return null
        }
        // 来源应用里没有同名活动、或包管理器看不到动态页面：按来源包补全，
        // 最终由 startActivity → Shizuku → Root 的真实结果决定。
        if (preferred.isNotEmpty()) return "$preferred/$preferred.$text"
        return null
    }

    private fun activityRefs(ctx: Context?): List<ActivityRef> = runCatching {
        ctx?.packageManager
            ?.getInstalledPackages(android.content.pm.PackageManager.GET_ACTIVITIES).orEmpty()
            .flatMap { p ->
                p.activities.orEmpty().map { a -> ActivityRef(p.packageName, a.name) }
            }
    }.getOrDefault(emptyList())

    private fun installedOwner(ctx: Context?, fullCls: String): String? = runCatching {
        activityRefs(ctx)
            .map { it.pkg }
            .filter { fullCls.startsWith("$it.") }
            .maxByOrNull { it.length }
            ?: ctx?.packageManager?.getInstalledPackages(0).orEmpty()
                .map { it.packageName }
                .filter { fullCls.startsWith("$it.") }
                .maxByOrNull { it.length }
    }.getOrNull()

    private fun normalizeUrl(raw: String): UrlResult {
        var text = clean(raw)
        var note = ""

        httpMissingColon.find(text)?.let {
            val scheme = it.groupValues[1].lowercase()
            val rest = it.groupValues[2].trimStart('/')
            if (rest.isBlank()) return UrlResult("$scheme://", note, "链接缺少域名")
            text = "$scheme://$rest"
            note = "已修正为 $scheme://"
        }

        if (text.startsWith("//")) {
            text = "https:$text"
            note = "已补全 https://"
        }

        val http = httpLike.find(text)
        if (http != null) {
            val scheme = http.groupValues[1].lowercase()
            val rest = http.groupValues[2].trimStart('/')
            if (rest.isBlank()) return UrlResult("$scheme://", note, "链接缺少域名")
            val fixed = "$scheme://$rest"
            if (fixed != text) note = "已修正为 $scheme://"
            text = fixed
        } else if (!Regex("^[A-Za-z][A-Za-z0-9+.-]*://").containsMatchIn(text)) {
            val colon = text.indexOf(':')
            val host = if (colon > 0) text.substring(0, colon) else ""
            val after = if (colon > 0) text.substring(colon + 1) else ""
            val looksHostPort = colon > 0 && host.isNotEmpty() &&
                hostPort.matches(host) && after.takeWhile { it.isDigit() }.isNotEmpty() &&
                (after.length == after.takeWhile { it.isDigit() }.length || after.startsWith("/"))
            if (colon > 0 && !looksHostPort) {
                // mailto:、tel: 等已有自定义 scheme，保持原样，不强行加 https。
                return UrlResult(text, "", null)
            }
            text = "https://$text"
            note = "已补全 https://"
        }

        if (text.isBlank() || !(text.startsWith("http://", true) || text.startsWith("https://", true))) {
            return UrlResult(text, note, null)
        }
        val host = runCatching { android.net.Uri.parse(text).host }.getOrNull()
        if (host.isNullOrBlank()) return UrlResult(text, note, "链接缺少域名")
        return UrlResult(text, note, null)
    }

    private fun clean(raw: String): String = raw
        .replace("\u200B", "")
        .replace("\uFEFF", "")
        .trim()

    fun label(kind: String, value: String): String = when (kind) {
        "url" -> "链接 · " + runCatching {
            android.net.Uri.parse(value).host
        }.getOrNull().orEmpty().ifEmpty { value.take(28) }
        "wxmp", "alimp" -> MiniPrograms.label(value)
        "shortcut" -> "快捷方式 · " + value.substringBefore("|").ifBlank { value.take(24) }
        "cmd" -> "命令"
        // 旧广播规则兼容显示，但新入口不再产生这个类型。
        "broadcast" -> "广播 · " + value.substringBefore("|").take(18)
        "intent" -> "Intent"
        "activity" -> "活动 · " + value.substringAfterLast("/").substringAfterLast(".").take(24)
        else -> value
    }

    fun typeName(kind: String): String = when (kind) {
        "url" -> "链接"
        "wxmp" -> "微信小程序（旧规则）"
        "alimp" -> "支付宝小程序（旧规则）"
        "shortcut" -> "快捷方式"
        "intent" -> "活动 / Intent"
        "cmd" -> "命令"
        "activity" -> "活动"
        "broadcast" -> "旧广播"
        "app" -> "应用"
        else -> "无法识别"
    }
}

object Store {
    private const val FILE = "appreplacer"
    private const val RULES = "rules_json"
    private const val MARKS = "marks_json"
    private const val HIDE_RECENTS = "hide_recents"
    private const val THEME = "theme_mode"
    private const val QUARANTINE_SUFFIX = "_quarantine"
    private const val QUARANTINE_AT_SUFFIX = "_quarantine_at"

    // 规则/标记的整表读写串行化，避免 UI 与后台路径交错 load-modify-save 丢更新。
    private val lock = Any()

    fun prefs(ctx: Context): SharedPreferences = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun quarantine(ctx: Context, key: String, raw: String, error: Throwable) {
        runCatching {
            prefs(ctx).edit()
                .putString(key + QUARANTINE_SUFFIX, raw)
                .putLong(key + QUARANTINE_AT_SUFFIX, System.currentTimeMillis())
                .apply()
        }
        Log.add("Store.$key parse failed (${error.javaClass.simpleName}); raw backup kept")
    }

    fun rules(ctx: Context): MutableList<Rule> = synchronized(lock) {
        val raw = prefs(ctx).getString(RULES, "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { Rule.from(arr.getJSONObject(it)) }
        } catch (t: Throwable) {
            if (raw.isNotBlank() && raw != "[]") quarantine(ctx, RULES, raw, t)
            mutableListOf()
        }
    }

    fun marks(ctx: Context): MutableList<Mark> = synchronized(lock) {
        val raw = prefs(ctx).getString(MARKS, "[]") ?: "[]"
        try {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { Mark.from(arr.getJSONObject(it)) }
        } catch (t: Throwable) {
            if (raw.isNotBlank() && raw != "[]") quarantine(ctx, MARKS, raw, t)
            mutableListOf()
        }
    }

    /** 最近一次损坏被隔离的原始 JSON，供诊断/恢复使用；没有则为 null。 */
    fun quarantined(ctx: Context, marks: Boolean): String? {
        val key = if (marks) MARKS else RULES
        return prefs(ctx).getString(key + QUARANTINE_SUFFIX, null)
    }

    fun saveRules(ctx: Context, rules: List<Rule>) {
        val arr = JSONArray()
        rules.forEach { arr.put(it.json()) }
        synchronized(lock) {
            prefs(ctx).edit().putString(RULES, arr.toString()).apply()
        }
        // 规则一改，交换引擎的 3 秒缓存立刻失效，下一次事件/看门狗用新规则。
        SwapService.instance?.invalidateRuleCache()
    }

    fun saveMarks(ctx: Context, marks: List<Mark>) {
        val arr = JSONArray()
        marks.forEach { arr.put(it.json()) }
        synchronized(lock) {
            prefs(ctx).edit().putString(MARKS, arr.toString()).apply()
        }
        // 改标记后常驻 watcher 的 500ms 缓存立刻失效，下一次扫描用新标记。
        SwapService.instance?.invalidateMarkCache()
    }

    fun hideRecents(ctx: Context) = prefs(ctx).getBoolean(HIDE_RECENTS, false)

    fun setHideRecents(ctx: Context, on: Boolean) =
        prefs(ctx).edit().putBoolean(HIDE_RECENTS, on).apply()

    fun themeMode(ctx: Context) = prefs(ctx).getString(THEME, "system") ?: "system"

    fun setThemeMode(ctx: Context, mode: String) = prefs(ctx).edit().putString(THEME, mode).apply()
}

object Log {
    const val EGLC_VERSION = "0.13.0"
    const val MAX_RECENT = 4096
    private const val CACHE_LIMIT = 512
    private const val PAGE_SIZE = 200

    data class Entry(
        val seq: Long,
        val ts: String,
        val level: String,
        val action: String,
        val message: String
    )

    data class Summary(
        val records: Long,
        val bytes: Long,
        val dropped: Long,
        val failedWrites: Long,
        val nativeAvailable: Boolean
    )

    private data class QueryPage(val items: List<Entry>, val nextCursor: String?)

    @Volatile private var handle = 0L
    private var attempted = false
    private val cache = ArrayDeque<Entry>()
    private var cacheSeq = 0L
    private val structured = Regex("^\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}  #\\d{4,}  ")

    /**
     * EGLC is the only log core. There is deliberately no runtime.log read or
     * migration here: old files are ignored and never touched.
     */
    @Synchronized
    fun init(ctx: Context) {
        if (attempted) return
        attempted = true
        if (!EgLog.isLoaded()) {
            // 当前 ABI 没有 native 库：纯内存缓存兜底，仍可记录/查看最近日志。
            handle = 0L
            return
        }
        val version = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName
        }.getOrNull().orEmpty().ifBlank { "unknown" }
        handle = runCatching {
            EgLog.openV2(
                ctx,
                appId = ctx.packageName,
                process = "main",
                minLevel = "info",
                maxAgeDays = 7L,
                // P1-2: synchronous writes; a full queue must never silently
                // discard an audit record.
                queueCapacity = 0L,
                maxTotalBytes = 32L * 1024 * 1024,
                appVersion = version,
                maxFileBytes = 4L * 1024 * 1024,
                maxFiles = 8L
            )
        }.getOrDefault(0L)
    }

    @Synchronized
    fun add(msg: String) {
        val text = msg.trim()
        remember("info", "app", text)
        if (handle > 0L) runCatching {
            EgLog.event(handle, "app", "info", text, "{}")
        }
    }

    @Synchronized
    fun fatal(msg: String) {
        val text = msg.trim()
        remember("fatal", "crash", text)
        if (handle > 0L) {
            runCatching { EgLog.diag(handle, "fatal", "crash", text, "{}") }
            // P1-5: the ordinary writer buffers 32 KiB; flush before the
            // process dies so the crash record is actually on disk.
            runCatching { EgLog.flush(handle) }
        }
    }

    @Synchronized
    fun recent(n: Int): List<String> {
        if (n <= 0) return emptyList()
        val limit = n.coerceAtMost(MAX_RECENT)
        val page = queryPage(limit, "", "", "newest", "")
            ?: return cache.takeLast(limit).map(::formatLine)
        return page.items.take(limit).reversed().map(::formatLine)
    }

    @Synchronized
    fun all(): String {
        if (handle <= 0L) return cacheLines()
        val out = StringBuilder()
        var cursor = ""
        var count = 0
        var pages = 0
        while (count < MAX_RECENT && pages < 24) {
            val page = queryPage(PAGE_SIZE, "", "", "oldest", cursor)
                ?: return if (count == 0) cacheLines() else out.toString()
            for (entry in page.items) {
                if (count >= MAX_RECENT) break
                out.append(formatLine(entry)).append('\n')
                count++
            }
            val next = page.nextCursor
            if (next.isNullOrBlank() || next == cursor) break
            cursor = next
            pages++
        }
        return out.toString()
    }

    @Synchronized
    fun clear() {
        cache.clear()
        cacheSeq = 0L
        if (handle > 0L) runCatching { EgLog.nativeClear(handle, 0L) }
    }

    @Synchronized
    fun entries(
        limit: Int = 200,
        minLevel: String = "",
        keyword: String = "",
        order: String = "newest"
    ): List<Entry> {
        val safeLimit = limit.coerceIn(1, MAX_RECENT)
        val safeOrder = if (order == "oldest") "oldest" else "newest"
        val page = queryPage(safeLimit, minLevel, keyword, safeOrder, "")
        if (page != null) return page.items.take(safeLimit)
        return cacheEntries(safeLimit, minLevel, keyword, safeOrder)
    }

    @Synchronized
    fun summary(): Summary {
        if (handle <= 0L) return Summary(cache.size.toLong(), 0L, 0L, 0L, false)
        runCatching { EgLog.flush(handle) }
        val stats = runCatching { EgLog.nativeStats(handle) }.getOrNull()
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
        if (stats == null || !stats.has("records")) {
            return Summary(cache.size.toLong(), 0L, 0L, 0L, false)
        }
        val health = runCatching { EgLog.nativeHealth(handle) }.getOrNull()
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
        return Summary(
            records = stats.optLong("records"),
            bytes = stats.optLong("bytes"),
            dropped = health?.optLong("dropped") ?: 0L,
            failedWrites = health?.optLong("failed_writes") ?: 0L,
            nativeAvailable = true
        )
    }

    /** Splits the stored line for the in-app read-only list. */
    fun parts(line: String): Triple<String, String, String> {
        val match = structured.find(line)
        if (match == null) {
            val time = line.take(8)
            val message = line.drop(9).trim().ifEmpty { line }
            return Triple(time, "", message)
        }
        val stamp = line.substring(0, 19)
        val seq = Regex("#(\\d{4,})").find(line)?.groupValues?.getOrNull(1).orEmpty()
        val message = line.substring(match.range.last + 1).trim()
        return Triple(stamp, seq, message)
    }

    private fun remember(level: String, action: String, message: String) {
        cacheSeq += 1
        cache.addLast(Entry(cacheSeq, localStamp(), level, action, message))
        while (cache.size > CACHE_LIMIT) cache.removeFirst()
    }

    private fun queryPage(
        limit: Int,
        minLevel: String,
        keyword: String,
        order: String,
        cursor: String
    ): QueryPage? {
        if (handle <= 0L) return null
        runCatching { EgLog.flush(handle) }
        val raw = runCatching {
            EgLog.query(
                handle,
                kind = "",
                minLevel = minLevel,
                maxLevel = "",
                fromNs = 0L,
                toNs = 0L,
                actionPrefix = "",
                keyword = keyword,
                cursor = cursor,
                limit = limit,
                order = order
            )
        }.getOrNull() ?: return null
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        if (json.has("error")) return null
        val items = json.optJSONArray("items") ?: return null
        val parsed = ArrayList<Entry>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            parsed.add(parseEntry(item))
        }
        val next = if (json.isNull("next_cursor")) null else
            json.optString("next_cursor").takeIf { it.isNotBlank() }
        return QueryPage(parsed, next)
    }

    private fun parseEntry(json: JSONObject) = Entry(
        seq = json.optLong("seq"),
        ts = displayTs(json.optString("ts")),
        level = json.optString("level").ifBlank { "info" }.lowercase(Locale.US),
        action = json.optString("action"),
        message = json.optString("message")
    )

    private fun formatLine(entry: Entry): String =
        "${entry.ts}  #${entry.seq.toString().padStart(4, '0')}  ${entry.message}"

    private fun cacheLines(): String {
        if (cache.isEmpty()) return ""
        return cache.joinToString("\n", transform = ::formatLine) + "\n"
    }

    private fun cacheEntries(
        limit: Int,
        minLevel: String,
        keyword: String,
        order: String
    ): List<Entry> {
        val minRank = levelRank(minLevel)
        val q = keyword.trim()
        val filtered = cache.filter { entry ->
            (minRank == 0 || levelRank(entry.level) >= minRank) &&
                (q.isEmpty() || entry.action.contains(q, true) ||
                    entry.message.contains(q, true))
        }
        val ordered = if (order == "oldest") filtered else filtered.reversed()
        return ordered.take(limit)
    }

    private fun levelRank(level: String): Int = when (level.trim().lowercase(Locale.US)) {
        "trace" -> 1
        "debug" -> 2
        "info" -> 3
        "warn" -> 4
        "error" -> 5
        "fatal" -> 6
        else -> 0
    }

    private fun localStamp(): String =
        SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())

    private fun displayTs(raw: String): String {
        if (raw.isBlank()) return ""
        return runCatching {
            java.time.Instant.parse(raw)
                .atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss", Locale.US))
        }.getOrElse {
            raw.replace('T', ' ').removeSuffix("Z").take(19)
        }
    }
}

object RootCheck {
    @Volatile private var state: Boolean? = null
    @Volatile private var probing = false
    @Volatile private var generation = 0
    private val listeners = CopyOnWriteArrayList<(Boolean) -> Unit>()

    /** 探针完成后通知当前界面；通常只有 HomeActivity 一个观察者。 */
    fun observe(onResult: (Boolean) -> Unit) {
        if (!listeners.contains(onResult)) listeners.add(onResult)
    }

    fun removeObserver(onResult: (Boolean) -> Unit) {
        listeners.remove(onResult)
    }

    fun granted(ctx: Context): Boolean {
        state?.let { return it }
        startProbe()
        return false
    }

    /** 回到应用 / 再进诊断页时重探，确保 Root 在外部被授权或撤销后能自动更新。 */
    fun refreshAsync() {
        if (probing) return
        startProbe()
    }

    private fun startProbe() {
        probing = true
        val token = ++generation
        Thread {
            val result = probe()
            if (token == generation) {
                probing = false
                publish(result)
            }
        }.start()
    }

    /**
     * 用户手动授权后同步重探，返回结果；调用方应在后台线程执行。
     * 同时让此前仍在运行的异步探针结果失效，避免旧结果覆盖新状态。
     */
    fun forcedUpdate(ctx: Context): Boolean {
        generation++
        probing = false
        val result = probe()
        publish(result)
        return result
    }

    private fun publish(result: Boolean) {
        val changed = state != result
        state = result
        Log.add("SU probe: $result")
        if (changed) {
            listeners.forEach { callback -> runCatching { callback(result) } }
        }
    }

    internal var probeOverride: (() -> Boolean)? = null

    internal fun snapshotStateForTest(): Boolean? = state

    internal fun restoreStateForTest(value: Boolean?) {
        generation++
        probing = false
        state = value
        probeOverride = null
    }

    private fun probe(): Boolean = probeOverride?.invoke() ?: try {
        val p = Runtime.getRuntime().exec(arrayOf("su", "-c", "id"))
        val done = p.waitFor(1200, java.util.concurrent.TimeUnit.MILLISECONDS)
        if (!done) {
            p.destroy()
            false
        } else {
            val out = p.inputStream.bufferedReader().readText()
            p.exitValue() == 0 && out.contains("uid=0")
        }
    } catch (e: Exception) {
        false
    }
}
