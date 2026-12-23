package com.facestudio.core.model

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WatchfaceProjectTest {
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun serializationRoundtripPreservesProject() {
        val project = WatchfaceProject(
            id = "proj-42",
            name = "Roundtrip",
            layers = listOf(
                Layer(
                    id = "bg",
                    name = "Background",
                    kind = LayerKind.IMAGE,
                    transform = Transform(x = 10f, y = 20f, width = 408f, height = 480f, opacity = 0.5f),
                    assetId = "a1",
                ),
                Layer(id = "title", name = "Title", kind = LayerKind.TEXT),
            ),
            assets = listOf(
                AssetRecord(id = "a1", displayName = "bg.png", archivePath = "assets/bg.png")
            ),
        )

        val encoded = json.encodeToString(project)
        val decoded = json.decodeFromString<WatchfaceProject>(encoded)

        assertEquals(project, decoded)
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankProjectIdIsRejected() {
        WatchfaceProject(id = " ", name = "Bad")
    }

    @Test(expected = IllegalArgumentException::class)
    fun blankProjectNameIsRejected() {
        WatchfaceProject(id = "p1", name = "")
    }

    @Test(expected = IllegalArgumentException::class)
    fun nonPositiveCanvasIsRejected() {
        CanvasConfig(widthPx = 0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun opacityOutOfRangeIsRejected() {
        Transform(opacity = 1.5f)
    }

    @Test
    fun defaultsTargetWatchFit5ProCanvas() {
        val canvas = CanvasConfig()
        assertEquals(408, canvas.widthPx)
        assertEquals(480, canvas.heightPx)
        assertEquals(
            "huawei_watch_fit_5_pro",
            WatchfaceProject(id = "p", name = "n").deviceProfileId,
        )
        assertTrue(WatchfaceProject(id = "p", name = "n").layers.isEmpty())
        assertEquals(1, ProjectSchemaVersion.CURRENT)
    }
}
