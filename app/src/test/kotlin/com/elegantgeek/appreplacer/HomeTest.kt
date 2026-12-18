package com.elegantgeek.appreplacer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class HomeTest {

    @Test
    fun starts() {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        assertNotNull(a)
        val root = a.window.decorView
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        val bmp = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/home.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class DockProbe {
    @Test
    fun sizeAndLabels() {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1179, 2556)
        val dock = findDock(root)
        println("DOCK width=${dock?.width} height=${dock?.height} labels=${dock?.labels} index=${dock?.index}")
    }
    private fun findDock(v: View): DockView? {
        if (v is DockView) return v
        if (v is android.view.ViewGroup) for (i in 0 until v.childCount) findDock(v.getChildAt(i))?.let { return it }
        return null
    }
}
