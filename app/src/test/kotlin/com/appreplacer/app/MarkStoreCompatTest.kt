package com.appreplacer.app

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
    fun oldMarksJsonStaysOldShapeAndKeepsSameStoreKey() {
        Store.prefs(ctx).edit().putString(
            "marks_json",
            """[{"id":"m1","pkg":"com.source","appLabel":"来源","text":"聊天","note":"旧备注","enabled":false}]"""
        ).commit()

        val loaded = Store.marks(ctx)
        assertEquals(1, loaded.size)
        assertEquals(Mark.KIND_TEXT, loaded[0].markKind)
        assertNull(loaded[0].selector)
        assertEquals("旧备注", loaded[0].note)
        assertFalse(loaded[0].enabled)

        Store.saveMarks(ctx, loaded)
        val raw = Store.prefs(ctx).getString("marks_json", "").orEmpty()
        assertTrue(raw.contains("\"m1\""))
        assertFalse(raw.contains("\"markKind\""))
        assertFalse(raw.contains("\"selector\""))

        val reloaded = Store.marks(ctx)
        assertEquals(loaded, reloaded)
    }

    @Test
    fun nodeMarkStoresSelectorAndReloadsFromSameKey() {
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
            id = "m2", pkg = "com.source", appLabel = "来源", text = "保存",
            markKind = Mark.KIND_BOTH, selector = selector
        )
        Store.saveMarks(ctx, listOf(mark))

        val raw = Store.prefs(ctx).getString("marks_json", "").orEmpty()
        assertTrue(raw.contains("\"markKind\":\"both\""))
        assertTrue(raw.contains("\"selector\""))
        assertTrue(raw.contains("\"bounds\":[10,20,310,140]"))

        val reloaded = Store.marks(ctx)
        assertEquals(1, reloaded.size)
        assertEquals(mark, reloaded[0])
    }
}
