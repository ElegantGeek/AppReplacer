package com.elegantgeek.appreplacer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 双通道版本目录筛选与通道判定。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateChannelTest {

    @Test fun releasePackageIsReleaseChannel() {
        assertEquals(ReleaseChannel.RELEASE, channelOf("com.elegantgeek.appreplacer"))
    }

    @Test fun previewPackageIsPreviewChannel() {
        assertEquals(ReleaseChannel.PREVIEW, channelOf("com.elegantgeek.appreplacer.preview"))
    }

    @Test fun pureReleaseFolderAcceptedByRelease() {
        assertTrue(Update.isReleaseFolder("3.0.0"))
        assertTrue(Update.isReleaseFolder("2.39.0"))
    }

    @Test fun previewFolderRejectedByRelease() {
        assertFalse(Update.isReleaseFolder("3.0.0-preview.1"))
    }

    @Test fun rcFolderRejectedByRelease() {
        assertFalse(Update.isReleaseFolder("2.39.0-rc11"))
    }

    @Test fun previewFolderRecognized() {
        assertTrue(Update.isPreviewFolder("3.0.0-preview.1"))
        assertTrue(Update.isPreviewFolder("3.0.0-preview.2"))
        assertFalse(Update.isPreviewFolder("3.0.0"))
    }

    @Test fun releaseChannelPicksHighestPureReleaseAndIgnoresPrerelease() {
        val names = listOf("3.0.0", "2.39.0-rc11", "3.0.0-preview.1", "2.38.0")
        assertEquals("3.0.0", Update.latestVersionName(names, ReleaseChannel.RELEASE))
    }

    @Test fun previewChannelPicksHighestPreviewOnly() {
        val names = listOf("3.0.0", "3.0.0-preview.1", "3.0.0-preview.2", "2.39.0-rc11")
        assertEquals("3.0.0-preview.2", Update.latestVersionName(names, ReleaseChannel.PREVIEW))
    }

    @Test fun releaseChannelHasNoCandidateWhenOnlyPreviews() {
        assertNull(Update.latestVersionName(listOf("3.0.0-preview.1", "2.39.0-rc11"), ReleaseChannel.RELEASE))
    }

    @Test fun previewChannelHasNoCandidateWhenOnlyReleases() {
        assertNull(Update.latestVersionName(listOf("3.0.0", "2.39.0"), ReleaseChannel.PREVIEW))
    }

    @Test fun semanticCompareStillDoesNotDowngrade() {
        assertTrue(Update.compareVersion("3.0.0", "2.39.0") > 0)
        assertTrue(Update.compareVersion("2.39.0", "3.0.0") < 0)
        assertEquals(0, Update.compareVersion("3.0.0", "3.0.0"))
    }

    @Test fun previewPatchNumberComparedWithinChannel() {
        assertTrue(Update.compareVersion("3.0.0-preview.2", "3.0.0-preview.1") > 0)
    }
}
