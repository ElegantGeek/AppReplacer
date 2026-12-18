package com.elegantgeek.appreplacer

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShortcutStaleTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    private fun install(pkg: String) {
        val app = ApplicationInfo().apply {
            packageName = pkg
            name = pkg
            nonLocalizedLabel = pkg
            enabled = true
        }
        Shadows.shadowOf(ctx.packageManager).addPackage(
            PackageInfo().apply {
                packageName = pkg
                applicationInfo = app
            }
        )
    }

    private fun entry(pkg: String, id: String, enabled: Boolean = true, stale: Boolean = false) =
        SavedShortcut(
            packageName = pkg,
            shortcutId = id,
            userSerial = 0L,
            label = "标签",
            appLabel = "应用",
            enabled = enabled,
            stale = stale
        )

    @Before
    @After
    fun clearPrefs() {
        ctx.getSharedPreferences("appreplacer_shortcuts", 0).edit().clear().commit()
    }

    @Test
    fun installedPackageIsNotStaleAndKeepsEnabled() {
        install("com.installed")
        val store = ShortcutStore(
            ctx,
            StaleInstallValidator(PackageInstallChecker.pm(ctx), { 0L })
        )
        store.save(listOf(entry("com.installed", "s1", enabled = true)))

        assertEquals(0, store.markStale())
        val after = store.load()
        assertEquals(1, after.size)
        assertFalse(after[0].stale)
        assertTrue(after[0].enabled)
    }

    @Test
    fun uninstalledPackageIsMarkedStaleWithoutFlippingEnabled() {
        val store = ShortcutStore(
            ctx,
            StaleInstallValidator(PackageInstallChecker.pm(ctx), { 0L })
        )
        store.save(listOf(entry("com.gone", "s1", enabled = true)))

        assertEquals(1, store.markStale())
        val after = store.load()
        assertTrue(after[0].stale)
        assertTrue(after[0].enabled)
    }

    @Test
    fun onlyTheUninstalledEntryIsMarked() {
        install("com.kept")
        val store = ShortcutStore(
            ctx,
            StaleInstallValidator(PackageInstallChecker.pm(ctx), { 0L })
        )
        store.save(listOf(entry("com.kept", "s1"), entry("com.gone", "s2")))

        store.markStale()
        val after = store.load().sortedBy { it.shortcutId }
        assertFalse(after[0].stale)
        assertTrue(after[1].stale)
    }

    @Test
    fun removeStaleDeletesOnlyStaleAndReturnsCount() {
        install("com.kept")
        val store = ShortcutStore(ctx)
        store.save(
            listOf(
                entry("com.kept", "s1"),
                entry("com.gone", "s2", stale = true),
                entry("com.gone2", "s3", stale = true)
            )
        )

        assertEquals(2, store.removeStale())
        val after = store.load()
        assertEquals(1, after.size)
        assertEquals("com.kept", after[0].packageName)
    }

    @Test
    fun emptyStoreDoesNotQueryChecker() {
        val checker = FakeChecker(emptySet())
        val validator = StaleInstallValidator(checker, { 0L })
        val store = ShortcutStore(ctx, validator)

        assertEquals(0, store.markStale())
        assertEquals(0, checker.calls)
    }

    @Test
    fun withinTtlReusesCacheAndDoesNotRequery() {
        val checker = FakeChecker(setOf("com.a"))
        var now = 0L
        val validator = StaleInstallValidator(checker, { now }, ttlMs = 1_000L, minScanIntervalMs = 0L)
        val store = ShortcutStore(ctx, validator)
        store.save(listOf(entry("com.a", "s1")))

        store.markStale()
        assertEquals(1, checker.calls)

        now = 500L
        store.markStale()
        assertEquals(1, checker.calls)
    }

    @Test
    fun afterTtlRequeriesPackage() {
        val checker = FakeChecker(setOf("com.a"))
        var now = 0L
        val validator = StaleInstallValidator(checker, { now }, ttlMs = 1_000L, minScanIntervalMs = 0L)
        val store = ShortcutStore(ctx, validator)
        store.save(listOf(entry("com.a", "s1")))

        store.markStale()
        now = 1_001L
        store.markStale()
        assertEquals(2, checker.calls)
    }

    @Test
    fun alreadyStaleEntriesAreNotRechecked() {
        val checker = FakeChecker(setOf("com.kept"))
        var now = 0L
        val validator = StaleInstallValidator(checker, { now }, ttlMs = 1_000L, minScanIntervalMs = 0L)
        val store = ShortcutStore(ctx, validator)
        store.save(
            listOf(
                entry("com.kept", "s1"),
                entry("com.gone", "s2", stale = true)
            )
        )

        store.markStale()
        // 只有 com.kept 被查；已 stale 的 com.gone 不回查。
        assertEquals(1, checker.calls)
    }

    private class FakeChecker(private val installed: Set<String>) : PackageInstallChecker {
        var calls = 0
            private set

        override fun isInstalled(packageName: String): Boolean {
            calls++
            return packageName in installed
        }
    }
}
