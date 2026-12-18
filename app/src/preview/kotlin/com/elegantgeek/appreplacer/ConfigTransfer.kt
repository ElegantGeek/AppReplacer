package com.elegantgeek.appreplacer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 配置导出 / 导入。
 *
 * 导出格式（带格式版本号的 JSON）：
 * ```
 * {
 *   "format": 1,
 *   "version": "3.0.1",
 *   "exportedAt": 1734...,
 *   "rules": [Rule...],
 *   "marks": [Mark...],
 *   "shortcuts": [SavedShortcut...],
 *   "activityPages": [ActivityPage...],
 *   "prefs": { "theme": "system", "hideRecents": false }
 * }
 * ```
 *
 * 导入时先在内存里完整解析并校验格式版本、字段结构与数据类型，
 * 全部通过后才整体覆盖各存储；校验失败不改动现有数据。
 */
object ConfigTransfer {

    const val FORMAT = 1
    const val CURRENT_VERSION = "3.0.1"
    const val MIME = "application/json"
    private const val THEME_LIGHT = "light"
    private const val THEME_NIGHT = "night"
    private const val THEME_SYSTEM = "system"

    /** 已解析且通过校验的配置快照。 */
    data class Snapshot(
        val rules: List<Rule>,
        val marks: List<Mark>,
        val shortcuts: List<SavedShortcut>,
        val activityPages: List<ActivityPage>,
        val theme: String,
        val hideRecents: Boolean
    )

    /** 导入失败原因；文案面向用户，简洁中文。继承 Exception 以便走 Result.failure。 */
    sealed class ImportError(message: String) : Exception(message) {
        object NotJson : ImportError("文件不是有效的 JSON")
        object UnknownFormat : ImportError("配置格式版本不识别，已拒绝导入")
        object MissingField : ImportError("配置缺少必要字段，已拒绝导入")
        object BadType : ImportError("配置字段类型不正确，已拒绝导入")
        object BadEntry : ImportError("配置里有条目无法解析，已拒绝导入")
        object BadPrefs : ImportError("偏好设置项不正确，已拒绝导入")
    }

    // ---------------------------------------------------------------- 导出

    /** 从各存储读出当前配置快照。 */
    fun snapshot(ctx: Context): Snapshot = Snapshot(
        rules = Store.rules(ctx),
        marks = Store.marks(ctx),
        shortcuts = ShortcutStore(ctx).load(),
        activityPages = ActivityPageStore(ctx).load(),
        theme = Store.themeMode(ctx),
        hideRecents = Store.hideRecents(ctx)
    )

    /** 序列化为带格式版本号的 JSON 字符串。 */
    fun serialize(snapshot: Snapshot, exportedAt: Long = System.currentTimeMillis()): String {
        val root = JSONObject()
        root.put("format", FORMAT)
        root.put("version", CURRENT_VERSION)
        root.put("exportedAt", exportedAt)

        val rules = JSONArray()
        snapshot.rules.forEach { rules.put(it.json()) }
        root.put("rules", rules)

        val marks = JSONArray()
        snapshot.marks.forEach { marks.put(it.json()) }
        root.put("marks", marks)

        val shortcuts = JSONArray()
        snapshot.shortcuts.forEach { shortcuts.put(it.json()) }
        root.put("shortcuts", shortcuts)

        val pages = JSONArray()
        snapshot.activityPages.forEach { pages.put(it.json()) }
        root.put("activityPages", pages)

        val prefs = JSONObject()
        prefs.put("theme", snapshot.theme)
        prefs.put("hideRecents", snapshot.hideRecents)
        root.put("prefs", prefs)

        return root.toString(2)
    }

    /** 导出默认文件名，带日期，例如 `appreplacer-config-2026-12-18.json`。 */
    fun defaultFileName(now: Long = System.currentTimeMillis()): String {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
        return "appreplacer-config-$day.json"
    }

    // ---------------------------------------------------------------- 解析校验

