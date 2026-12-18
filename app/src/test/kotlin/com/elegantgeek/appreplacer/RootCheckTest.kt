package com.elegantgeek.appreplacer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RootCheckTest {

    @Test
    fun forcedRootProbePublishesChangedState() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = RootCheck.snapshotStateForTest()
        RootCheck.restoreStateForTest(false)

        var observed: Boolean? = null
        val listener: (Boolean) -> Unit = { observed = it }
        RootCheck.observe(listener)
        RootCheck.probeOverride = { true }

        try {
            val result = RootCheck.forcedUpdate(ctx)
            assertTrue(result)
            assertEquals(true, observed)
            assertTrue(RootCheck.granted(ctx))
        } finally {
            RootCheck.removeObserver(listener)
            RootCheck.restoreStateForTest(previous)
        }
    }
}
