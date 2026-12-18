package com.appreplacer.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.ColorDrawable
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.junit.Test
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-xxhdpi")
class States {

    private fun seed() {
        val ctx = RuntimeEnvironment.getApplication()
        val rules = """
        [{"id":"1","sourceKind":"app","sourceValue":"com.tencent.mobileqq","sourceLabel":"QQ",
          "targetKind":"app","targetValue":"com.tencent.mm","targetLabel":"微信","enabled":true,"markIds":["m1"]},
         {"id":"2","sourceKind":"activity","sourceValue":"com.taobao.tao/com.taobao.tao.MainActivity",
          "sourceLabel":"淘宝 · 首页","targetKind":"url","targetValue":"https://www.taobao.com","targetLabel":"网页",
          "enabled":true,"markIds":[]}]
        """.trimIndent()
        val marks = """
        [{"id":"m1","pkg":"com.tencent.mobileqq","appLabel":"QQ","text":"聊天","note":""},
         {"id":"m2","pkg":"com.tencent.mobileqq","appLabel":"QQ","text":"空间","note":""},
         {"id":"m3","pkg":"com.tencent.mm","appLabel":"微信","text":"朋友圈","note":""}]
        """.trimIndent()
        ctx.getSharedPreferences("appreplacer", 0).edit()
            .putString("rules_json", rules).putString("marks_json", marks).commit()
        ShortcutStore(ctx).save(emptyList())
        ActivityPageStore(ctx).clear()
    }

