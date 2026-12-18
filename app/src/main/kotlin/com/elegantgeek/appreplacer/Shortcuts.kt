package com.elegantgeek.appreplacer

import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * 识别页里的“快捷方式”条目。它不参与页面文字匹配，只作为规则的可选去处：
 * 读取桌面现有快捷方式，或者在 AppReplacer 充当桌面时接收其他应用新建的快捷方式。
 */
data class SavedShortcut(
    val packageName: String,
    val shortcutId: String,
    val userSerial: Long,
    val label: String,
    val appLabel: String,
    val enabled: Boolean = true,
    val source: String = "读取",
    /** 来源应用已被卸载 / 卸载重装后快捷方式失效；只是标记，不参与匹配。 */
    val stale: Boolean = false
) {
    val key: String get() = "$packageName|$shortcutId|$userSerial"
    val sourceLabel: String get() = if (source == "接收") "接收创建" else "读取桌面"

    fun json(): JSONObject = JSONObject().apply {
        put("package", packageName)
        put("shortcutId", shortcutId)
        put("userSerial", userSerial)
        put("label", label)
        put("appLabel", appLabel)
        put("enabled", enabled)
        put("source", source)
        put("stale", stale)
    }

    companion object {
        fun from(o: JSONObject): SavedShortcut = SavedShortcut(
            packageName = o.optString("package", ""),
            shortcutId = o.optString("shortcutId", ""),
            userSerial = o.optLong("userSerial", 0L),
            label = o.optString("label", ""),
            appLabel = o.optString("appLabel", ""),
            enabled = !o.has("enabled") || o.optBoolean("enabled", true),
            source = o.optString("source", "读取").ifBlank { "读取" },
            stale = o.optBoolean("stale", false)
        )
    }
}

/**
 * 来源包存在性判定。生产接 PackageManager；测试可注入内存表，
 * 这样失效校验逻辑不依赖 UI 层散落的 PM 调用。
 */
fun interface PackageInstallChecker {
    fun isInstalled(packageName: String): Boolean

    companion object {
        fun pm(context: Context): PackageInstallChecker = PackageInstallChecker { pkg ->
            runCatching { context.packageManager.getPackageInfo(pkg, 0) }.isSuccess
        }
    }
}

/**
 * 快捷方式失效校验器：包存在性按包名缓存并带短 TTL，整轮扫描加最小间隔；
 * 已经标 stale 的条目不再回查，避免把失效态翻回来。checker 与时钟均可注入，便于单测。
 */
class StaleInstallValidator(
    private val checker: PackageInstallChecker,
    private val clock: () -> Long,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val minScanIntervalMs: Long = DEFAULT_SCAN_INTERVAL_MS,
) {
    private val installedCache = HashMap<String, Boolean>()
    private val stampedAt = HashMap<String, Long>()
    private var lastScanAt = -1L

    /** 本轮真正打到 checker 的包名次数（不含缓存命中与已 stale 条目）。 */
    var queryCount: Int = 0
        private set

    fun inspect(entries: List<SavedShortcut>): List<SavedShortcut> {
        if (entries.isEmpty()) return entries
        val now = clock()
        val withinInterval = lastScanAt >= 0 && now - lastScanAt < minScanIntervalMs
        val out = entries.map { entry ->
            if (entry.stale) return@map entry
            val installed = if (withinInterval) {
                cachedInstalled(entry.packageName, now) ?: checkerChecked(entry.packageName, now)
            } else {
                checkerChecked(entry.packageName, now)
            }
            entry.copy(stale = !installed)
        }
        if (!withinInterval) lastScanAt = now
        return out
    }

    private fun cachedInstalled(pkg: String, now: Long): Boolean? {
        val stamped = stampedAt[pkg] ?: return null
        if (now - stamped >= ttlMs) return null
        return installedCache[pkg]
    }

    private fun checkerChecked(pkg: String, now: Long): Boolean {
        cachedInstalled(pkg, now)?.let { return it }
        queryCount++
        val installed = checker.isInstalled(pkg)
        installedCache[pkg] = installed
        stampedAt[pkg] = now
        return installed
    }

    companion object {
        const val DEFAULT_TTL_MS = 3_000L
        const val DEFAULT_SCAN_INTERVAL_MS = 2_000L
    }
}

