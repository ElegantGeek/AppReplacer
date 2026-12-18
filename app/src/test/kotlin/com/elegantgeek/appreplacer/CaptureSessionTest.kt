package com.elegantgeek.appreplacer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** 抓取会话的安全入口：没有无障碍服务时不能留下状态或窗口。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CaptureSessionTest {

    @Test
    fun armWithoutAccessibilityServiceReturnsFalseAndDoesNotArm() {
        val ctx = RuntimeEnvironment.getApplication()
        assertFalse(CaptureSession.armNode(ctx, "com.larus.nova", "豆包"))
        assertFalse(CaptureSession.armActivity(ctx, "com.larus.nova", "豆包"))
        assertFalse(CaptureSession.isActive())
        assertNull(CaptureSession.mode())
        assertEquals("", CaptureSession.targetPkg())
        CaptureSession.cancel()
        assertFalse(CaptureSession.isActive())
    }
}
