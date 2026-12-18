package com.elegantgeek.appreplacer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityProbeTest {

    @Test fun parsesTopResumedActivity() {
        val dump = """
            ACTIVITY MANAGER ACTIVITIES (dumpsys activity activities)
              topResumedActivity=ActivityRecord{273582344 u0 com.tencent.mobileqq/.qzone.reborn.feedpro.activity.QzoneFriendFeedProActivity t123}
              mResumedActivity: ActivityRecord{273582344 u0 com.tencent.mobileqq/.activity.SplashActivity t123}
        """.trimIndent()
        assertEquals(
            "com.tencent.mobileqq/com.tencent.mobileqq.qzone.reborn.feedpro.activity.QzoneFriendFeedProActivity",
            ActivityProbe.parseTopActivity(dump, "com.tencent.mobileqq")
        )
    }

    @Test fun prefersRequestedPackageWhenMultipleWindows() {
        val dump = """
              topResumedActivity=ActivityRecord{111 u0 com.android.systemui/.SystemUIActivity t1}
              mResumedActivity: ActivityRecord{222 u0 com.edifier.edifierconnect/com.edifier.edifierconnect.page.newskin.audioquality.AudioQualityActivity t2}
        """.trimIndent()
        assertEquals(
            "com.edifier.edifierconnect/com.edifier.edifierconnect.page.newskin.audioquality.AudioQualityActivity",
            ActivityProbe.parseTopActivity(dump, "com.edifier.edifierconnect")
        )
    }

    @Test fun returnsNullWhenNoActivityRecord() {
        assertNull(
            ActivityProbe.parseTopActivity(
                "topResumedActivity=null\nmResumedActivity: null",
                "com.tencent.mobileqq"
            )
        )
    }

    @Test fun failureSnapshotUsesLongerTtlThanSuccess() {
        val fail = ActivityProbe.Snapshot("pkg", null, "", "unavailable", 0L)
        val ok = ActivityProbe.Snapshot("pkg", "pkg/Cls", "", "shell", 0L)
        assertEquals(30_000L, ActivityProbe.cacheTtl(fail.source))
        assertEquals(8_000L, ActivityProbe.cacheTtl(ok.source))
    }

    @Test fun secondFailureWithinBackoffIsThrottled() {
        val fail = ActivityProbe.Snapshot("pkg", null, "", "error", 0L)
        assertTrue(ActivityProbe.shouldThrottle(fail, 29_000L))
        assertFalse(ActivityProbe.shouldThrottle(fail, 31_000L))
    }

    @Test fun successSnapshotThrottledOnlyBriefly() {
        val ok = ActivityProbe.Snapshot("pkg", "pkg/Cls", "", "shell", 0L)
        assertTrue(ActivityProbe.shouldThrottle(ok, 2_000L))
        assertFalse(ActivityProbe.shouldThrottle(ok, 4_000L))
    }

    @Test fun failureMessageMergesPackagesAndTruncates() {
        val msg = ActivityProbe.mergeFailureMessage(listOf("b", "a", "c", "d", "e", "f"))
        assertTrue(msg.startsWith("Activity probe unavailable: 6 包 ("))
        assertTrue(msg.endsWith("…"))
    }
}
