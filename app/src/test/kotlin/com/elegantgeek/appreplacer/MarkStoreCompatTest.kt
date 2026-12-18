package com.elegantgeek.appreplacer

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MarkStoreCompatTest {

    private val ctx get() = RuntimeEnvironment.getApplication()

    @Before
    fun clearPrefs() {
        Store.prefs(ctx).edit().clear().commit()
    }

    @After
    fun tearDown() {
        Store.prefs(ctx).edit().clear().commit()
    }

    @Test
    fun oldTextOnlyMarksAreFilteredAsInvalid() {
        Store.prefs(ctx).edit().putString(
            "marks_json",
            """[{"id":"m1","pkg":"com.source","appLabel":"来源","text":"聊天","note":"旧备注","enabled":false}]"""
        ).commit()

        val loaded = Store.marks(ctx)
        assertTrue(loaded.isEmpty())
    }

    @Test
    fun controlMarkStoresSelectorAndReloadsFromSameKey() {
        val selector = NodeSelector(
            packageName = "com.source",
            activity = "com.source/com.source.MainActivity",
            className = "android.widget.Button",
            viewId = "com.source:id/save",
            text = "保存",
            contentDescription = "保存按钮",
            bounds = listOf(10, 20, 310, 140),
            capturedAt = 123456789L
        )
        val mark = Mark(
            id = "m2", pkg = "com.source", appLabel = "来源", text = "保存", selector = selector
        )
        Store.saveMarks(ctx, listOf(mark, Mark("legacy", "com.source", "来源", "旧文字")))

        val raw = Store.prefs(ctx).getString("marks_json", "").orEmpty()
        assertFalse(raw.contains("\"markKind\""))
        assertTrue(raw.contains("\"selector\""))
        assertTrue(raw.contains("\"bounds\":[10,20,310,140]"))

        val reloaded = Store.marks(ctx)
        assertEquals(1, reloaded.size)
        assertEquals(mark, reloaded[0])
    }
}
