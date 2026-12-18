package com.elegantgeek.appreplacer

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * 活动页 JSON / SharedPreferences 测试。JSON 使用 Android 的 org.json，
 * 因此走 Robolectric；不启动 Activity、不依赖无障碍服务。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActivityPageStoreTest {

    private val ctx get() = RuntimeEnvironment.getApplication()
    private val store get() = ActivityPageStore(ctx)

    @Before
    fun clearPrefs() {
        Store.prefs(ctx).edit().clear().commit()
    }

    @After
    fun tearDown() {
        Store.prefs(ctx).edit().clear().commit()
    }

    @Test
    fun missingKeyReturnsEmptyWithoutCreatingTable() {
        assertEquals(emptyList<ActivityPage>(), store.load())
        assertFalse(Store.prefs(ctx).contains(ActivityPageStore.KEY))
    }

    @Test
    fun activityPageJsonRoundTripsAllFields() {
        val page = ActivityPage(
            pkg = "com.larus.nova",
            cls = "com.larus.nova.MainActivity",
            label = "豆包",
            firstAt = 111L,
            lastAt = 222L,
            count = 3
        )
        val parsed = ActivityPage.from(page.json())
        assertEquals(page, parsed)
        assertEquals("com.larus.nova/com.larus.nova.MainActivity", page.value)
        assertEquals("MainActivity", page.simpleName())
    }

    @Test
    fun recordUsesFixedKeyAndDeduplicatesCount() {
        val first = store.record("com.larus.nova", "com.larus.nova.MainActivity", "豆包")
        val second = store.record("com.larus.nova", "com.larus.nova.MainActivity", "")
        assertTrue(Store.prefs(ctx).contains(ActivityPageStore.KEY))
        val loaded = store.load()
        assertEquals(1, loaded.size)
        assertEquals(2, loaded[0].count)
        assertEquals(first.firstAt, loaded[0].firstAt)
        assertEquals(second.lastAt, loaded[0].lastAt)
        assertEquals("豆包", loaded[0].label)
    }

    @Test
    fun badJsonEntriesAreSkippedWithoutClearingGoodOnes() {
        Store.prefs(ctx).edit().putString(
            ActivityPageStore.KEY,
            """[
                {"pkg":"com.larus.nova","cls":"com.larus.nova.MainActivity","label":"豆包","firstAt":1,"lastAt":2,"count":2},
                {"pkg":"","cls":"com.bad.Empty"},
                {"cls":"com.bad.NoPkg"},
                "not-an-object",
                {"pkg":"com.tencent.mm","cls":"com.tencent.mm.ui.LauncherUI","label":"微信","firstAt":3,"lastAt":4,"count":1}
            ]"""
        ).commit()

        val loaded = store.load()
        assertEquals(2, loaded.size)
        assertTrue(loaded.any { it.pkg == "com.larus.nova" })
        assertTrue(loaded.any { it.pkg == "com.tencent.mm" })
    }

    @Test
    fun loadForPackageNeverReturnsOtherPackages() {
        Store.prefs(ctx).edit().putString(
            ActivityPageStore.KEY,
            """[
                {"pkg":"com.larus.nova","cls":"com.larus.nova.MainActivity"},
                {"pkg":"com.larus.nova","cls":"com.larus.nova.DetailActivity"},
                {"pkg":"com.tencent.mm","cls":"com.tencent.mm.ui.LauncherUI"}
            ]"""
        ).commit()

        val pages = store.loadForPackage("com.larus.nova")
        assertEquals(2, pages.size)
        assertTrue(pages.all { it.pkg == "com.larus.nova" })
        assertTrue(pages.none { it.pkg == "com.tencent.mm" })
    }

    @Test
    fun removeAndClearOnlyTouchActivityTable() {
        store.record("com.larus.nova", "com.larus.nova.MainActivity")
        store.record("com.tencent.mm", "com.tencent.mm.ui.LauncherUI")
        store.remove("com.larus.nova", "com.larus.nova.MainActivity")
        assertEquals(1, store.load().size)
        assertEquals("com.tencent.mm", store.load().first().pkg)
        store.clear()
        assertEquals(emptyList<ActivityPage>(), store.load())
        assertFalse(Store.prefs(ctx).contains(ActivityPageStore.KEY))
    }
}
