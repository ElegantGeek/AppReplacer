package com.elegantgeek.appreplacer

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
            Mark(
                id = "m1", pkg = "com.src", appLabel = "来源", text = "聊天", note = "备注", enabled = true,
                selector = NodeSelector(packageName = "com.src", viewId = "com.src:id/chat")
            )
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
        assertEquals("com.src:id/chat", out.marks[0].selector?.viewId)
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

    @Test fun skipsLegacyTextMarkWithoutSelectorInsteadOfFailing() {
        val mark = org.json.JSONObject().apply {
            put("id", "m1"); put("pkg", "com.src"); put("markKind", "text"); put("text", "聊天")
        }
        val root = org.json.JSONObject().apply {
            put("format", 1); put("version", "3.0.1")
            put("rules", org.json.JSONArray()); put("marks", org.json.JSONArray().put(mark))
            put("shortcuts", org.json.JSONArray()); put("activityPages", org.json.JSONArray())
            put("prefs", org.json.JSONObject().apply { put("theme", "system"); put("hideRecents", false) })
        }
        val parsed = ConfigTransfer.parse(root.toString()).getOrNull()
        assertTrue("旧纯文字标记应被跳过而不是阻塞导入", parsed != null)
        assertTrue(parsed!!.marks.isEmpty())
    }

    @Test fun skipsLegacyMiniProgramBroadcastAndActivityTargetRules() {
        val rules = org.json.JSONArray()
        fun add(id: String, targetKind: String, targetValue: String) {
            rules.put(org.json.JSONObject().apply {
                put("id", id); put("sourceKind", "app"); put("sourceValue", "com.src")
                put("targetKind", targetKind); put("targetValue", targetValue); put("enabled", true)
            })
        }
        add("wx", "wxmp", "gh_12345678")
        add("ali", "alimp", "alipays://platformapi/startapp")
        add("bc", "broadcast", "com.src.ACTION")
        add("act", "activity", "com.src/com.src.Main")
        add("ok", "url", "https://example.com")
        val root = org.json.JSONObject().apply {
            put("format", 1); put("version", "3.0.1")
            put("rules", rules); put("marks", org.json.JSONArray())
            put("shortcuts", org.json.JSONArray()); put("activityPages", org.json.JSONArray())
            put("prefs", org.json.JSONObject().apply { put("theme", "system"); put("hideRecents", false) })
        }
        val parsed = ConfigTransfer.parse(root.toString()).getOrNull()
        assertTrue(parsed != null)
        assertEquals(listOf("ok"), parsed!!.rules.map { it.id })
    }

    @Test fun ruleWithActivityIdsRoundTripsAndLegacyActivitySourceNormalizes() {
        val page = "com.src/com.src.HomeActivity"
        val r1 = org.json.JSONObject().apply {
            put("id", "r1"); put("sourceKind", "app"); put("sourceValue", "com.src")
            put("targetKind", "app"); put("targetValue", "com.tgt"); put("enabled", true)
            put("activityIds", org.json.JSONArray().put(page))
        }
        val r2 = org.json.JSONObject().apply {
            put("id", "r2"); put("sourceKind", "activity"); put("sourceValue", "com.src/com.src.Detail")
            put("targetKind", "app"); put("targetValue", "com.tgt"); put("enabled", true)
        }
        val root = org.json.JSONObject().apply {
            put("format", 1); put("version", "4.0.0")
            put("rules", org.json.JSONArray().put(r1).put(r2)); put("marks", org.json.JSONArray())
            put("shortcuts", org.json.JSONArray()); put("activityPages", org.json.JSONArray())
            put("prefs", org.json.JSONObject().apply { put("theme", "system"); put("hideRecents", false) })
        }
        val parsed = ConfigTransfer.parse(root.toString()).getOrNull()!!
        assertEquals(2, parsed.rules.size)
        assertEquals(listOf(page), parsed.rules[0].activityIds)
        assertEquals("app", parsed.rules[1].sourceKind)
        assertEquals("com.src", parsed.rules[1].sourceValue)
        assertEquals(listOf("com.src/com.src.Detail"), parsed.rules[1].activityIds)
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
