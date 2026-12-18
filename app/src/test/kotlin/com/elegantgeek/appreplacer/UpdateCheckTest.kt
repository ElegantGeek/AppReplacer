package com.elegantgeek.appreplacer

import org.json.JSONException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UpdateCheckTest {

    @Test fun launchCheckSkipsWithinFailureCooldown() {
        val now = 1_700_000_000_000L
        assertFalse(Update.shouldCheckOnLaunch(now, 0L, now - 60_000L))
    }

    @Test fun launchCheckPassesAfterFailureCooldown() {
        val now = 1_700_000_000_000L
        assertTrue(Update.shouldCheckOnLaunch(now, 0L, now - 11 * 60_000L))
    }

    @Test fun launchCheckSkipsWithinSuccessWindow() {
        val now = 1_700_000_000_000L
        assertFalse(Update.shouldCheckOnLaunch(now, now - 12 * 3_600_000L, 0L))
    }

    @Test fun launchCheckPassesAfterSuccessWindow() {
        val now = 1_700_000_000_000L
        assertTrue(Update.shouldCheckOnLaunch(now, now - 25 * 3_600_000L, 0L))
    }

    @Test fun classifiesUnknownHostAsNetwork() {
        assertEquals(
            UpdateFailureKind.NETWORK,
            UpdateFailureKind.classify(UnknownHostException("dns"))
        )
    }

    @Test fun classifiesTimeoutAsNetwork() {
        assertEquals(
            UpdateFailureKind.NETWORK,
            UpdateFailureKind.classify(SocketTimeoutException("read timed out"))
        )
        assertEquals(
            UpdateFailureKind.NETWORK,
            UpdateFailureKind.classify(ConnectException("refused"))
        )
    }

    @Test fun classifiesNon2xxAsHttp() {
        assertEquals(
            UpdateFailureKind.HTTP,
            UpdateFailureKind.classify(IOException("更新服务 HTTP 500"))
        )
    }

    @Test fun classifiesBrokenJsonAsParse() {
        assertEquals(
            UpdateFailureKind.PARSE,
            UpdateFailureKind.classify(JSONException("Missing value at 1"))
        )
        assertEquals(
            UpdateFailureKind.PARSE,
            UpdateFailureKind.classify(IOException("更新信息缺少 data"))
        )
    }

    @Test fun classifiesOtherAsUnknown() {
        assertEquals(
            UpdateFailureKind.UNKNOWN,
            UpdateFailureKind.classify(IOException("boom"))
        )
    }
}
