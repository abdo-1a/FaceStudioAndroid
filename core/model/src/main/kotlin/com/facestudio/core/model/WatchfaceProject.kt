package com.facestudio.core.model

import kotlinx.serialization.Serializable

/**
 * Current schema version for `.fsproj` project manifests.
 * Increment whenever a breaking or structural change is introduced, and add
 * a corresponding step in `ProjectSchemaMigrator`.
 */
object ProjectSchemaVersion {
    const val CURRENT: Int = 1
}

@Serializable
data class WatchfaceProject(
    val schemaVersion: Int = ProjectSchemaVersion.CURRENT,
    val id: String,
    val name: String,
    val designer: String = "FaceStudio",
    val deviceProfileId: String = "huawei_watch_fit_5_pro",
    val canvas: CanvasConfig = CanvasConfig(),
    /** Ordered Bottom-to-Top (index 0 is drawn first / lowest). Single source of truth. */
    val layers: List<Layer> = emptyList(),
    val assets: List<AssetRecord> = emptyList(),
    val createdAtEpochMs: Long = 0L,
    val updatedAtEpochMs: Long = 0L,
) {
    init {
        require(id.isNotBlank()) { "Project id must not be blank" }
        require(name.isNotBlank()) { "Project name must not be blank" }
        require(schemaVersion >= 1) { "schemaVersion must be >= 1, got $schemaVersion" }
    }
}

@Serializable
data class CanvasConfig(
    val widthPx: Int = 408,
    val heightPx: Int = 480,
    val backgroundColorArgb: Long = 0xFF000000L,
) {
    init {
        require(widthPx > 0) { "widthPx must be > 0" }
        require(heightPx > 0) { "heightPx must be > 0" }
    }
}

@Serializable
enum class LayerKind {
    IMAGE,
    TEXT,
    SHAPE,
    ARC,
    ANALOG_HAND,
    DIGITAL_TIME,
    GROUP,
}

@Serializable
data class Transform(
    val x: Float = 0f,
    val y: Float = 0f,
    val width: Float = 0f,
    val height: Float = 0f,
    val rotationDeg: Float = 0f,
    val pivotX: Float = 0f,
    val pivotY: Float = 0f,
    val opacity: Float = 1f,
) {
    init {
        require(opacity in 0f..1f) { "opacity must be in 0..1, got $opacity" }
    }
}

@Serializable
data class Layer(
    val id: String,
    val name: String,
    val kind: LayerKind,
    val visible: Boolean = true,
    val locked: Boolean = false,
    val transform: Transform = Transform(),
    val assetId: String? = null,
    val parentGroupId: String? = null,
    val properties: Map<String, String> = emptyMap(),
) {
    init {
        require(id.isNotBlank()) { "Layer id must not be blank" }
    }
}

@Serializable
enum class AssetType {
    IMAGE,
    FONT,
    DIGIT_ARRAY,
    HAND,
    OTHER,
}

@Serializable
data class AssetRecord(
    val id: String,
    val displayName: String,
    /** Normalized relative archive path, always under `assets/`. */
    val archivePath: String,
    val type: AssetType = AssetType.IMAGE,
    val byteSize: Long = 0L,
    val sha256Hex: String? = null,
) {
    init {
        require(id.isNotBlank()) { "Asset id must not be blank" }
        require(archivePath.isNotBlank()) { "Asset archivePath must not be blank" }
    }
}
