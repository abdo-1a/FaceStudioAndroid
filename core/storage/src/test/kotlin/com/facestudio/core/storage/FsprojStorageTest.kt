package com.facestudio.core.storage

import com.facestudio.core.model.AssetRecord
import com.facestudio.core.model.AssetType
import com.facestudio.core.model.Layer
import com.facestudio.core.model.LayerKind
import com.facestudio.core.model.ProjectSchemaVersion
import com.facestudio.core.model.Transform
import com.facestudio.core.model.WatchfaceProject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class FsprojStorageTest {
    @Test
    fun saveAndLoadRoundtripPreservesProjectAndAssets() {
        val tmpDir = Files.createTempDirectory("fsproj-test")
        val target = tmpDir.resolve("sample.fsproj")
        val bgBytes = byteArrayOf(1, 2, 3, 4, 5)
        val project = WatchfaceProject(
            id = "proj-1",
            name = "Dark Minimal",
            layers = listOf(
                Layer(
                    id = "l1",
                    name = "Background",
                    kind = LayerKind.IMAGE,
                    transform = Transform(x = 0f, y = 0f, width = 408f, height = 480f),
                    assetId = "a1",
                )
            ),
            assets = listOf(
                AssetRecord(id = "a1", displayName = "bg.png", archivePath = "assets/bg.png", type = AssetType.IMAGE)
            ),
        )

        val storage = FsprojStorage()
        storage.save(project, mapOf("assets/bg.png" to bgBytes), target)
        val loaded = storage.load(target)

        assertEquals(project, loaded.project)
        assertArrayEquals(bgBytes, loaded.assets["assets/bg.png"])
        assertEquals(ProjectSchemaVersion.CURRENT, loaded.manifest.schemaVersion)
        assertTrue(loaded.migration.appliedSteps.isEmpty())
    }

    @Test(expected = FsprojException::class)
    fun rejectPathTraversalInZipArchive() {
        val tmpDir = Files.createTempDirectory("fsproj-zipslip")
        val badZip = tmpDir.resolve("evil.fsproj")
        ZipOutputStream(Files.newOutputStream(badZip)).use { zos ->
            zos.putNextEntry(ZipEntry("../evil.txt"))
            zos.write("nope".toByteArray())
            zos.closeEntry()
        }
        FsprojStorage().load(badZip)
    }

    @Test
    fun migratesLegacyV0SchemaToCurrent() {
        val legacyJson = """{"id":"legacy-1","name":"Old Project","layers":[],"assets":[]}"""
        val result = ProjectSchemaMigrator().migrate(legacyJson)
        assertEquals(0, result.fromVersion)
        assertEquals(ProjectSchemaVersion.CURRENT, result.toVersion)
        assertEquals(listOf("v0->v1"), result.appliedSteps)
        assertTrue(result.migratedJson.contains("\"schemaVersion\":1"))
    }
}