    /**
     * 解析并校验配置 JSON。成功返回快照；失败返回 [ImportError]，此时不触碰任何存储。
     */
    fun parse(text: String): Result<Snapshot> {
        val root = try {
            JSONObject(text)
        } catch (_: Throwable) {
            return Result.failure(ImportError.NotJson)
        }

        if (!root.has("format") || root.get("format") !is Number) {
            return Result.failure(ImportError.UnknownFormat)
        }
        if (root.getInt("format") != FORMAT) {
            return Result.failure(ImportError.UnknownFormat)
        }
        if (!root.has("version") || root.get("version") !is String) {
            return Result.failure(ImportError.MissingField)
        }

        val rules = readRuleList(root) ?: return Result.failure(ImportError.BadEntry)
        val marks = readMarkList(root) ?: return Result.failure(ImportError.BadEntry)
        val shortcuts = readShortcutList(root) ?: return Result.failure(ImportError.BadEntry)
        val pages = readPageList(root) ?: return Result.failure(ImportError.BadEntry)
        val prefs = readPrefs(root) ?: return Result.failure(ImportError.BadPrefs)

        return Result.success(
            Snapshot(
                rules = rules,
                marks = marks,
                shortcuts = shortcuts,
                activityPages = pages,
                theme = prefs.first,
                hideRecents = prefs.second
            )
        )
    }

    private fun array(root: JSONObject, key: String): JSONArray? {
        if (!root.has(key)) return null
        val v = root.get(key)
        return if (v is JSONArray) v else null
    }

    // 旧版本导出可能带 wxmp/alimp/broadcast/activity 目标与纯文字标记；读取时按失效过滤，
    // 不因旧条目导致整份配置导入失败（迁移旧 preview 数据用）。
    private val ruleSourceKinds = setOf("app", "activity", "wxmp", "url")
    private val ruleTargetKinds = setOf("url", "wxmp", "alimp", "shortcut", "activity", "broadcast", "intent", "cmd", "app")
    private val shortcutSources = setOf("读取", "接收")

    /** 字段存在时必须是给定类型；缺省字段交由旧数据默认值兼容。 */
    private fun optionalType(o: JSONObject, key: String, check: (Any) -> Boolean): Boolean =
        !o.has(key) || check(o.get(key))

