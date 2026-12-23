package com.facestudio.core.editor

import com.facestudio.core.model.Layer
import com.facestudio.core.model.LayerKind
import com.facestudio.core.model.Transform
import com.facestudio.core.model.WatchfaceProject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EditorStateHolderTest {
    private fun baseProject() = WatchfaceProject(id = "p1", name = "Editor Test")

    @Test
    fun undoAndRedoRestoreProjectSnapshots() {
        val holder = EditorStateHolder(baseProject())
        val layer = Layer(id = "l1", name = "Clock", kind = LayerKind.DIGITAL_TIME)

        holder.addLayer(layer)
        assertEquals(1, holder.state.value.project.layers.size)
        assertTrue(holder.state.value.canUndo)
        assertFalse(holder.state.value.canRedo)

        holder.updateLayerTransform("l1", Transform(x = 24f, y = 48f))
        assertEquals(24f, holder.state.value.project.layers.first().transform.x)

        assertTrue(holder.undo())
        assertEquals(0f, holder.state.value.project.layers.first().transform.x)
        assertTrue(holder.state.value.canRedo)

        assertTrue(holder.redo())
        assertEquals(24f, holder.state.value.project.layers.first().transform.x)

        assertTrue(holder.undo())
        assertTrue(holder.undo())
        assertTrue(holder.state.value.project.layers.isEmpty())
        assertFalse(holder.undo())
    }

    @Test
    fun boundedHistoryDropsOldestSnapshots() {
        val holder = EditorStateHolder(baseProject(), maxHistorySize = 2)
        holder.addLayer(Layer(id = "l1", name = "L1", kind = LayerKind.SHAPE))
        holder.addLayer(Layer(id = "l2", name = "L2", kind = LayerKind.SHAPE))
        holder.addLayer(Layer(id = "l3", name = "L3", kind = LayerKind.SHAPE))

        assertTrue(holder.undo())
        assertTrue(holder.undo())
        assertFalse(holder.undo())
        assertEquals(listOf("l1"), holder.state.value.project.layers.map { it.id })
    }

    @Test
    fun noOpMutationDoesNotCreateUndoEntry() {
        val holder = EditorStateHolder(baseProject())
        holder.addLayer(Layer(id = "l1", name = "L1", kind = LayerKind.SHAPE))

        // Re-applying the identical transform must not push a new undo snapshot.
        holder.updateLayerTransform("l1", Transform())

        assertTrue(holder.undo())
        assertTrue(holder.state.value.project.layers.isEmpty())
        assertFalse(holder.undo())
    }

    @Test
    fun moveLayerReordersAndIsUndoable() {
        val holder = EditorStateHolder(baseProject())
        holder.addLayer(Layer(id = "a", name = "A", kind = LayerKind.SHAPE))
        holder.addLayer(Layer(id = "b", name = "B", kind = LayerKind.SHAPE))
        holder.addLayer(Layer(id = "c", name = "C", kind = LayerKind.SHAPE))

        holder.moveLayer("a", 2)
        assertEquals(listOf("b", "c", "a"), holder.state.value.project.layers.map { it.id })

        assertTrue(holder.undo())
        assertEquals(listOf("a", "b", "c"), holder.state.value.project.layers.map { it.id })
    }
}
