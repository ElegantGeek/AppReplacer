package com.elegantgeek.appreplacer

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ShareUpdateTest {

    private val newLink = "https://1817773289.share.123pan.cn/123pan/vzovjv-LTfbh?pwd=geek#"

    @Test fun defaultShareLinkIsNewShareAndParses() {
        val parsed = parseShareLink(Update.SHARE_URL)
        assertNotNull(parsed)
        assertEquals("vzovjv-LTfbh", parsed!!.shareKey)
        assertEquals("geek", parsed.password)
        assertEquals(newLink.substringBefore("#"), parsed.referer)
        assertEquals(parsed, parseShareLink(newLink))
    }

    @Test fun parseShareLinkAcceptsEncodedPwdAndOptional123panPrefix() {
        val encoded = parseShareLink("https://1817773289.share.123pan.cn/123pan/vzovjv-LTfbh?pwd=g%65ek&foo=1")
        assertEquals("geek", encoded!!.password)
        val short = parseShareLink("https://www.123pan.cn/vzovjv-LTfbh?SharePwd=geek")
        assertEquals("vzovjv-LTfbh", short!!.shareKey)
        assertEquals("geek", short.password)
        val noPwd = parseShareLink("https://1817773289.share.123pan.cn/123pan/vzovjv-LTfbh")
        assertEquals("", noPwd!!.password)
    }

    @Test fun parseShareLinkRejectsUntrustedOrMalformedLinks() {
        assertNull(parseShareLink(""))
        assertNull(parseShareLink("http://1817773289.share.123pan.cn/123pan/vzovjv-LTfbh?pwd=geek"))
        assertNull(parseShareLink("https://evil.com/123pan/vzovjv-LTfbh?pwd=geek"))
        assertNull(parseShareLink("https://123pan.cn.evil.com/123pan/vzovjv-LTfbh?pwd=geek"))
        assertNull(parseShareLink("https://1817773289.share.123pan.cn/123pan/"))
        assertNull(parseShareLink("https://1817773289.share.123pan.cn/"))
        assertNull(parseShareLink("not a url"))
    }

    @Test fun shareGetUrlUsesNewShareKeyAndPassword() {
        val url = Update.shareGetUrl(0L, "0")
        assertTrue(url.startsWith("https://1817773289.share.123pan.cn/api/share/get?"))
        assertTrue(url.contains("shareKey=vzovjv-LTfbh"))
        assertTrue(url.contains("SharePwd=geek"))
        assertTrue(url.contains("ParentFileId=0"))
        assertTrue(url.contains("next=0"))
        assertTrue(url.contains("operateType=1"))
    }

    @Test fun shareDownloadInfoBodyUsesNewShareKeyAndFileMeta() {
        val body = JSONObject(
            Update.shareDownloadInfoBody(45243048L, 1611122L, "8b56dd13c8a84a191e0e2ef4697b6569", "1817773289-0")
        )
        assertEquals("vzovjv-LTfbh", body.getString("ShareKey"))
        assertEquals(45243048L, body.getLong("FileID"))
        assertEquals(1611122L, body.getLong("Size"))
        assertEquals("8b56dd13c8a84a191e0e2ef4697b6569", body.getString("Etag"))
        assertEquals("1817773289-0", body.getString("S3keyFlag"))
        assertTrue(body.isNull("OrderId"))
    }

    @Test fun parseShareFolderReadsNewShareStructureAndNext() {
        val item = JSONObject().apply {
            put("FileId", 44319922L)
            put("FileName", "AppReplacer")
            put("Type", 1)
            put("Size", 28335424L)
            put("Etag", "")
            put("S3KeyFlag", "1817773289-0")
        }
        val json = JSONObject().apply {
            put("code", 0)
            put("message", "ok")
            put("data", JSONObject().apply {
                put("Next", "-1")
                put("InfoList", JSONArray().put(item))
            })
        }
        val (entries, next) = Update.parseShareFolder(json)
        assertEquals("-1", next)
        assertEquals(1, entries.size)
        assertEquals("AppReplacer", entries[0].name)
        assertTrue(entries[0].isFolder)
        assertEquals(44319922L, entries[0].fileId)
    }

    @Test fun parseShareFolderMapsExpiredShareError() {
        val json = JSONObject().apply {
            put("code", 5103)
            put("message", "分享已过期")
        }
        try {
            Update.parseShareFolder(json)
            fail("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("5103"))
            assertTrue(e.message!!.contains("已失效"))
            assertEquals(UpdateFailureKind.HTTP, UpdateFailureKind.classify(e))
        }
    }

    @Test fun parseShareDownloadUrlReturnsWhitelistedDirectLink() {
        val json = JSONObject().apply {
            put("code", 0)
            put("data", JSONObject().apply {
                put("downloadPath", "/files/app.apk?sign=abc")
                put("dispatchList", JSONArray().put(JSONObject().put("prefix", "https://web.123pan.cn")))
            })
        }
        assertEquals(
            "https://web.123pan.cn/files/app.apk?sign=abc",
            Update.parseShareDownloadUrl(json)
        )
        val cdn = JSONObject().apply {
            put("code", 0)
            put("data", JSONObject().apply {
                put("downloadPath", "/dl/app.apk")
                put("dispatchList", JSONArray().put(JSONObject().put("prefix", "https://cdn.cjjd15.com")))
            })
        }
        assertEquals("https://cdn.cjjd15.com/dl/app.apk", Update.parseShareDownloadUrl(cdn))
    }

    @Test fun parseShareDownloadUrlMaps5112ToActionableMessage() {
        val json = JSONObject().apply {
            put("code", 5112)
            put("message", "您需要注册登录或付费后下载")
        }
        try {
            Update.parseShareDownloadUrl(json)
            fail("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("5112"))
            assertTrue(e.message!!.contains("分享源下载额度不足"))
            assertTrue(e.message!!.contains("GitHub Releases"))
            assertEquals(UpdateFailureKind.HTTP, UpdateFailureKind.classify(e))
        }
        val m5113 = Update.shareApiError(5113, "")
        assertTrue(m5113.contains("5113"))
        assertTrue(m5113.contains("需要登录或付费"))
    }

    @Test fun parseShareDownloadUrlRejectsMissingDispatchOrEmptyPath() {
        val noDispatch = JSONObject().apply {
            put("code", 0)
            put("data", JSONObject().apply { put("downloadPath", "/a.apk") })
        }
        try {
            Update.parseShareDownloadUrl(noDispatch)
            fail("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("没有可用下载线路"))
        }
        val emptyPath = JSONObject().apply {
            put("code", 0)
            put("data", JSONObject().apply {
                put("downloadPath", "")
                put("dispatchList", JSONArray().put(JSONObject().put("prefix", "https://web.123pan.cn")))
            })
        }
        try {
            Update.parseShareDownloadUrl(emptyPath)
            fail("expected IOException")
        } catch (e: IOException) {
            assertTrue(e.message!!.contains("下载直链为空"))
        }
    }

    @Test fun shareDownloadWhitelistAllows123PanAndOfficialCdnOnly() {
        assertTrue(Update.isAllowedUpdateUrl("https://1817773289.share.123pan.cn/api"))
        assertTrue(Update.isAllowedUpdateUrl("https://web.123pan.cn/a.apk"))
        assertTrue(Update.isAllowedUpdateUrl("https://cdn.123295.com/a.apk"))
        assertTrue(Update.isAllowedUpdateUrl("https://cdn.cjjd15.com/a.apk"))
        assertTrue(Update.isAllowedDownloadUrl("https://cdn.cjjd15.com/a.apk"))
        assertTrue(Update.isAllowedDownloadUrl("https://github.com/ElegantGeek/AppReplacer/releases/download/v4.0.0/a.apk"))
        assertTrue(!Update.isAllowedUpdateUrl("http://web.123pan.cn/a.apk"))
        assertTrue(!Update.isAllowedUpdateUrl("https://123pan.cn.evil.com/a.apk"))
        assertTrue(!Update.isAllowedUpdateUrl("https://evil.com/a.apk"))
    }
}
