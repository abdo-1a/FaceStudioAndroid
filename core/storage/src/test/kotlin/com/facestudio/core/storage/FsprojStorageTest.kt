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

    @Test(expected = FsprojException::class)
    fun tamperedProjectJsonIsRejectedByChecksum() {
        val tmpDir = Files.createTempDirectory("fsproj-tamper")
        val target = tmpDir.resolve("sample.fsproj")
        val project = WatchfaceProject(id = "proj-tamper", name = "Original")
        FsprojStorage().save(project, emptyMap(), target)

        val entries = readAllEntries(target)
        val tamperedJson = entries.getValue("project.json")
            .toString(Charsets.UTF_8)
            .replace("Original", "Tampered")
        entries["project.json"] = tamperedJson.toByteArray(Charsets.UTF_8)

        val tamperedFile = tmpDir.resolve("tampered.fsproj")
        writeEntries(tamperedFile, entries)
        FsprojStorage().load(tamperedFile)
    }

    @Test(expected = FsprojException::class)
    fun tamperedAssetBytesAreRejectedByChecksum() {
        val tmpDir = Files.createTempDirectory("fsproj-tamper-asset")
        val target = tmpDir.resolve("sample.fsproj")
        val project = WatchfaceProject(
            id = "proj-asset",
            name = "WithAsset",
            assets = listOf(
                AssetRecord(id = "a1", displayName = "bg.png", archivePath = "assets/bg.png")
            ),
        )
        FsprojStorage().save(project, mapOf("assets/bg.png" to byteArrayOf(1, 2, 3)), target)

        val entries = readAllEntries(target)
        entries["assets/bg.png"] = byteArrayOf(9, 9, 9)

        val tamperedFile = tmpDir.resolve("tampered-asset.fsproj")
        writeEntries(tamperedFile, entries)
        FsprojStorage().load(tamperedFile)
    }

    @Test(expected = FsprojException::class)
    fun saveRejectsDuplicateLayerIds() {
        val tmpDir = Files.createTempDirectory("fsproj-dup")
        val project = WatchfaceProject(
            id = "dup",
            name = "Dup",
            layers = listOf(
                Layer(id = "l1", name = "A", kind = LayerKind.SHAPE),
                Layer(id = "l1", name = "B", kind = LayerKind.SHAPE),
            ),
        )
        FsprojStorage().save(project, emptyMap(), tmpDir.resolve("dup.fsproj"))
    }

    private fun readAllEntries(file: java.nio.file.Path): MutableMap<String, ByteArray> {
        val entries = mutableMapOf<String, ByteArray>()
        java.util.zip.ZipInputStream(Files.newInputStream(file)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (!entry.isDirectory) {
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    while (true) {
                        val n = zis.read(buf)
                        if (n == -1) break
                        out.write(buf, 0, n)
                    }
                    entries[entry.name] = out.toByteArray()
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        return entries
    }

    private fun writeEntries(file: java.nio.file.Path, entries: Map<String, ByteArray>) {
        ZipOutputStream(Files.newOutputStream(file)).use { zos ->
            entries.forEach { (name, bytes) ->
                zos.putNextEntry(ZipEntry(name))
                zos.write(bytes)
                zos.closeEntry()
            }
        }
    }
}
