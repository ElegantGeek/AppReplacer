package com.elegantgeek.appreplacer

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

/** GitHub Releases 源：JSON 容错、通道隔离、资产严格挑选、域名白名单与限流分类。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class GitHubUpdateTest {

    private fun release(
        tag: String,
        draft: Boolean = false,
        prerelease: Boolean = false,
        assets: List<Update.GitHubAsset> = emptyList()
    ) = Update.GitHubRelease(tag, draft, prerelease, assets)

    private fun assertThrowsIo(block: () -> Unit) {
        val e = runCatching(block).exceptionOrNull()
        assertTrue("期望 IOException，实际 ${e?.javaClass?.simpleName}", e is IOException)
    }

    // ---------- JSON 解析容错 ----------

    @Test fun parsesReleasesArrayWithAssets() {
        val json = """[
            {"tag_name":"v3.0.1","draft":false,"prerelease":false,
             "assets":[{"name":"elegantgeek-appreplacer-3.0.1-android.apk",
                         "browser_download_url":"https://objects.githubusercontent.com/a.apk","size":123456}]},
            {"tag_name":"v3.0.0-preview.1","draft":false,"prerelease":true,"assets":[]}
        ]"""
        val list = Update.parseGitHubReleases(json)
        assertEquals(2, list.size)
        assertEquals("v3.0.1", list[0].tagName)
        assertFalse(list[0].draft)
        assertFalse(list[0].prerelease)
        assertEquals(1, list[0].assets.size)
        assertEquals("https://objects.githubusercontent.com/a.apk", list[0].assets[0].downloadUrl)
        assertEquals(123456, list[0].assets[0].size)
        assertTrue(list[1].assets.isEmpty())
    }

    @Test fun parseSkipsEntriesWithoutTagNameAndToleratesMissingAssets() {
        val json = """[{"draft":false,"prerelease":false},{"tag_name":"v3.0.0"}]"""
        val list = Update.parseGitHubReleases(json)
        assertEquals(1, list.size)
        assertEquals("v3.0.0", list[0].tagName)
        assertTrue(list[0].assets.isEmpty())
    }

    @Test fun parseNonArrayInvalidJsonAndBlankAreParseFailures() {
        assertThrowsIo { Update.parseGitHubReleases("""{"tag_name":"v3.0.0"}""") }
        assertThrowsIo { Update.parseGitHubReleases("not json") }
        assertThrowsIo { Update.parseGitHubReleases("") }
    }

    // ---------- 通道隔离与版本选取 ----------

    @Test fun releaseChannelPicksHighestFormalIgnoringPrereleaseAndDraft() {
        val releases = listOf(
            release("v3.0.0"),
            release("v2.39.0"),
            release("v3.0.0-preview.2", prerelease = true),
            release("v3.1.0", draft = true),
            release("v3.0.2-preview.1", prerelease = true)
        )
        val picked = Update.pickGitHubRelease(releases, ReleaseChannel.RELEASE)
        assertEquals("v3.0.0", picked!!.tagName)
        assertFalse(picked.prerelease)
        assertFalse(picked.draft)
    }

    @Test fun previewChannelPicksHighestPrereleaseOnly() {
        val releases = listOf(
            release("v3.0.0"),
            release("v3.0.1-preview.1", prerelease = true),
            release("v3.0.1-preview.3", prerelease = true),
            release("v3.0.1-preview.2", draft = true, prerelease = true)
        )
        val picked = Update.pickGitHubRelease(releases, ReleaseChannel.PREVIEW)
        assertEquals("v3.0.1-preview.3", picked!!.tagName)
        assertTrue(picked.prerelease)
    }

    @Test fun draftIgnoredOnBothChannels() {
        val drafts = listOf(
            release("v3.0.0", draft = true),
            release("v3.0.0-preview.1", draft = true, prerelease = true)
        )
        assertNull(Update.pickGitHubRelease(drafts, ReleaseChannel.RELEASE))
        assertNull(Update.pickGitHubRelease(drafts, ReleaseChannel.PREVIEW))
    }

    @Test fun noCandidateWhenChannelHasOnlyOtherTrack() {
        assertNull(
            Update.pickGitHubRelease(
                listOf(release("v3.0.0-preview.1", prerelease = true)),
                ReleaseChannel.RELEASE
            )
        )
        assertNull(
            Update.pickGitHubRelease(listOf(release("v3.0.0")), ReleaseChannel.PREVIEW)
        )
    }

    // ---------- tag 解析 ----------

    @Test fun tagNormalizationAndClassification() {
        assertEquals("3.0.0", Update.normalizeTagName("v3.0.0"))
        assertEquals("3.0.0-preview.1", Update.normalizeTagName("v3.0.0-preview.1"))
        assertTrue(Update.isReleaseTag("v3.0.0"))
        assertTrue(Update.isReleaseTag("3.0.0"))
        assertFalse(Update.isReleaseTag("v3.0.0-preview.1"))
        assertFalse(Update.isReleaseTag("v3.0.0-rc11"))
        assertTrue(Update.isPreviewTag("v3.0.0-preview.1"))
        assertTrue(Update.isPreviewTag("3.0.0-preview.2"))
        assertFalse(Update.isPreviewTag("v3.0.0"))
        assertNull(Update.parseVersion("abc"))
    }

    // ---------- 资产严格挑选 ----------

    @Test fun assetPickingIsStrictByVersionAndSuffix() {
        val assets = listOf(
            Update.GitHubAsset("elegantgeek-appreplacer-3.0.1-android.apk", "https://objects.githubusercontent.com/a", 10),
            Update.GitHubAsset("elegantgeek-appreplacer-3.0.1.apk", "https://objects.githubusercontent.com/b", 10),
            Update.GitHubAsset("elegantgeek-appreplacer-3.0.1-debug.apk", "https://objects.githubusercontent.com/c", 10),
            Update.GitHubAsset("SHA256SUMS-3.0.1.txt", "https://objects.githubusercontent.com/s", 200)
        )
        val r = release("v3.0.1", assets = assets)
        assertEquals(
            "elegantgeek-appreplacer-3.0.1-android.apk",
            Update.pickGitHubApkAsset(r, "3.0.1")!!.name
        )
        assertEquals(
            "SHA256SUMS-3.0.1.txt",
            Update.pickGitHubSumsAsset(r, "3.0.1")!!.name
        )
        // 版本不符或缺 -android 后缀都不兜底
        assertNull(Update.pickGitHubApkAsset(r, "3.0.2"))
    }

    @Test fun missingApkOrSumsAssetIsNull() {
        val r = release(
            "v3.0.1",
            assets = listOf(Update.GitHubAsset("SHA256SUMS-3.0.1.txt", "https://objects.githubusercontent.com/s", 1))
        )
        assertNull(Update.pickGitHubApkAsset(r, "3.0.1"))
        assertNull(Update.pickGitHubSumsAsset(release("v3.0.1"), "3.0.1"))
    }

    // ---------- SHA256SUMS 解析与失败分支 ----------

    @Test fun sumsParseMissingEntryAndBadHashAreRejected() {
        val h = "1".repeat(64)
        assertNull(Update.parseSha256Sums("$h  other.apk", "elegantgeek-appreplacer-3.0.1-android.apk"))
        assertNull(
            Update.parseSha256Sums(
                "not-a-hash  elegantgeek-appreplacer-3.0.1-android.apk",
                "elegantgeek-appreplacer-3.0.1-android.apk"
            )
        )
        assertNull(Update.parseSha256Sums("", "elegantgeek-appreplacer-3.0.1-android.apk"))
    }

    // ---------- 域名白名单 ----------

    @Test fun githubUrlWhitelistAllowsOnlyHttpsGitHubAndCdn() {
        assertTrue(Update.isAllowedGitHubUpdateUrl("https://api.github.com/repos/ElegantGeek/AppReplacer/releases?per_page=100"))
        assertTrue(Update.isAllowedGitHubUpdateUrl("https://github.com/ElegantGeek/AppReplacer/releases/download/3.0.1/a.apk"))
        assertTrue(Update.isAllowedGitHubUpdateUrl("https://objects.githubusercontent.com/abc/a.apk"))
        assertTrue(Update.isAllowedGitHubUpdateUrl("https://release-assets.githubusercontent.com/abc/a.apk"))
        assertFalse(Update.isAllowedGitHubUpdateUrl("http://objects.githubusercontent.com/a.apk"))
        assertFalse(Update.isAllowedGitHubUpdateUrl("https://evil.com/a.apk"))
        assertFalse(Update.isAllowedGitHubUpdateUrl("https://githubusercontent.com.evil.com/a.apk"))
        assertFalse(Update.isAllowedGitHubUpdateUrl("https://github.com.evil.com/a.apk"))
        assertFalse(Update.isAllowedGitHubUpdateUrl("https://1817773289.share.123pan.cn/api"))
        assertFalse(Update.isAllowedGitHubUpdateUrl("not a url"))
    }

    @Test fun mergedDownloadWhitelistAcceptsBothSources() {
        assertTrue(Update.isAllowedDownloadUrl("https://objects.githubusercontent.com/a.apk"))
        assertTrue(Update.isAllowedDownloadUrl("https://1817773289.share.123pan.cn/api"))
        assertFalse(Update.isAllowedDownloadUrl("https://evil.com/a.apk"))
    }

    // ---------- 错误分类 ----------

    @Test fun githubRateLimitAndNotFoundClassifiedAsHttp() {
        assertEquals(
            UpdateFailureKind.HTTP,
            UpdateFailureKind.classify(IOException("更新服务 HTTP 403：GitHub 限流，请稍后重试"))
        )
        assertEquals(
            UpdateFailureKind.HTTP,
            UpdateFailureKind.classify(IOException("更新服务 HTTP 429：GitHub 限流，请稍后重试"))
        )
        assertEquals(
            UpdateFailureKind.HTTP,
            UpdateFailureKind.classify(IOException("更新服务 HTTP 404：GitHub 仓库或版本不存在"))
        )
    }

    // ---------- 来源持久化 ----------

    @Test fun sourceDefaultsGithubAndPersistsWithoutWipingStamps() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        assertEquals(UpdateSource.GITHUB, Update.getSource(ctx))

        Update.setSource(ctx, UpdateSource.SHARE)
        assertEquals(UpdateSource.SHARE, Update.getSource(ctx))

        // 写入成功冷却标记后再切回 GITHUB，规则标记数据不被清空
        ctx.getSharedPreferences("appreplacer_update", Context.MODE_PRIVATE).edit()
            .putLong("lastSuccessAt", 1_700_000_000_000L)
            .apply()
        Update.setSource(ctx, UpdateSource.GITHUB)

        val prefs = ctx.getSharedPreferences("appreplacer_update", Context.MODE_PRIVATE)
        assertEquals(1_700_000_000_000L, prefs.getLong("lastSuccessAt", 0L))
        assertEquals(UpdateSource.GITHUB, Update.getSource(ctx))
    }
}
