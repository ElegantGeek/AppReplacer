package com.elegantgeek.appreplacer

import com.elegantgeek.appreplacer.engine.ReplacementEngine
import com.elegantgeek.appreplacer.engine.ReplacementEngine.TargetRef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplacementEngineTest {

    private fun mark(id: String, enabled: Boolean = true) = Mark(
        id = id, pkg = "com.source", appLabel = "App", text = id, enabled = enabled,
        selector = NodeSelector(packageName = "com.source", viewId = "id/$id")
    )

    private val marks = listOf(mark("m1"), mark("m2", enabled = false))

    private fun rule(
        id: String,
        markIds: List<String> = listOf("m1"),
        activityIds: List<String> = emptyList(),
        sourceKind: String = "app",
        sourceValue: String = "com.source",
        targetKind: String = "app",
        targetValue: String = "com.target",
        enabled: Boolean = true
    ) = Rule(
        id = id, sourceKind = sourceKind, sourceValue = sourceValue,
        targetKind = targetKind, targetValue = targetValue, enabled = enabled,
        markIds = markIds, activityIds = activityIds
    )

    private fun ids(out: ReplacementEngine.Outcome) = out.rules.map { it.id }

    @Test fun noMarksAndNoControlsJumpsAllTargets() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = emptyList()), rule("r2", markIds = emptyList(), targetValue = "com.two"))
        val out = e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", 0L)
        assertEquals(ReplacementEngine.Action.JUMP, out.action)
        assertEquals(listOf("r1", "r2"), ids(out))
        assertEquals("jump-no-marks", out.reason)
    }

    @Test fun nodeHitSatisfiesMarkedRuleAndJumpsEligibleRules() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = listOf("m1")), rule("r2", markIds = listOf("m2")))
        val out = e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", 0L, nodeHitIds = setOf("m1"))
        assertEquals(ReplacementEngine.Action.JUMP, out.action)
        assertEquals(listOf("r1", "r2"), ids(out))
        assertEquals("m1", out.matchedMark)
        // 没有任何节点命中则等待，绝不按旧文字兜底。
        val miss = e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", 0L, nodeHitIds = emptySet())
        assertEquals(ReplacementEngine.Action.WAIT, miss.action)
        assertEquals("marks-not-matched", miss.reason)
    }

    @Test fun ruleWithoutMarksUsesAllEnabledSourceControls() {
        val e = ReplacementEngine()
        val out = e.evaluate(
            listOf(rule("r1", markIds = emptyList())), marks,
            "com.source", "com.source.HomeActivity", 0L, nodeHitIds = setOf("m1")
        )
        assertEquals(ReplacementEngine.Action.JUMP, out.action)
        assertEquals("jump-marks-matched", out.reason)
        val miss = e.evaluate(
            listOf(rule("r1", markIds = emptyList())), marks,
            "com.source", "com.source.HomeActivity", 0L, nodeHitIds = emptySet()
        )
        assertEquals(ReplacementEngine.Action.WAIT, miss.action)
    }

    @Test fun activityPageConditionMatchesForegroundActivityDirectly() {
        val e = ReplacementEngine()
        val page = "com.source/com.source.HomeActivity"
        val rules = listOf(rule("r1", markIds = emptyList(), activityIds = listOf(page)))
        val hit = e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", 0L)
        assertEquals(ReplacementEngine.Action.JUMP, hit.action)
        assertEquals("jump-activity-matched", hit.reason)
        assertEquals(listOf("r1"), ids(hit))
        val other = e.evaluate(rules, emptyList(), "com.source", "com.source.SettingsActivity", 0L)
        assertEquals(ReplacementEngine.Action.WAIT, other.action)
        assertEquals("activity-not-matched", other.reason)
    }

    @Test fun activityConditionCanBeCombinedWithControlsOr() {
        val e = ReplacementEngine()
        val page = "com.source/com.source.HomeActivity"
        val rules = listOf(rule("r1", markIds = listOf("m1"), activityIds = listOf(page)))
        // 活动页命中即生效，不需要控件命中。
        assertEquals(
            ReplacementEngine.Action.JUMP,
            e.evaluate(rules, marks, "com.source", "com.source.HomeActivity", 0L).action
        )
        // 控件命中但不在所选活动页：活动页条件不满足，规则不参与。
        val other = e.evaluate(
            rules, marks, "com.source", "com.source.SettingsActivity", 0L, nodeHitIds = setOf("m1")
        )
        assertEquals(ReplacementEngine.Action.WAIT, other.action)
        assertEquals("activity-not-matched", other.reason)
    }

    @Test fun onlyRulesWhoseActivityMatchesOrUnrestrictedFire() {
        val e = ReplacementEngine()
        val pageA = "com.source/com.source.AActivity"
        val pageB = "com.source/com.source.BActivity"
        val rules = listOf(
            rule("a", markIds = emptyList(), activityIds = listOf(pageA)),
            rule("b", markIds = emptyList(), activityIds = listOf(pageB)),
            rule("any", markIds = emptyList())
        )
        val outA = e.evaluate(rules, emptyList(), "com.source", "com.source.AActivity", 0L)
        assertEquals(ReplacementEngine.Action.JUMP, outA.action)
        assertEquals(listOf("a", "any"), ids(outA))
        val outB = e.evaluate(rules, emptyList(), "com.source", "com.source.BActivity", 0L)
        assertEquals(listOf("b", "any"), ids(outB))
    }

    @Test fun legacyActivitySourceStillMatchesAsCondition() {
        val e = ReplacementEngine()
        val rules = listOf(rule(
            "legacy", markIds = emptyList(), sourceKind = "activity",
            sourceValue = "com.source/com.source.HomeActivity"
        ))
        assertEquals(
            ReplacementEngine.Action.WAIT,
            e.evaluate(rules, emptyList(), "com.source", "com.source.SettingsActivity", 0L).action
        )
        assertEquals(
            ReplacementEngine.Action.JUMP,
            e.evaluate(rules, emptyList(), "com.source", "com.source.HomeActivity", 0L).action
        )
    }

    @Test fun differentPackageDisabledAndSameAppTargetNeverJump() {
        val e = ReplacementEngine()
        assertEquals(
            ReplacementEngine.Action.WAIT,
            e.evaluate(listOf(rule("r1", enabled = false)), emptyList(), "com.source", "com.source.HomeActivity", 0L).action
        )
        assertEquals(
            ReplacementEngine.Action.WAIT,
            e.evaluate(listOf(rule("r1")), emptyList(), "com.other", "com.other.HomeActivity", 0L).action
        )
        val same = e.evaluate(
            listOf(rule("same", markIds = emptyList(), targetValue = "com.source")),
            emptyList(), "com.source", "com.source.HomeActivity", 0L
        )
        assertEquals(ReplacementEngine.Action.WAIT, same.action)
    }

    @Test fun crossAppTargetLocksUntilSourceAppIsLeft() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = emptyList(), targetValue = "com.target"))
        e.onLaunch("com.source", listOf(TargetRef("com.target", null)), at = 0L)
        assertEquals("target-lock", e.evaluate(rules, emptyList(), "com.target", "com.target.Home", 300L).reason)
        val back = e.evaluate(rules, emptyList(), "com.source", "com.source.Home", 2500L)
        assertEquals(ReplacementEngine.Action.BLOCKED, back.action)
        assertEquals("trigger-latched", back.reason)
        assertEquals(ReplacementEngine.Action.WAIT, e.evaluate(rules, emptyList(), "com.other", "com.other.Home", 2600L).action)
        assertEquals(ReplacementEngine.Action.JUMP, e.evaluate(rules, emptyList(), "com.source", "com.source.Home", 2700L).action)
    }

    @Test fun homeSourceRearmsAfterTargetWasSeen() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = emptyList(), sourceValue = "com.home", targetValue = "com.target"))
        e.onLaunch("com.home", listOf(TargetRef("com.target", null)), at = 0L)
        assertEquals("target-lock", e.evaluate(rules, emptyList(), "com.target", "com.target.Home", 300L, true).reason)
        val back = e.evaluate(rules, emptyList(), "com.home", "com.home.Launcher", 2600L, true)
        assertEquals(ReplacementEngine.Action.JUMP, back.action)
        assertEquals("jump-no-marks", back.reason)
    }

    @Test fun homeSourceStaysLatchedUntilTargetAppears() {
        val e = ReplacementEngine()
        val rules = listOf(rule("r1", markIds = emptyList(), sourceValue = "com.home", targetValue = "com.target"))
        e.onLaunch("com.home", listOf(TargetRef("com.target", null)), at = 0L)
        val during = e.evaluate(rules, emptyList(), "com.home", "com.home.Launcher", 300L, true)
        assertEquals("trigger-latched", during.reason)
        assertTrue(e.hasSession())
    }
}
