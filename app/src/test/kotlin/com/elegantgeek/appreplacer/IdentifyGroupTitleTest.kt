package com.elegantgeek.appreplacer

import org.junit.Assert.assertEquals
import org.junit.Test

class IdentifyGroupTitleTest {

    @Test
    fun pureMarkGroup() {
        assertEquals("微信 · 2 控件", identifyGroupTitle("微信", 2, 0, 0))
    }

    @Test
    fun markAndShortcutGroup() {
        assertEquals("微信 · 2 控件 · 3 快捷方式", identifyGroupTitle("微信", 2, 3, 0))
    }

    @Test
    fun activityOnlyGroup() {
        assertEquals("设置 · 1 活动页", identifyGroupTitle("设置", 0, 0, 1))
    }

    @Test
    fun shortcutOnlyGroupOmitsMarkCount() {
        assertEquals("淘宝 · 2 快捷方式", identifyGroupTitle("淘宝", 0, 2, 0))
    }

    @Test
    fun mixedWithActivityGroup() {
        assertEquals("浏览器 · 1 控件 · 2 快捷方式 · 1 活动页", identifyGroupTitle("浏览器", 1, 2, 1))
    }

    @Test
    fun emptyGroupShowsLabelOnly() {
        assertEquals("应用", identifyGroupTitle("应用", 0, 0, 0))
    }
}
