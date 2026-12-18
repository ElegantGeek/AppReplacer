package com.elegantgeek.appreplacer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ThrottleDiagTest {

    @Test fun mergeWindowIsBaselineWhenLastSnapshotWasFast() {
        assertEquals(NodeThrottle.BASE_MERGE_MS, NodeThrottle.mergeWindow(100L))
    }

    @Test fun mergeWindowAdaptsWhenLastSnapshotWasSlow() {
        assertEquals(NodeThrottle.SLOW_MERGE_MS, NodeThrottle.mergeWindow(500L))
    }

    @Test fun cachedSnapshotFreshWithinMergeWindow() {
        assertTrue(NodeThrottle.cachedSnapshotFresh(1_000L, 900L, 100L))
        assertFalse(NodeThrottle.cachedSnapshotFresh(1_000L, 700L, 100L))
    }

    @Test fun cachedSnapshotAdaptsWindowToLastElapsed() {
        // 上一次偏慢：600ms 窗口内仍复用。
        assertTrue(NodeThrottle.cachedSnapshotFresh(1_000L, 450L, 500L))
        assertFalse(NodeThrottle.cachedSnapshotFresh(1_000L, 300L, 500L))
    }

    @Test fun slowThresholdScalesWithNodeCount() {
        assertEquals(80L, NodeThrottle.slowThresholdMs(11))
        assertEquals(333L, NodeThrottle.slowThresholdMs(111))
    }

    @Test fun slowLogTieringDoesNotFlagLargeWindowEveryTime() {
        // 桌面 111 节点、305ms：阈值 333ms，不再记 slow。
        assertFalse(NodeThrottle.shouldLogSlow(305L, 111))
        // 小窗口 11 节点、88ms：阈值 80ms，仍记 slow。
        assertTrue(NodeThrottle.shouldLogSlow(88L, 11))
    }

    private fun win(pkg: String, focused: Boolean = false) =
        WindowDiag.Win(type = 1, layer = 0, pkg = pkg, rootCls = "$pkg.Root", focused = focused)

    @Test fun windowDiffDetectsAddedRemovedChanged() {
        val prev = listOf(win("com.a"), win("com.b", focused = true))
        val current = listOf(win("com.a"), win("com.b"), win("com.c"))
        val diff = WindowDiag.diff(prev, current)
        assertEquals(listOf("com.c"), diff.added.map { it.pkg })
        assertTrue(diff.removed.isEmpty())
        assertEquals(listOf("com.b"), diff.changed.map { it.pkg })
    }

    @Test fun windowDiffEmptyWhenIdentityUnchanged() {
        val wins = listOf(win("com.a"), win("com.b", focused = true))
        assertTrue(WindowDiag.diff(wins, wins).isEmpty())
    }

    @Test fun windowDiffListsRemovedWindow() {
        val prev = listOf(win("com.a"), win("com.b"))
        val current = listOf(win("com.a"))
        val diff = WindowDiag.diff(prev, current)
        assertEquals(listOf("com.b"), diff.removed.map { it.pkg })
        assertTrue(diff.added.isEmpty())
        assertTrue(diff.changed.isEmpty())
    }

    @Test fun diagDedupEmitsFirstTime() {
        val (emit, next) = DiagDedup.shouldEmit(emptyMap(), "a|b", 1_000L)
        assertTrue(emit)
        assertEquals(1_000L, next["a|b"])
    }

    @Test fun diagDedupSuppressesWithinHeartbeat() {
        val last = mapOf("a|b" to 1_000L)
        val (emit, out) = DiagDedup.shouldEmit(last, "a|b", 1_000L + 30_000L)
        assertFalse(emit)
        assertEquals(last, out)
    }

    @Test fun diagDedupReemitsAfterHeartbeat() {
        val last = mapOf("a|b" to 1_000L)
        val (emit, next) = DiagDedup.shouldEmit(last, "a|b", 1_000L + 61_000L)
        assertTrue(emit)
        assertEquals(1_000L + 61_000L, next["a|b"])
    }

    @Test fun diagDedupKeepsDifferentSignaturesIndependent() {
        val (e1, m1) = DiagDedup.shouldEmit(emptyMap(), "x", 1_000L)
        val (e2, m2) = DiagDedup.shouldEmit(m1, "y", 1_000L)
        assertTrue(e1 && e2)
        assertEquals(setOf("x", "y"), m2.keys)
    }

    @Test fun diagSignatureNormalizesNulls() {
        assertEquals("a|null|c", DiagDedup.signature("a", null, "c"))
    }

    @Test fun diagOnceEmitsFirstTimeThenSuppresses() {
        val (e1, s1) = DiagDedup.shouldEmitOnce(emptySet(), "rule|pkg|mark")
        assertTrue(e1)
        val (e2, s2) = DiagDedup.shouldEmitOnce(s1, "rule|pkg|mark")
        assertFalse(e2)
        assertEquals(s1, s2)
    }

    @Test fun diagOnceKeepsDifferentSignaturesIndependent() {
        val (e1, s1) = DiagDedup.shouldEmitOnce(emptySet(), "a")
        val (e2, s2) = DiagDedup.shouldEmitOnce(s1, "b")
        assertTrue(e1 && e2)
        assertEquals(setOf("a", "b"), s2)
    }
}
