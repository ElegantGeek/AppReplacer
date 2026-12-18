package com.elegantgeek.appreplacer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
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
class Shots {

    private fun shot(name: String, before: (HomeActivity) -> Unit = {}) {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1179, 2556)
        before(a)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(400, java.util.concurrent.TimeUnit.MILLISECONDS)
        root.forceLayout()
        root.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1179, 2556)
        run {
            val cv = a.window.decorView.findViewById<android.view.ViewGroup>(android.R.id.content)
            val r0 = cv.getChildAt(0) as android.view.ViewGroup
            val info = (0 until r0.childCount).joinToString(" | ") { i ->
                val v = r0.getChildAt(i)
                v.javaClass.simpleName + ":" + v.visibility + ":" + v.width + "x" + v.height
            }
            println("ORDER root=" + r0.childCount + " -> " + info)
        }
        val bmp = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/$name.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun call(a: HomeActivity, name: String, vararg args: Any?) {
        val types = args.map { if (it is Int) Int::class.javaPrimitiveType!! else Class.forName("java.lang.String") }
        val m = HomeActivity::class.java.getDeclaredMethod(name, *types.toTypedArray())
        m.isAccessible = true
        m.invoke(a, *args)
    }

    @Test fun marks() = shot("marks") { call(it, "go", 1) }

    @Test fun diag() = shot("diag") { call(it, "go", 2) }

    @Test fun manage() = shot("manage") {
        val m = HomeActivity::class.java.getDeclaredField("managing")
        m.isAccessible = true
        m.setBoolean(it, true)
        val d = HomeActivity::class.java.getDeclaredField("dock")
        d.isAccessible = true
        (d.get(it) as DockView).setManageAnimated(true)
    }

    @Test fun dark() = shot("dark") {
        val f = HomeActivity::class.java.getDeclaredField("skin")
        f.isAccessible = true
        f.set(it, Skin(true))
        val d = HomeActivity::class.java.getDeclaredField("dock")
        d.isAccessible = true
        (d.get(it) as DockView).skin = Skin(true)
    }

    @Test fun settingsCard() = shot("settings") {
        val m = HomeActivity::class.java.getDeclaredMethod("go", Int::class.javaPrimitiveType)
        m.isAccessible = true
        m.invoke(it, 2)
    }

    @Test fun ruleCard() = shot("rulecard") {
        val m = HomeActivity::class.java.getDeclaredMethod("openRuleEditor", Rule::class.java)
        m.isAccessible = true
        m.invoke(it, null as Rule?)
    }

    @Test fun markBall() {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val ball = MarkBallView(a).apply { skin = Skin(false) }
        val size = 168
        ball.measure(
            View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
        )
        ball.layout(0, 0, size, size)
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        ball.draw(Canvas(bmp))
        val out = File("build/reports/mark-ball.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
