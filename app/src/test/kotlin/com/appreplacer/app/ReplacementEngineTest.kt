package com.appreplacer.app

import com.appreplacer.app.engine.ReplacementEngine
import com.appreplacer.app.engine.ReplacementEngine.TargetRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplacementEngineTest {

    private val marks = listOf(
        Mark("m1", "com.source", "App", "聊天", "", true),
        Mark("m2", "com.source", "App", "空间", "", false)
    )

    private fun rule(
        id: String,
        markIds: List<String> = listOf("m1"),
        sourceKind: String = "app",
        sourceValue: String = "com.source",
        targetKind: String = "activity",
        targetValue: String = "com.source/com.source.TargetActivity",
        enabled: Boolean = true
    ) = Rule(
        id = id,
        sourceKind = sourceKind,
        sourceValue = sourceValue,
        targetKind = targetKind,
        targetValue = targetValue,
        enabled = enabled,
        markIds = markIds
    )

    private fun ids(outcome: ReplacementEngine.Outcome): List<String> = outcome.rules.map { it.id }

    @Test fun noMarksJumpsAllSourceTargets() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("r1", markIds = emptyList(), targetValue = "com.one/com.one.OneActivity"),
            rule("r2", markIds = emptyList(), targetKind = "app", targetValue = "com.two")
        )
        val out = e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 0L)
        assertEquals(ReplacementEngine.Action.JUMP, out.action)
        assertEquals(listOf("r1", "r2"), ids(out))
        assertEquals("jump-no-marks", out.reason)
    }

    @Test fun markHitJumpsEveryRuleEvenWhenOnlyOneMarkMatches() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("r1", markIds = listOf("m1"), targetValue = "com.one/com.one.OneActivity"),
            rule("r2", markIds = listOf("m2"), targetValue = "com.two/com.two.TwoActivity"),
            rule("r3", markIds = emptyList(), targetKind = "app", targetValue = "com.three")
        )
        val out = e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "这是聊天页面", 0L)
        assertEquals(ReplacementEngine.Action.JUMP, out.action)
        assertEquals(listOf("r1", "r2", "r3"), ids(out))
        assertEquals("jump-marks-matched", out.reason)
    }

    @Test fun markMissBlocksWholeSourceEvenIfSomeRuleHasNoMarks() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("marked", markIds = listOf("m1"), targetValue = "com.one/com.one.OneActivity"),
            rule("direct", markIds = emptyList(), targetKind = "app", targetValue = "com.two")
        )
        val out = e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "首页", 0L)
        assertEquals(ReplacementEngine.Action.WAIT, out.action)
        assertTrue(out.rules.isEmpty())
        assertEquals("marks-not-matched", out.reason)
    }

    @Test fun allDisabledMarksDoNotMakeSourceDirectJump() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("r1", markIds = listOf("disabled"), targetValue = "com.one/com.one.OneActivity")
        )
        val out = e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "聊天", 0L)
        assertEquals(ReplacementEngine.Action.WAIT, out.action)
        assertEquals("marks-not-matched", out.reason)
    }

    @Test fun ruleWithoutMarkIdsUsesSourceAppMarks() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("r1", markIds = emptyList(), targetKind = "app", targetValue = "com.target")
        )
        val miss = e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "首页", 0L)
        assertEquals(ReplacementEngine.Action.WAIT, miss.action)
        assertEquals("marks-not-matched", miss.reason)
        val hit = e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "聊天页面", 0L)
        assertEquals(ReplacementEngine.Action.JUMP, hit.action)
        assertEquals("jump-marks-matched", hit.reason)
        assertEquals("聊天", hit.matchedMark)
    }

    @Test fun nodeHitSatisfiesMarkedRuleWithoutText() {
        val e = ReplacementEngine()
        val nodeMark = Mark(
            "n1", "com.source", "App", "", "", true,
            markKind = Mark.KIND_NODE,
            selector = NodeSelector(packageName = "com.source", viewId = "id/btn")
        )
        val rules = listOf(rule("r1", markIds = listOf("n1"), targetKind = "app", targetValue = "com.target"))
        val miss = e.evaluate(
            rules, listOf(nodeMark), "com.source", "com.source.HomeActivity", "", 0L
        )
        assertEquals(ReplacementEngine.Action.WAIT, miss.action)
        val hit = e.evaluate(
            rules, listOf(nodeMark), "com.source", "com.source.HomeActivity", "", 0L,
            nodeHitIds = setOf("n1")
        )
        assertEquals(ReplacementEngine.Action.JUMP, hit.action)
        assertEquals("n1", hit.matchedMark)
    }

    @Test fun nodeHitSatisfiesAutoSourceNodeMarkWithoutText() {
        val e = ReplacementEngine()
        val nodeMark = Mark(
            "n1", "com.source", "App", "", "", true,
            markKind = Mark.KIND_NODE,
            selector = NodeSelector(packageName = "com.source", viewId = "id/btn")
        )
        val rules = listOf(rule("r1", markIds = emptyList(), targetKind = "app", targetValue = "com.target"))
        val miss = e.evaluate(
            rules, listOf(nodeMark), "com.source", "com.source.HomeActivity", "", 0L
        )
        assertEquals(ReplacementEngine.Action.WAIT, miss.action)
        val hit = e.evaluate(
            rules, listOf(nodeMark), "com.source", "com.source.HomeActivity", "", 0L,
            nodeHitIds = setOf("n1")
        )
        assertEquals(ReplacementEngine.Action.JUMP, hit.action)
        assertEquals("n1", hit.matchedMark)
    }

    @Test fun sourceWithoutAnyEnabledMarksStillDirectJumps() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("r1", markIds = emptyList(), targetKind = "app", targetValue = "com.target")
        )
        val onlyDisabledMarks = marks.filter { !it.enabled }
        val out = e.evaluate(rules, onlyDisabledMarks, "com.source", "com.source.HomeActivity", "", 0L)
        assertEquals(ReplacementEngine.Action.JUMP, out.action)
        assertEquals(listOf("r1"), ids(out))
        assertEquals("jump-no-marks", out.reason)
    }

    @Test fun sourceActivityRuleOnlyMatchesItsActivity() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule(
                "r1", sourceKind = "activity",
                sourceValue = "com.source/com.source.HomeActivity",
                markIds = emptyList(), targetKind = "app", targetValue = "com.target"
            )
        )
        val other = e.evaluate(rules, emptyList(), "com.source", "com.source.SettingsActivity", "", 0L)
        assertEquals(ReplacementEngine.Action.WAIT, other.action)
        val hit = e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 0L)
        assertEquals(ReplacementEngine.Action.JUMP, hit.action)
    }

    @Test fun differentPackageAndDisabledRulesNeverJump() {
        val e = ReplacementEngine()
        assertEquals(
            ReplacementEngine.Action.WAIT,
            e.evaluate(listOf(rule("r1", enabled = false)), marks, "com.source", "com.source.HomeActivity", "聊天", 0L).action
        )
        assertEquals(
            ReplacementEngine.Action.WAIT,
            e.evaluate(listOf(rule("r1")), marks, "com.other", "com.other.HomeActivity", "聊天", 0L).action
        )
    }

    @Test fun sameSourcePageRuleIsExcluded() {
        val e = ReplacementEngine()
        val r = rule(
            "r1", sourceKind = "activity",
            sourceValue = "com.source/com.source.HomeActivity",
            targetKind = "activity",
            targetValue = "com.source/com.source.HomeActivity",
            markIds = emptyList()
        )
        val out = e.evaluate(listOf(r), emptyList(), "com.source", "com.source.HomeActivity", "", 0L)
        assertEquals(ReplacementEngine.Action.WAIT, out.action)
    }

    @Test fun sameAppTargetStaysLatchedAfterReturningToSource() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1"))
        e.onLaunch("com.source", listOf(TargetRef("com.source", "com.source.TargetActivity")), at = 0L)
        val target = e.evaluate(rules, marks, "com.source", "com.source.TargetActivity", "聊天", 300L)
        assertEquals(ReplacementEngine.Action.BLOCKED, target.action)
        assertEquals("target-lock", target.reason)
        // 目标页回到来源页后仍然保持本次来源应用锁，不会因为“看过目标”就重跳。
        val back = e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "聊天", 2400L)
        assertEquals(ReplacementEngine.Action.BLOCKED, back.action)
        assertEquals("trigger-latched", back.reason)
    }

    @Test fun sourceActivityChangeWithoutAppSwitchDoesNotRearm() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = emptyList()))
        e.onLaunch("com.source", listOf(TargetRef("com.source", "com.source.TargetActivity")), at = 0L)
        assertEquals(
            ReplacementEngine.Action.BLOCKED,
            e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 300L).action
        )
        // 同一个来源应用内的另一个 Activity 不算离开应用，锁继续。
        val otherPage = e.evaluate(
            rules, emptyList(), "com.source", "com.source.OtherActivity", "", 500L
        )
        assertEquals(ReplacementEngine.Action.BLOCKED, otherPage.action)
        assertEquals("trigger-latched", otherPage.reason)
    }

    @Test fun leavingSourceAppRearmsOnlyOnNextVisit() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = emptyList()))
        e.onLaunch("com.source", listOf(TargetRef("com.source", "com.source.TargetActivity")), at = 0L)
        assertEquals(
            ReplacementEngine.Action.BLOCKED,
            e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 300L).action
        )
        // 离开来源应用，锁释放。
        assertEquals(
            ReplacementEngine.Action.WAIT,
            e.evaluate(rules, emptyList(), "com.other", "com.other.HomeActivity", "", 500L).action
        )
        assertFalse(e.hasSession())
        // 再次进入来源应用，才重新允许触发。
        assertEquals(
            ReplacementEngine.Action.JUMP,
            e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 700L).action
        )
    }

    @Test fun markerIsCheckedAgainOnlyAfterLeavingSourceApp() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1"))
        e.onLaunch("com.source", listOf(TargetRef("com.source", "com.source.TargetActivity")), at = 0L)
        // 本次来源应用访问已经触发过，之后标记在不在都不再重跳。
        assertEquals(
            ReplacementEngine.Action.BLOCKED,
            e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "聊天", 300L).action
        )
        assertEquals(
            ReplacementEngine.Action.BLOCKED,
            e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "首页", 900L).action
        )
        assertEquals(
            ReplacementEngine.Action.BLOCKED,
            e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "聊天", 2000L).action
        )
        // 切到别的应用再回来，才重新查标记。
        assertEquals(
            ReplacementEngine.Action.WAIT,
            e.evaluate(rules, marks, "com.other", "com.other.HomeActivity", "聊天", 2100L).action
        )
        val missing = e.evaluate(
            rules, marks, "com.source", "com.source.HomeActivity", "首页", 2200L
        )
        assertEquals(ReplacementEngine.Action.WAIT, missing.action)
        assertEquals("marks-not-matched", missing.reason)
        val hit = e.evaluate(
            rules, marks, "com.source", "com.source.HomeActivity", "聊天", 2300L
        )
        assertEquals(ReplacementEngine.Action.JUMP, hit.action)
        assertEquals("jump-marks-matched", hit.reason)
    }

    @Test fun targetClassUnknownBlocksInsteadOfRepeating() {
        val e = ReplacementEngine()
        e.onLaunch("com.source", listOf(TargetRef("com.source", "com.source.TargetActivity")), at = 0L)
        val out = e.evaluate(listOf(rule("r1")), marks, "com.source", null, "聊天", 300L)
        assertEquals(ReplacementEngine.Action.BLOCKED, out.action)
        assertEquals("trigger-latched", out.reason)
        // 同包目标类名一直读不到时，来源应用内保持静默，不能每 2 秒再跳一次。
        val later = e.evaluate(listOf(rule("r1")), marks, "com.source", null, "聊天", 3500L)
        assertEquals(ReplacementEngine.Action.BLOCKED, later.action)
        assertEquals("trigger-latched", later.reason)
        // 离开来源应用后解锁。
        val other = e.evaluate(listOf(rule("r1")), marks, "com.other", "com.other.HomeActivity", "聊天", 3600L)
        assertEquals(ReplacementEngine.Action.WAIT, other.action)
        val back = e.evaluate(listOf(rule("r1")), marks, "com.source", "com.source.HomeActivity", "聊天", 3700L)
        assertEquals(ReplacementEngine.Action.JUMP, back.action)
    }

    @Test fun samePackageTargetPageNeverRetriggersFromItsOwnMark() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("r1", markIds = emptyList(), targetValue = "com.source/com.source.TargetActivity")
        )
        val targetMarks = marks + Mark("m3", "com.source", "App", "动态", "", true)
        e.onLaunch("com.source", listOf(TargetRef("com.source", "com.source.TargetActivity")), at = 0L)
        val targetPage = e.evaluate(
            rules, targetMarks, "com.source", "com.source.TargetActivity", "空间动态\n动态", 300L
        )
        assertEquals(ReplacementEngine.Action.BLOCKED, targetPage.action)
        assertEquals("target-lock", targetPage.reason)
        val stillTarget = e.evaluate(
            rules, targetMarks, "com.source", "com.source.TargetActivity", "空间动态\n动态", 3500L
        )
        assertEquals(ReplacementEngine.Action.BLOCKED, stillTarget.action)
        assertEquals("target-lock", stillTarget.reason)
    }

    @Test fun alreadyTargetPageBlocksWithoutSession() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("r1", markIds = emptyList(), targetValue = "com.source/com.source.TargetActivity")
        )
        val out = e.evaluate(
            rules, marks, "com.source", "com.source.TargetActivity", "首页", 0L
        )
        assertEquals(ReplacementEngine.Action.BLOCKED, out.action)
        assertEquals("already-target", out.reason)
    }

    @Test fun crossAppTargetLocksUntilSourceAppIsLeft() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = emptyList(), targetKind = "app", targetValue = "com.target"))
        e.onLaunch("com.source", listOf(TargetRef("com.target", null)), at = 0L)
        val target = e.evaluate(rules, emptyList(), "com.target", "com.target.HomeActivity", "", 300L)
        assertEquals("target-lock", target.reason)
        // 从目标应用回到来源应用，仍在本次来源访问内，不能再次触发。
        val back = e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 2500L)
        assertEquals(ReplacementEngine.Action.BLOCKED, back.action)
        assertEquals("trigger-latched", back.reason)
        // 必须切到第三个应用，锁才释放；再回来才允许新一次触发。
        assertEquals(
            ReplacementEngine.Action.WAIT,
            e.evaluate(rules, emptyList(), "com.other", "com.other.HomeActivity", "", 2600L).action
        )
        assertEquals(
            ReplacementEngine.Action.JUMP,
            e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 2700L).action
        )
    }

    @Test fun homeSourceRearmsAfterTargetWasSeen() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("r1", markIds = emptyList(), sourceValue = "com.home",
                targetKind = "app", targetValue = "com.target")
        )
        e.onLaunch("com.home", listOf(TargetRef("com.target", null)), at = 0L)
        // 目标应用真正到前台，记下 targetSeen。
        assertEquals(
            "target-lock",
            e.evaluate(rules, emptyList(), "com.target", "com.target.HomeActivity", "", 300L, true).reason
        )
        // 用户按 Home 回到桌面：桌面来源必须重新武装，不能继续 trigger-latched。
        val backHome = e.evaluate(
            rules, emptyList(), "com.home", "com.home.Launcher", "", 2600L, true
        )
        assertEquals(ReplacementEngine.Action.JUMP, backHome.action)
        assertEquals("jump-no-marks", backHome.reason)
    }

    @Test fun homeSourceStaysLatchedUntilTargetAppears() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("r1", markIds = emptyList(), sourceValue = "com.home",
                targetKind = "app", targetValue = "com.target")
        )
        e.onLaunch("com.home", listOf(TargetRef("com.target", null)), at = 0L)
        // 目标从未出现时不能重跳，否则目标打不开会 20ms 循环拉起。
        val during = e.evaluate(
            rules, emptyList(), "com.home", "com.home.Launcher", "", 300L, true
        )
        assertEquals(ReplacementEngine.Action.BLOCKED, during.action)
        assertEquals("trigger-latched", during.reason)
        val later = e.evaluate(
            rules, emptyList(), "com.home", "com.home.Launcher", "", 3000L, true
        )
        assertEquals(ReplacementEngine.Action.BLOCKED, later.action)
        assertEquals("trigger-latched", later.reason)
    }

    @Test fun lockCoversEveryTargetInTheBundle() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule("r1", targetValue = "com.source/com.source.TargetActivity"),
            rule("r2", targetKind = "app", targetValue = "com.target")
        )
        e.onLaunch(
            "com.source",
            listOf(TargetRef("com.source", "com.source.TargetActivity"), TargetRef("com.target", null)),
            at = 0L
        )
        assertEquals(
            "target-lock",
            e.evaluate(rules, marks, "com.source", "com.source.TargetActivity", "聊天", 300L).reason
        )
        assertEquals(
            "target-lock",
            e.evaluate(rules, marks, "com.target", "com.target.HomeActivity", "聊天", 400L).reason
        )
        // 回到来源应用仍被锁住。
        assertEquals(
            ReplacementEngine.Action.BLOCKED,
            e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "聊天", 2500L).action
        )
        // 切到别的应用再回来，才允许新一次触发。
        assertEquals(
            ReplacementEngine.Action.WAIT,
            e.evaluate(rules, marks, "com.other", "com.other.HomeActivity", "聊天", 2600L).action
        )
        assertEquals(
            ReplacementEngine.Action.JUMP,
            e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", "聊天", 2700L).action
        )
    }

    @Test fun leavingToThirdAppClearsTargetLock() {
        val e = ReplacementEngine()
        e.onLaunch("com.source", listOf(TargetRef("com.target", null)), at = 0L)
        val third = e.evaluate(listOf(rule("r1")), marks, "com.other", "com.other.HomeActivity", "聊天", 300L)
        assertEquals(ReplacementEngine.Action.WAIT, third.action)
        assertFalse(e.hasSession())
    }

    @Test fun resetClearsTargetLock() {
        val e = ReplacementEngine()
        e.onLaunch("com.source", listOf(TargetRef("com.target", null)), at = 0L)
        assertTrue(e.hasSession())
        e.reset()
        assertFalse(e.hasSession())
    }

    @Test fun sourceStaysLatchedUntilAppSwitchEvenBeforeTargetAppears() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = emptyList(), targetKind = "app", targetValue = "com.target"))
        e.onLaunch("com.source", listOf(TargetRef("com.target", null)), at = 0L)
        // 目标应用还没真正到前台，来源应用也不能在 2 秒后自动重跳。
        val during = e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 300L)
        assertEquals(ReplacementEngine.Action.BLOCKED, during.action)
        assertEquals("trigger-latched", during.reason)
        val muchLater = e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 5_000L)
        assertEquals(ReplacementEngine.Action.BLOCKED, muchLater.action)
        assertEquals("trigger-latched", muchLater.reason)
        // 只有离开来源应用才解锁。
        assertEquals(
            ReplacementEngine.Action.WAIT,
            e.evaluate(rules, emptyList(), "com.other", "com.other.HomeActivity", "", 5_100L).action
        )
        assertEquals(
            ReplacementEngine.Action.JUMP,
            e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 5_200L).action
        )
    }

    @Test fun targetWithoutPackageLocksSourcePageInsteadOfRepeating() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = emptyList(), targetKind = "url", targetValue = "https://example.com"))
        e.onLaunch("com.source", listOf(TargetRef(null, null)), at = 0L)
        val source = e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 300L)
        assertEquals(ReplacementEngine.Action.BLOCKED, source.action)
        assertEquals("target-lock", source.reason)
        // 切到别的应用后锁释放；回到来源仍可以重新触发。
        val other = e.evaluate(rules, emptyList(), "com.other", "com.other.HomeActivity", "", 500L)
        assertEquals(ReplacementEngine.Action.WAIT, other.action)
        val back = e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", "", 700L)
        assertEquals(ReplacementEngine.Action.JUMP, back.action)
    }

    @Test fun pageKeyIsAppOrActivityPage() {
        val e = ReplacementEngine()
        assertEquals("com.source", e.pageKey("com.source", null))
        assertEquals(
            "com.source/com.source.HomeActivity",
            e.pageKey("com.source", "com.source.HomeActivity")
        )
    }

    @Test fun unknownClassTargetLockReleasesAfterTtlAndDoesNotRelockSameForeground() {
        val e = ReplacementEngine()
        val rules = listOf(
            rule(
                "r1", markIds = emptyList(), sourceValue = "com.android.launcher",
                targetKind = "app", targetValue = "bitpit.launcher"
            )
        )
        e.onLaunch("com.android.launcher", listOf(TargetRef("bitpit.launcher", null)), at = 0L)
        val within = e.evaluate(rules, emptyList(), "bitpit.launcher", null, "", 300L)
        assertEquals("target-lock", within.reason)
        val released = e.evaluate(rules, emptyList(), "bitpit.launcher", null, "", 2_000L)
        assertEquals(ReplacementEngine.Action.BLOCKED, released.action)
        assertEquals("target-lock-ttl-release", released.reason)
        // TTL 释放后同一前台不立刻重锁。
        val stillThere = e.evaluate(rules, emptyList(), "bitpit.launcher", null, "", 2_100L)
        assertEquals(ReplacementEngine.Action.WAIT, stillThere.action)
        assertEquals("ttl-cooldown", stillThere.reason)
        // 前台包变化后解除冷却，回到来源才允许新一次触发。
        val other = e.evaluate(rules, emptyList(), "com.other", "com.other.HomeActivity", "", 2_200L)
        assertEquals(ReplacementEngine.Action.WAIT, other.action)
        val back = e.evaluate(rules, emptyList(), "com.android.launcher", "com.android.launcher", "", 2_300L)
        assertEquals(ReplacementEngine.Action.JUMP, back.action)
    }

    @Test fun crossPackageUnknownClassStillLocksWithinTtl() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = emptyList(), targetKind = "app", targetValue = "com.target"))
        e.onLaunch("com.source", listOf(TargetRef("com.target", null)), at = 0L)
        val out = e.evaluate(rules, emptyList(), "com.target", null, "", 300L)
        assertEquals(ReplacementEngine.Action.BLOCKED, out.action)
        assertEquals("target-lock", out.reason)
    }

    @Test fun samePackageActivityWithMissingForegroundClassDoesNotOverlock() {
        val e = ReplacementEngine()
        e.onLaunch("com.source", listOf(TargetRef("com.source", "com.source.TargetActivity")), at = 0L)
        val out = e.evaluate(listOf(rule("r1")), marks, "com.source", null, "聊天", 300L)
        assertFalse(out.reason == "target-lock")
        assertEquals("trigger-latched", out.reason)
    }
}