class ShortcutStore(
    context: Context,
    private val validator: StaleInstallValidator? = null,
) {
    private val appContext = context.applicationContext
    private val prefs = context.getSharedPreferences("appreplacer_shortcuts", Context.MODE_PRIVATE)

    fun load(): MutableList<SavedShortcut> {
        val raw = prefs.getString(KEY, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            MutableList(arr.length()) { SavedShortcut.from(arr.getJSONObject(it)) }
                .filter { it.packageName.isNotBlank() && it.shortcutId.isNotBlank() }
                .toMutableList()
        } catch (_: Exception) {
            mutableListOf()
        }
    }

    fun save(list: List<SavedShortcut>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.json()) }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    fun upsert(entry: SavedShortcut) {
        val list = load()
        val i = list.indexOfFirst { it.key == entry.key }
        if (i >= 0) list[i] = entry else list.add(entry)
        save(list)
    }

    fun find(key: String): SavedShortcut? = load().firstOrNull { it.key == key }

    /**
     * 逐条核对来源包是否仍安装，把结果写回 stale 字段。
     * 只做标记，不动启用状态；返回当前失效条数。空库直接返回，不做任何查询。
     */
    fun markStale(context: Context = appContext): Int {
        val list = load()
        if (list.isEmpty()) return 0
        val v = validator ?: sharedPmValidator(context)
        val checked = v.inspect(list)
        if (checked != list) save(checked)
        return checked.count { it.stale }
    }

    /** 删除所有已失效条目，返回删除条数。 */
    fun removeStale(): Int {
        val list = load()
        val keep = list.filter { !it.stale }
        val removed = list.size - keep.size
        if (removed > 0) save(keep)
        return removed
    }

    private companion object {
        const val KEY = "shortcuts_json"

        @Volatile
        private var pmValidator: StaleInstallValidator? = null

        /** 生产路径共用同一套缓存，避免每次新建 Store 都把缓存丢掉。 */
        private fun sharedPmValidator(context: Context): StaleInstallValidator =
            pmValidator ?: synchronized(this) {
                pmValidator ?: StaleInstallValidator(
                    PackageInstallChecker.pm(context),
                    { SystemClock.uptimeMillis() }
                ).also { pmValidator = it }
            }
    }
}

/**
 * LauncherApps 快捷方式能力。读取和固定必须在 AppReplacer 拿到默认桌面身份时做；
 * 固定后切回原桌面，仍然可以用 startShortcut 拉起来。
 */
object ShortcutAccess {

