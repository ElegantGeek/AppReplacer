package com.elegantgeek.appreplacer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 抓取智能卡必须和规则页 smartCardSize() 同尺寸：89vw、420dp 上限、1285:1660。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class CaptureCardUiTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    @Test
    fun sizeKeepsRuleCardAspectAndWidthCap() {
        val (w, h) = CaptureCardUi.size(ctx, 1233, 2673)
        val aspect = 1285f / 1660f
        assertTrue(w > 0)
        assertTrue(h > 0)
        assertEquals(aspect, w.toFloat() / h.toFloat(), 0.01f)
        assertTrue(w <= CaptureCardUi.dp(ctx, 420f))
        assertTrue(w <= (1233 * 0.89f).toInt() + 1)
    }

    @Test
    fun sizeShrinksOnNarrowStage() {
        val narrow = 720
        val (w, h) = CaptureCardUi.size(ctx, narrow, 1600)
        assertTrue(w <= (narrow * 0.89f).toInt() + 1)
        assertEquals(1285f / 1660f, w.toFloat() / h.toFloat(), 0.01f)
    }
}
