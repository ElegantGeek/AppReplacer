package com.elegantgeek.appreplacer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯 JVM 的活动页数据规则测试，不依赖 Android / Robolectric。 */
class ActivityPageCoreTest {

    @Test
    fun upsertDeduplicatesByPkgAndClsAndKeepsFirstAt() {
        val old = ActivityPage(
            pkg = "com.larus.nova",
            cls = "com.larus.nova.MainActivity",
            label = "豆包",
            firstAt = 100L,
            lastAt = 100L,
            count = 1
        )
        val result = ActivityPageStore.upsert(
            pages = listOf(old),
            pkg = "com.larus.nova",
            cls = "com.larus.nova.MainActivity",
            label = "",
            now = 2000L
        )
        assertEquals(1, result.size)
        val item = result.first()
        assertEquals("豆包", item.label)
        assertEquals(100L, item.firstAt)
        assertEquals(2000L, item.lastAt)
        assertEquals(2, item.count)
    }

    @Test
    fun upsertKeepsSamePackageDifferentActivities() {
        val pages = listOf(ActivityPage("com.larus.nova", "com.larus.nova.MainActivity"))
        val result = ActivityPageStore.upsert(
            pages = pages,
            pkg = "com.larus.nova",
            cls = "com.larus.nova.DetailActivity",
            now = 2000L
        )
        assertEquals(2, result.size)
        assertEquals(
            setOf("com.larus.nova.MainActivity", "com.larus.nova.DetailActivity"),
            result.map { it.cls }.toSet()
        )
    }

    @Test
    fun trimDiscardsOldestWhenOverLimit() {
        val old = listOf(
            ActivityPage("com.a", "com.a.A", firstAt = 1, lastAt = 100),
            ActivityPage("com.b", "com.b.B", firstAt = 2, lastAt = 200),
            ActivityPage("com.c", "com.c.C", firstAt = 3, lastAt = 300)
        )
        val result = ActivityPageStore.upsert(
            pages = old,
            pkg = "com.d",
            cls = "com.d.D",
            now = 400L,
            maxPages = 3
        )
        assertEquals(3, result.size)
        assertNull(result.firstOrNull { it.value == "com.a/com.a.A" })
        assertNotNull(result.firstOrNull { it.value == "com.d/com.d.D" })
        assertEquals(400L, result.firstOrNull { it.value == "com.d/com.d.D" }?.lastAt)
    }

    @Test
    fun filterForPackageReturnsOnlyWantedPackage() {
        val pages = listOf(
            ActivityPage("com.larus.nova", "com.larus.nova.MainActivity"),
            ActivityPage("com.larus.nova", "com.larus.nova.DetailActivity"),
            ActivityPage("com.tencent.mm", "com.tencent.mm.ui.LauncherUI")
        )
        val filtered = ActivityPageStore.filterForPackage(pages, "com.larus.nova")
        assertEquals(2, filtered.size)
        assertTrue(filtered.all { it.pkg == "com.larus.nova" })
        assertTrue(filtered.none { it.pkg == "com.tencent.mm" })
    }

    @Test
    fun emptyValuesAreNotWritableButReturnSafePage() {
        val result = ActivityPageStore.upsert(
            pages = emptyList(),
            pkg = "  ",
            cls = "  ",
            now = 100L
        )
        assertTrue(result.isEmpty())
    }
}
