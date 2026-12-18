package com.appreplacer.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineTest {

    @Test fun gateOnlyBlocksSameRuleForShortDebounce() {
        val g = SwitchGate()
        g.onLaunch("r", 1_000)
        assertTrue(g.blocks("r", 1_100))
        assertFalse(g.blocks("other", 1_100))
        assertFalse(g.blocks("r", 1_251))
    }

    @Test fun gateDoesNotBlockReturningToSourceAfterDebounce() {
        val g = SwitchGate()
        g.onLaunch("r", 1_000)
        assertTrue(g.blocks("r", 1_100))
        // 用户从桌面 / 最近任务重新进来，只要过了 250ms 去重就允许再次拉起。
        assertFalse(g.blocks("r", 1_251))
    }

    @Test fun gateClearReleasesSameRule() {
        val g = SwitchGate()
        g.onLaunch("r", 1_000)
        g.clear()
        assertFalse(g.blocks("r", 1_001))
        assertFalse(g.hasLaunch())
    }

    @Test fun markWantedKeepsOnlyEnabledNonBlankMarks() {
        val marks = listOf(
            Mark("m1", "pkg", "App", "聊天", "", true),
            Mark("m2", "pkg", "App", "空间", "", false),
            Mark("m3", "pkg", "App", "  ", "", true)
        )
        assertEquals(listOf("聊天"), MarkMatch.wanted(marks, listOf("m1", "m2", "m3", "missing")))
        assertEquals(emptyList<String>(), MarkMatch.wanted(marks, emptyList()))
    }

    @Test fun markContainsIgnoresCaseButNotDisabledMarks() {
        val marks = listOf(
            Mark("m1", "pkg", "App", "Chat", "", true),
            Mark("m2", "pkg", "App", "空间", "", false)
        )
        val wanted = MarkMatch.wanted(marks, listOf("m1", "m2"))
        assertTrue(MarkMatch.contains(wanted, "这是 chat 页面"))
        assertFalse(MarkMatch.contains(wanted, "这是 空间 页面"))
    }

    @Test fun automaticRuleNeverLaunchesWithoutSelectedAndMatchedMark() {
        val marks = listOf(
            Mark("m1", "com.source", "App", "聊天", "", true),
            Mark("m2", "com.source", "App", "空间", "", false)
        )
        // 没有选标记：自动引擎不允许跳。
        assertFalse(MarkMatch.allows(marks, emptyList(), "聊天 空间 首页"))
        // 选了但标记被禁用 / 找不到：不允许跳。
        assertFalse(MarkMatch.allows(marks, listOf("m2"), "空间"))
        assertFalse(MarkMatch.allows(marks, listOf("missing"), "聊天"))
        // 只有启用且页面文字命中才允许跳。
        assertTrue(MarkMatch.allows(marks, listOf("m1"), "这是聊天页面"))
        assertFalse(MarkMatch.allows(marks, listOf("m1"), "这是空间页面"))
    }

    @Test fun markFromDifferentPackageNeverMatches() {
        val marks = listOf(
            Mark("m1", "com.source", "App", "聊天", "", true),
            Mark("m2", "com.other", "Other", "聊天", "", true)
        )
        // 同名文字也不能跨应用命中：标记绑在来源应用上。
        assertTrue(MarkMatch.allows(marks, listOf("m1"), "聊天页面", "com.source"))
        assertFalse(MarkMatch.allows(marks, listOf("m2"), "聊天页面", "com.source"))
        assertTrue(MarkMatch.allows(marks, listOf("m2"), "聊天页面", "com.other"))
    }

    @Test fun sameAppDifferentActivityTargetIsNotSameSourcePage() {
        assertFalse(
            TargetRules.isSameSourcePage(
                "app", "com.tencent.mobileqq",
                "activity", "com.tencent.mobileqq/com.qzone.QzoneFriendFeedProActivity",
                "com.tencent.mobileqq"
            )
        )
    }

    @Test fun differentActivityInsideSamePackageIsNotSameSourcePage() {
        assertFalse(
            TargetRules.isSameSourcePage(
                "activity", "com.source/com.source.HomeActivity",
                "activity", "com.source/com.source.DetailActivity",
                "com.source"
            )
        )
    }

    @Test fun exactlySameActivityIsStillSameSourcePage() {
        assertTrue(
            TargetRules.isSameSourcePage(
                "activity", "com.source/com.source.HomeActivity",
                "activity", "com.source/com.source.HomeActivity",
                "com.source"
            )
        )
    }

    @Test fun sameAppTargetIsStillSameSourcePage() {
        assertTrue(
            TargetRules.isSameSourcePage(
                "app", "com.source",
                "app", "com.source",
                "com.source"
            )
        )
    }

    @Test fun otherPackageTargetIsNeverSameSourcePage() {
        assertFalse(
            TargetRules.isSameSourcePage(
                "app", "com.source",
                "activity", "com.other/com.other.HomeActivity",
                "com.source"
            )
        )
    }
}
