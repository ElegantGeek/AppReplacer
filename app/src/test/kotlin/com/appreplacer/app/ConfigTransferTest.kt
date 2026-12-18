package com.appreplacer.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 配置导出 / 导入的序列化、校验与快捷方式重绑逻辑。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ConfigTransferTest {

    private fun sampleSnapshot() = ConfigTransfer.Snapshot(
        rules = listOf(
            Rule(
                id = "r1", sourceKind = "app", sourceValue = "com.src", sourceLabel = "来源",
                targetKind = "app", targetValue = "com.tgt", targetLabel = "目标",
                enabled = true, markIds = listOf("m1")
            )
        ),
        marks = listOf(
            Mark(id = "m1", pkg = "com.src", appLabel = "来源", text = "聊天", note = "备注", enabled = true)
        ),
        shortcuts = listOf(
            SavedShortcut("com.tgt", "sc1", 0L, "小程序", "目标", true, "读取", false)
        ),
        activityPages = listOf(
            ActivityPage("com.tgt", "com.tgt.Main", "主页", 1L, 2L, 3)
        ),
        theme = "night",
        hideRecents = true
    )

    @Test fun roundTripKeepsAllFields() {
        val snapshot = sampleSnapshot()
        val text = ConfigTransfer.serialize(snapshot, exportedAt = 1734_000_000_000L)
        val parsed = ConfigTransfer.parse(text).getOrNull()
        assertTrue("解析应成功", parsed != null)
        val out = parsed!!
        assertEquals(1, out.rules.size)
        assertEquals("com.src", out.rules[0].sourceValue)
        assertEquals("com.tgt", out.rules[0].targetValue)
        assertEquals(1, out.marks.size)
        assertEquals("com.src", out.marks[0].pkg)
        assertEquals(1, out.shortcuts.size)
        assertEquals("sc1", out.shortcuts[0].shortcutId)
        assertEquals(1, out.activityPages.size)
        assertEquals("com.tgt.Main", out.activityPages[0].cls)
        assertEquals("night", out.theme)
        assertTrue(out.hideRecents)
    }

    @Test fun rejectsMalformedJson() {
        assertTrue(ConfigTransfer.parse("{not-json").isFailure)
    }

    @Test fun rejectsUnknownFormat() {
        val text = """{"format":99,"version":"3.0.0","rules":[],"marks":[],"shortcuts":[],"activityPages":[],"prefs":{"theme":"system","hideRecents":false}}"""
        assertTrue(ConfigTransfer.parse(text).isFailure)
    }

    @Test fun rejectsMissingRulesField() {
        val text = """{"format":1,"version":"3.0.0","marks":[],"shortcuts":[],"activityPages":[],"prefs":{"theme":"system","hideRecents":false}}"""
        assertTrue(ConfigTransfer.parse(text).isFailure)
    }

    @Test fun rejectsWrongFieldType() {
        val text = """{"format":1,"version":"3.0.0","rules":"not-array","marks":[],"shortcuts":[],"activityPages":[],"prefs":{"theme":"system","hideRecents":false}}"""
        assertTrue(ConfigTransfer.parse(text).isFailure)
    }

    @Test fun rejectsRuleWithBlankTarget() {
        val rule = org.json.JSONObject().apply {
            put("id", "r1"); put("sourceKind", "app"); put("sourceValue", "com.src")
            put("targetKind", "app"); put("targetValue", ""); put("enabled", true)
        }
        val arr = org.json.JSONArray().put(rule)
        val root = org.json.JSONObject().apply {
            put("format", 1); put("version", "3.0.0")
            put("rules", arr); put("marks", org.json.JSONArray())
            put("shortcuts", org.json.JSONArray()); put("activityPages", org.json.JSONArray())
            put("prefs", org.json.JSONObject().apply { put("theme", "system"); put("hideRecents", false) })
        }
        assertTrue(ConfigTransfer.parse(root.toString()).isFailure)
    }

    @Test fun rejectsMissingPrefs() {
        val text = """{"format":1,"version":"3.0.0","rules":[],"marks":[],"shortcuts":[],"activityPages":[]}"""
        assertTrue(ConfigTransfer.parse(text).isFailure)
    }

    @Test fun rejectsBadPrefsType() {
        val text = """{"format":1,"version":"3.0.0","rules":[],"marks":[],"shortcuts":[],"activityPages":[],"prefs":{"theme":"system","hideRecents":"yes"}}"""
        assertTrue(ConfigTransfer.parse(text).isFailure)
    }

    @Test fun rebindMarksMissingPackageStale() {
        val checker = PackageInstallChecker { it == "com.keep" }
        val entries = listOf(
            SavedShortcut("com.keep", "sc1", 0L, "A", "A", true, "读取", false),
            SavedShortcut("com.gone", "sc2", 0L, "B", "B", true, "读取", false)
        )
        val out = ConfigTransfer.rebindShortcuts(entries, checker)
        assertFalse(out[0].stale)
        assertTrue(out[1].stale)
        // 记录保留，不删除失效条目。
        assertEquals(2, out.size)
    }

    @Test fun defaultFileNameCarriesDate() {
        val name = ConfigTransfer.defaultFileName(1734_537_600_000L)
        assertTrue(name.startsWith("appreplacer-config-"))
        assertTrue(name.endsWith(".json"))
    }

    @Test fun rejectsRuleWithUnknownKind() {
        val rule = org.json.JSONObject().apply {
            put("id", "r1"); put("sourceKind", "app"); put("sourceValue", "com.src")
            put("targetKind", "unknown"); put("targetValue", "com.tgt"); put("enabled", true)
        }
        val root = org.json.JSONObject().apply {
            put("format", 1); put("version", "3.0.1")
            put("rules", org.json.JSONArray().put(rule)); put("marks", org.json.JSONArray())
            put("shortcuts", org.json.JSONArray()); put("activityPages", org.json.JSONArray())
            put("prefs", org.json.JSONObject().apply { put("theme", "system"); put("hideRecents", false) })
        }
        assertTrue(ConfigTransfer.parse(root.toString()).isFailure)
    }

    @Test fun rejectsRuleWithWrongEnabledType() {
        val rule = org.json.JSONObject().apply {
            put("id", "r1"); put("sourceKind", "app"); put("sourceValue", "com.src")
            put("targetKind", "app"); put("targetValue", "com.tgt"); put("enabled", "yes")
        }
        val root = org.json.JSONObject().apply {
            put("format", 1); put("version", "3.0.1")
            put("rules", org.json.JSONArray().put(rule)); put("marks", org.json.JSONArray())
            put("shortcuts", org.json.JSONArray()); put("activityPages", org.json.JSONArray())
            put("prefs", org.json.JSONObject().apply { put("theme", "system"); put("hideRecents", false) })
        }
        assertTrue(ConfigTransfer.parse(root.toString()).isFailure)
    }

    @Test fun rejectsDuplicateRuleIds() {
        val rule = org.json.JSONObject().apply {
            put("id", "dup"); put("sourceKind", "app"); put("sourceValue", "com.src")
            put("targetKind", "app"); put("targetValue", "com.tgt"); put("enabled", true)
        }
        val root = org.json.JSONObject().apply {
            put("format", 1); put("version", "3.0.1")
            put("rules", org.json.JSONArray().put(rule).put(rule))
            put("marks", org.json.JSONArray())
            put("shortcuts", org.json.JSONArray()); put("activityPages", org.json.JSONArray())
            put("prefs", org.json.JSONObject().apply { put("theme", "system"); put("hideRecents", false) })
        }
        assertTrue(ConfigTransfer.parse(root.toString()).isFailure)
    }

    @Test fun rejectsNodeMarkWithoutSelector() {
        val mark = org.json.JSONObject().apply {
            put("id", "m1"); put("pkg", "com.src"); put("markKind", Mark.KIND_NODE)
        }
        val root = org.json.JSONObject().apply {
            put("format", 1); put("version", "3.0.1")
            put("rules", org.json.JSONArray()); put("marks", org.json.JSONArray().put(mark))
            put("shortcuts", org.json.JSONArray()); put("activityPages", org.json.JSONArray())
            put("prefs", org.json.JSONObject().apply { put("theme", "system"); put("hideRecents", false) })
        }
        assertTrue(ConfigTransfer.parse(root.toString()).isFailure)
    }

    @Test fun rejectsInvalidShortcutSource() {
        val sc = org.json.JSONObject().apply {
            put("packageName", "com.tgt"); put("shortcutId", "sc1"); put("source", "注入")
        }
        val root = org.json.JSONObject().apply {
            put("format", 1); put("version", "3.0.1")
            put("rules", org.json.JSONArray()); put("marks", org.json.JSONArray())
            put("shortcuts", org.json.JSONArray().put(sc)); put("activityPages", org.json.JSONArray())
            put("prefs", org.json.JSONObject().apply { put("theme", "system"); put("hideRecents", false) })
        }
        assertTrue(ConfigTransfer.parse(root.toString()).isFailure)
    }
}
