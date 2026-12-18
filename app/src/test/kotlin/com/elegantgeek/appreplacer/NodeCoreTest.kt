package com.elegantgeek.appreplacer

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NodeCoreTest {

    // ---- Mark / NodeSelector JSON ----

    @Test
    fun oldTextMarkJsonLoadsButIsInvalidAndFiltered() {
        val old = JSONObject(
            """{"id":"m1","pkg":"com.source","appLabel":"来源","text":"聊天","note":"旧备注","enabled":false}"""
        )
        val mark = Mark.from(old)
        assertEquals("m1", mark.id)
        assertEquals("com.source", mark.pkg)
        assertEquals("聊天", mark.text)
        assertEquals("旧备注", mark.note)
        assertFalse(mark.enabled)
        assertNull(mark.selector)
        assertFalse(mark.isValid())
    }

    @Test
    fun validControlMarkJsonRoundTripsSelectorAndBounds() {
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
            note = "节点备注", enabled = true, selector = selector
        )

        val out = mark.json()
        assertFalse(out.has("markKind"))
        assertTrue(out.has("selector"))
        assertEquals(4, out.getJSONObject("selector").getJSONArray("bounds").length())

        val parsed = Mark.from(out)
        assertEquals(mark, parsed)
        assertEquals(selector, parsed.selector)
    }

    @Test
    fun nodeMarkJsonRoundTripsAndKeepsEmptyText() {
        val selector = NodeSelector(
            packageName = "com.source",
            activity = "com.source/com.source.MainActivity",
            className = "android.widget.ImageButton",
            viewId = "com.source:id/close",
            bounds = listOf(0, 0, 96, 96),
            capturedAt = 777L
        )
        val mark = Mark(
            id = "m3", pkg = "com.source", appLabel = "来源", text = "",
            selector = selector
        )

        val parsed = Mark.from(mark.json())
        assertEquals("", parsed.text)
        assertTrue(parsed.isValid())
        assertEquals(selector, parsed.selector)
        assertEquals(4, parsed.selector?.bounds?.size)
    }

    @Test
    fun nodeSelectorJsonOmitsEmptyOptionalFieldsButKeepsSchema() {
        val selector = NodeSelector(packageName = "com.source", viewId = "com.source:id/x")
        val json = selector.json()
        assertEquals(1, json.getInt("schema"))
        assertEquals("com.source", json.getString("packageName"))
        assertEquals("com.source:id/x", json.getString("viewId"))
        assertFalse(json.has("text"))
        assertFalse(json.has("bounds"))
        assertFalse(json.has("capturedAt"))
        assertEquals(selector, NodeSelector.from(json))
    }

    // ---- 控件节点匹配 ----

    @Test
    fun legacyTextOnlyMarkIsNotInNodeMarks() {
        val legacy = Mark("t", "com.source", "来源", "聊天")
        assertFalse(legacy.isValid())
        assertTrue(MarkMatch.nodeMarks(listOf(legacy), listOf("t"), "com.source").isEmpty())
    }

    @Test
    fun firstNodeHitReturnsMarkAndMatchedNode() {
        val selector = NodeSelector(packageName = "com.target", viewId = "id/save")
        val mark = Mark("n1", "com.target", "目标", "保存", selector = selector)
        val s = snapshot(node(0, viewId = "id/save", text = "保存", visible = true, clickable = true))
        val hit = MarkMatch.firstNodeHit(listOf(mark), listOf("n1"), s, "com.target")
        assertEquals(mark, hit?.mark)
        assertEquals(0, hit?.match?.index)
        assertEquals(NodeMatcher.Strategy.VIEW_ID, hit?.match?.strategy)
    }

    @Test
    fun nodeMarksReturnsOnlyEnabledNodeCandidatesForSource() {
        val selector = NodeSelector(packageName = "com.source", viewId = "id/a")
        val marks = listOf(
            Mark("a", "com.source", "来源", "A", selector = selector),
            Mark("b", "com.other", "其他", "B", selector = selector),
            Mark("c", "com.source", "来源", "C", enabled = false, selector = selector),
            Mark("d", "com.source", "来源", "D")
        )
        assertEquals(listOf("a"), MarkMatch.nodeMarks(marks, listOf("a", "b", "c", "d"), "com.source").map { it.id })
    }

    @Test
    fun nodeMarksIgnoresEmptyIdsSelectorlessAndOtherPackage() {
        val selector = NodeSelector(packageName = "com.source", viewId = "id/a")
        val marks = listOf(
            Mark("node", "com.source", "来源", "按钮", selector = selector),
            Mark("withText", "com.source", "来源", "文字", selector = selector),
            Mark("noSel", "com.source", "来源", "无选择器")
        )
        assertEquals(
            setOf("node", "withText"),
            MarkMatch.nodeMarks(marks, listOf("node", "withText", "noSel"), "com.source").map { it.id }.toSet()
        )
        assertTrue(MarkMatch.nodeMarks(marks, emptyList(), "com.source").isEmpty())
        assertTrue(MarkMatch.nodeMarks(marks, listOf("node", "withText"), "com.other").isEmpty())
    }

    // ---- NodeMatcher 策略优先级 ----

    private fun node(
        index: Int,
        className: String = "",
        viewId: String = "",
        text: String = "",
        desc: String = "",
        bounds: List<Int> = emptyList(),
        clickable: Boolean = false,
        visible: Boolean = true,
        parent: Int = -1,
        depth: Int = 0
    ) = NodeSnapshot.Node(
        index = index, parent = parent, depth = depth, className = className, viewId = viewId,
        text = text, desc = desc, bounds = bounds, clickable = clickable, visible = visible,
        pkg = "com.target"
    )

    private fun snapshot(vararg nodes: NodeSnapshot.Node) =
        NodeSnapshot(nodes.toList(), NodeSnapshot.Stats(maxDepth = 1))

    @Test
    fun viewIdWinsOverTextAndDescription() {
        val s = snapshot(
            node(0, "android.widget.Button", "id/other", "保存", "保存按钮", listOf(0, 0, 10, 10)),
            node(1, "android.widget.Button", "id/save", "保存", "保存按钮", listOf(0, 0, 10, 10))
        )
        val selector = NodeSelector(
            packageName = "com.target", viewId = "id/save", text = "保存",
            contentDescription = "保存按钮", className = "android.widget.Button",
            bounds = listOf(0, 0, 10, 10)
        )
        val hit = NodeMatcher.match(selector, s)
        assertEquals(1, hit?.index)
        assertEquals(NodeMatcher.Strategy.VIEW_ID, hit?.strategy)
        assertEquals(1.0f, hit?.confidence)
    }

    @Test
    fun exactTextWinsOverContainsAndDescription() {
        val s = snapshot(
            node(0, text = "保存草稿", desc = "保存按钮"),
            node(1, text = "保存", desc = "其他")
        )
        val selector = NodeSelector(packageName = "com.target", text = "保存", contentDescription = "保存按钮")
        val hit = NodeMatcher.match(selector, s)
        assertEquals(1, hit?.index)
        assertEquals(NodeMatcher.Strategy.TEXT_EXACT, hit?.strategy)
    }

    @Test
    fun containsTextWinsOverDescriptionWhenNoExactText() {
        val s = snapshot(
            node(0, text = "保存草稿", desc = "无关"),
            node(1, text = "取消", desc = "保存按钮")
        )
        val selector = NodeSelector(packageName = "com.target", text = "保存草", contentDescription = "保存按钮")
        val hit = NodeMatcher.match(selector, s)
        assertEquals(0, hit?.index)
        assertEquals(NodeMatcher.Strategy.TEXT_CONTAINS, hit?.strategy)
    }

    @Test
    fun descriptionMatchesWhenTextHasNoHit() {
        val s = snapshot(
            node(0, text = "取消", desc = "关闭按钮"),
            node(1, text = "其他", desc = "保存按钮")
        )
        val selector = NodeSelector(packageName = "com.target", text = "保存", contentDescription = "保存按钮")
        val hit = NodeMatcher.match(selector, s)
        assertEquals(1, hit?.index)
        assertEquals(NodeMatcher.Strategy.CONTENT_DESCRIPTION, hit?.strategy)
    }

    @Test
    fun classAndBoundsMatchWithinEightDpTolerance() {
        val exact = NodeSelector(
            packageName = "com.target", className = "android.widget.Button",
            bounds = listOf(0, 0, 100, 50)
        )
        val boundary = snapshot(
            node(0, "android.widget.Button", bounds = listOf(8, 8, 108, 58))
        )
        assertEquals(
            NodeMatcher.Strategy.CLASS_BOUNDS,
            NodeMatcher.match(exact, boundary)?.strategy
        )

        val over = snapshot(
            node(0, "android.widget.Button", bounds = listOf(9, 9, 109, 59))
        )
        assertNull(NodeMatcher.match(exact, over))

        // density 0.5 → 4px 容差，原先 ±8px 的节点不再命中。
        assertNull(NodeMatcher.match(exact, boundary, density = 0.5f))
    }

    @Test
    fun multipleHitsPreferFirstVisibleClickableNode() {
        val s = snapshot(
            node(0, viewId = "id/btn", visible = true, clickable = false),
            node(1, viewId = "id/btn", visible = true, clickable = true),
            node(2, viewId = "id/btn", visible = true, clickable = true)
        )
        val selector = NodeSelector(packageName = "com.target", viewId = "id/btn")
        assertEquals(1, NodeMatcher.match(selector, s)?.index)
    }

    @Test
    fun multipleHitsWithoutClickablePreferFirstVisibleNode() {
        val s = snapshot(
            node(0, viewId = "id/btn", visible = false, clickable = true),
            node(1, viewId = "id/btn", visible = true, clickable = false),
            node(2, viewId = "id/btn", visible = true, clickable = false)
        )
        val selector = NodeSelector(packageName = "com.target", viewId = "id/btn")
        val hit = NodeMatcher.match(selector, s)
        assertEquals(1, hit?.index)
        assertTrue(hit?.visible == true)
        assertFalse(hit?.clickable == true)
    }

    @Test
    fun invisibleOnlyMatchReturnsNull() {
        val s = snapshot(node(0, viewId = "id/btn", visible = false, clickable = true))
        val selector = NodeSelector(packageName = "com.target", viewId = "id/btn")
        assertNull(NodeMatcher.match(selector, s))
    }

    @Test
    fun emptySelectorOrEmptySnapshotReturnsNull() {
        val s = snapshot(node(0, viewId = "id/btn", text = "保存", visible = true))
        assertNull(NodeMatcher.match(null, s))
        assertNull(NodeMatcher.match(NodeSelector(), s))
        assertNull(NodeMatcher.match(NodeSelector(packageName = "com.target"), s))
        assertNull(NodeMatcher.match(NodeSelector(packageName = "com.target", viewId = "id/btn"), NodeSnapshot.empty()))
    }

    @Test
    fun selectorFromDifferentPackageNeverMatches() {
        val s = snapshot(node(0, viewId = "id/btn", visible = true))
        val selector = NodeSelector(packageName = "com.other", viewId = "id/btn")
        assertNull(NodeMatcher.match(selector, s))
    }

    // ---- NodeSnapshot 纯树构建 ----

    private fun raw(
        pkg: String = "com.target",
        className: String = "android.view.View",
        viewId: String = "",
        text: String = "",
        desc: String = "",
        bounds: List<Int> = listOf(0, 0, 10, 10),
        clickable: Boolean = false,
        visible: Boolean = true,
        children: List<RawNodeData> = emptyList()
    ) = RawNodeData(
        packageName = pkg, className = className, viewId = viewId, text = text,
        contentDescription = desc, bounds = bounds, clickable = clickable,
        visible = visible, children = children
    )

    @Test
    fun buildFiltersSelfSystemUiAndOtherPackagesButStillWalksChildren() {
        val targetChild = raw(text = "target")
        val nestedTarget = raw(text = "nested")
        val root = raw(
            text = "root",
            children = listOf(
                targetChild,
                raw(pkg = "com.elegantgeek.appreplacer", text = "self"),
                raw(pkg = "com.android.systemui", text = "system"),
                raw(pkg = "com.other", text = "other", children = listOf(nestedTarget))
            )
        )
        val s = NodeSnapshot.build(root, "com.target", "com.elegantgeek.appreplacer")
        assertEquals(3, s.nodes.size)
        assertEquals(listOf("root", "target", "nested"), s.nodes.map { it.text })
        assertEquals(1, s.stats.droppedSelf)
        assertEquals(1, s.stats.droppedSystemUi)
        assertEquals(1, s.stats.droppedOther)
        assertEquals(0, s.nodes[2].parent)
        assertEquals(listOf(1, 2), s.nodes[0].children)
        assertFalse(s.stats.truncated)
    }

    @Test
    fun buildRespectsDepthLimitAndMarksTruncated() {
        var node = raw(text = "d61")
        for (depth in 60 downTo 0) node = raw(text = "d$depth", children = listOf(node))
        val s = NodeSnapshot.build(node, "com.target", "com.elegantgeek.appreplacer", maxDepth = 60, maxNodes = 10_000)
        assertEquals(61, s.nodes.size)
        assertEquals(60, s.stats.maxDepth)
        assertEquals(60, s.nodes.last().depth)
        assertEquals("d60", s.nodes.last().text)
        assertTrue(s.stats.truncated)
    }

    @Test
    fun buildAppliesAbsoluteDepthLimitToFilteredChains() {
        var node = raw(text = "隐藏目标")
        for (depth in 60 downTo 0) node = raw(pkg = "com.other", children = listOf(node))
        val root = raw(text = "root", children = listOf(node))
        val s = NodeSnapshot.build(root, "com.target", "com.elegantgeek.appreplacer", maxDepth = 60)
        assertEquals(1, s.nodes.size)
        assertEquals("root", s.nodes.first().text)
        assertTrue(s.stats.truncated)
        assertTrue(s.stats.droppedOther > 0)
    }

    @Test
    fun buildRespectsNodeLimitAndMarksTruncated() {
        val root = raw(children = (0 until 5).map { raw(text = "c$it") })
        val s = NodeSnapshot.build(root, "com.target", "com.elegantgeek.appreplacer", maxNodes = 3)
        assertEquals(3, s.nodes.size)
        assertEquals(listOf(0, 1, 2), s.nodes.map { it.index })
        assertTrue(s.stats.truncated)
    }

    @Test
    fun buildKeepsParentIndexDepthAndNearestIncludedParent() {
        val root = raw(
            text = "root",
            children = listOf(
                raw(pkg = "com.other", children = listOf(raw(text = "a"))),
                raw(text = "b", children = listOf(raw(text = "c")))
            )
        )
        val s = NodeSnapshot.build(root, "com.target", "com.elegantgeek.appreplacer")
        assertEquals(4, s.nodes.size)
        assertEquals(-1, s.nodes[0].parent)
        assertEquals(0, s.nodes[1].parent)
        assertEquals(0, s.nodes[2].parent)
        assertEquals(2, s.nodes[3].parent)
        assertEquals(listOf(0, 1, 2, 3), s.nodes.map { it.index })
        assertEquals(listOf(0, 1, 1, 2), s.nodes.map { it.depth })
    }

    @Test
    fun fromRootNullReturnsEmptySnapshotWithoutThrow() {
        val s = NodeSnapshot.fromRoot(null, "com.target", "com.elegantgeek.appreplacer")
        assertTrue(s.nodes.isEmpty())
        assertFalse(s.stats.truncated)
    }

    @Test
    fun buildNullRootReturnsEmptySnapshot() {
        val s = NodeSnapshot.build(null, "com.target", "com.elegantgeek.appreplacer")
        assertTrue(s.nodes.isEmpty())
        assertEquals(NodeSnapshot.Stats(), s.stats)
    }

    // ---- CaptureResult → Mark ----

    @Test
    fun captureWithViewIdProducesNodeAndTextMark() {
        val source = node(0, "android.widget.Button", "com.source:id/save", "保存", "保存按钮", listOf(10, 20, 310, 140), clickable = true)
        val result = CaptureResult.from("com.source", "com.source/com.source.MainActivity", source, 42L)
        val mark = result.toMark("m1", "来源")

        assertEquals("保存", mark.text)
        assertEquals("com.source", mark.pkg)
        assertTrue(mark.isValid())
        assertEquals("com.source:id/save", mark.selector?.viewId)
        assertEquals("com.source.MainActivity", mark.selector?.activity)
        assertEquals(listOf(10, 20, 310, 140), mark.selector?.bounds)
        assertEquals(42L, mark.selector?.capturedAt)
        assertEquals(42L, result.exportedAt)
    }

    @Test
    fun captureWithOnlyTextProducesNodeMarkWithDisplayLabel() {
        val source = node(0, text = "聊天")
        val mark = CaptureResult.from("com.source", null, source, 7L).toMark("m1", "来源")
        assertEquals("聊天", mark.text)
        assertEquals("聊天", mark.selector?.text)
        assertTrue(mark.selector?.viewId.isNullOrEmpty())
    }

    @Test
    fun captureWithOnlyContentDescriptionUsesDescAsLabel() {
        val source = node(0, className = "android.widget.ImageButton", desc = "关闭")
        val mark = CaptureResult.from("com.source", null, source, 7L).toMark("m1", "来源")
        assertEquals("关闭", mark.text)
        assertEquals("关闭", mark.selector?.contentDescription)
    }

    @Test
    fun captureWithOnlyClassAndBoundsUsesClassAsLabel() {
        val source = node(0, className = "android.view.View", bounds = listOf(5, 6, 105, 56), clickable = true)
        val mark = CaptureResult.from("com.source", null, source, 7L).toMark("m1", "来源")
        assertEquals("View", mark.text)
        assertEquals("android.view.View", mark.selector?.className)
        assertEquals(listOf(5, 6, 105, 56), mark.selector?.bounds)
    }

    // ---- 4.0.0 控件抓取/匹配修复回归 ----

    @Test
    fun selectorActivityKeyNormalizesAllFormats() {
        val full = NodeSelector(packageName = "com.foo", activity = "com.foo.MainActivity")
        val slashFull = NodeSelector(packageName = "com.foo", activity = "com.foo/com.foo.MainActivity")
        val dotShort = NodeSelector(packageName = "com.foo", activity = "com.foo/.MainActivity")
        val short = NodeSelector(packageName = "com.foo", activity = "MainActivity")
        assertEquals("com.foo.MainActivity", full.activityKey())
        assertEquals(full.activityKey(), slashFull.activityKey())
        assertEquals(full.activityKey(), dotShort.activityKey())
        assertEquals(full.activityKey(), short.activityKey())
    }

    @Test
    fun nodeMatcherRejectsSamePackageDifferentActivity() {
        val snapshot = snapshot(
            node(0, viewId = "id/save", text = "保存", visible = true, clickable = true)
        )
        val selector = NodeSelector(
            packageName = "com.target", activity = "com.target/com.target.PageA", viewId = "id/save"
        )
        assertNotNull(NodeMatcher.match(selector, snapshot, 1f, "com.target.PageA"))
        assertNull("B 页同名控件不能命中 A 页抓的 selector",
            NodeMatcher.match(selector, snapshot, 1f, "com.target.PageB"))
        // 读不到当前 Activity 或旧数据无 activity 时保持放宽。
        assertNotNull(NodeMatcher.match(selector, snapshot, 1f, null))
        val legacy = NodeSelector(packageName = "com.target", viewId = "id/save")
        assertNotNull(NodeMatcher.match(legacy, snapshot, 1f, "com.target.PageB"))
    }

    @Test
    fun unusableSelectorIsInvalidAndRejected() {
        val unusable = NodeSelector(
            packageName = "com.source", className = "android.view.View", bounds = emptyList()
        )
        assertFalse(unusable.isUsable())
        val mark = Mark("bad", "com.source", "来源", "空", selector = unusable)
        assertFalse(mark.isValid())
        val usable = NodeSelector(packageName = "com.source", viewId = "id/a")
        assertTrue(Mark("ok", "com.source", "来源", "按钮", selector = usable).isValid())
    }

    @Test
    fun sameSelectorFingerprintDetectsDuplicateCaptures() {
        val a = NodeSelector(packageName = "com.source", viewId = "id/a", bounds = listOf(1, 2, 3, 4), capturedAt = 10L)
        val b = a.copy(capturedAt = 99L)
        val c = a.copy(viewId = "id/b")
        val d = a.copy(activity = "com.source/Other")
        assertTrue(CaptureResult.sameSelector(a, b))
        assertFalse(CaptureResult.sameSelector(a, c))
        assertFalse(CaptureResult.sameSelector(a, d))
        assertFalse(CaptureResult.sameSelector(a, null))
    }

    @Test
    fun activityPageStoreNormalizesShortAndFullClassToSingleEntry() {
        val once = ActivityPageStore.upsert(emptyList(), "com.foo", ".MainActivity", now = 10L)
        val twice = ActivityPageStore.upsert(once, "com.foo", "com.foo.MainActivity", now = 20L)
        assertEquals(1, twice.size)
        assertEquals("com.foo.MainActivity", twice[0].cls)
        assertEquals(2, twice[0].count)
        assertEquals(10L, twice[0].firstAt)
        assertEquals(20L, twice[0].lastAt)
    }

    @Test
    fun captureActivityNormalizationRejectsContainerAndAllowsActivity() {
        assertNull(normalizeCaptureActivityClass("com.foo", "androidx.compose.ui.platform.ComposeView"))
        assertNull(normalizeCaptureActivityClass("com.foo", "android.view.ViewGroup"))
        assertNull(normalizeCaptureActivityClass("com.foo", "com.foo.ui.SomeLayout"))
        assertEquals("com.foo.MainActivity", normalizeCaptureActivityClass("com.foo", ".MainActivity"))
        assertEquals("com.foo.MainActivity", normalizeCaptureActivityClass("com.foo", "MainActivity"))
    }
}