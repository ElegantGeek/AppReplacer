package com.elegantgeek.appreplacer

import android.app.Activity
import android.view.View
import android.widget.FrameLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** 0.1.2 的 ViewTreeObserver 生命周期回归：只测一次性收尾，不启动抓取窗口。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AfterLayoutTest {

    @Test
    fun detachedViewIsSkippedWithoutRegisteringObserver() {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        val view = View(ctx)
        var called = false
        AfterLayout.run(view) { called = true }
        assertEquals(0, AfterLayout.pendingCount())
        assertFalse(called)
    }

    @Test
    fun attachedViewRunsActionOnceAndLeavesNoPendingObserver() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val root = FrameLayout(activity)
        val child = View(activity)
        root.addView(child)
        activity.setContentView(root)
        assertTrue(child.isAttachedToWindow)

        var called = 0
        AfterLayout.run(child) { called++ }
        assertEquals(1, AfterLayout.pendingCount())
        child.viewTreeObserver.dispatchOnGlobalLayout()
        assertEquals(1, called)
        assertEquals(0, AfterLayout.pendingCount())
        // 再 dispatch 一次不能重复执行；旧 observer 已收尾。
        child.viewTreeObserver.dispatchOnGlobalLayout()
        assertEquals(1, called)
    }

    @Test
    fun cancelAllDropsPendingActionWithoutTouchingDeadObserver() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val root = FrameLayout(activity)
        val child = View(activity)
        root.addView(child)
        activity.setContentView(root)
        assertTrue(child.isAttachedToWindow)

        var called = false
        AfterLayout.run(child) { called = true }
        AfterLayout.cancelAll()
        child.viewTreeObserver.dispatchOnGlobalLayout()
        assertFalse(called)
        assertEquals(0, AfterLayout.pendingCount())
    }

    @Test
    fun viewDetachCancelsAction() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val root = FrameLayout(activity)
        val child = View(activity)
        root.addView(child)
        activity.setContentView(root)
        assertTrue(child.isAttachedToWindow)

        var called = false
        AfterLayout.run(child) { called = true }
        root.removeView(child)
        assertFalse(child.isAttachedToWindow)
        assertEquals(0, AfterLayout.pendingCount())
        assertFalse(called)
    }
}
