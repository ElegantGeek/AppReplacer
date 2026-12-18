package com.appreplacer.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 标记会话必须一直活着，直到用户点“结束”；不能像旧版一样等待 8 秒就自己消失。 */
class MarkSessionTest {

    @Test
    fun sessionStaysActiveUntilExplicitEnd() {
        MarkPick.request("com.android.launcher", "系统桌面")
        assertTrue(MarkPick.active)
        assertTrue(MarkPick.matches("com.android.launcher"))
        assertFalse(MarkPick.matches("com.example.other"))

        MarkPick.clear()
        assertFalse(MarkPick.active)
        assertFalse(MarkPick.matches("com.android.launcher"))
    }
}
