package com.facestudio.core.rendering

import com.facestudio.core.model.Layer
import com.facestudio.core.model.LayerKind
import com.facestudio.core.model.WatchfaceProject
import org.junit.Assert.assertEquals
import org.junit.Test

class RenderSceneTest {
    private fun layer(id: String, visible: Boolean = true, parentGroupId: String? = null) =
        Layer(id = id, name = id, kind = LayerKind.IMAGE, visible = visible, parentGroupId = parentGroupId)

    @Test
    fun bottomToTopOrderMatchesLayerList() {
        val project = WatchfaceProject(
            id = "p1",
            name = "Test",
            layers = listOf(layer("bg"), layer("dial"), layer("hands")),
        )
        val scene = RenderScene.fromProject(project)
        assertEquals(listOf("bg", "dial", "hands"), scene.nodes.map { it.layer.id })
        assertEquals(listOf(0, 1, 2), scene.nodes.map { it.zIndex })
    }

    @Test
    fun hiddenLayersAndHiddenGroupChildrenAreFiltered() {
        val group = Layer(id = "grp", name = "grp", kind = LayerKind.GROUP, visible = false)
        val child = layer("child", visible = true, parentGroupId = "grp")
        val top = layer("top", visible = true)
        val hidden = layer("hidden", visible = false)
        val project = WatchfaceProject(id = "p2", name = "Test", layers = listOf(group, child, hidden, top))

        assertEquals(listOf("top"), RenderScene.fromProject(project).nodes.map { it.layer.id })
        assertEquals(4, RenderScene.fromProject(project, includeHidden = true).nodes.size)
    }

    @Test
    fun nestedHiddenGroupHidesDescendants() {
        val outer = Layer(id = "outer", name = "outer", kind = LayerKind.GROUP, visible = true)
        val inner = Layer(
            id = "inner",
            name = "inner",
            kind = LayerKind.GROUP,
            visible = false,
            parentGroupId = "outer",
        )
        val leaf = layer("leaf", parentGroupId = "inner")
        val sibling = layer("sibling", parentGroupId = "outer")
        val project = WatchfaceProject(
            id = "p3",
            name = "Test",
            layers = listOf(outer, inner, leaf, sibling),
        )

        assertEquals(
            listOf("outer", "sibling"),
            RenderScene.fromProject(project).nodes.map { it.layer.id },
        )
    }

    @Test
    fun layerOrderOperationsPreserveInvariants() {
        val layers = listOf(layer("a"), layer("b"), layer("c"))
        assertEquals(listOf("b", "a", "c"), LayerOrder.bringForward(layers, "a").map { it.id })
        assertEquals(listOf("a", "c", "b"), LayerOrder.sendBackward(layers, "c").map { it.id })
        assertEquals(listOf("b", "c", "a"), LayerOrder.bringToFront(layers, "a").map { it.id })
        assertEquals(listOf("c", "a", "b"), LayerOrder.sendToBack(layers, "c").map { it.id })
    }
}
