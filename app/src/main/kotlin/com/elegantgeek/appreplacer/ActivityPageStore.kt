package com.elegantgeek.appreplacer

import android.content.Context
import org.json.JSONArray

/**
 * 活动页记录存储。使用主项目固定 preferences 文件 `appreplacer` 的
 * `activity_pages_json`，不改旧 key，也不做任何迁移。
 *
 * 规则：
 * - 只接受非空 pkg / cls；
 * - pkg/cls 去重，更新时间、次数 +1，保留首次时间；
 * - 最多 500 条，超出按 lastAt 丢弃最久未出现；
 * - 坏 JSON 条目逐条跳过，不整表清空；
 * - 老版本没有 key 时返回空列表。
 */
class ActivityPageStore(private val ctx: Context) {

    fun load(): List<ActivityPage> = trim(decode(Store.prefs(ctx).getString(KEY, null)))

    /** 返回按包过滤后的记录；存储层不判断当前应用。 */
    fun loadForPackage(pkg: String): List<ActivityPage> = filterForPackage(load(), pkg)

    /**
     * 记录一次活动页出现。非法输入只返回临时对象，不写入存储。
     * 返回记录列表里实际保存的那一条（已更新 count / lastAt）。
     */
    fun record(pkg: String, cls: String, label: String = ""): ActivityPage {
        val cleanPkg = pkg.trim()
        val cleanCls = normalizeCls(cleanPkg, cls)
        val now = System.currentTimeMillis()
        if (cleanPkg.isEmpty() || cleanCls.isEmpty()) {
            return ActivityPage(cleanPkg, cleanCls, label.trim(), now, now, 1)
        }
        val updated = upsert(load(), cleanPkg, cleanCls, label, now)
        save(updated)
        return updated.firstOrNull { it.pkg == cleanPkg && it.cls == cleanCls }
            ?: ActivityPage(cleanPkg, cleanCls, label.trim(), now, now, 1)
    }

    fun remove(pkg: String, cls: String) {
        val cleanPkg = pkg.trim()
        val cleanCls = normalizeCls(cleanPkg, cls)
        if (cleanPkg.isEmpty() || cleanCls.isEmpty()) return
        save(load().filterNot { it.pkg == cleanPkg && it.cls == cleanCls })
    }

    fun clear() {
        Store.prefs(ctx).edit().remove(KEY).apply()
    }

    /** 整体替换活动页记录（配置导入用）；调用方需先完成校验。 */
    fun replaceAll(pages: List<ActivityPage>) {
        val normalized = pages.map { it.copy(cls = normalizeCls(it.pkg, it.cls)) }
            .filter { it.pkg.isNotBlank() && it.cls.isNotBlank() }
        Store.prefs(ctx).edit().putString(KEY, encode(trim(normalized))).apply()
    }

    private fun save(pages: List<ActivityPage>) {
        Store.prefs(ctx).edit().putString(KEY, encode(trim(pages))).apply()
    }

    companion object {
        const val KEY = "activity_pages_json"
        const val MAX_PAGES = 500

        /** 统一把 `.Main`、`pkg/.Main`、`Main` 归一为完整类名，避免同页双写。 */
        fun normalizeCls(pkg: String, raw: String?): String {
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

        /** 解析整表；单条坏条目跳过，整表损坏返回空列表。 */
        fun decode(raw: String?): List<ActivityPage> {
            if (raw.isNullOrBlank()) return emptyList()
            return try {
                val arr = JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val item = arr.optJSONObject(i) ?: continue
                        ActivityPage.from(item)?.let { add(it) }
                    }
                }
            } catch (_: Throwable) {
                emptyList()
            }
        }

        fun encode(pages: List<ActivityPage>): String {
            val arr = JSONArray()
            pages.forEach { arr.put(it.json()) }
            return arr.toString()
        }

        /** 按 pkg 精确过滤，保持输入顺序。 */
        fun filterForPackage(pages: List<ActivityPage>, pkg: String): List<ActivityPage> {
            val clean = pkg.trim()
            if (clean.isEmpty()) return emptyList()
            return pages.filter { it.pkg == clean }
        }

        /**
         * 去重写入：同 pkg/cls 更新 lastAt、count+1，保留 firstAt；
         * 超过上限时保留最近出现的条目。
         */
        fun upsert(
            pages: List<ActivityPage>,
            pkg: String,
            cls: String,
            label: String = "",
            now: Long = System.currentTimeMillis(),
            maxPages: Int = MAX_PAGES
        ): List<ActivityPage> {
            val cleanPkg = pkg.trim()
            val cleanCls = normalizeCls(cleanPkg, cls)
            if (cleanPkg.isEmpty() || cleanCls.isEmpty()) return trim(pages, maxPages)
            val old = pages.firstOrNull { it.pkg == cleanPkg && it.cls == cleanCls }
            val newLabel = label.trim().ifEmpty {
                old?.label?.takeIf { it.isNotBlank() } ?: cleanCls.substringAfterLast('.')
            }
            val item = if (old == null) {
                ActivityPage(cleanPkg, cleanCls, newLabel, now, now, 1)
            } else {
                old.copy(
                    label = newLabel,
                    lastAt = now,
                    count = old.count.coerceAtLeast(1) + 1
                )
            }
            val merged = ArrayList<ActivityPage>(pages.size + 1)
            pages.map { it.copy(cls = normalizeCls(it.pkg, it.cls)) }
                .filterTo(merged) { !(it.pkg == cleanPkg && it.cls == cleanCls) }
            merged.add(item)
            return trim(merged, maxPages)
        }

        /** 按 lastAt 倒序保留最近 [maxPages] 条；同时间保持输入顺序。 */
        fun trim(pages: List<ActivityPage>, maxPages: Int = MAX_PAGES): List<ActivityPage> {
            val limit = maxPages.coerceAtLeast(1)
            if (pages.size <= limit) return pages
            return pages.sortedByDescending { it.lastAt }.take(limit)
        }
    }
}
