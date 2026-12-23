package com.facestudio.core.rendering

import com.facestudio.core.model.CanvasConfig
import com.facestudio.core.model.Layer
import com.facestudio.core.model.LayerKind
import com.facestudio.core.model.WatchfaceProject

/**
 * Immutable render node emitted in strict Bottom-to-Top z-order.
 * The same order is shared by preview rendering and export compilation (Roadmap §2.4).
 */
data class RenderNode(
    val zIndex: Int,
    val layer: Layer,
    val resolvedAssetPath: String?,
)

/**
 * Deterministic Bottom-to-Top scene representation derived from a [WatchfaceProject].
 */
data class RenderScene(
    val projectId: String,
    val canvas: CanvasConfig,
    val nodes: List<RenderNode>,
) {
    companion object {
        /**
         * Builds a [RenderScene] where `project.layers` order is the single source of truth
         * (index 0 = bottom-most, last index = top-most).
         */
        fun fromProject(
            project: WatchfaceProject,
            includeHidden: Boolean = false,
        ): RenderScene {
            val assetsById = project.assets.associateBy { it.id }
            val layersById = project.layers.associateBy { it.id }

            // A layer is effectively hidden when it or any ancestor group is hidden.
            fun isEffectivelyVisible(layer: Layer): Boolean {
                var current: Layer? = layer
                val seen = mutableSetOf<String>()
                while (current != null) {
                    if (!current.visible) return false
                    val parentId = current.parentGroupId ?: return true
                    if (!seen.add(current.id)) return true
                    current = layersById[parentId]
                }
                return true
            }

            val orderedLayers = project.layers.filter { layer ->
                includeHidden || isEffectivelyVisible(layer)
            }

            val nodes = orderedLayers.mapIndexed { index, layer ->
                RenderNode(
                    zIndex = index,
                    layer = layer,
                    resolvedAssetPath = layer.assetId?.let { assetsById[it]?.archivePath },
                )
            }
            return RenderScene(
                projectId = project.id,
                canvas = project.canvas,
                nodes = nodes,
            )
        }
    }
}

/**
 * Pure layer-ordering helpers that preserve Bottom-to-Top invariants.
 */
object LayerOrder {
    fun moveLayer(layers: List<Layer>, layerId: String, newIndex: Int): List<Layer> {
        val currentIndex = layers.indexOfFirst { it.id == layerId }
        if (currentIndex == -1) return layers
        val target = newIndex.coerceIn(0, layers.lastIndex)
        if (currentIndex == target) return layers
        val mutable = layers.toMutableList()
        val item = mutable.removeAt(currentIndex)
        mutable.add(target, item)
        return mutable.toList()
    }

    fun bringForward(layers: List<Layer>, layerId: String): List<Layer> {
        val idx = layers.indexOfFirst { it.id == layerId }
        return if (idx in 0 until layers.lastIndex) moveLayer(layers, layerId, idx + 1) else layers
    }

    fun sendBackward(layers: List<Layer>, layerId: String): List<Layer> {
        val idx = layers.indexOfFirst { it.id == layerId }
        return if (idx > 0) moveLayer(layers, layerId, idx - 1) else layers
    }

    fun bringToFront(layers: List<Layer>, layerId: String): List<Layer> =
        if (layers.isEmpty()) layers else moveLayer(layers, layerId, layers.lastIndex)

    fun sendToBack(layers: List<Layer>, layerId: String): List<Layer> =
        moveLayer(layers, layerId, 0)
}
