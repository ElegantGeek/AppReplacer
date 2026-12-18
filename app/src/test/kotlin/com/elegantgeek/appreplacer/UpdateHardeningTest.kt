package com.elegantgeek.appreplacer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** 更新链路安全加固的纯函数回归：版本比较、选包、域名白名单、校验单与哈希。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateHardeningTest {

    @Test fun releaseAndPreviewVersionsCompareLikeSemver() {
        assertTrue(Update.compareVersion("3.0.1", "3.0.0") > 0)
        assertTrue(Update.compareVersion("3.0.0", "3.0.0-preview.99") > 0)
        assertTrue(Update.compareVersion("3.0.0-preview.10", "3.0.0-preview.2") > 0)
        assertTrue(Update.compareVersion("3.0.1-preview.1", "3.0.0-preview.9") > 0)
        assertTrue(Update.compareVersion("3.0.1", "3.0.1-preview.1") > 0)
        assertTrue(Update.compareVersion("2.39.0-rc.11", "2.39.0-rc.2") > 0)
        assertTrue(Update.compareVersion("2.39.0", "2.39.0-rc11") > 0)
        assertEquals(0, Update.compareVersion("3.0", "3.0.0"))
    }

    @Test fun malformedVersionDoesNotCrash() {
        assertNull(Update.parseVersion(""))
        assertNull(Update.parseVersion("v"))
        assertNull(Update.parseVersion("abc"))
        assertEquals(0, Update.compareVersion("abc", "3.0.0"))
    }

    @Test fun pickApkPrefersAndroidSuffixAndSkipsDebug() {
        val names = listOf(
            "elegantgeek-appreplacer-3.0.1-debug.apk" to false,
            "elegantgeek-appreplacer-3.0.1-android.apk" to false
        )
        assertEquals("elegantgeek-appreplacer-3.0.1-android.apk", Update.pickApk(names, "3.0.1"))
        val legacy = listOf("elegantgeek-appreplacer-2.39.0.apk" to false)
        assertEquals("elegantgeek-appreplacer-2.39.0.apk", Update.pickApk(legacy, "2.39.0"))
        val onlyDebug = listOf("elegantgeek-appreplacer-3.0.1-debug.apk" to false)
        assertNull(Update.pickApk(onlyDebug, "3.0.1"))
        val folders = listOf("elegantgeek-appreplacer-3.0.1-android.apk" to true)
        assertNull(Update.pickApk(folders, "3.0.1"))
    }

    @Test fun updateUrlMustBeHttps123pan() {
        assertTrue(Update.isAllowedUpdateUrl("https://1817773289.share.123pan.cn/api/v2/x"))
        assertTrue(Update.isAllowedUpdateUrl("https://123pan.cn/file"))
        assertFalse(Update.isAllowedUpdateUrl("http://1817773289.share.123pan.cn/api"))
        assertFalse(Update.isAllowedUpdateUrl("https://evil123pan.cn/file"))
        assertFalse(Update.isAllowedUpdateUrl("https://123pan.cn.evil.com/file"))
        assertFalse(Update.isAllowedUpdateUrl("not a url"))
    }

    @Test fun parseSha256SumsFindsMatchingApkOnly() {
        val h1 = "18ed4159ac26cda5b5fd9b5676de976ad24215c5d76de3ac95b8cc9e2d5e265a"
        val h2 = "a".repeat(64)
        val text = "$h1  elegantgeek-appreplacer-3.0.1-android.apk\r\n$h2  other.apk\n"
        assertEquals(h1, Update.parseSha256Sums(text, "elegantgeek-appreplacer-3.0.1-android.apk"))
        assertEquals(h2, Update.parseSha256Sums(text, "other.apk"))
        assertNull(Update.parseSha256Sums(text, "missing.apk"))
        assertNull(Update.parseSha256Sums("not-a-hash  other.apk", "other.apk"))
        assertNull(Update.parseSha256Sums("", "other.apk"))
    }

    @Test fun sha256HexMatchesKnownVector() {
        val f = File.createTempFile("sha256", ".tmp")
        try {
            f.writeText("abc")
            assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Update.sha256Hex(f))
        } finally {
            f.delete()
        }
    }
}
