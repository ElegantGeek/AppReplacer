package com.elegantgeek.appreplacer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {

    private fun selector(viewId: String = "id/btn") = NodeSelector(
        packageName = "com.target", viewId = viewId
    )

    @Test fun gateOnlyBlocksSameRuleForShortDebounce() {
        val g = SwitchGate()
        g.onLaunch("r", 1_000)
        assertTrue(g.blocks("r", 1_100))
        assertFalse(g.blocks("other", 1_100))
        assertFalse(g.blocks("r", 1_251))
    }

    @Test fun gateClearReleasesSameRule() {
        val g = SwitchGate()
        g.onLaunch("r", 1_000)
        g.clear()
        assertFalse(g.blocks("r", 1_001))
        assertFalse(g.hasLaunch())
    }

    @Test fun nodeMarksKeepOnlyEnabledValidMarksInSamePackage() {
        val marks = listOf(
            Mark("m1", "com.target", "App", "聊天", "", true, selector()),
            Mark("m2", "com.target", "App", "空间", "", false, selector()),
            Mark("m3", "other", "Other", "聊天", "", true, selector()),
            Mark("legacy", "com.target", "App", "纯文字", "", true, null)
        )
        assertEquals(
            listOf("m1"),
            MarkMatch.nodeMarks(marks, listOf("m1", "m2", "m3", "legacy", "missing"), "com.target").map { it.id }
        )
        assertEquals(emptyList<String>(), MarkMatch.nodeMarks(marks, emptyList(), "com.target"))
        assertFalse(Mark("legacy", "com.target", "App", "纯文字").isValid())
    }

    @Test fun firstNodeHitMatchesSelectorAndSkipsOtherMark() {
        val s = NodeSnapshot(
            nodes = listOf(
                NodeSnapshot.Node(
                    index = 0, parent = -1, depth = 0, className = "android.widget.Button",
                    viewId = "com.target:id/save", text = "保存", desc = "", bounds = listOf(0, 0, 100, 50),
                    clickable = true, visible = true, pkg = "com.target"
                )
            ),
            stats = NodeSnapshot.Stats()
        )
        val bad = Mark("bad", "com.target", "App", "取消", "", true, NodeSelector(packageName = "com.target", viewId = "com.target:id/cancel"))
        val ok = Mark("ok", "com.target", "App", "保存", "", true, NodeSelector(packageName = "com.target", viewId = "com.target:id/save"))
        val hit = MarkMatch.firstNodeHit(listOf(bad, ok), listOf("bad", "ok"), s, "com.target")
        assertNotNull(hit)
        assertEquals("ok", hit!!.mark.id)
        assertNull(MarkMatch.firstNodeHit(listOf(bad), listOf("bad"), s, "com.target"))
    }

    @Test fun legacyTextOnlyRuleIsFilteredAsUnsupported() {
        val old = Rule(
            id = "old", sourceKind = "app", sourceValue = "com.source",
            targetKind = "url", targetValue = "https://example.com", markIds = listOf("m1")
        )
        assertTrue(Rule.isSupported(old))
        assertFalse(Rule.isSupported(old.copy(targetKind = "wxmp", targetValue = "gh_12345678")))
        assertFalse(Rule.isSupported(old.copy(targetKind = "alimp", targetValue = "alipays://x")))
        assertFalse(Rule.isSupported(old.copy(targetKind = "broadcast", targetValue = "a|b")))
        assertFalse(Rule.isSupported(old.copy(targetKind = "activity", targetValue = "pkg/.Act")))
        assertTrue(Rule.isSupported(old.copy(targetKind = "cmd", targetValue = "input keyevent 3")))
    }

    @Test fun legacyActivitySourceNormalizesToAppPlusActivityCondition() {
        val old = Rule(
            id = "old", sourceKind = "activity", sourceValue = "com.source/com.source.HomeActivity",
            sourceLabel = "来源 · 首页", targetKind = "app", targetValue = "com.target"
        )
        val n = Rule.normalize(old)
        assertEquals("app", n.sourceKind)
        assertEquals("com.source", n.sourceValue)
        assertEquals(listOf("com.source/com.source.HomeActivity"), n.activityIds)
    }

    @Test fun sameAppTargetIsStillSameSourcePage() {
        assertTrue(TargetRules.isSameSourcePage("app", "com.source", "app", "com.source", "com.source"))
        assertFalse(TargetRules.isSameSourcePage("app", "com.source", "app", "com.other", "com.source"))
        // 活动目标已移除：不再按活动页判同页。
        assertFalse(
            TargetRules.isSameSourcePage(
                "app", "com.source", "activity", "com.source/com.source.HomeActivity", "com.source"
            )
        )
    }
}