    private fun readRuleList(root: JSONObject): List<Rule>? {
        val arr = array(root, "rules") ?: return null
        val seen = HashSet<String>()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: return null
                if (!optionalType(o, "enabled") { it is Boolean }) return null
                if (!optionalType(o, "markIds") { it is JSONArray }) return null
                if (!optionalType(o, "sourceKind") { it is String }) return null
                if (!optionalType(o, "targetKind") { it is String }) return null
                if (!optionalType(o, "activityIds") { it is JSONArray }) return null
                val rule = Rule.normalize(Rule.from(o))
                if (rule.id.isBlank() || rule.sourceValue.isBlank() || rule.targetValue.isBlank()) return null
                if (rule.sourceKind !in ruleSourceKinds || rule.targetKind !in ruleTargetKinds) return null
                val markIds = o.optJSONArray("markIds")
                if (markIds != null) {
                    for (j in 0 until markIds.length()) {
                        if (markIds.opt(j) !is String) return null
                    }
                }
                val pageIds = o.optJSONArray("activityIds")
                if (pageIds != null) {
                    for (j in 0 until pageIds.length()) {
                        if (pageIds.opt(j) !is String) return null
                    }
                }
                if (!Rule.isSupported(rule)) continue
                if (!seen.add(rule.id)) return null
                add(rule)
            }
        }
    }

    private fun readMarkList(root: JSONObject): List<Mark>? {
        val arr = array(root, "marks") ?: return null
        val seen = HashSet<String>()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: return null
                if (!optionalType(o, "enabled") { it is Boolean }) return null
                if (!optionalType(o, "selector") { it is JSONObject }) return null
                val mark = Mark.from(o)
                if (mark.id.isBlank() || mark.pkg.isBlank()) return null
                // 旧纯文字标记没有 selector，按失效跳过，不阻塞其余配置迁移。
                if (!mark.isValid()) continue
                if (!seen.add(mark.id)) return null
                add(mark)
            }
        }
    }

    private fun readShortcutList(root: JSONObject): List<SavedShortcut>? {
        val arr = array(root, "shortcuts") ?: return null
        val seen = HashSet<String>()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: return null
                if (!optionalType(o, "enabled") { it is Boolean }) return null
                if (!optionalType(o, "stale") { it is Boolean }) return null
                if (!optionalType(o, "userSerial") { it is Number }) return null
                if (!optionalType(o, "source") { it is String }) return null
                val shortcut = SavedShortcut.from(o)
                if (shortcut.packageName.isBlank() || shortcut.shortcutId.isBlank()) return null
                if (shortcut.source !in shortcutSources) return null
                if (!seen.add(shortcut.key)) return null
                add(shortcut)
            }
        }
    }

    private fun readPageList(root: JSONObject): List<ActivityPage>? {
        val arr = array(root, "activityPages") ?: return null
        val seen = HashSet<String>()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: return null
                if (!optionalType(o, "count") { it is Number }) return null
                if (!optionalType(o, "firstAt") { it is Number }) return null
                if (!optionalType(o, "lastAt") { it is Number }) return null
                val page = ActivityPage.from(o) ?: return null
                if (!seen.add(page.value)) return null
                add(page)
            }
        }
    }

    /** 返回 (theme, hideRecents)。 */
    private fun readPrefs(root: JSONObject): Pair<String, Boolean>? {
        if (!root.has("prefs")) return null
        val prefs = root.optJSONObject("prefs") ?: return null
        if (!prefs.has("theme") || prefs.get("theme") !is String) return null
        if (!prefs.has("hideRecents") || prefs.get("hideRecents") !is Boolean) return null
        val rawTheme = prefs.getString("theme")
        val theme = when (rawTheme) {
            THEME_LIGHT, THEME_NIGHT, THEME_SYSTEM -> rawTheme
            else -> THEME_SYSTEM
        }
        return theme to prefs.getBoolean("hideRecents")
    }

    // ---------------------------------------------------------------- 落盘

    /**
     * 把快照整体写入各存储。写入前先备份旧值，中途异常则回滚；
     * 全部成功后刷新调用方界面。快捷方式按目标包重新校验失效态，
     * 具备桌面宿主权限时重新固定，解析不到目标包的条目标记失效而不崩溃。
     */
    fun apply(ctx: Context, snapshot: Snapshot) {
        val storePrefs = Store.prefs(ctx)
        val shortcutPrefs = ctx.getSharedPreferences("appreplacer_shortcuts", Context.MODE_PRIVATE)

        val oldRules = storePrefs.getString("rules_json", "[]")
        val oldMarks = storePrefs.getString("marks_json", "[]")
        val oldTheme = storePrefs.getString("theme_mode", THEME_SYSTEM)
        val oldHideRecents = storePrefs.getBoolean("hide_recents", false)
        val oldShortcuts = shortcutPrefs.getString("shortcuts_json", "[]")
        val oldPages = storePrefs.getString(ActivityPageStore.KEY, "[]")
        val oldPagesHadKey = storePrefs.contains(ActivityPageStore.KEY)

        val rebound = rebindShortcuts(snapshot.shortcuts, PackageInstallChecker.pm(ctx))
        try {
            Store.saveRules(ctx, snapshot.rules)
            Store.saveMarks(ctx, snapshot.marks)
            Store.setThemeMode(ctx, snapshot.theme)
            Store.setHideRecents(ctx, snapshot.hideRecents)
            ActivityPageStore(ctx).replaceAll(snapshot.activityPages)
            ShortcutStore(ctx).save(rebound)
        } catch (t: Throwable) {
            // 回滚到导入前的旧数据，避免半成品覆盖用户配置。回滚用 commit 同步落盘，
            // 避免异步 apply 在抛错后尚未写入就被进程死亡打断。
            storePrefs.edit().apply {
                putString("rules_json", oldRules)
                putString("marks_json", oldMarks)
                putString("theme_mode", oldTheme)
                putBoolean("hide_recents", oldHideRecents)
                if (oldPagesHadKey) putString(ActivityPageStore.KEY, oldPages)
                else remove(ActivityPageStore.KEY)
            }.commit()
            shortcutPrefs.edit().putString("shortcuts_json", oldShortcuts).commit()
            throw t
        }

        // 桌面快捷方式固定放在所有本地写入成功之后：即使固定失败或进程中断，
        // 也不会出现“本地配置已回滚但桌面残留新图标”的不一致。
        if (ShortcutAccess.hasHostPermission(ctx)) {
            val toPin = rebound.filterNot { it.stale }
            val confirmed = runCatching { ShortcutAccess.pin(ctx, toPin) }.getOrNull()
            if (confirmed != null) {
                val confirmedKeys = confirmed.map { it.key }.toSet()
                val finalized = rebound.map { entry ->
                    if (!entry.stale && entry.key !in confirmedKeys) entry.copy(stale = true) else entry
                }
                if (finalized != rebound) {
                    runCatching { ShortcutStore(ctx).save(finalized) }
                }
            }
        }
    }

    /**
     * 导入后快捷方式重绑：目标包未安装的条目标记失效，保留记录而不删除；
     * 目标包仍在场的条目保持有效，交由生产路径重新固定。纯函数式判定，
     * checker 可注入，便于单测。
     */
    fun rebindShortcuts(
        entries: List<SavedShortcut>,
        checker: PackageInstallChecker
    ): List<SavedShortcut> {
        return entries.map { entry ->
            entry.copy(stale = !checker.isInstalled(entry.packageName))
        }
    }
}