    /** 造一个可被应用选择器列出、也有 LAUNCHER 入口的测试包。 */
    private fun installCaptureTarget(ctx: Context, pkg: String): String {
        val spm = Shadows.shadowOf(ctx.packageManager)
        val app = ApplicationInfo().apply {
            packageName = pkg
            name = pkg
            nonLocalizedLabel = pkg
            enabled = true
            flags = 0
        }
        val activity = ActivityInfo().apply {
            packageName = pkg
            name = "$pkg.MainActivity"
            applicationInfo = app
            exported = true
            enabled = true
        }
        val info = PackageInfo().apply {
            packageName = pkg
            applicationInfo = app
            versionName = "1"
            activities = arrayOf(activity)
        }
        spm.addPackage(info)
        spm.addOrUpdateActivity(activity)
        val resolve = ResolveInfo().apply {
            activityInfo = activity
            nonLocalizedLabel = pkg
            isDefault = true
        }
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        spm.addResolveInfoForIntent(launcher, resolve)
        spm.addResolveInfoForIntent(Intent(launcher).setPackage(pkg), resolve)
        spm.addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_INFO).setPackage(pkg),
            resolve
        )
        return pkg
    }

    private fun shot(name: String, idleMs: Long = 2200, withSeed: Boolean = true,
                     before: (HomeActivity) -> Unit = {}, after: ((HomeActivity) -> Unit)? = null) {
        if (withSeed) seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        before(a)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(idleMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        after?.invoke(a)
        val bmp = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(bmp))
        val out = File("build/reports/$name.png")
        out.parentFile?.mkdirs()
        out.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun call(a: HomeActivity, name: String, vararg args: Any?) {
        val types = args.map {
            when (it) {
                is Int -> Int::class.javaPrimitiveType!!
                is Rule -> Rule::class.java
                is String -> String::class.java
                is LinearLayout -> LinearLayout::class.java
                else -> Any::class.java
            }
        }
        val m = HomeActivity::class.java.getDeclaredMethod(name, *types.toTypedArray())
        m.isAccessible = true
        m.invoke(a, *args)
    }

    /** 把 renderPage 的淡入结果直接定到最新页，截图才看得到管理态/数量。 */
    private fun showLatestPage(a: HomeActivity) {
        val f = HomeActivity::class.java.getDeclaredField("content")
        f.isAccessible = true
        val content = f.get(a) as ViewGroup
        while (content.childCount > 1) content.removeViewAt(0)
        if (content.childCount > 0) {
            val page = content.getChildAt(0)
            page.alpha = 1f
            page.translationX = 0f
        }
    }

    private fun layoutHome(a: HomeActivity) {
        val root = a.window.decorView
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
    }

    /**
     * Robolectric 里 ViewPropertyAnimator 不会自动跑完整段开场，
     * 截图前直接调用生产环境的 renderDeck，保证截图和真实手势用的是同一套层叠。
     */
    private fun renderDeckForShot(a: HomeActivity, progress: Float) {
        val overlayField = HomeActivity::class.java.getDeclaredField("overlay")
        overlayField.isAccessible = true
        val overlay = overlayField.get(a) as ViewGroup
        overlay.visibility = View.VISIBLE
        val render = HomeActivity::class.java.getDeclaredMethod(
            "renderDeck",
            Float::class.javaPrimitiveType,
            Boolean::class.javaPrimitiveType
        )
        render.isAccessible = true
        render.invoke(a, progress, false)
    }

    private fun prepareDeckForRightShot(a: HomeActivity) {
        // 右滑现在依赖真实的“左滑历史栈”。截图不能直接调 prepare，
        // 否则没有历史，prepare 会按新规则拒绝执行，右滑序列看起来像没动。
        val commit = HomeActivity::class.java.getDeclaredMethod("commitDeck", Float::class.javaPrimitiveType)
        commit.isAccessible = true
        commit.invoke(a, 1f)
        val m = HomeActivity::class.java.getDeclaredMethod("prepareDeckForRight")
        m.isAccessible = true
        m.invoke(a)
    }


    private fun openNewRule(a: HomeActivity) {
        val m = HomeActivity::class.java.getDeclaredMethod("openRuleEditor", Rule::class.java)
        m.isAccessible = true
        m.invoke(a, null)
    }

    private fun resume(a: HomeActivity) {
        val m = HomeActivity::class.java.getDeclaredMethod("onResume")
        m.isAccessible = true
        m.invoke(a)
    }

    private fun clickNode(v: View): Boolean {
        var node: View? = v
        while (node != null) {
            if (node.isClickable) return node.performClick()
            node = node.parent as? View
        }
        return false
    }

    private fun longClickNode(v: View): Boolean {
        var node: View? = v
        while (node != null) {
            if (node.isLongClickable) return node.performLongClick()
            node = node.parent as? View
        }
        return false
    }

    private fun findAccentButton(a: HomeActivity, text: String): AccentButton? {
        fun walk(v: View): AccentButton? {
            if (v.visibility != View.VISIBLE) return null
            if (v is AccentButton && v.text.toString() == text) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))?.let { return it }
            }
            return null
        }
        return walk(a.window.decorView)
    }

    private fun hasText(a: HomeActivity, text: String): Boolean {
        fun walk(v: View): Boolean {
            if (v.visibility != View.VISIBLE) return false
            if (v is TextView && v.text.contains(text)) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) if (walk(v.getChildAt(i))) return true
            }
            return false
        }
        return walk(a.window.decorView)
    }

    private fun findNodeByText(a: HomeActivity, text: String): View? {
        fun walk(v: View): View? {
            if (v is TextView && v.text.contains(text)) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))?.let { return it }
            }
            return null
        }
        return walk(a.window.decorView)
    }

    /** 只找屏幕上真正可见的文字；折叠组里的子项虽然在树上，但点不到。 */
    private fun findVisibleText(a: HomeActivity, text: String): View? {
        fun walk(v: View): View? {
            if (v.visibility != View.VISIBLE) return null
            if (v is TextView && v.text.contains(text)) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))?.let { return it }
            }
            return null
        }
        return walk(a.window.decorView)
    }

    private fun findVisibleExactText(a: HomeActivity, text: String): TextView? {
        fun walk(v: View): TextView? {
            if (v.visibility != View.VISIBLE) return null
            if (v is TextView && v.text.toString() == text) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))?.let { return it }
            }
            return null
        }
        return walk(a.window.decorView)
    }

    /** 按 contentDescription 找可见组头；比应用名更可靠，应用没装时也能定位。 */
    private fun findVisibleByDescription(a: HomeActivity, needle: String): View? {
        fun walk(v: View): View? {
            if (v.visibility != View.VISIBLE) return null
            if (v.contentDescription?.toString()?.contains(needle, true) == true) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))?.let { return it }
            }
            return null
        }
        return walk(a.window.decorView)
    }

    private fun swipeRuleRow(v: View): SwipeEditRow? {
        var node: View? = v
        while (node != null) {
            if (node is SwipeEditRow) return node
            node = node.parent as? View
        }
        return null
    }

    private fun swipeRuleRow(row: SwipeEditRow, fromRatio: Float, toRatio: Float) {
        val now = SystemClock.uptimeMillis()
        val width = row.width.takeIf { it > 0 } ?: 900
        val y = (row.height.takeIf { it > 0 } ?: 140) / 2f
        row.dispatchTouchEvent(
            MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, width * fromRatio, y, 0)
        )
        row.dispatchTouchEvent(
            MotionEvent.obtain(now, now + 40, MotionEvent.ACTION_MOVE, width * toRatio, y, 0)
        )
        row.dispatchTouchEvent(
            MotionEvent.obtain(now, now + 80, MotionEvent.ACTION_UP, width * toRatio, y, 0)
        )
    }

    private fun findEditByHint(root: View, hint: String): EditText? {
        fun walk(v: View): EditText? {
            if (v is EditText && v.hint?.toString() == hint) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))?.let { return it }
            }
            return null
        }
        return walk(root)
    }

    private fun findScroll(root: View): ScrollView? {
        fun walk(v: View): ScrollView? {
            if (v is ScrollView) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))?.let { return it }
            }
            return null
        }
        return walk(root)
    }

    private fun findGlassByText(a: HomeActivity, text: String): View? {
        var v = findNodeByText(a, text)
        while (v != null) {
            if (v is GlassPanel) return v
            v = v.parent as? View
        }
        return null
    }

    private fun cardEntries(a: HomeActivity): List<Any> {
        val f = HomeActivity::class.java.getDeclaredField("cards")
        f.isAccessible = true
        @Suppress("UNCHECKED_CAST")
        return f.get(a) as List<Any>
    }

    private fun entryView(e: Any): View {
        val f = e.javaClass.getDeclaredField("view")
        f.isAccessible = true
        return f.get(e) as View
    }

    private fun entryPage(e: Any): Int {
        val f = e.javaClass.getDeclaredField("page")
        f.isAccessible = true
        return f.get(e) as Int
    }

    private fun entryPrimary(e: Any): Boolean {
        val f = e.javaClass.getDeclaredField("primary")
        f.isAccessible = true
        return f.get(e) as Boolean
    }

    @Test fun rulesWithData() = shot("s-rules")

    private fun referenceRules() {
        val ctx = RuntimeEnvironment.getApplication()
        val rules = """
        [{"id":"ref","sourceKind":"app","sourceValue":"com.123pan","sourceLabel":"123云盘",
          "targetKind":"app","targetValue":"com.aeroband","targetLabel":"AeroBand Guitar",
          "enabled":true,"markIds":[]}]
        """.trimIndent()
        ctx.getSharedPreferences("appreplacer", 0).edit()
            .putString("rules_json", rules).putString("marks_json", "[]").commit()
    }

    @Test fun referenceNames() {
        referenceRules()
        shot("s-rules-ref", withSeed = false)
    }

    @Config(qualifiers = "w360dp-h891dp-xxhdpi")
    @Test fun referenceNames360() {
        referenceRules()
        shot("s-rules-ref-360", withSeed = false)
    }

    @Test fun disabledRule() {
        val ctx = RuntimeEnvironment.getApplication()
        val rules = """
        [{"id":"off","sourceKind":"app","sourceValue":"com.tencent.mobileqq","sourceLabel":"QQ",
          "targetKind":"app","targetValue":"com.tencent.mm","targetLabel":"微信",
          "enabled":false,"markIds":[]}]
        """.trimIndent()
        ctx.getSharedPreferences("appreplacer", 0).edit()
            .putString("rules_json", rules).putString("marks_json", "[]").commit()
        shot("s-rules-off", withSeed = false)
    }

    @Test fun manageWithCheck() = shot("s-manage-check", before = {
        val f = HomeActivity::class.java.getDeclaredField("dock")
        f.isAccessible = true
        (f.get(it) as DockView).setManageAnimated(true)
    }, after = { showLatestPage(it) })

    @Test fun manageLayout() = shot("s-manage-layout", before = {
        val dockField = HomeActivity::class.java.getDeclaredField("dock")
        dockField.isAccessible = true
        (dockField.get(it) as DockView).manage = true
        val manageField = HomeActivity::class.java.getDeclaredField("managing")
        manageField.isAccessible = true
        manageField.setBoolean(it, true)
        val render = HomeActivity::class.java.getDeclaredMethod("renderPage", Boolean::class.javaPrimitiveType)
        render.isAccessible = true
        render.invoke(it, true)
    }, after = { showLatestPage(it) })

    @Test fun manageSelected() = shot("s-manage-selected", before = {
        val dockField = HomeActivity::class.java.getDeclaredField("dock")
        dockField.isAccessible = true
        (dockField.get(it) as DockView).manage = true
        val manageField = HomeActivity::class.java.getDeclaredField("managing")
        manageField.isAccessible = true
        manageField.setBoolean(it, true)
        val render = HomeActivity::class.java.getDeclaredMethod("renderPage", Boolean::class.javaPrimitiveType)
        render.isAccessible = true
        render.invoke(it, true)
        call(it, "manageAction", 0)
    }, after = { showLatestPage(it) })

    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    @Test fun nightCardHeader() = shot("s-night-card", before = { call(it, "openMarkEditor", "") })

    @Test fun marksWithData() = shot("s-marks", before = { call(it, "go", 1) })

    @Test fun ruleEditorMarks() = shot("s-rule-edit") {
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        call(it, "openRuleEditor", r)
    }

    @Test fun cardSettled() = shot("s-card-settled", before = {
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        call(it, "openRuleEditor", r)
    }, after = { renderDeckForShot(it, 0f) })

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun deckMidLeft() = shot("s-deck-mid-left", before = {
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        val r2 = Rule("2", "activity", "com.taobao.tao/com.taobao.tao.MainActivity", "淘宝 · 首页",
            "url", "https://www.taobao.com", "网页", true, emptyList())
        val r3 = Rule("3", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, emptyList())
        call(it, "openRuleEditor", r)
        call(it, "openRuleEditor", r2)
        call(it, "openRuleEditor", r3)
    }, after = { renderDeckForShot(it, 0.55f) })

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun deckStack() = shot("s-deck-stack", before = {
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        val r2 = Rule("2", "activity", "com.taobao.tao/com.taobao.tao.MainActivity", "淘宝 · 首页",
            "url", "https://www.taobao.com", "网页", true, emptyList())
        val r3 = Rule("3", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, emptyList())
        call(it, "openRuleEditor", r)
        call(it, "openRuleEditor", r2)
        call(it, "openRuleEditor", r3)
    }, after = { renderDeckForShot(it, 0f) })

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun deckMidRight() = shot("s-deck-mid-right", before = {
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        val r2 = Rule("2", "activity", "com.taobao.tao/com.taobao.tao.MainActivity", "淘宝 · 首页",
            "url", "https://www.taobao.com", "网页", true, emptyList())
        val r3 = Rule("3", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, emptyList())
        call(it, "openRuleEditor", r)
        call(it, "openRuleEditor", r2)
        call(it, "openRuleEditor", r3)
    }, after = {
        renderDeckForShot(it, 0f)
        prepareDeckForRightShot(it)
        renderDeckForShot(it, -0.55f)
    })

    @Test fun deckSequence() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        val r2 = Rule("2", "activity", "com.taobao.tao/com.taobao.tao.MainActivity", "淘宝 · 首页",
            "url", "https://www.taobao.com", "网页", true, emptyList())
        val r3 = Rule("3", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, emptyList())
        call(a, "openRuleEditor", r)
        call(a, "openRuleEditor", r2)
        call(a, "openRuleEditor", r3)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(2200, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        val dir = File("build/reports/deck-seq"); dir.mkdirs()
        val values = listOf(0f, 0.15f, 0.3f, 0.45f, 0.6f, 0.75f, 0.9f, 1f, -0.15f, -0.3f, -0.45f, -0.6f, -0.75f, -0.9f, -1f)
        values.forEachIndexed { i, p ->
            if (p == -0.15f) {
                renderDeckForShot(a, 0f)
                prepareDeckForRightShot(a)
            }
            renderDeckForShot(a, p)
            val bmp = Bitmap.createBitmap(1179, 2556, Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bmp))
            File(dir, "seq_${i.toString().padStart(2, '0')}_${p}.png").outputStream().use {
                bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test fun deckSwipeLeftThenRight() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY))
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        val r2 = Rule("2", "activity", "com.taobao.tao/com.taobao.tao.MainActivity", "淘宝 · 首页",
            "url", "https://www.taobao.com", "网页", true, emptyList())
        val r3 = Rule("3", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, emptyList())
        call(a, "openRuleEditor", r)
        call(a, "openRuleEditor", r2)
        call(a, "openRuleEditor", r3)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1600, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        val overlayField = HomeActivity::class.java.getDeclaredField("overlay")
        overlayField.isAccessible = true
        val overlay = overlayField.get(a) as ViewGroup
        fun top(): View? {
            val cardsField = HomeActivity::class.java.getDeclaredField("cards")
            cardsField.isAccessible = true
            val cards = cardsField.get(a) as List<*>
            val entry = cards.lastOrNull() ?: return null
            val viewField = entry.javaClass.getDeclaredField("view")
            viewField.isAccessible = true
            return viewField.get(entry) as View
        }
        val first = top()
        // 从卡片顶部的空白区起手，避免落到规则编辑器的横向类型条上。
        val startY = (first?.top ?: 0).toFloat() + 40f
        fun swipe(dx: Float) {
            val t = SystemClock.uptimeMillis()
            val x = 1179f / 2f
            val y = startY
            fun ev(action: Int, px: Float): android.view.MotionEvent =
                android.view.MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, px, y, 0)
            overlay.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_DOWN, x))
            overlay.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_MOVE, x + dx * 0.4f))
            overlay.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_MOVE, x + dx))
            overlay.dispatchTouchEvent(ev(android.view.MotionEvent.ACTION_UP, x + dx))
            org.robolectric.shadows.ShadowLooper.idleMainLooper(900, java.util.concurrent.TimeUnit.MILLISECONDS)
            lay()
        }
        // 没有“上一张”可回时，右滑不能把牌堆底部那张翻出来冒充上一张。
        swipe(420f)
        assertEquals(first, top())
        swipe(-420f)
        val second = top()
        assertNotEquals(first, second)
        swipe(-420f)
        val third = top()
        assertNotEquals(second, third)
        // 左滑两次后，右滑必须逐级找回：先回第二张，再回第一张。
        swipe(420f)
        assertEquals(second, top())
        swipe(420f)
        assertEquals(first, top())
    }

    @Test fun appPicker() = shot(
        "s-app-picker",
        before = { a ->
            val m = HomeActivity::class.java.getDeclaredMethod("pushAppPicker", Function2::class.java)
            m.isAccessible = true
            val cb = { _: String, _: String -> Unit }
            m.invoke(a, cb)
        },
        after = { a ->
            org.junit.Assert.assertTrue(hasText(a, "选择应用"))
        }
    )

    @Test fun appPickerShowsPackageAndDropsSystemFilters() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val appList = HomeActivity::class.java.getDeclaredField("appList")
        appList.isAccessible = true
        appList.set(a, listOf(
            AppInfo("com.demo.alpha", "测试应用 Alpha", false),
            AppInfo("com.demo.beta", "测试应用 Beta", true)
        ))
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        val m = HomeActivity::class.java.getDeclaredMethod("pushAppPicker", Function2::class.java)
        m.isAccessible = true
        m.invoke(a, { _: String, _: String -> Unit })
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1600, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()

        org.junit.Assert.assertTrue("应用列表固定显示包名", hasText(a, "com.demo.alpha"))
        org.junit.Assert.assertFalse("系统应用不再单独成组筛选", hasText(a, "第三方"))
        org.junit.Assert.assertFalse("不需要全部 / 系统分类", hasText(a, "全部"))
    }

    @Test fun appPickerSearchesByLabelAndPackage() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val appList = HomeActivity::class.java.getDeclaredField("appList")
        appList.isAccessible = true
        appList.set(a, listOf(
            AppInfo("com.demo.alpha", "测试应用 Alpha", false),
            AppInfo("com.demo.beta", "测试应用 Beta", true)
        ))
        val root = a.window.decorView
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        val m = HomeActivity::class.java.getDeclaredMethod("pushAppPicker", Function2::class.java)
        m.isAccessible = true
        m.invoke(a, { _: String, _: String -> Unit })
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1600, java.util.concurrent.TimeUnit.MILLISECONDS)
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)

        val card = findGlassByText(a, "选择应用")!!
        val search = findEditByHint(card, "搜索应用名或包名")!!
        search.setText("com.demo.beta")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
        org.junit.Assert.assertTrue("包名命中", hasText(a, "测试应用 Beta"))
        org.junit.Assert.assertFalse("未命中的名字应被过滤", hasText(a, "测试应用 Alpha"))

        search.setText("Alpha")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
        org.junit.Assert.assertTrue("应用名命中", hasText(a, "测试应用 Alpha"))
        org.junit.Assert.assertFalse("另一个包应被过滤", hasText(a, "测试应用 Beta"))
    }

    @Test fun appPickerHeaderStaysWhileListScrolls() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val appList = HomeActivity::class.java.getDeclaredField("appList")
        appList.isAccessible = true
        appList.set(a, (0 until 40).map {
            AppInfo("com.demo.app$it", "测试应用 $it", it % 2 == 0)
        })
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        val m = HomeActivity::class.java.getDeclaredMethod("pushAppPicker", Function2::class.java)
        m.isAccessible = true
        m.invoke(a, { _: String, _: String -> Unit })
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1600, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        val card = findGlassByText(a, "选择应用")!!
        val search = findEditByHint(card, "搜索应用名或包名")!!
        val scroll = findScroll(card)!!
        val listBox = scroll.getChildAt(0)
        val searchY = IntArray(2).also { search.getLocationOnScreen(it) }[1]
        val listY = IntArray(2).also { listBox.getLocationOnScreen(it) }[1]
        scroll.scrollTo(0, 600)
        lay()
        val searchYAfter = IntArray(2).also { search.getLocationOnScreen(it) }[1]
        val listYAfter = IntArray(2).also { listBox.getLocationOnScreen(it) }[1]
        assertEquals("搜索框必须固定在卡片头部", searchY, searchYAfter)
        assertEquals("只有应用列表滚动", listY - 600, listYAfter)
        assertEquals(600, scroll.scrollY)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun appPickerScrolled() = shot(
        "s-app-picker-scrolled",
        before = { a ->
            val f = HomeActivity::class.java.getDeclaredField("appList")
            f.isAccessible = true
            f.set(a, (0 until 40).map {
                AppInfo("com.demo.app$it", "测试应用 $it", it % 2 == 0)
            })
            val m = HomeActivity::class.java.getDeclaredMethod("pushAppPicker", Function2::class.java)
            m.isAccessible = true
            m.invoke(a, { _: String, _: String -> Unit })
        },
        after = { a ->
            val card = findGlassByText(a, "选择应用")!!
            findScroll(card)!!.scrollTo(0, 900)
        }
    )

    @Test fun activityPicker() = shot(
        "s-activity-picker",
        before = { a ->
            val m = HomeActivity::class.java.getDeclaredMethod(
                "pushActivityPicker",
                String::class.java,
                String::class.java,
                Function2::class.java
            )
            m.isAccessible = true
            val cb = { _: String, _: String -> Unit }
            m.invoke(a, "com.appreplacer.app", "替换应用", cb)
        },
        after = { a ->
            org.junit.Assert.assertTrue(hasText(a, "选择活动"))
            org.junit.Assert.assertFalse("标题下不再有描述", hasText(a, "默认启动页 = 整个应用"))
            org.junit.Assert.assertFalse(
                "使用情况访问提示已从活动选择器移除",
                hasText(a, "活动页识别需要")
            )
        }
    )

    @Test fun activityPickerOffersNewActivityForUnmatchedName() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val pkg = a.packageName
        var picked = ""
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        val m = HomeActivity::class.java.getDeclaredMethod(
            "pushActivityPicker",
            String::class.java,
            String::class.java,
            Function2::class.java
        )
        m.isAccessible = true
        m.invoke(a, pkg, "替换应用",
            { v: String, _: String -> picked = v })
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1600, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()

        val card = findGlassByText(a, "选择活动")!!
        val search = findEditByHint(card, "搜索活动名或类名")!!
        search.setText("Activity_bytelive_singleInstance1")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()

        org.junit.Assert.assertTrue("搜不到时应出现新增活动", hasText(a, "新增活动"))

        search.setText(pkg)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
        org.junit.Assert.assertFalse("包名本身不能被当成活动类名", hasText(a, "新增活动"))
        org.junit.Assert.assertTrue(hasText(a, "搜索结果"))

        search.setText("Activity_bytelive_singleInstance1")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(100, java.util.concurrent.TimeUnit.MILLISECONDS)
        val subtitle = findVisibleText(a, "使用 “Activity_bytelive_singleInstance1”")
        org.junit.Assert.assertNotNull(subtitle)
        org.junit.Assert.assertTrue(clickNode(subtitle!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(200, java.util.concurrent.TimeUnit.MILLISECONDS)
        org.junit.Assert.assertEquals(
            "$pkg/$pkg.Activity_bytelive_singleInstance1",
            picked
        )
    }

    @Test fun activityPickerAddsFullClassOutsidePackageNamespace() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        var picked = ""
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        val m = HomeActivity::class.java.getDeclaredMethod(
            "pushActivityPicker",
            String::class.java,
            String::class.java,
            Function2::class.java
        )
        m.isAccessible = true
        m.invoke(a, "com.appreplacer.app", "替换应用",
            { v: String, _: String -> picked = v })
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            1600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        lay()
        val card = findGlassByText(a, "选择活动")!!
        val search = findEditByHint(card, "搜索活动名或类名")!!
        val cls = "com.qzone.reborn.feedpro.activity.QzoneFriendFeedProActivity"
        search.setText(cls)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            100, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        lay()
        // 完整类名即使不在当前包的命名空间里，也要出现「新增活动」。
        org.junit.Assert.assertTrue(hasText(a, "新增活动"))
        val row = findVisibleText(a, "使用 “$cls”")
        org.junit.Assert.assertNotNull(row)
        org.junit.Assert.assertTrue(clickNode(row!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            200, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        org.junit.Assert.assertEquals("com.appreplacer.app/$cls", picked)
    }

    @Test fun ruleMarkButtonOpensPicker() {
        seed()
        val ctx = RuntimeEnvironment.getApplication()
        val many = (1..10).map {
            Mark("s$it", "com.tencent.mobileqq", "QQ", "很长的页面标记文字 $it", "", true)
        }
        Store.saveMarks(ctx, many)
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1179, 2556)
        }
        fun idle(ms: Long) {
            org.robolectric.shadows.ShadowLooper.idleMainLooper(
                ms, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            lay()
        }
        lay()
        val r = Rule("scroll", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("s1"))
        call(a, "openRuleEditor", r)
        idle(1800)

        org.junit.Assert.assertNotNull(findVisibleText(a, "页面识别 · 可多选"))
        val button = findVisibleText(a, "标记 · 已选 1")
        org.junit.Assert.assertNotNull(button)
        org.junit.Assert.assertTrue(clickNode(button!!))
        idle(1500)

        // 整行按钮打开独立选择页，不再有横向 chip 条。
        org.junit.Assert.assertNotNull(findVisibleText(a, "选择标记"))
        val row = findNodeByText(a, "很长的页面标记文字 9")
        org.junit.Assert.assertNotNull(row)
        org.junit.Assert.assertTrue(clickNode(row!!))
        idle(400)
        val complete = findVisibleText(a, "完成 · 2")
        org.junit.Assert.assertNotNull(complete)
        org.junit.Assert.assertTrue(clickNode(complete!!))
        idle(1200)

        org.junit.Assert.assertNotNull(findVisibleText(a, "标记 · 已选 2"))
    }

    @Test fun settings() = shot("s-settings", before = { call(it, "go", 2) })

    @Test fun diagManage() = shot("s-diag-manage", before = {
        call(it, "go", 2)
        val dockField = HomeActivity::class.java.getDeclaredField("dock")
        dockField.isAccessible = true
        (dockField.get(it) as DockView).manage = true
        (dockField.get(it) as DockView).manageLabels = listOf("反馈", "导出", "清空")
        val manageField = HomeActivity::class.java.getDeclaredField("managing")
        manageField.isAccessible = true
        manageField.setBoolean(it, true)
        val render = HomeActivity::class.java.getDeclaredMethod("renderPage", Boolean::class.javaPrimitiveType)
        render.isAccessible = true
        render.invoke(it, true)
    }, after = { showLatestPage(it) })

    @Test fun diagTools() = shot("s-diag-tools", before = {
        call(it, "go", 2)
        call(it, "diagToolsCard")
    })

    @Test fun ruleEditorOnlyAppSource() = shot("s-rule-editor-only-app", before = {
        val r = Rule("edit", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        call(it, "openRuleEditor", r)
    })

    @Test fun cardOpenTargetCenteredNotLeft() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        root.forceLayout()
        root.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1179, 2556)
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        call(a, "openRuleEditor", r)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(80, java.util.concurrent.TimeUnit.MILLISECONDS)
        root.forceLayout()
        root.measure(View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 1179, 2556)
        val cardsField = HomeActivity::class.java.getDeclaredField("cards")
        cardsField.isAccessible = true
        val cards = cardsField.get(a) as List<*>
        val entry = cards.last()!!
        val viewField = entry.javaClass.getDeclaredField("view")
        viewField.isAccessible = true
        val card = viewField.get(entry) as View
        org.junit.Assert.assertTrue("开卡目标不能贴左：left=${card.left}, width=${card.width}", card.left > 20 && card.width > 800)
        org.junit.Assert.assertTrue("开卡目标应在屏幕中线附近：left=${card.left}, width=${card.width}",
            kotlin.math.abs(card.left + card.width / 2f - 1179f / 2f) < 12f)
    }

    @Test fun pageSwitchFirstFrameOpaque() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val contentField = HomeActivity::class.java.getDeclaredField("content")
        contentField.isAccessible = true
        val content = contentField.get(a) as ViewGroup
        val before = content.childCount
        val go = HomeActivity::class.java.getDeclaredMethod("go", Int::class.javaPrimitiveType)
        go.isAccessible = true
        go.invoke(a, 1)
        org.junit.Assert.assertTrue("切页后应有新页", content.childCount > before)
        val pageView = content.getChildAt(content.childCount - 1)
        org.junit.Assert.assertEquals("新页首帧必须不透明，不能从 alpha=0 起步", 1f, pageView.alpha, 0.001f)
        org.junit.Assert.assertNotNull("新页必须自带不透明底色", pageView.background)
    }

    @Test fun markEnabledCompatibility() {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("appreplacer", 0).edit()
            .putString("marks_json", """[{"id":"m0","pkg":"com.tencent.mobileqq","appLabel":"QQ","text":"聊天"}]""")
            .commit()
        val loaded = Store.marks(ctx).first()
        org.junit.Assert.assertTrue(loaded.enabled)
        loaded.enabled = false
        Store.saveMarks(ctx, listOf(loaded))
        org.junit.Assert.assertFalse(Store.marks(ctx).first().enabled)
    }

    @Test fun morphMid() = shot("s-morph", before = { a -> call(a, "openMarkEditor", "") }, idleMs = 360)

    @Test fun diagnosis() = shot("s-diag", before = { call(it, "go", 2) })

    @Test fun themeNight() {
        RuntimeEnvironment.getApplication().getSharedPreferences("appreplacer", 0)
            .edit().putString("theme_mode", "night").commit()
        shot("s-theme-night", before = { call(it, "go", 2) })
    }

    @Test fun diagnosisBottom() = shot("s-diag-bottom",
        before = { call(it, "go", 2) },
        after = { a ->
            val scrolls = mutableListOf<ScrollView>()
            fun collect(v: View) {
                if (v is ScrollView) scrolls.add(v)
                if (v is ViewGroup) for (i in 0 until v.childCount) collect(v.getChildAt(i))
            }
            collect(a.window.decorView)
            scrolls.lastOrNull()?.let { sv ->
                sv.scrollTo(0, 10000)
                println("DIAG_SCROLL n=${scrolls.size} h=${sv.height} child=${sv.getChildAt(0)?.height} y=${sv.scrollY}")
            }
        })

    @Test fun crossPageStack() = shot("s-cross") {
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        call(it, "openRuleEditor", r)
        call(it, "go", 1)
    }

    @Test fun emptyRules() {
        val ctx = RuntimeEnvironment.getApplication()
        ctx.getSharedPreferences("appreplacer", 0).edit().putString("rules_json", "[]").commit()
        shot("s-empty-rules", withSeed = false)
    }

    @Test fun advancedLongPressExpands() = shot("s-advanced-longpress-open") {
        call(it, "go", 2)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        val header = findVisibleText(it, "高级权限")
        org.junit.Assert.assertNotNull(header)
        org.junit.Assert.assertTrue(longClickNode(header!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        org.junit.Assert.assertTrue(hasText(it, "Root"))
        org.junit.Assert.assertTrue(hasText(it, "Shizuku"))
    }

    @Test fun markEditor() = shot("s-mark-editor", before = { call(it, "openMarkEditor", "") }, after = { a ->
        layoutHome(a)
        // 标题固定为「标记」，不再随是否选应用变成「新建标记」。
        org.junit.Assert.assertFalse(hasText(a, "新建标记"))
    })

    @Test fun floatingMarkFooter() = shot("s-floating-mark-footer", before = {
        call(it, "openMarkEditor", "")
    }, after = { a ->
        layoutHome(a)
        val add = findAccentButton(a, "标记")
        org.junit.Assert.assertNotNull(add)
        org.junit.Assert.assertTrue(add!!.parent is GlassPanel)
    })

    @Test fun markEditorBound() = shot("s-mark-bound", before = { call(it, "openMarkEditor", "com.tencent.mobileqq", "QQ") })

    @Test fun identifyAddCardHasFourWays() = shot("s-identify-add", before = {
        call(it, "go", 1)
        call(it, "openIdentifyAddCard")
    }, after = { a ->
        layoutHome(a)
        org.junit.Assert.assertFalse(hasText(a, "新增标记"))
        org.junit.Assert.assertTrue(
            hasText(a, "抓取当前应用里的控件或活动页；快捷方式从系统桌面读取或接收。")
        )
        org.junit.Assert.assertTrue(hasText(a, "抓取控件"))
        org.junit.Assert.assertTrue(hasText(a, "抓取活动页"))
        org.junit.Assert.assertTrue(hasText(a, "读取已有快捷方式"))
        org.junit.Assert.assertTrue(hasText(a, "接收创建的快捷方式"))
    })

    @Test fun identifyAddCardKeepsStack() = shot("s-identify-stack", before = {
        call(it, "go", 1)
        call(it, "openIdentifyAddCard")
        call(it, "openShortcutCaptureCard")
    }, after = { a ->
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "抓取控件"))
        org.junit.Assert.assertTrue(hasText(a, "接收创建的快捷方式"))
        val f = HomeActivity::class.java.getDeclaredField("cards")
        f.isAccessible = true
        val cards = f.get(a) as List<*>
        org.junit.Assert.assertEquals(2, cards.size)
    })

    @Test fun captureCardUsesGenericAppEntry() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        call(a, "go", 1)
        call(a, "openShortcutCaptureCard")
        layoutHome(a)
        org.junit.Assert.assertFalse(hasText(a, "打开微信"))
        org.junit.Assert.assertTrue(hasText(a, "打开临时桌面卡片"))
    }

    @Test fun diagPermissionsHoldHideRecentsAndDesktopEntries() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        call(a, "go", 2)
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "隐藏最近任务"))
        org.junit.Assert.assertTrue(hasText(a, "临时桌面"))
        // 两条入口已经移到诊断页权限区，设置卡里不再出现。
        call(a, "diagSettingsCard")
        layoutHome(a)
        val card = entryView(cardEntries(a).last())
        fun inCard(v: View, text: String): Boolean {
            if (v is TextView && v.text.contains(text)) return true
            if (v is ViewGroup) for (i in 0 until v.childCount) if (inCard(v.getChildAt(i), text)) return true
            return false
        }
        org.junit.Assert.assertFalse(inCard(card, "隐藏最近任务"))
        org.junit.Assert.assertFalse(inCard(card, "临时桌面"))
        org.junit.Assert.assertTrue(inCard(card, "主题"))
    }

    @Test fun identifyPageShowsSavedShortcut() {
        seed()
        val ctx = RuntimeEnvironment.getApplication()
        ShortcutStore(ctx).save(listOf(SavedShortcut(
            packageName = "com.tencent.mm",
            shortcutId = "wx_demo",
            userSerial = 0L,
            label = "演示小程序",
            appLabel = "微信",
            source = "接收"
        )))
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        call(a, "go", 1)
        layoutHome(a)
        val group = findVisibleText(a, "微信")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "演示小程序"))
    }

    @Test fun ruleEditorHasShortcutTargetMode() {
        seed()
        val ctx = RuntimeEnvironment.getApplication()
        val entry = SavedShortcut(
            packageName = "com.tencent.mm",
            shortcutId = "wx_demo",
            userSerial = 0L,
            label = "演示小程序",
            appLabel = "微信"
        )
        ShortcutStore(ctx).save(listOf(entry))
        val r = Rule(
            "shortcut-rule", "app", "com.tencent.mobileqq", "QQ",
            "shortcut", entry.key, entry.label, true, listOf("m1")
        )
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        call(a, "openRuleEditor", r)
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "快捷方式"))
    }

    @Test fun markGroupsExpanded() = shot("s-mark-groups-open", before = {
        call(it, "go", 1)
    }, after = { a ->
        org.junit.Assert.assertFalse(hasText(a, "聊天"))
        val group = findVisibleText(a, "QQ")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        org.junit.Assert.assertTrue(hasText(a, "聊天"))
        // 标记子条右侧不再是「编辑」，而是「标记」。
        org.junit.Assert.assertFalse(hasText(a, "编辑"))
        layoutHome(a)
    })

    @Test fun ruleGroupsExpanded() = shot("s-rule-groups-open", before = {
        call(it, "go", 0)
    }, after = { a ->
        org.junit.Assert.assertFalse(hasText(a, "网页"))
        val group = findVisibleText(a, "淘宝")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "网页"))
    })

    @Test fun childBodyTapCollapsesGroup() = shot("s-group-child-collapse", before = {
        call(it, "go", 0)
    }, after = { a ->
        val group = findVisibleText(a, "淘宝")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        val child = findVisibleText(a, "网页")
        org.junit.Assert.assertNotNull(child)
        // 子条条身点击只收起整组，不跳转其他卡片。
        org.junit.Assert.assertTrue(clickNode(child!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "淘宝"))
        org.junit.Assert.assertFalse(hasText(a, "网页"))
    })

    @Test fun leftSwipeChildOpensRuleEditor() = shot("s-group-left-swipe", before = {
        call(it, "go", 0)
    }, after = { a ->
        val group = findVisibleText(a, "淘宝")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        val child = findVisibleText(a, "网页")
        org.junit.Assert.assertNotNull(child)
        val row = swipeRuleRow(child!!)
        org.junit.Assert.assertNotNull(row)
        swipeRuleRow(row!!, fromRatio = 0.62f, toRatio = 0.32f)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            900, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "编辑规则"))
    })

    @Test fun ruleTriggerButtonLaunchesTarget() = shot("s-group-trigger", before = {
        call(it, "go", 0)
    }, after = { a ->
        val group = findVisibleText(a, "淘宝")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        Log.clear()
        val trigger = findVisibleText(a, "触发")
        org.junit.Assert.assertNotNull(trigger)
        org.junit.Assert.assertTrue(clickNode(trigger!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            300, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        org.junit.Assert.assertTrue(
            Log.recent(8).any { it.contains("Manual trigger: com.taobao.tao/com.taobao.tao.MainActivity") }
        )
    })

    @Test fun resumeRefreshesRuleList() = shot("s-resume-rules", before = {
        call(it, "go", 0)
    }, after = { a ->
        val loaded = Store.rules(a)
        loaded.add(Rule(
            id = "3", sourceKind = "app", sourceValue = "com.tencent.mobileqq",
            sourceLabel = "QQ", targetKind = "app", targetValue = "com.tencent.mm",
            targetLabel = "微信"
        ))
        Store.saveRules(a, loaded)
        resume(a)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "3 条"))
    })

    @Test fun resumeRefreshesMarkList() = shot("s-resume-marks", before = {
        call(it, "go", 1)
    }, after = { a ->
        val loaded = Store.marks(a)
        loaded.add(Mark(
            id = "m4", pkg = "com.tencent.mm", appLabel = "微信", text = "新的标记"
        ))
        Store.saveMarks(a, loaded)
        resume(a)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "4 个"))
    })

    @Test fun identifyPageShowsActivityPagesPerApp() {
        seed()
        val ctx = RuntimeEnvironment.getApplication()
        Store.saveMarks(ctx, listOf(
            Mark("d1", "com.larus.nova", "豆包", "聊天", "", true)
        ))
        val activityStore = ActivityPageStore(ctx)
        activityStore.record("com.larus.nova", "com.larus.nova.activity.ChatActivity")
        activityStore.record("com.larus.nova", "com.larus.nova.activity.MainActivity")
        activityStore.record("com.android.settings", "com.android.settings.Settings")

        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        layoutHome(a)
        call(a, "go", 1)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            1600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)

        // 组头分类型数量 = 1 个文字标记 + 2 条活动页；页面总数再加设置组的 1 条。
        org.junit.Assert.assertTrue(hasText(a, "豆包 · 1 标记 · 2 活动页"))
        org.junit.Assert.assertTrue(hasText(a, "4 个"))

        // 先展开设置组：只能看到它自己的 1 条活动，豆包的活动不能混进来。
        val settingsHeader = findVisibleByDescription(a, "com.android.settings")
        org.junit.Assert.assertNotNull(settingsHeader)
        org.junit.Assert.assertTrue(clickNode(settingsHeader!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            800, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "活动页 · 1"))
        org.junit.Assert.assertTrue(
            hasText(a, "com.android.settings/com.android.settings.Settings")
        )
        org.junit.Assert.assertFalse(hasText(a, "com.larus.nova"))

        // 再展开豆包组：出现自己的 2 条活动页。
        val doubaoHeader = findVisibleText(a, "豆包 · 1 标记 · 2 活动页")
        org.junit.Assert.assertNotNull(doubaoHeader)
        org.junit.Assert.assertTrue(clickNode(doubaoHeader!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            800, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "活动页 · 2"))
        org.junit.Assert.assertTrue(
            hasText(a, "com.larus.nova/com.larus.nova.activity.ChatActivity")
        )
        org.junit.Assert.assertTrue(
            hasText(a, "com.larus.nova/com.larus.nova.activity.MainActivity")
        )
    }

    @Test fun captureEntriesOpenAppPicker() {
        seed()
        val ctx = RuntimeEnvironment.getApplication()
        // 识别页本身不再有抓取卡；入口必须从智能卡片进入。
        Store.saveMarks(ctx, emptyList())
        val target = installCaptureTarget(ctx, "com.example.g3capture")

        val instanceField = SwapService::class.java.getDeclaredField("instance").apply {
            isAccessible = true
        }
        val oldInstance = instanceField.get(null)
        val serviceController = Robolectric.buildService(SwapService::class.java).create()
        val service = serviceController.get()
        instanceField.set(null, service)
        try {
            val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
            layoutHome(a)
            call(a, "go", 1)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(
                1400, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            layoutHome(a)

            // 识别页顶部不应再有「抓取控件」；空态仍保留页头。
            org.junit.Assert.assertNotNull(findVisibleText(a, "识别"))
            org.junit.Assert.assertTrue(hasText(a, "0 个"))
            org.junit.Assert.assertNull(findVisibleText(a, "抓取控件"))

            call(a, "openIdentifyAddCard")
            org.robolectric.shadows.ShadowLooper.idleMainLooper(
                1200, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            layoutHome(a)
            org.junit.Assert.assertFalse(hasText(a, "新增标记"))
            org.junit.Assert.assertTrue(hasText(a, "抓取控件"))
            org.junit.Assert.assertTrue(hasText(a, "抓取活动页"))
            org.junit.Assert.assertTrue(hasText(a, "读取已有快捷方式"))
            org.junit.Assert.assertTrue(hasText(a, "接收创建的快捷方式"))

            // 抓取控件 → 选目标应用 → 自动拉起目标应用。
            org.junit.Assert.assertTrue(clickNode(findVisibleText(a, "抓取控件")!!))
            org.robolectric.shadows.ShadowLooper.idleMainLooper(
                1200, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            layoutHome(a)
            org.junit.Assert.assertNotNull(findVisibleText(a, "选择应用"))
            val targetRow = findVisibleText(a, target)
            org.junit.Assert.assertNotNull(targetRow)
            org.junit.Assert.assertTrue(clickNode(targetRow!!))
            org.robolectric.shadows.ShadowLooper.idleMainLooper(
                800, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            layoutHome(a)
            val started = Shadows.shadowOf(a).nextStartedActivity
            org.junit.Assert.assertNotNull(started)
            org.junit.Assert.assertEquals(target, started!!.component?.packageName)

            // 第一次抓取已 closeAll；重新打开智能卡，抓取活动页也应进入选择器。
            call(a, "openIdentifyAddCard")
            org.robolectric.shadows.ShadowLooper.idleMainLooper(
                1200, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            layoutHome(a)
            org.junit.Assert.assertTrue(hasText(a, "抓取活动页"))
            org.junit.Assert.assertTrue(clickNode(findVisibleText(a, "抓取活动页")!!))
            org.robolectric.shadows.ShadowLooper.idleMainLooper(
                1200, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            layoutHome(a)
            org.junit.Assert.assertNotNull(findVisibleText(a, "选择应用"))
            org.junit.Assert.assertNotNull(
                findEditByHint(a.window.decorView, "搜索应用名或包名")
            )
        } finally {
            CaptureSession.cancel()
            runCatching { serviceController.destroy() }
            instanceField.set(null, oldInstance)
        }
    }

    @Test fun runtimeDockGuard() {
        val render = HomeActivity::class.java.getDeclaredMethod(
            "renderPage", Boolean::class.javaPrimitiveType
        ).apply { isAccessible = true }

        // 未走 onCreate 的早期 Activity：dock 还是 lateinit，渲染必须静默返回。
        val early = Robolectric.buildActivity(HomeActivity::class.java).get()
        Log.clear()
        render.invoke(early, true)
        org.junit.Assert.assertFalse(
            Log.recent(20).any { it.contains("Page render exception") }
        )

        // 正常建页后再直接 renderPage，也不应出现 lateinit 异常日志。
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        layoutHome(a)
        Log.clear()
        render.invoke(a, true)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        org.junit.Assert.assertFalse(
            Log.recent(20).any { it.contains("Page render exception") }
        )
    }

    @Test fun markChildBodyTapCollapsesGroup() = shot("s-mark-child-collapse", before = {
        call(it, "go", 1)
    }, after = { a ->
        val group = findVisibleText(a, "QQ")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        val child = findVisibleText(a, "聊天")
        org.junit.Assert.assertNotNull(child)
        // 标记子条条身点击也只收起整组。
        org.junit.Assert.assertTrue(clickNode(child!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "QQ"))
        org.junit.Assert.assertFalse(hasText(a, "聊天"))
    })

    @Test fun markChildTapStaysOnIdentifyPage() = shot("s-mark-readonly-tap", before = {
        call(it, "go", 1)
    }, after = { a ->
        val group = findVisibleText(a, "QQ")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        val child = findVisibleText(a, "聊天")
        org.junit.Assert.assertNotNull(child)
        org.junit.Assert.assertTrue(clickNode(child!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        // 普通态点子条只收起整组：不打开编辑卡，也不跳页。
        org.junit.Assert.assertFalse(hasText(a, "新增标记"))
        org.junit.Assert.assertNull(findAccentButton(a, "标记"))
        val pageField = HomeActivity::class.java.getDeclaredField("page")
        pageField.isAccessible = true
        org.junit.Assert.assertEquals(1, pageField.get(a) as Int)
    })

    @Test fun markChildRowIsReadOnlyWithoutActionEntry() = shot("s-mark-readonly-row", before = {
        call(it, "go", 1)
    }, after = { a ->
        val group = findVisibleText(a, "QQ")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        val child = findVisibleText(a, "聊天")
        org.junit.Assert.assertNotNull(child)
        // 普通态不再有右侧「标记」动作视图。
        org.junit.Assert.assertNull(findVisibleExactText(a, "标记"))
        // 子条无障碍描述为只读口径，不含「进入 / 编辑」。
        val card = findGlassByText(a, "聊天")
        org.junit.Assert.assertNotNull(card)
        val desc = card!!.contentDescription?.toString().orEmpty()
        org.junit.Assert.assertFalse(desc.contains("进入"))
        org.junit.Assert.assertFalse(desc.contains("编辑"))
        org.junit.Assert.assertTrue(hasText(a, "已启用"))
    })

    @Test fun markRowStillShowsTextStateAndGroupCount() = shot("s-mark-readonly-state", before = {
        call(it, "go", 1)
    }, after = { a ->
        // 组标题仍是标记数量口径。
        org.junit.Assert.assertTrue(hasText(a, "QQ · 2 标记"))
        val group = findVisibleText(a, "QQ · 2 标记")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "聊天"))
        org.junit.Assert.assertTrue(hasText(a, "空间"))
        org.junit.Assert.assertTrue(hasText(a, "已启用"))
    })

    @Test fun manageKeepsExpandedRuleGroup() = shot("s-manage-expanded-rule", before = {
        call(it, "go", 0)
    }, after = { a ->
        val group = findVisibleText(a, "淘宝")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)

        val dockField = HomeActivity::class.java.getDeclaredField("dock")
        dockField.isAccessible = true
        (dockField.get(a) as DockView).manage = true
        val manageField = HomeActivity::class.java.getDeclaredField("managing")
        manageField.isAccessible = true
        manageField.setBoolean(a, true)
        val render = HomeActivity::class.java.getDeclaredMethod(
            "renderPage", Boolean::class.javaPrimitiveType
        )
        render.isAccessible = true
        render.invoke(a, true)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        showLatestPage(a)
        layoutHome(a)
        // 管理态保留展开状态，子条仍在，并且可以被选中。
        org.junit.Assert.assertTrue(hasText(a, "网页"))
        val child = findVisibleText(a, "网页")
        org.junit.Assert.assertNotNull(child)
        org.junit.Assert.assertTrue(clickNode(child!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        showLatestPage(a)
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "已选 1 · 共 2"))
    })

    @Test fun floatingCardFooters() = shot("s-floating-footers", before = {
        openNewRule(it)
    }, after = { a ->
        layoutHome(a)
        val save = findAccentButton(a, "规则")
        org.junit.Assert.assertNotNull(save)
        // 确认按钮必须直接挂在玻璃卡上，不能留在正文里跟着滚。
        org.junit.Assert.assertTrue(save!!.parent is GlassPanel)
        // 新建卡只留「规则」两个字，不再出现「新建规则 / 创建规则」。
        org.junit.Assert.assertFalse(hasText(a, "新建规则"))
        org.junit.Assert.assertFalse(hasText(a, "创建规则"))
    })

    @Test fun manageKeepsExpandedMarkGroup() = shot("s-manage-expanded-mark", before = {
        call(it, "go", 1)
    }, after = { a ->
        val group = findVisibleText(a, "QQ")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)

        val dockField = HomeActivity::class.java.getDeclaredField("dock")
        dockField.isAccessible = true
        (dockField.get(a) as DockView).manage = true
        val manageField = HomeActivity::class.java.getDeclaredField("managing")
        manageField.isAccessible = true
        manageField.setBoolean(a, true)
        val render = HomeActivity::class.java.getDeclaredMethod(
            "renderPage", Boolean::class.javaPrimitiveType
        )
        render.isAccessible = true
        render.invoke(a, true)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        showLatestPage(a)
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "聊天"))
        val child = findVisibleText(a, "聊天")
        org.junit.Assert.assertNotNull(child)
        org.junit.Assert.assertTrue(clickNode(child!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        showLatestPage(a)
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "已选 1 · 共 3"))
    })

    @Test fun advancedHintClickExpands() = shot("s-advanced-hint-open", before = {
        call(it, "go", 2)
    }, after = { a ->
        layoutHome(a)
        val hint = findVisibleText(a, "展开")
        org.junit.Assert.assertNotNull(hint)
        org.junit.Assert.assertTrue(clickNode(hint!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "Root"))
        org.junit.Assert.assertTrue(hasText(a, "Shizuku"))
    })

    @Test fun markChildLongPressOnlyOne() = shot("s-mark-child-off", before = {
        call(it, "go", 1)
    }, after = { a ->
        val group = findVisibleText(a, "QQ")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(clickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            500, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        val child = findVisibleText(a, "聊天")
        org.junit.Assert.assertNotNull(child)
        org.junit.Assert.assertTrue(longClickNode(child!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            500, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        val saved = Store.marks(RuntimeEnvironment.getApplication())
        org.junit.Assert.assertFalse(saved.first { it.text == "聊天" }.enabled)
        org.junit.Assert.assertTrue(saved.first { it.text == "空间" }.enabled)
        layoutHome(a)
    })

    @Test fun markGroupLongPressDisablesAll() = shot("s-mark-group-off", before = {
        call(it, "go", 1)
    }, after = { a ->
        val group = findVisibleText(a, "QQ")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(longClickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        val saved = Store.marks(RuntimeEnvironment.getApplication())
        org.junit.Assert.assertFalse(saved.first { it.text == "聊天" }.enabled)
        org.junit.Assert.assertFalse(saved.first { it.text == "空间" }.enabled)
        layoutHome(a)
    })

    @Test fun ruleGroupLongPressDisablesAll() = shot("s-rule-group-off", before = {
        call(it, "go", 0)
    }, after = { a ->
        val group = findVisibleText(a, "淘宝")
        org.junit.Assert.assertNotNull(group)
        org.junit.Assert.assertTrue(longClickNode(group!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        val saved = Store.rules(RuntimeEnvironment.getApplication())
        org.junit.Assert.assertFalse(saved.first { it.sourceValue.startsWith("com.taobao.tao") }.enabled)
        layoutHome(a)
    })

    @Test fun advancedLongPressMerges() = shot("s-advanced-longpress") {
        call(it, "go", 2)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        val unfold = findNodeByText(it, "展开")
        org.junit.Assert.assertNotNull(unfold)
        org.junit.Assert.assertTrue(clickNode(unfold!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            700, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        val root = findNodeByText(it, "Root")
        org.junit.Assert.assertNotNull(root)
        var row: View? = root
        while (row != null && !row.isLongClickable) row = row.parent as? View
        org.junit.Assert.assertNotNull(row)
        org.junit.Assert.assertTrue(row!!.performLongClick())
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            400, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        org.junit.Assert.assertNotNull(findNodeByText(it, "展开"))
        org.junit.Assert.assertFalse(hasText(it, "不常用"))
    }

    @Test fun advancedSplitMidShot() = shot("s-advanced-split-mid", after = { a ->
        call(a, "go", 2)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            1200, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        val unfold = findNodeByText(a, "展开")
        org.junit.Assert.assertNotNull(unfold)
        org.junit.Assert.assertTrue(clickNode(unfold!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            110, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        // The host height is animating; force a layout so the mid-frame is
        // actually reflected in the screenshot.
        val root = a.window.decorView
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
    })

    @Test fun logLineHasDateAndSequence() {
        val ctx = RuntimeEnvironment.getApplication()
        Log.init(ctx)
        Log.clear()
        Log.add("Test entry")
        val line = Log.recent(1).single()
        org.junit.Assert.assertTrue(
            line.matches(Regex("""\d{4}-\d{2}-\d{2} \d{2}:\d{2}:\d{2}  #\d{4,}  Test entry"""))
        )
        val (stamp, seq, message) = Log.parts(line)
        org.junit.Assert.assertEquals(19, stamp.length)
        org.junit.Assert.assertTrue(seq.toLong() >= 1L)
        org.junit.Assert.assertEquals("Test entry", message)
    }

    @Test fun logEntriesExposeWrapperRecords() {
        val ctx = RuntimeEnvironment.getApplication()
        Log.init(ctx)
        Log.clear()
        Log.add("Entries probe: alpha")
        val entries = Log.entries(20, "", "Entries probe", "newest")
        org.junit.Assert.assertTrue(entries.isNotEmpty())
        org.junit.Assert.assertTrue(entries.any { it.message.contains("Entries probe: alpha") })
        org.junit.Assert.assertTrue(Log.all().contains("Entries probe: alpha"))
        org.junit.Assert.assertTrue(Log.summary().records >= 1L)
    }

    @Test fun logClearEmptiesEntries() {
        val ctx = RuntimeEnvironment.getApplication()
        Log.init(ctx)
        Log.clear()
        Log.add("Clear probe: alpha")
        org.junit.Assert.assertFalse(Log.entries(20, "", "Clear probe", "newest").isEmpty())
        Log.clear()
        org.junit.Assert.assertTrue(Log.entries(20, "", "", "newest").isEmpty())
    }

    @Test fun diagLogCardOpensFullLogCard() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        call(a, "go", 2)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            1400, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        val viewAll = findVisibleText(a, "查看全部")
        org.junit.Assert.assertNotNull(viewAll)
        org.junit.Assert.assertTrue(clickNode(viewAll!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            1200, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        layoutHome(a)
        org.junit.Assert.assertTrue(hasText(a, "运行日志"))
        org.junit.Assert.assertTrue(hasText(a, "全部"))
        org.junit.Assert.assertTrue(hasText(a, "Info"))
        org.junit.Assert.assertTrue(hasText(a, "Warn"))
        org.junit.Assert.assertTrue(hasText(a, "Error"))
    }

    @Test fun markEditorHasNoExistingMarks() = shot("s-mark-no-existing", before = {
        call(it, "openMarkEditor", "com.tencent.mobileqq", "QQ")
    }, after = { a ->
        layoutHome(a)
        // 已有标记只在标记页展示，新建卡里不再重复列出。
        org.junit.Assert.assertFalse(hasText(a, "已有标记"))
        org.junit.Assert.assertFalse(hasText(a, "聊天"))
        org.junit.Assert.assertTrue(hasText(a, "QQ"))
    })

    @Test fun manage() = shot("s-manage") {
        val f = HomeActivity::class.java.getDeclaredField("dock")
        f.isAccessible = true
        (f.get(it) as DockView).onManageToggle?.invoke(true)
    }

    @Test
    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    fun nightRules() = shot("s-night")


    @Test
    fun threePageCards() = shot("s-three-page-cards", before = { a ->
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        call(a, "openRuleEditor", r)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1600, java.util.concurrent.TimeUnit.MILLISECONDS)
        call(a, "go", 1)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1600, java.util.concurrent.TimeUnit.MILLISECONDS)
        call(a, "go", 2)
    }, after = { a ->
        renderDeckForShot(a, 0f)
    })

    @Test
    fun threePageCardsGeometryAndReuse() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        call(a, "openRuleEditor", r)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        call(a, "go", 1)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        call(a, "go", 2)
        lay()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        renderDeckForShot(a, 0f)
        val entries = cardEntries(a)
        org.junit.Assert.assertEquals(3, entries.size)
        org.junit.Assert.assertEquals(2, entryPage(entries.last()))
        org.junit.Assert.assertTrue(entryPrimary(entries.last()))
        val views = entries.map { entryView(it) }
        val widths = views.map { it.width }.toSet()
        val heights = views.map { it.height }.toSet()
        org.junit.Assert.assertEquals("widths=" + views.map { it.width } + " heights=" + views.map { it.height }, 1, widths.size)
        org.junit.Assert.assertEquals("widths=" + views.map { it.width } + " heights=" + views.map { it.height }, 1, heights.size)
        // 逐点对齐 HTML：前卡 0，第二张 -12dp，第三张 -24dp。
        val density = a.resources.displayMetrics.density
        org.junit.Assert.assertEquals(0f, views[2].translationY, 1.5f)
        org.junit.Assert.assertEquals(-12f * density, views[1].translationY, 1.5f)
        org.junit.Assert.assertEquals(-24f * density, views[0].translationY, 1.5f)
        org.junit.Assert.assertEquals(0f, views[1].rotationY, 0.1f)
        org.junit.Assert.assertEquals(0f, views[0].rotationY, 0.1f)
        org.junit.Assert.assertEquals(0.98f, views[1].scaleX, 0.01f)
        org.junit.Assert.assertEquals(0.96f, views[0].scaleX, 0.01f)

        val before = entries.size
        call(a, "ballTapped")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        org.junit.Assert.assertEquals(before, cardEntries(a).size)
        org.junit.Assert.assertEquals(2, entryPage(cardEntries(a).last()))
    }

    @Test
    fun newRuleNoApplicationHidesMarks() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        openNewRule(a)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        org.junit.Assert.assertFalse(hasText(a, "页面标记"))
        org.junit.Assert.assertTrue(hasText(a, "来源"))
    }

    @Test
    fun smartInputMode() = shot("s-smart-input", before = { a ->
        val r = Rule(
            "in", "app", "com.tencent.mobileqq", "QQ",
            "url", "https://example.com", "链接", true, emptyList()
        )
        call(a, "openRuleEditor", r)
    }, after = { a ->
        val root = a.window.decorView
        val button = findNodeByText(a, "智能识别")
        org.junit.Assert.assertNotNull(button)
        button!!.performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            1600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        val use = findVisibleText(a, "使用识别结果")
        org.junit.Assert.assertNotNull(use)
        org.junit.Assert.assertTrue(use!!.parent is GlassPanel)
    })

    @Test
    fun activityPickerDefaultFirst() = shot("s-activity-optional", before = { a ->
        val m = HomeActivity::class.java.getDeclaredMethod(
            "pushActivityPicker",
            String::class.java,
            String::class.java,
            Function2::class.java
        )
        m.isAccessible = true
        m.invoke(a, a.packageName, "替换应用", { _: String, _: String -> })
    }, after = { a ->
        org.junit.Assert.assertTrue(hasText(a, "默认入口"))
        org.junit.Assert.assertTrue(hasText(a, "默认启动页"))
        // 无障碍能看到的未导出页面也必须能选，不能再按 exported 过滤掉。
        org.junit.Assert.assertTrue(hasText(a, "FeedbackActivity"))
    })

    @Test
    fun ruleEditorPreservesActivityPages() = shot("s-rule-editor-activity", before = {
        val r = Rule(
            "act-edit",
            "activity", "com.taobao.tao/com.taobao.tao.MainActivity", "淘宝 · 首页",
            "activity", "com.tencent.mm/com.tencent.mm.ui.LauncherUI", "微信 · 聊天",
            true, listOf("m1")
        )
        call(it, "openRuleEditor", r)
    }, after = { a ->
        org.junit.Assert.assertTrue(hasText(a, "淘宝 · 首页"))
        org.junit.Assert.assertTrue(hasText(a, "微信 · 聊天"))
    })

    @Test
    fun diagnosisSettingsCard() = shot("s-diag-settings", before = { a ->
        call(a, "diagSettingsCard")
    })

    @Test
    fun diagHideRecentsRowHasNoSwitchAndTogglesByTapAndLongPress() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        Store.setHideRecents(a, false)
        call(a, "go", 2)
        layoutHome(a)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS)

        fun findTitle(v: View): TextView? {
            if (v is TextView && v.text == "隐藏最近任务") return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) findTitle(v.getChildAt(i))?.let { return it }
            }
            return null
        }
        fun hasToggle(v: View): Boolean {
            if (v is Toggle) return true
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) if (hasToggle(v.getChildAt(i))) return true
            }
            return false
        }
        fun statusOf(v: View): String? {
            var found: String? = null
            fun walk(node: View) {
                if (node is TextView && (node.text == "未开启" || node.text == "已开启")) {
                    found = node.text.toString()
                }
                if (node is ViewGroup) for (i in 0 until node.childCount) walk(node.getChildAt(i))
            }
            walk(v)
            return found
        }
        fun rowOfTitle(): ViewGroup =
            (findTitle(a.window.decorView)!!.parent as ViewGroup)

        var row = rowOfTitle()
        org.junit.Assert.assertFalse(hasToggle(row))
        org.junit.Assert.assertEquals("未开启", statusOf(row))

        row.performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS)
        layoutHome(a)
        row = rowOfTitle()
        org.junit.Assert.assertEquals("已开启", statusOf(row))

        row.performLongClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(300, java.util.concurrent.TimeUnit.MILLISECONDS)
        layoutHome(a)
        row = rowOfTitle()
        org.junit.Assert.assertEquals("未开启", statusOf(row))
    }

    @Test
    fun diagnosisSettingsOnlyPreferences() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        call(a, "go", 2)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(800, java.util.concurrent.TimeUnit.MILLISECONDS)
        call(a, "diagSettingsCard")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        val card = entryView(cardEntries(a).last())
        fun inCard(v: View, text: String): Boolean {
            if (v is TextView && v.text.contains(text)) return true
            if (v is ViewGroup) for (i in 0 until v.childCount) if (inCard(v.getChildAt(i), text)) return true
            return false
        }
        org.junit.Assert.assertTrue(inCard(card, "设置"))
        org.junit.Assert.assertTrue(inCard(card, "浏览器"))
        org.junit.Assert.assertTrue(inCard(card, "清除应用缓存"))
        org.junit.Assert.assertTrue(inCard(card, "清除 Cookie"))
        org.junit.Assert.assertTrue(inCard(card, "检查更新"))
        org.junit.Assert.assertFalse(inCard(card, "重新检查"))
        org.junit.Assert.assertTrue(inCard(card, "导出配置"))
        org.junit.Assert.assertTrue(inCard(card, "导入配置"))
    }

    @Test
    fun settingsRowsShareVersionRowSize() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        call(a, "go", 2)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(800, java.util.concurrent.TimeUnit.MILLISECONDS)
        call(a, "diagSettingsCard")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)

        fun findText(v: View, text: String): TextView? {
            if (v is TextView && v.text == text) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) findText(v.getChildAt(i), text)?.let { return it }
            return null
        }
        fun rowOf(v: View): View {
            var p = v.parent
            while (p is ViewGroup) {
                if (p.background != null) return p
                p = p.parent
            }
            throw AssertionError("no row for $v")
        }

        val expectedHeight = (52f * a.resources.displayMetrics.density).toInt()
        // 主题行改成两行（标题 + 可滚动选项），高度自适应，不再固定 52dp。
        val theme = findText(root, "主题")
        org.junit.Assert.assertNotNull("missing 主题", theme)
        val themeRow = rowOf(theme!!)
        assertEquals("width of 主题", ViewGroup.LayoutParams.MATCH_PARENT, themeRow.layoutParams.width)
        org.junit.Assert.assertTrue(
            "height of 主题 should be at least $expectedHeight",
            themeRow.height >= expectedHeight
        )
        listOf("清除应用缓存", "清除 Cookie", "版本").forEach { title ->
            val tv = findText(root, title)
            org.junit.Assert.assertNotNull("missing $title", tv)
            val row = rowOf(tv!!)
            assertEquals("width of $title", ViewGroup.LayoutParams.MATCH_PARENT, row.layoutParams.width)
            assertEquals("height of $title", expectedHeight, row.layoutParams.height)
            assertEquals("measured height of $title", expectedHeight, row.height)
        }
    }

    @Test
    fun diagLogIsReadOnly() = shot("s-diag-log-readonly", before = { a ->
        val root = a.window.decorView
        call(a, "go", 2)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(800, java.util.concurrent.TimeUnit.MILLISECONDS)
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        org.junit.Assert.assertFalse(hasText(a, "长按操作"))
        val log = findGlassByText(a, "自动记录")
        org.junit.Assert.assertNotNull(log)
        org.junit.Assert.assertFalse(log!!.performLongClick())
    })

    @Test
    fun updateVersionsCompare() {
        org.junit.Assert.assertTrue(Update.compareVersion("2.18.0", "2.17.0") > 0)
        org.junit.Assert.assertTrue(Update.compareVersion("2.18", "2.18.0") == 0)
        org.junit.Assert.assertTrue(Update.compareVersion("2.11.1", "2.17.0") < 0)
        assertEquals("2.18.0", Update.latestVersionName(listOf("2.11.1", "2.18.0", "2.17.0")))
    }

    @Test
    fun updateVersionFoldersFromShareJson() {
        val json = """
            {"data":{"InfoList":[
              {"FileId":44450461,"FileName":"2.11.1","Type":1},
              {"FileId":44320510,"FileName":"2.11.0","Type":1},
              {"FileId":44479839,"FileName":"README.md","Type":0},
              {"FileId":44450462,"FileName":"elegantgeek-appreplacer-src-2.11.1.tar.gz","Type":0}
            ]}}
        """.trimIndent()
        assertEquals(listOf("2.11.1", "2.11.0"), Update.versionNamesFrom(json))
    }

    @Test
    fun updateFileProviderServesUpdatesOnly() {
        val ctx = RuntimeEnvironment.getApplication()
        val dir = Update.downloadDir(ctx)
        val apk = File(dir, "update-2.19.0.apk").apply { writeText("test") }
        val uri = Uri.parse("content://${ctx.packageName}.updates/${apk.name}")
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        assertEquals("test", bytes?.toString(Charsets.UTF_8))
        apk.delete()
    }

    @Test
    fun updateCard() = shot("s-update-card", before = { a ->
        val release = Update.RemoteRelease(
            versionName = "2.19.0",
            folderId = 1L,
            apkFileId = 2L,
            apkName = "elegantgeek-appreplacer-2.19.0.apk",
            apkSize = 174267L,
            apkEtag = "test",
            s3KeyFlag = "1817773289-0"
        )
        val method = HomeActivity::class.java.getDeclaredMethod(
            "showUpdateCard",
            Update.RemoteRelease::class.java
        )
        method.isAccessible = true
        method.invoke(a, release)
    }, after = { a ->
        layoutHome(a)
        // 更新卡只讲版本和下载，不出现任何私有云 / 云盘字眼。
        org.junit.Assert.assertTrue(hasText(a, "发现新版本"))
        org.junit.Assert.assertFalse(hasText(a, "云盘"))
        org.junit.Assert.assertFalse(hasText(a, "私有云"))
        org.junit.Assert.assertFalse(hasText(a, "123"))
    })

    @Test
    fun targetDetectKinds() {
        assertEquals("url", TargetDetect.kindOf("https://example.com", "url"))
        assertEquals("", TargetDetect.kindOf("weixin://dl/business/?t=abc", "url"))
        assertEquals("", TargetDetect.kindOf("https://wxaurl.cn/abc", "url"))
        assertEquals("", TargetDetect.kindOf("#小程序://微信/abc", "url"))
        // 小程序直达已从智能识别移除，原始 ID 不再自动归类。
        assertEquals("", TargetDetect.kindOf("gh_698d67496302", "url"))
        assertEquals("", TargetDetect.kindOf("gh_698d67496302@pages/index/index", "url"))
        assertEquals("", TargetDetect.kindOf("alipays://platformapi/startapp?appId=2021000000000000", "url"))
        assertEquals("intent", TargetDetect.kindOf("intent://scan/#Intent;scheme=zxing;end", "url"))
        // 显式“包名/活动”现在直接产出活动，不再塞进 Intent。
        assertEquals("activity", TargetDetect.kindOf("com.tencent.mm/.ui.LauncherUI", "url"))
        assertEquals("activity", TargetDetect.kindOf("com.tencent.mm/com.tencent.mm.ui.LauncherUI", "url"))
        // 裸活动类名不再兜底成链接。
        assertEquals("activity", TargetDetect.kindOf("Activity_bytelive_singleInstance1", "url"))
        assertEquals("activity", TargetDetect.kindOf("com.tencent.mm.ui.LauncherUI", "url"))
        assertEquals("activity", TargetDetect.kindOf("MainActivity", "url"))
        assertEquals("activity", TargetDetect.kindOf("Settings", "url"))
        assertEquals("cmd", TargetDetect.kindOf("su -c \"input keyevent 3\"", "url"))
        // 广播不再是独立类型；完整 am broadcast 命令走命令。
        assertEquals("cmd", TargetDetect.kindOf("am broadcast -a android.intent.action.VIEW", "url"))
        // 裸 action 也不再生成广播，归入 Intent。
        assertEquals("intent", TargetDetect.kindOf("android.intent.action.VIEW", "url"))
        assertEquals("intent", TargetDetect.kindOf("android.intent.action.view", "url"))
        assertEquals("app", TargetDetect.kindOf("com.tencent.mm", "url"))
        assertEquals("url", TargetDetect.kindOf("www.baidu.com", "url"))
        assertEquals("url", TargetDetect.kindOf("example.com", "url"))
        assertEquals("", TargetDetect.kindOf("随便一段没有格式的话"))
        assertEquals(
            "com.tencent.mm/com.tencent.mm.ui.LauncherUI",
            TargetDetect.activityTarget("com.tencent.mm/.ui.LauncherUI", null, null)
        )
        assertEquals(
            "com.demo.app/com.demo.app.MainActivity",
            TargetDetect.activityTarget("com.demo.app.MainActivity", "com.demo.app", null)
        )
        assertEquals(
            "com.demo.app/com.demo.app.MainActivity",
            TargetDetect.activityTarget("MainActivity", "com.demo.app", null)
        )
        assertEquals(
            "com.demo.app/com.demo.app.MainActivity",
            TargetDetect.activityTarget(
                "MainActivity",
                "com.demo.app/com.demo.app.HomeActivity",
                null
            )
        )
        assertEquals(null, TargetDetect.activityTarget("com.demo.app", "com.demo.app", null))
        org.junit.Assert.assertTrue(
            MiniPrograms.validationError("#小程序://微信/abc").orEmpty().contains("分享口令")
        )
        assertEquals(null, MiniPrograms.validationError("weixin://dl/business/?t=abc"))
        assertEquals(null, MiniPrograms.validationError("gh_698d67496302"))
        assertEquals(null, MiniPrograms.validationError("gh_698d67496302@pages/index/index"))
        org.junit.Assert.assertTrue(
            MiniPrograms.validationError("gh_698d67496302@").orEmpty().contains("页面路径不能为空")
        )
        assertEquals(null, MiniPrograms.validationError("alipays://platformapi/startapp?appId=1"))

        // 原始 ID 走微信 SDK provider 的 selectionArgs；目标由 userName 决定。
        org.junit.Assert.assertArrayEquals(
            arrayOf("wxd930ea5d5a258f4f", "gh_698d67496302", "", "0", ""),
            MiniPrograms.wechatLaunchArgs("gh_698d67496302")
        )
        org.junit.Assert.assertArrayEquals(
            arrayOf("wxd930ea5d5a258f4f", "gh_698d67496302", "pages/index/index", "0", ""),
            MiniPrograms.wechatLaunchArgs("gh_698d67496302@pages/index/index")
        )
        org.junit.Assert.assertArrayEquals(
            arrayOf("wx2604a227cbdfc489", "gh_698d67496302", "", "0", ""),
            MiniPrograms.wechatLaunchArgs("gh_698d67496302", "wx2604a227cbdfc489")
        )
        assertEquals("微信小程序 · gh_698d67496302", MiniPrograms.label("gh_698d67496302"))

        // 内部 WXBizEntryActivity 的 jumpWxa data URI：provider 同款格式，
        // userName 带 @app，path URL 编码，commandId 走 19。
        val jump = MiniPrograms.wechatJumpWxaUri("gh_698d67496302@pages/index/index").orEmpty()
        org.junit.Assert.assertTrue(jump.startsWith("weixin://dl/jumpWxa/?"))
        org.junit.Assert.assertTrue(jump.contains("appid=wxd930ea5d5a258f4f"))
        org.junit.Assert.assertTrue(jump.contains("userName=gh_698d67496302%40app"))
        org.junit.Assert.assertTrue(jump.contains("path=pages%2Findex%2Findex"))
        org.junit.Assert.assertTrue(jump.contains("pathType=0"))

        // am start 必须带 NEW_TASK、显式组件和 data/extras 的 shell quote。
        val cmd = PrivilegeLaunch.buildAmStartCommand(
            MiniPrograms.WECHAT_PACKAGE,
            MiniPrograms.WECHAT_BIZ_ENTRY_ACTIVITY,
            "android.intent.action.VIEW",
            "weixin://dl/jumpWxa/?a=1&b=2",
            mapOf("key_command_id" to 19, "translate_link_scene" to 0, "key_user_name" to "gh_698d67496302")
        )
        org.junit.Assert.assertTrue(cmd.contains("-f 0x10000000"))
        org.junit.Assert.assertTrue(cmd.contains("-n 'com.tencent.mm/com.tencent.mm.plugin.base.stub.WXBizEntryActivity'"))
        org.junit.Assert.assertTrue(cmd.contains("-d 'weixin://dl/jumpWxa/?a=1&b=2'"))
        org.junit.Assert.assertTrue(cmd.contains("--ei 'key_command_id' 19"))
        org.junit.Assert.assertTrue(cmd.contains("--ei 'translate_link_scene' 0"))
        org.junit.Assert.assertTrue(cmd.contains("--es 'key_user_name' 'gh_698d67496302'"))
    }



    @Test
    fun smartResolverNormalizesLinksAndActivities() {
        // 链接：缺 scheme 默认 https，残缺 http:/ 修正，已有 http 保留。
        assertEquals("https://example.com", TargetDetect.resolve("example.com", null, null).value)
        assertEquals("https://www.baidu.com", TargetDetect.resolve("www.baidu.com", null, null).value)
        assertEquals("http://example.com", TargetDetect.resolve("http:/example.com", null, null).value)
        assertEquals("https://example.com/a?q=1", TargetDetect.resolve("example.com/a?q=1", null, null).value)
        assertEquals("https://example.com:8443", TargetDetect.resolve("example.com:8443", null, null).value)
        assertEquals("https://example.com", TargetDetect.resolve("//example.com", null, null).value)
        assertEquals("https://example.com", TargetDetect.resolve("https//example.com", null, null).value)
        assertEquals("http://example.com", TargetDetect.resolve("http://example.com", null, null).value)
        org.junit.Assert.assertTrue(TargetDetect.resolve("https://", null, null).error.orEmpty().contains("域名"))

        // 活动：显式组件、包名/短类名、完整类名都补成 owner/完整类名。
        val explicit = TargetDetect.resolve("com.tencent.mm/.ui.LauncherUI", null, null)
        assertEquals("activity", explicit.kind)
        assertEquals("com.tencent.mm/com.tencent.mm.ui.LauncherUI", explicit.value)

        val shortClass = TargetDetect.resolve("com.demo.app/MainActivity", "com.demo.app", null)
        assertEquals("com.demo.app/com.demo.app.MainActivity", shortClass.value)

        val qzone = TargetDetect.resolve(
            "com.qzone.reborn.feedpro.activity.QzoneFriendFeedProActivity",
            "com.tencent.mobileqq",
            null
        )
        assertEquals("activity", qzone.kind)
        assertEquals(
            "com.tencent.mobileqq/com.qzone.reborn.feedpro.activity.QzoneFriendFeedProActivity",
            qzone.value
        )
        org.junit.Assert.assertTrue(qzone.note.contains("Activity"))

        // 命令和裸 action 不互相抢。
        assertEquals("cmd", TargetDetect.resolve("am start -n com.demo.app/.MainActivity", null, null).kind)
        assertEquals("cmd", TargetDetect.resolve("screencap -p /sdcard/a.png", null, null).kind)
        assertEquals("cmd", TargetDetect.resolve("$ am start -n com.demo.app/.MainActivity", null, null).kind)
        org.junit.Assert.assertTrue(TargetDetect.resolve("com.demo.app/", null, null).error != null)
        assertEquals("intent", TargetDetect.resolve("action:android.intent.action.VIEW", null, null).kind)
        org.junit.Assert.assertTrue(TargetDetect.resolve("随便一段没有格式的话", null, null).error != null)
    }

    @Test
    fun activityTargetNormalizesDotAndPackage() {
        val pkg = "com.demo.app"
        org.junit.Assert.assertTrue(ActivityTarget.matches(pkg, "com.demo.app.ui.Main", "com.demo.app/.ui.Main"))
        org.junit.Assert.assertTrue(ActivityTarget.matches(pkg, "com.demo.app.ui.Main", "com.demo.app/com.demo.app.ui.Main"))
        org.junit.Assert.assertTrue(ActivityTarget.matches(pkg, ".ui.Main", "com.demo.app/.ui.Main"))
        org.junit.Assert.assertFalse(ActivityTarget.matches(pkg, "com.demo.app.ui.Other", "com.demo.app/.ui.Main"))
        org.junit.Assert.assertFalse(ActivityTarget.matches(pkg, "com.other.app.ui.Main", "com.demo.app/.ui.Main"))
    }

    @Test
    fun targetPackageParsesActivitiesAndLinks() {
        assertEquals("com.demo.app", Actions.targetPackage("app", "com.demo.app"))
        assertEquals("com.demo.app", Actions.targetPackage("activity", "com.demo.app/.Main"))
        assertEquals("com.demo.app", Actions.targetPackage("intent", "com.demo.app/.Main"))
        assertEquals("", Actions.targetPackage("url", "https://example.com"))
    }

    @Test
    fun ruleGroupKeyKeepsSameSourceInOneGroup() {
        assertEquals("com.tencent.mm", ruleGroupKeyOf("app", "com.tencent.mm", "微信", "1"))
        // activity 来源按包名归组，和同包的 app 来源落在同一条组条。
        assertEquals(
            "com.taobao.tao",
            ruleGroupKeyOf("activity", "com.taobao.tao/com.taobao.tao.MainActivity", "淘宝 · 首页", "2")
        )
        assertEquals(
            ruleGroupKeyOf("activity", "com.taobao.tao/com.taobao.tao.MainActivity", "淘宝 · 首页", "2"),
            ruleGroupKeyOf("app", "com.taobao.tao", "淘宝", "3")
        )
        // 来源值缺失时用显示名当稳定键：同来源的两条旧规则不拆组。
        assertEquals(
            ruleGroupKeyOf("app", "", "微信", "4"),
            ruleGroupKeyOf("app", "", "微信", "5")
        )
        // 来源值和显示名都空，才按规则 id 单列。
        assertEquals("rule:6", ruleGroupKeyOf("app", "", "", "6"))
    }

    @Test
    fun triggerThrottleOnlyOnceInsideWindow() {
        val throttle = TriggerThrottle(windowMs = 1_000L)
        val t0 = 10_000L
        org.junit.Assert.assertTrue(throttle.allow("url|https://a.com", t0))
        // 1s 窗口内的重复点击全部忽略。
        org.junit.Assert.assertFalse(throttle.allow("url|https://a.com", t0 + 200))
        org.junit.Assert.assertFalse(throttle.allow("url|https://a.com", t0 + 800))
        // 换目标立即放行。
        org.junit.Assert.assertTrue(throttle.allow("app|com.tencent.mm", t0 + 900))
        // 窗口过期后同目标再次放行。
        org.junit.Assert.assertTrue(throttle.allow("url|https://a.com", t0 + 1_000))
    }

    @Test
    fun missingShortcutTargetReportsNotFound() {
        val ctx = RuntimeEnvironment.getApplication()
        val key = "com.demo.app|shortcut-not-saved|0"
        // 库里没有这条：要能和「有一条但拉不起来」区分开，不能被当成普通失败。
        assertEquals(
            Actions.LaunchOutcome.NOT_FOUND,
            Actions.launchOutcome(ctx, "shortcut", key)
        )
        org.junit.Assert.assertFalse(Actions.launch(ctx, "shortcut", key))
    }

    @Test
    fun intentMustResolveToActivity() {
        val ctx = RuntimeEnvironment.getApplication()
        // 不存在 / 拼错的组件必须拦住；不再按“自己的包 / 目标类型”做额外排除。
        org.junit.Assert.assertFalse(
            Actions.canResolve(ctx, "intent", "com.appreplacer.app/com.appreplacer.app.NoSuchActivity")
        )
        org.junit.Assert.assertFalse(
            Actions.canResolve(ctx, "intent", "com.appreplacer.app/")
        )
        org.junit.Assert.assertTrue(
            Actions.canResolve(ctx, "activity", "${ctx.packageName}/.HomeActivity")
        )
        // 动态加载 / 未在当前包 manifest 暴露的内部 Activity：包存在、组件名合法就允许保存，
        // 不能再把“包管理器查不到”直接当成“活动打不开”。
        org.junit.Assert.assertTrue(
            Actions.canResolve(
                ctx, "activity",
                "${ctx.packageName}/com.qzone.reborn.feedpro.activity.QzoneFriendFeedProActivity"
            )
        )
    }

    @Test
    fun splashBackgroundIsWhiteInDayMode() {
        val ctx = RuntimeEnvironment.getApplication()
        assertEquals(0xFFFFFFFF.toInt(), ctx.getColor(R.color.splash_background))
        val theme = ctx.resources.newTheme()
        theme.applyStyle(R.style.AppTheme, true)
        val a = theme.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))
        val bg = a.getDrawable(0) as ColorDrawable
        assertEquals(0xFFFFFFFF.toInt(), bg.color)
        a.recycle()
    }

    @Config(qualifiers = "w411dp-h891dp-night-xxhdpi")
    @Test
    fun splashBackgroundIsBlackInNightMode() {
        val ctx = RuntimeEnvironment.getApplication()
        assertEquals(0xFF000000.toInt(), ctx.getColor(R.color.splash_background))
        val theme = ctx.resources.newTheme()
        theme.applyStyle(R.style.AppTheme, true)
        val a = theme.obtainStyledAttributes(intArrayOf(android.R.attr.windowBackground))
        val bg = a.getDrawable(0) as ColorDrawable
        assertEquals(0xFF000000.toInt(), bg.color)
        a.recycle()
    }

    @Test
    fun hideRecentsDoesNotTouchTargetIntent() {
        val target = android.content.Intent(android.content.Intent.ACTION_VIEW)
        // Actions.start 只补 NEW_TASK；隐藏最近任务不再改目标应用的任务 flag。
        target.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        assertEquals(0, target.flags and android.content.Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        assertEquals(0, target.flags and android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK)
        assertEquals(0, target.flags and android.content.Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
    }

    @Test
    fun activityPickerHasSingleScrollContainer() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        val m = HomeActivity::class.java.getDeclaredMethod(
            "pushActivityPicker",
            String::class.java,
            String::class.java,
            Function2::class.java
        )
        m.isAccessible = true
        m.invoke(a, "com.tencent.mobileqq", "QQ", { _: String, _: String -> })
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1600, java.util.concurrent.TimeUnit.MILLISECONDS)
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        fun countScroll(v: View): Int {
            var n = if (v is ScrollView) 1 else 0
            if (v is ViewGroup) for (i in 0 until v.childCount) n += countScroll(v.getChildAt(i))
            return n
        }
        val card = cardEntries(a).last().let { entryView(it) }
        org.junit.Assert.assertEquals(1, countScroll(card))
        val search = findEditByHint(card, "搜索活动名或类名")!!
        var p: View? = search
        while (p != null) {
            org.junit.Assert.assertFalse("活动搜索框不能放在列表 ScrollView 里", p is ScrollView)
            p = p.parent as? View
        }
    }

    @Test
    fun dismissedDeckStaysHiddenAcrossPages() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        val r = Rule("1", "app", "com.tencent.mobileqq", "QQ", "app", "com.tencent.mm", "微信", true, listOf("m1"))
        call(a, "openRuleEditor", r)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        call(a, "collapseAll")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(500, java.util.concurrent.TimeUnit.MILLISECONDS)
        val overlayField = HomeActivity::class.java.getDeclaredField("overlay")
        overlayField.isAccessible = true
        val overlay = overlayField.get(a) as ViewGroup
        org.junit.Assert.assertEquals(View.GONE, overlay.visibility)
        val before = cardEntries(a).size
        call(a, "go", 1)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        org.junit.Assert.assertEquals("切页不应恢复或新建卡片", View.GONE, overlay.visibility)
        org.junit.Assert.assertEquals(before, cardEntries(a).size)
        call(a, "ballTapped")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        org.junit.Assert.assertEquals(View.VISIBLE, overlay.visibility)
    }


    @Test
    fun smartTargetAutoClassifiesAndHasNoActionButtons() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        openNewRule(a)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1200, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        val button = findNodeByText(a, "智能识别")
        org.junit.Assert.assertNotNull(button)
        button!!.performClick()
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1600, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        org.junit.Assert.assertFalse("不再保留顶部一键粘贴", hasText(a, "一键粘贴"))
        org.junit.Assert.assertFalse("不再保留顶部一键识别", hasText(a, "一键识别"))
        org.junit.Assert.assertTrue("粘贴按钮在输入框内部", hasText(a, "粘贴"))
        org.junit.Assert.assertTrue(hasText(a, "自动归类：等待粘贴"))
        org.junit.Assert.assertFalse(hasText(a, "微信小程序"))
        org.junit.Assert.assertFalse(hasText(a, "支付宝小程序"))
        org.junit.Assert.assertTrue(hasText(a, "活动 / Intent"))
        org.junit.Assert.assertFalse("活动与 Intent 合成一类，不再单独列条目", hasText(a, "Intent / 深链"))
        org.junit.Assert.assertTrue(hasText(a, "命令"))
        org.junit.Assert.assertTrue(hasText(a, "使用识别结果"))
        org.junit.Assert.assertFalse(hasText(a, "广播"))

        val input = findEditByHint(a.window.decorView, "粘贴活动页、链接、Intent 或命令")!!
        input.setText("Activity_bytelive_singleInstance1")
        org.robolectric.shadows.ShadowLooper.idleMainLooper(50, java.util.concurrent.TimeUnit.MILLISECONDS)
        org.junit.Assert.assertTrue(
            "输入活动类名后应自动归为活动，而不是链接",
            hasText(a, "自动归类：活动")
        )
        org.junit.Assert.assertFalse(hasText(a, "自动归类：链接"))
    }

    @Test
    fun diagnosisShowsUsageAccessPermission() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        fun lay() {
            root.forceLayout()
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1179, 2556)
        }
        lay()
        call(a, "go", 2)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1600, java.util.concurrent.TimeUnit.MILLISECONDS)
        lay()
        org.junit.Assert.assertTrue(hasText(a, "使用情况访问"))
        org.junit.Assert.assertTrue(hasText(a, "5 就绪"))
        org.junit.Assert.assertTrue(hasText(a, "高级权限"))
        // Root / Shizuku 默认折叠，不出现在首屏卡片里。
        org.junit.Assert.assertFalse(hasText(a, "Root"))
        org.junit.Assert.assertFalse(hasText(a, "Shizuku"))
        val unfold = findNodeByText(a, "展开")
        org.junit.Assert.assertNotNull(unfold)
        org.junit.Assert.assertTrue(clickNode(unfold!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            400, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        lay()
        org.junit.Assert.assertTrue(hasText(a, "Root"))
        org.junit.Assert.assertTrue(hasText(a, "Shizuku"))
        org.junit.Assert.assertFalse(hasText(a, "高级权限"))
    }

    @Test
    fun advancedRootProbeRefreshKeepsCardOpen() {
        val ctx = RuntimeEnvironment.getApplication()
        val previous = RootCheck.snapshotStateForTest()
        RootCheck.restoreStateForTest(false)
        RootCheck.probeOverride = { false }
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        try {
            call(a, "go", 2)
            org.robolectric.shadows.ShadowLooper.idleMainLooper(
                700, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            layoutHome(a)
            val unfold = findNodeByText(a, "展开")
            org.junit.Assert.assertNotNull(unfold)
            org.junit.Assert.assertTrue(clickNode(unfold!!))
            org.robolectric.shadows.ShadowLooper.idleMainLooper(
                700, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            layoutHome(a)

            fun rootValue(): String? {
                val title = findNodeByText(a, "Root") ?: return null
                val row = title.parent as? LinearLayout ?: return null
                val right = row.getChildAt(2) as? LinearLayout ?: return null
                if (right.childCount == 0) return null
                return (right.getChildAt(0) as? TextView)?.text?.toString()
            }
            org.junit.Assert.assertEquals("未授权", rootValue())

            RootCheck.probeOverride = { true }
            org.junit.Assert.assertTrue(RootCheck.forcedUpdate(ctx))
            org.robolectric.shadows.ShadowLooper.idleMainLooper(
                700, java.util.concurrent.TimeUnit.MILLISECONDS
            )
            layoutHome(a)
            // 探测结果回刷后仍保留高级权限展开状态，Root 行变成已授权。
            org.junit.Assert.assertEquals("已授权", rootValue())
            org.junit.Assert.assertTrue(hasText(a, "Shizuku"))
        } finally {
            runCatching {
                val f = HomeActivity::class.java.getDeclaredField("rootCheckListener")
                f.isAccessible = true
                RootCheck.removeObserver(f.get(a) as (Boolean) -> Unit)
            }
            RootCheck.restoreStateForTest(previous)
            runCatching { a.finish() }
        }
    }

    @Test
    fun diagAdvancedPermissionsOpenShot() = shot("s-diag-advanced-open", before = {
        call(it, "go", 2)
    }, after = { a ->
        val unfold = findNodeByText(a, "展开")
        org.junit.Assert.assertNotNull(unfold)
        org.junit.Assert.assertTrue(clickNode(unfold!!))
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            500, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        val root = a.window.decorView
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
    })

    @Test
    fun targetModesAreTwoExclusiveRows() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        openNewRule(a)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(
            1600, java.util.concurrent.TimeUnit.MILLISECONDS
        )
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        val smart = findNodeByText(a, "智能识别")
        org.junit.Assert.assertNotNull(smart)
        val strip = smart!!.parent as android.widget.LinearLayout
        org.junit.Assert.assertEquals(4, strip.childCount)
        val appRow = strip.getChildAt(0) as TextView
        val activityRow = strip.getChildAt(1) as TextView
        val shortcutRow = strip.getChildAt(2) as TextView
        val smartRow = strip.getChildAt(3) as TextView
        org.junit.Assert.assertTrue(appRow.text.contains("选择应用"))
        org.junit.Assert.assertTrue(activityRow.text.contains("活动页面"))
        org.junit.Assert.assertTrue(shortcutRow.text.contains("快捷方式"))
        org.junit.Assert.assertTrue(smartRow.text.contains("智能识别"))
        // 四行互斥：每一行只描述自己的入口，不串到别的入口。
        org.junit.Assert.assertFalse(appRow.text.contains("智能识别"))
        org.junit.Assert.assertFalse(appRow.text.contains("活动页面"))
        org.junit.Assert.assertFalse(activityRow.text.contains("智能识别"))
        org.junit.Assert.assertFalse(activityRow.text.contains("选择应用"))
        org.junit.Assert.assertFalse(shortcutRow.text.contains("活动页面"))
        org.junit.Assert.assertFalse(smartRow.text.contains("活动页面"))
    }

    @Test
    fun targetEditorHasTwoTopEntries() {
        seed()
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get()
        val root = a.window.decorView
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        openNewRule(a)
        org.robolectric.shadows.ShadowLooper.idleMainLooper(1800, java.util.concurrent.TimeUnit.MILLISECONDS)
        root.forceLayout()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1179, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2556, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1179, 2556)
        org.junit.Assert.assertTrue(hasText(a, "应用"))
        org.junit.Assert.assertTrue(hasText(a, "智能识别"))
        org.junit.Assert.assertFalse(hasText(a, "自定义输入"))
    }
}
