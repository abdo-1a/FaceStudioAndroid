package com.facestudio.core.hwtimport

import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HwtArchiveImporterTest {
    @Test
    fun importsRequiredEntriesAndPreservesOpaqueEntryBytes() {
        val opaque = byteArrayOf(0, 1, 2, 0x7f, 0xff.toByte())
        val original = createHwt("opaque/vendor.bin" to opaque)

        val imported = HwtArchiveImporter().importArchive(original)

        assertEquals(5, imported.entries.size)
        assertArrayEquals(original, imported.exportUnmodified())
        assertArrayEquals(opaque, imported.readEntry("opaque/vendor.bin"))
        assertNull(imported.readEntry("missing.bin"))
        assertTrue(imported.entries.any { it.name == "com.huawei.watchface" })
    }

    @Test
    fun exportedUnmodifiedArchiveIsByteIdenticalAndDefensive() {
        val original = createHwt("opaque.bin" to byteArrayOf(10, 20, 30))
        val snapshot = HwtArchiveImporter().importArchive(original)

        val returned = snapshot.exportUnmodified()
        returned[0] = (returned[0].toInt() xor 0xff).toByte()

        assertArrayEquals(original, snapshot.exportUnmodified())
    }

    @Test
    fun rejectsArchiveMissingRequiredHwtEntries() {
        val incomplete = zipOf("description.xml" to "<HwTheme/>".toByteArray())

        val error = expectImportFailure { HwtArchiveImporter().importArchive(incomplete) }

        assertTrue(error.message.orEmpty().contains("missing required entries"))
    }

    @Test
    fun rejectsUnsafeTraversalEntryInsteadOfExtractingIt() {
        val archive = zipOf(
            "description.xml" to "<HwTheme/>".toByteArray(),
            "../outside.txt" to byteArrayOf(1),
        )

        val error = expectImportFailure { HwtArchiveImporter().importArchive(archive) }

        assertTrue(error.message.orEmpty().contains("unsafe entry path"))
    }

    @Test
    fun rejectsAbsoluteAndAmbiguousEntryPaths() {
        listOf("C:/outside.txt", "folder//item.bin").forEach { unsafeName ->
            val archive = zipOf(unsafeName to byteArrayOf(1))
            val error = expectImportFailure { HwtArchiveImporter().importArchive(archive) }
            assertTrue(error.message.orEmpty().contains("unsafe entry path"))
        }
    }

    @Test
    fun rejectsCompressedArchiveAboveConfiguredLimit() {
        val archive = createHwt("payload.bin" to ByteArray(2048) { 1 })
        val importer = HwtArchiveImporter(HwtImportLimits(maximumArchiveBytes = 100))

        val error = expectImportFailure { importer.importArchive(archive) }

        assertTrue(error.message.orEmpty().contains("compressed-size limit"))
    }

    @Test
    fun rejectsInflatedEntryAboveConfiguredLimit() {
        val archive = createHwt("payload.bin" to ByteArray(512) { 2 })
        val importer = HwtArchiveImporter(HwtImportLimits(maximumEntryBytes = 128))

        val error = expectImportFailure { importer.importArchive(archive) }

        assertTrue(error.message.orEmpty().contains("size limit"))
    }

    @Test
    fun rejectsTotalInflatedArchiveAboveConfiguredLimit() {
        val archive = createHwt(
            "payload-a.bin" to ByteArray(128) { 3 },
            "payload-b.bin" to ByteArray(128) { 4 },
        )
        val importer = HwtArchiveImporter(HwtImportLimits(maximumTotalUncompressedBytes = 256))

        val error = expectImportFailure { importer.importArchive(archive) }

        assertTrue(error.message.orEmpty().contains("total uncompressed-size limit"))
    }

    @Test
    fun rejectsMalformedZip() {
        val error = expectImportFailure { HwtArchiveImporter().importArchive(byteArrayOf(1, 2, 3, 4)) }
        assertNotNull(error.message)
    }

    private fun createHwt(vararg extraEntries: Pair<String, ByteArray>): ByteArray = zipOf(
        "description.xml" to "<HwTheme><screen>HWHD13</screen></HwTheme>".toByteArray(),
        "preview/cover.jpg" to byteArrayOf(1, 2, 3),
        "preview/icon_small.jpg" to byteArrayOf(4, 5, 6),
        "com.huawei.watchface" to byteArrayOf(7, 8, 9),
        *extraEntries,
    )

    private fun zipOf(vararg entries: Pair<String, ByteArray>): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            entries.forEach { (name, contents) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(contents)
                zip.closeEntry()
            }
        }
        return output.toByteArray()
    }

    private inline fun expectImportFailure(block: () -> Unit): HwtImportException {
        try {
            block()
        } catch (e: HwtImportException) {
            return e
        }
        throw AssertionError("Expected HwtImportException")
    }
}
