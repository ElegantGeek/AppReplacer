package com.elegantgeek.appreplacer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.RectF
import android.view.View
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs
import kotlin.math.hypot

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class StarGlassTest {

    @Test
    fun geometryAndPressConstantsMatchReference() {
        assertEquals(0.954f, StarGlassRenderer.BALL_DIAMETER_RATIO, 0.0001f)
        assertEquals(0.615f, StarGlassRenderer.STAR_SIZE_RATIO, 0.0001f)
        assertEquals(0.275f, StarGlassRenderer.STAR_K, 0.0001f)
        assertEquals(0.93f, StarGlassRenderer.PRESS_BALL_SCALE, 0.0001f)
        assertEquals(1.08f, StarGlassRenderer.PRESS_STAR_SCALE, 0.0001f)
        assertEquals(0.16f, StarGlassRenderer.PRESS_DIM_ALPHA, 0.0001f)
        assertEquals(0.45f, StarGlassRenderer.DISABLED_ALPHA, 0.0001f)
        assertEquals(300f, StarGlassRenderer.SPRING_BALL_STIFFNESS, 0.001f)
        assertEquals(17.5f, StarGlassRenderer.SPRING_BALL_DAMPING, 0.001f)
        assertEquals(460f, StarGlassRenderer.SPRING_STAR_STIFFNESS, 0.001f)
        assertEquals(43f, StarGlassRenderer.SPRING_STAR_DAMPING, 0.001f)
        assertEquals(0xFFFFFCF6.toInt(), StarGlassRenderer.STAR_CENTER_COLOR)
        assertEquals(30.75f, StarGlassRenderer.starRadiusFor(100f), 0.001f)
    }

    @Test
    fun visualStateMapsPressAndDisabledStates() {
        val rest = StarGlassRenderer.visualState(0f, 0f, false)
        assertEquals(1f, rest.ballScale, 0.0001f)
        assertEquals(1f, rest.starScale, 0.0001f)
        assertEquals(0f, rest.dim, 0.0001f)
        assertEquals(1f, rest.alpha, 0.0001f)

        val down = StarGlassRenderer.visualState(1f, 1f, false)
        assertEquals(0.93f, down.ballScale, 0.0001f)
        assertEquals(1.08f, down.starScale, 0.0001f)
        assertEquals(0.16f, down.dim, 0.0001f)
        assertEquals(1f, down.alpha, 0.0001f)

        val disabled = StarGlassRenderer.visualState(2f, 1f, true)
        assertEquals(0.93f, disabled.ballScale, 0.0001f)
        assertEquals(0.45f, disabled.alpha, 0.0001f)
    }

    @Test
    fun starPathIsFourCubicSegmentsWithLongTipsAndDeepConcave() {
        val r = 100f
        val path = StarGlassRenderer.buildStarPath(50f, 60f, r)
        val bounds = RectF()
        path.computeBounds(bounds, true)
        assertEquals(50f - r, bounds.left, 0.5f)
        assertEquals(50f + r, bounds.right, 0.5f)
        assertEquals(60f - r, bounds.top, 0.5f)
        assertEquals(60f + r, bounds.bottom, 0.5f)

        val measure = PathMeasure(path, false)
        assertTrue(measure.length > r * 2f)
        val pos = FloatArray(2)
        // 起点为上尖端，四分之一路径处为右尖端。
        measure.getPosTan(0f, pos, null)
        assertEquals(50f, pos[0], 0.5f)
        assertEquals(60f - r, pos[1], 0.5f)
        measure.getPosTan(measure.length * 0.25f, pos, null)
        assertEquals(50f + r, pos[0], 1.5f)
        assertEquals(60f, pos[1], 1.5f)
        // 第一段弧中间（上→右）应深深凹向中心，而不是鼓成圆角。
        measure.getPosTan(measure.length * 0.125f, pos, null)
        val midRadius = hypot(pos[0] - 50f, pos[1] - 60f)
        assertTrue("midRadius=$midRadius", midRadius < r * 0.55f)
        assertTrue("midRadius=$midRadius", abs(pos[0] - 50f) > r * 0.1f)
        assertTrue("midRadius=$midRadius", abs(pos[1] - 60f) > r * 0.1f)
    }

    @Test
    fun springSettlesAndBallSpringOvershootsGently() {
        val spring = StarSpringValue(0f, StarGlassRenderer.SPRING_BALL_STIFFNESS, StarGlassRenderer.SPRING_BALL_DAMPING)
        spring.setGoal(1f)
        var t = 0f
        var peak = 0f
        var moving = true
        while (moving && t < 3f) {
            moving = spring.step(1f / 120f)
            t += 1f / 120f
            if (spring.value > peak) peak = spring.value
        }
        assertFalse("spring should settle", moving)
        assertEquals(1f, spring.value, 0.001f)
        assertTrue("underdamped ball spring should overshoot: $peak", peak > 1.005f)

        val star = StarSpringValue(0f, StarGlassRenderer.SPRING_STAR_STIFFNESS, StarGlassRenderer.SPRING_STAR_DAMPING)
        star.setGoal(1f)
        var st = 0f
        var starMoving = true
        while (starMoving && st < 3f) {
            starMoving = star.step(1f / 120f)
            st += 1f / 120f
        }
        assertFalse("star spring should settle", starMoving)
        assertEquals(1f, star.value, 0.001f)
    }

    @Test
    fun rendererDrawsNightLightTintAndStarOnlyWithoutBitmapAssets() {
        val renderer = StarGlassRenderer(2f)
        val bmp = Bitmap.createBitmap(124, 124, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        renderer.draw(canvas, 62f, 62f, 124f, night = true)
        assertTrue(nonTransparentPixels(bmp) > 500)
        bmp.eraseColor(0)
        renderer.draw(canvas, 62f, 62f, 124f, night = false)
        assertTrue(nonTransparentPixels(bmp) > 500)
        bmp.eraseColor(0)
        renderer.draw(canvas, 62f, 62f, 124f, night = true, tint = 0xFF3AD67F.toInt(), ballScale = 0.93f, starScale = 1.08f, dim = 0.16f)
        assertTrue(nonTransparentPixels(bmp) > 500)
        bmp.eraseColor(0)
        renderer.drawStarOnly(canvas, 62f, 62f, 38f, night = false)
        assertTrue(nonTransparentPixels(bmp) > 100)
    }

    @Test
    fun sharedStarGlassViewAndMarkBallMeasureAndDraw() {
        val ctx = RuntimeEnvironment.getApplication()
        val glass = StarGlassView(ctx).apply { night = false }
        val size = ctx.dpi(62f)
        glass.measure(
            View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
        )
        glass.layout(0, 0, size, size)
        assertEquals(size, glass.measuredWidth)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        glass.draw(Canvas(bmp))
        assertTrue(nonTransparentPixels(bmp) > 200)

        val mark = MarkBallView(ctx).apply { skin = Skin(false) }
        val ms = ctx.dpi(56f)
        mark.measure(
            View.MeasureSpec.makeMeasureSpec(ms, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(ms, View.MeasureSpec.EXACTLY)
        )
        mark.layout(0, 0, ms, ms)
        assertEquals(ms, mark.measuredWidth)
        bmp.eraseColor(0)
        mark.draw(Canvas(bmp))
        assertTrue(nonTransparentPixels(bmp) > 200)
    }

    private fun nonTransparentPixels(bmp: Bitmap): Int {
        var n = 0
        for (y in 0 until bmp.height step 2) {
            for (x in 0 until bmp.width step 2) {
                if ((bmp.getPixel(x, y) ushr 24) != 0) n++
            }
        }
        return n
    }
}
