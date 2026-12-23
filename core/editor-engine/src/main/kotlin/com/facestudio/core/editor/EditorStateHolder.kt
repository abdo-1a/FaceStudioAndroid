package com.facestudio.core.editor

import com.facestudio.core.model.Layer
import com.facestudio.core.model.Transform
import com.facestudio.core.model.WatchfaceProject
import com.facestudio.core.rendering.LayerOrder
import com.facestudio.core.rendering.RenderScene
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class EditorState(
    val project: WatchfaceProject,
    val selectedLayerIds: Set<String> = emptySet(),
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val isDirty: Boolean = false,
) {
    val renderScene: RenderScene
        get() = RenderScene.fromProject(project)
}

/**
 * UI-independent editing engine managing project state, selection, layer operations,
 * and a bounded snapshot Undo/Redo stack (Roadmap §2.2, tasks 2.8–2.10).
 */
class EditorStateHolder(
    initialProject: WatchfaceProject,
    private val maxHistorySize: Int = 50,
) {
    init {
        require(maxHistorySize >= 1) { "maxHistorySize must be >= 1" }
    }

    private val undoStack = ArrayDeque<WatchfaceProject>()
    private val redoStack = ArrayDeque<WatchfaceProject>()

    private val _state = MutableStateFlow(EditorState(project = initialProject))
    val state: StateFlow<EditorState> = _state.asStateFlow()

    fun addLayer(layer: Layer, index: Int? = null) {
        mutateProject { current ->
            val mutable = current.layers.toMutableList()
            val insertAt = index?.coerceIn(0, mutable.size) ?: mutable.size
            mutable.add(insertAt, layer)
            current.copy(layers = mutable)
        }
        selectOnly(layer.id)
    }

    fun removeLayer(layerId: String) {
        if (_state.value.project.layers.none { it.id == layerId }) return
        mutateProject { current ->
            current.copy(layers = current.layers.filterNot { it.id == layerId })
        }
        _state.value = _state.value.copy(
            selectedLayerIds = _state.value.selectedLayerIds - layerId
        )
    }

    fun updateLayerTransform(layerId: String, transform: Transform) {
        updateLayer(layerId) { it.copy(transform = transform) }
    }

    fun setLayerVisibility(layerId: String, visible: Boolean) {
        updateLayer(layerId) { it.copy(visible = visible) }
    }

    fun moveLayer(layerId: String, newIndex: Int) {
        mutateProject { current ->
            current.copy(layers = LayerOrder.moveLayer(current.layers, layerId, newIndex))
        }
    }

    fun bringForward(layerId: String) {
        mutateProject { current ->
            current.copy(layers = LayerOrder.bringForward(current.layers, layerId))
        }
    }

    fun sendBackward(layerId: String) {
        mutateProject { current ->
            current.copy(layers = LayerOrder.sendBackward(current.layers, layerId))
        }
    }

    fun selectOnly(layerId: String) {
        val exists = _state.value.project.layers.any { it.id == layerId }
        _state.value = _state.value.copy(
            selectedLayerIds = if (exists) setOf(layerId) else emptySet()
        )
    }

    fun toggleSelection(layerId: String) {
        val current = _state.value
        if (current.project.layers.none { it.id == layerId }) return
        val next = if (layerId in current.selectedLayerIds) {
            current.selectedLayerIds - layerId
        } else {
            current.selectedLayerIds + layerId
        }
        _state.value = current.copy(selectedLayerIds = next)
    }

    fun clearSelection() {
        _state.value = _state.value.copy(selectedLayerIds = emptySet())
    }

    fun undo(): Boolean {
        if (undoStack.isEmpty()) return false
        val current = _state.value.project
        redoStack.addLast(current)
        val previous = undoStack.removeLast()
        val validIds = previous.layers.map { it.id }.toSet()
        _state.value = EditorState(
            project = previous,
            selectedLayerIds = _state.value.selectedLayerIds.intersect(validIds),
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            isDirty = true,
        )
        return true
    }

    fun redo(): Boolean {
        if (redoStack.isEmpty()) return false
        val current = _state.value.project
        undoStack.addLast(current)
        val next = redoStack.removeLast()
        val validIds = next.layers.map { it.id }.toSet()
        _state.value = EditorState(
            project = next,
            selectedLayerIds = _state.value.selectedLayerIds.intersect(validIds),
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
            isDirty = true,
        )
        return true
    }

    fun markSaved() {
        _state.value = _state.value.copy(isDirty = false)
    }

    private fun updateLayer(layerId: String, transform: (Layer) -> Layer) {
        if (_state.value.project.layers.none { it.id == layerId }) return
        mutateProject { current ->
            current.copy(
                layers = current.layers.map { if (it.id == layerId) transform(it) else it }
            )
        }
    }

    private fun mutateProject(block: (WatchfaceProject) -> WatchfaceProject) {
        val current = _state.value
        val updated = block(current.project)
        if (updated == current.project) return

        undoStack.addLast(current.project)
        while (undoStack.size > maxHistorySize) {
            undoStack.removeFirst()
        }
        redoStack.clear()

        _state.value = current.copy(
            project = updated,
            canUndo = undoStack.isNotEmpty(),
            canRedo = false,
            isDirty = true,
        )
    }
}
