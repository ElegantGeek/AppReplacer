package com.elegantgeek.appreplacer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.view.MotionEvent
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class DragProbe {

    private fun openDock(): Pair<HomeActivity, DockView> {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val d = HomeActivity::class.java.getDeclaredField("dock").also { it.isAccessible = true }.get(a) as DockView
        d.measure(
            android.view.View.MeasureSpec.makeMeasureSpec(1179, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(258, android.view.View.MeasureSpec.EXACTLY)
        )
        d.layout(0, 0, 1179, 258)
        return a to d
    }

    private fun page(a: HomeActivity): Int =
        HomeActivity::class.java.getDeclaredField("page").also { it.isAccessible = true }.get(a) as Int

    private fun barRect(d: DockView): RectF {
        d.draw(Canvas(Bitmap.createBitmap(1179, 258, Bitmap.Config.ARGB_8888)))
        return DockView::class.java.getDeclaredField("barRect").also { it.isAccessible = true }.get(d) as RectF
    }

    private fun lensCenter(d: DockView): Float {
        d.draw(Canvas(Bitmap.createBitmap(1179, 258, Bitmap.Config.ARGB_8888)))
        val rect = DockView::class.java.getDeclaredField("lensRect").also { it.isAccessible = true }.get(d) as RectF
        return rect.centerX()
    }

    private fun tap(d: DockView, x: Float) {
        d.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, 129f, 0))
        d.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, x, 129f, 0))
    }

    private fun dragTo(d: DockView, fromX: Float, toX: Float, steps: Int = 6) {
        d.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, fromX, 129f, 0))
        for (i in 1..steps) {
            val x = fromX + (toX - fromX) * i / steps
            d.dispatchTouchEvent(MotionEvent.obtain(0, i * 16L, MotionEvent.ACTION_MOVE, x, 129f, 0))
        }
        d.dispatchTouchEvent(MotionEvent.obtain(0, steps * 16L + 10, MotionEvent.ACTION_UP, toX, 129f, 0))
    }

    @Test fun tapEachCellSelectsThatCell() {
        val (a, d) = openDock()
        val bar = barRect(d)
        val iw = bar.width() / 3f

        tap(d, bar.left + iw * 0.5f)
        assertEquals(0, page(a))

        // 第二格中心：边界坐标 1.5；2.36.1 的 round 会误选诊断。
        tap(d, bar.left + iw * 1.5f)
        assertEquals(1, page(a))

        tap(d, bar.left + iw * 2.5f)
        assertEquals(2, page(a))

        // 第一格右半区仍属于第一格，不能按“最近中心”跳到第二格。
        tap(d, bar.left + iw * 0.8f)
        assertEquals(0, page(a))
    }

    @Test fun dragLensFollowsFingerFromFirstCell() {
        val (a, d) = openDock()
        val bar = barRect(d)
        val iw = bar.width() / 3f
        val x0 = bar.left + iw * 0.5f
        val x1 = x0 + 60f

        d.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x0, 129f, 0))
        assertEquals(x0, lensCenter(d), 1f)

        d.dispatchTouchEvent(MotionEvent.obtain(0, 20, MotionEvent.ACTION_MOVE, x1, 129f, 0))
        assertEquals(x1, lensCenter(d), 1f)

        d.dispatchTouchEvent(MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, x1, 129f, 0))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        assertEquals(0, page(a))
    }

    @Test fun dragAcrossCellCentersSelectsDestination() {
        val (a, d) = openDock()
        val bar = barRect(d)
        val iw = bar.width() / 3f
        val from = bar.left + iw * 0.5f
        val to = bar.left + iw * 1.5f

        dragTo(d, from, to)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        assertEquals(1, page(a))
    }

    @Test fun drag() {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val d = HomeActivity::class.java.getDeclaredField("dock").also { it.isAccessible = true }.get(a) as DockView
        d.measure(android.view.View.MeasureSpec.makeMeasureSpec(1179, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(258, android.view.View.MeasureSpec.EXACTLY))
        d.layout(0, 0, 1179, 258)
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 300f, 129f, 0)
        d.dispatchTouchEvent(down)
        for (i in 1..10) {
            val mv = MotionEvent.obtain(0, i * 12L, MotionEvent.ACTION_MOVE, 300f + i * 60f, 129f, 0)
            d.dispatchTouchEvent(mv)
        }
        val up = MotionEvent.obtain(0, 130, MotionEvent.ACTION_UP, 900f, 129f, 0)
        d.dispatchTouchEvent(up)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        println("DRAG index=" + d.index + " page=" + HomeActivity::class.java.getDeclaredField("page").also { it.isAccessible = true }.get(a))
    }

    @Test fun tapTab() {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val d = HomeActivity::class.java.getDeclaredField("dock").also { it.isAccessible = true }.get(a) as DockView
        d.measure(android.view.View.MeasureSpec.makeMeasureSpec(1179, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(258, android.view.View.MeasureSpec.EXACTLY))
        d.layout(0, 0, 1179, 258)
        val x = 60f + 856f / 3f * 1.5f
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, x, 129f, 0)
        d.dispatchTouchEvent(down)
        val up = MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, x, 129f, 0)
        d.dispatchTouchEvent(up)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
        println("TAP page=" + HomeActivity::class.java.getDeclaredField("page").also { it.isAccessible = true }.get(a))
    }

    @Test fun tapKeepsLensCentered() {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val d = HomeActivity::class.java.getDeclaredField("dock").also { it.isAccessible = true }.get(a) as DockView
        d.measure(android.view.View.MeasureSpec.makeMeasureSpec(1179, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(258, android.view.View.MeasureSpec.EXACTLY))
        d.layout(0, 0, 1179, 258)
        val lensField = DockView::class.java.getDeclaredField("lens").also { it.isAccessible = true }
        val rectField = DockView::class.java.getDeclaredField("lensRect").also { it.isAccessible = true }
        lensField.setFloat(d, 2f)
        fun drawLens(): RectF {
            d.draw(Canvas(Bitmap.createBitmap(1179, 258, Bitmap.Config.ARGB_8888)))
            return rectField.get(d) as RectF
        }
        val before = drawLens().centerX()
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 700f, 129f, 0)
        d.dispatchTouchEvent(down)
        val after = drawLens().centerX()
        assertEquals(before, after, 1f)
        val up = MotionEvent.obtain(0, 40, MotionEvent.ACTION_UP, 700f, 129f, 0)
        d.dispatchTouchEvent(up)
    }

    @Test fun hold() {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val d = HomeActivity::class.java.getDeclaredField("dock").also { it.isAccessible = true }.get(a) as DockView
        d.measure(android.view.View.MeasureSpec.makeMeasureSpec(1179, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(258, android.view.View.MeasureSpec.EXACTLY))
        d.layout(0, 0, 1179, 258)
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1000f, 129f, 0)
        d.dispatchTouchEvent(down)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(700, TimeUnit.MILLISECONDS)
        val manage = HomeActivity::class.java.getDeclaredField("managing").also { it.isAccessible = true }.get(a)
        println("HOLD managing=" + manage)
    }
}
