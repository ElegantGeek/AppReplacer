package com.elegantgeek.appreplacer

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 存储损坏时不再静默丢失原始数据：回退空表前把原始 JSON 隔离备份。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StoreRobustnessTest {
    private lateinit var ctx: Context

    @Before fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("appreplacer", Context.MODE_PRIVATE).edit().clear().commit()
        ctx.getSharedPreferences("appreplacer_shortcuts", Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun corruptRulesAreQuarantinedBeforeFallback() {
        val bad = "[{\"id\":\"r1\","
        Store.prefs(ctx).edit().putString("rules_json", bad).commit()
        assertTrue(Store.rules(ctx).isEmpty())
        assertEquals(bad, Store.quarantined(ctx, marks = false))
    }

    @Test fun corruptMarksAreQuarantinedBeforeFallback() {
        val bad = "{\"not\":\"an array\"}"
        Store.prefs(ctx).edit().putString("marks_json", bad).commit()
        assertTrue(Store.marks(ctx).isEmpty())
        assertEquals(bad, Store.quarantined(ctx, marks = true))
    }

    @Test fun emptyListIsNotQuarantined() {
        Store.prefs(ctx).edit().putString("rules_json", "[]").commit()
        assertTrue(Store.rules(ctx).isEmpty())
        assertNull(Store.quarantined(ctx, marks = false))
    }

    @Test fun validRulesRoundTrip() {
        val rule = Rule(
            "r1", "app", "com.src", "来源", "app", "com.tgt", "目标", true, listOf("m1")
        )
        Store.saveRules(ctx, listOf(rule))
        val loaded = Store.rules(ctx)
        assertEquals(1, loaded.size)
        assertEquals("com.tgt", loaded[0].targetValue)
        assertEquals(listOf("m1"), loaded[0].markIds)
    }
}