    fun isHomeRoleHeld(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val role = context.getSystemService(RoleManager::class.java) ?: return false
            return runCatching {
                role.isRoleAvailable(RoleManager.ROLE_HOME) &&
                    role.isRoleHeld(RoleManager.ROLE_HOME)
            }.getOrDefault(false)
        }
        return currentHomePackage(context) == context.packageName
    }

    fun hasHostPermission(context: Context): Boolean {
        val launcher = launcher(context) ?: return false
        return runCatching { launcher.hasShortcutHostPermission() }.getOrDefault(false)
    }

    fun requestIntent(context: Context): Intent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
        val role = context.getSystemService(RoleManager::class.java) ?: return null
        if (runCatching { role.isRoleHeld(RoleManager.ROLE_HOME) }.getOrDefault(false)) return null
        if (!runCatching { role.isRoleAvailable(RoleManager.ROLE_HOME) }.getOrDefault(false)) return null
        return runCatching { role.createRequestRoleIntent(RoleManager.ROLE_HOME) }.getOrNull()
    }

    fun settingsIntent(): Intent =
        Intent(Settings.ACTION_HOME_SETTINGS)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun currentHomePackage(context: Context): String? = runCatching {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(intent, 0)?.activityInfo?.packageName
    }.getOrNull()

    fun currentHomeLabel(context: Context): String {
        val pkg = currentHomePackage(context) ?: return "未知"
        return appLabel(context, pkg, Process.myUserHandle()).ifBlank { pkg }
    }

    /** 读取所有用户下的动态 / 固定快捷方式；典型设备上就是 100 多条。 */
    fun query(context: Context): List<SavedShortcut> {
        val launcher = launcher(context) ?: return emptyList()
        if (!runCatching { launcher.hasShortcutHostPermission() }.getOrDefault(false)) {
            Log.add("Shortcut query skipped: no host permission")
            return emptyList()
        }
        val um = context.getSystemService(UserManager::class.java)
        val profiles = runCatching { launcher.profiles }.getOrDefault(emptyList())
        val out = LinkedHashMap<String, SavedShortcut>()
        for (user in profiles) {
            if (um != null && !runCatching { um.isUserUnlocked(user) }.getOrDefault(true)) continue
            val serial = um?.let { runCatching { it.getSerialNumberForUser(user) }.getOrNull() } ?: 0L
            val q = LauncherApps.ShortcutQuery().apply {
                setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST
                )
            }
            // 有些 ROM 在跨包查询时拒绝 manifest flag；退回动态 + 固定，
            // 至少保证“当前桌面已有的 100 多条”不会因为 flag 被整批吞掉。
            val infos = (runCatching { launcher.getShortcuts(q, user) }.getOrElse {
                Log.add("Shortcut query manifest fallback: ${it.message}")
                q.setQueryFlags(
                    LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or
                        LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED
                )
                runCatching { launcher.getShortcuts(q, user) }.getOrNull()
            }).orEmpty()
            for (info in infos) {
                val pkg = runCatching { info.`package` }.getOrNull().orEmpty()
                val id = info.id.orEmpty()
                if (pkg.isBlank() || id.isBlank()) continue
                if (runCatching { info.isEnabled }.getOrDefault(true).not()) continue
                val label = shortcutLabel(info)
                val app = appLabel(context, pkg, user)
                val entry = SavedShortcut(
                    packageName = pkg,
                    shortcutId = id,
                    userSerial = serial,
                    label = label,
                    appLabel = app,
                    enabled = true,
                    source = "读取"
                )
                out[entry.key] = entry
            }
        }
        Log.add("Shortcut query: ${out.size} entries")
        return out.values.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.appLabel })
    }

    /**
     * 把选中的快捷方式固定到 AppReplacer，再回读确认。这样切回原桌面后，
     * 本应用仍有权限通过 startShortcut 打开它们。
     */
    fun pin(context: Context, selected: List<SavedShortcut>): List<SavedShortcut> {
        val launcher = launcher(context) ?: return emptyList()
        if (!runCatching { launcher.hasShortcutHostPermission() }.getOrDefault(false)) {
            Log.add("Shortcut pin skipped: no host permission")
            return emptyList()
        }
        val um = context.getSystemService(UserManager::class.java)
        val confirmed = LinkedHashMap<String, SavedShortcut>()
        for ((groupKey, group) in selected.groupBy { it.packageName to it.userSerial }) {
            val pkg = groupKey.first
            val userSerial = groupKey.second
            val user = um?.let { u ->
                runCatching { u.getUserForSerialNumber(userSerial) }.getOrNull()
            } ?: Process.myUserHandle()
            val ids = LinkedHashSet<String>()
            val existingQuery = LauncherApps.ShortcutQuery().apply {
                setPackage(pkg)
                setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED)
            }
            runCatching { launcher.getShortcuts(existingQuery, user) }.getOrNull().orEmpty()
                .forEach { info -> if (info.isPinned) ids.add(info.id) }
            group.forEach { ids.add(it.shortcutId) }
            val ok = runCatching {
                launcher.pinShortcuts(pkg, ids.toList(), user)
                true
            }.getOrDefault(false)
            if (!ok) {
                Log.add("Shortcut pin failed: $pkg")
                continue
            }
            val after = runCatching { launcher.getShortcuts(existingQuery, user) }.getOrNull().orEmpty()
            for (info in after) {
                if (!info.isPinned) continue
                if (!group.any { it.shortcutId == info.id }) continue
                val e = SavedShortcut(
                    packageName = pkg,
                    shortcutId = info.id,
                    userSerial = userSerial,
                    label = shortcutLabel(info),
                    appLabel = appLabel(context, pkg, user),
                    enabled = true,
                    source = "读取"
                )
                confirmed[e.key] = e
            }
        }
        Log.add("Shortcut pin: requested=${selected.size}, confirmed=${confirmed.size}")
        return confirmed.values.toList()
    }

    fun launch(context: Context, entry: SavedShortcut): Boolean {
        val launcher = launcher(context) ?: return false
        val um = context.getSystemService(UserManager::class.java)
        val user = um?.let { u ->
            runCatching { u.getUserForSerialNumber(entry.userSerial) }.getOrNull()
        } ?: Process.myUserHandle()
        val started = runCatching {
            launcher.startShortcut(entry.packageName, entry.shortcutId, null, null, user)
            true
        }.getOrDefault(false)
        if (started) {
            Log.add("Shortcut launch: ${entry.packageName}/${entry.shortcutId}")
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val fallback = runCatching {
                launcher.getShortcutIntent(entry.packageName, entry.shortcutId, null, user)
            }.getOrNull()
            if (fallback != null) {
                return runCatching {
                    fallback.send()
                    Log.add("Shortcut launch fallback: ${entry.packageName}/${entry.shortcutId}")
                    true
                }.getOrDefault(false)
            }
        }
        Log.add("Shortcut launch failed: ${entry.packageName}/${entry.shortcutId}")
        return false
    }

    fun appLabel(context: Context, pkg: String, user: UserHandle): String {
        val launcher = launcher(context)
        val viaLauncher = runCatching {
            launcher?.getApplicationInfo(pkg, 0, user)?.loadLabel(context.packageManager)?.toString()
        }.getOrNull()
        if (!viaLauncher.isNullOrBlank()) return viaLauncher
        return runCatching {
            val pm = context.packageManager
            pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString()
        }.getOrDefault(pkg)
    }

    private fun shortcutLabel(info: ShortcutInfo): String {
        val short = runCatching { info.shortLabel?.toString() }.getOrNull().orEmpty()
        val long = runCatching { info.longLabel?.toString() }.getOrNull().orEmpty()
        return short.ifBlank { long }.ifBlank { info.id.orEmpty() }.trim()
    }

    private fun launcher(context: Context): LauncherApps? =
        context.getSystemService(Context.LAUNCHER_APPS_SERVICE) as? LauncherApps
}
