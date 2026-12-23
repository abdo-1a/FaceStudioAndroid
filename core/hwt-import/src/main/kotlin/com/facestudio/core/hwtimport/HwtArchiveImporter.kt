package com.facestudio.core.hwtimport

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.util.Collections
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

/** Resource limits for the initial, non-extracting HWT archive intake. */
data class HwtImportLimits(
    val maximumArchiveBytes: Long = 16L * 1024 * 1024,
    val maximumEntryBytes: Long = 8L * 1024 * 1024,
    val maximumTotalUncompressedBytes: Long = 24L * 1024 * 1024,
    val maximumEntryCount: Int = 256,
) {
    init {
        require(maximumArchiveBytes > 0)
        require(maximumEntryBytes > 0)
        require(maximumTotalUncompressedBytes > 0)
        require(maximumEntryCount > 0)
    }
}

data class HwtEntryInfo(
    val name: String,
    val uncompressedBytes: Long,
    val compressedBytes: Long,
    val crc32: Long,
    val compressionMethod: Int,
    val isDirectory: Boolean,
)

class HwtImportException(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * An archive snapshot accepted by the bounded ZIP intake checks.
 * This does not claim that the inner Huawei binary or device installability is valid.
 */
class HwtArchiveSnapshot internal constructor(
    originalArchive: ByteArray,
    entries: List<HwtEntryInfo>,
    private val limits: HwtImportLimits,
) {
    private val originalBytes = originalArchive.copyOf()
    val entries: List<HwtEntryInfo> = Collections.unmodifiableList(entries.toList())

    /** Returns a defensive copy of the exact source package. */
    fun exportUnmodified(): ByteArray = originalBytes.copyOf()

    /** Reads one already-indexed entry without extracting any ZIP path to disk. */
    @Throws(HwtImportException::class)
    fun readEntry(name: String): ByteArray? {
        if (entries.none { it.name == name }) return null
        return try {
            ZipInputStream(ByteArrayInputStream(originalBytes)).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (entry.name == name) return readBoundedEntry(zip, entry, limits.maximumEntryBytes)
                    zip.closeEntry()
                }
                null
            }
        } catch (e: HwtImportException) {
            throw e
        } catch (e: Exception) {
            throw HwtImportException("Could not read HWT entry '$name'", e)
        }
    }

    private fun readBoundedEntry(input: InputStream, entry: ZipEntry, maximumBytes: Long): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var count = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            count += read
            if (count > maximumBytes) {
                throw HwtImportException("HWT entry '${entry.name}' exceeds the configured size limit")
            }
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }
}

/**
 * Performs bounded ZIP validation and preserves the original package for exact no-op export.
 * No archive entry is extracted to a filesystem path.
 */
class HwtArchiveImporter(
    private val limits: HwtImportLimits = HwtImportLimits(),
) {
    @Throws(HwtImportException::class)
    fun importArchive(source: ByteArray): HwtArchiveSnapshot = importArchive(ByteArrayInputStream(source))

    /** The caller retains ownership of [source]; this method does not close it. */
    @Throws(HwtImportException::class)
    fun importArchive(source: InputStream): HwtArchiveSnapshot {
        val original = readArchiveBytes(source)
        val tempFile = try {
            Files.createTempFile("facestudio-hwt-", ".zip")
        } catch (e: Exception) {
            throw HwtImportException("Could not create a temporary file for ZIP validation", e)
        }

        try {
            Files.write(tempFile, original)
            val entries = validateZip(tempFile)
            val required = REQUIRED_ENTRIES - entries.map { it.name }.toSet()
            if (required.isNotEmpty()) {
                throw HwtImportException("HWT package is missing required entries: ${required.sorted()}")
            }
            return HwtArchiveSnapshot(original, entries, limits)
        } catch (e: HwtImportException) {
            throw e
        } catch (e: Exception) {
            throw HwtImportException("Invalid HWT ZIP archive: ${e.message ?: e.javaClass.simpleName}", e)
        } finally {
            try {
                Files.deleteIfExists(tempFile)
            } catch (_: Exception) {
                // Temporary-file cleanup must not hide the actual import result.
            }
        }
    }

    private fun readArchiveBytes(source: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        var count = 0L
        try {
            while (true) {
                val read = source.read(buffer)
                if (read < 0) break
                count += read
                if (count > limits.maximumArchiveBytes) {
                    throw HwtImportException("HWT archive exceeds the configured compressed-size limit")
                }
                output.write(buffer, 0, read)
            }
        } catch (e: HwtImportException) {
            throw e
        } catch (e: Exception) {
            throw HwtImportException("Could not read HWT archive", e)
        }
        if (count == 0L) throw HwtImportException("HWT archive is empty")
        return output.toByteArray()
    }

    private fun validateZip(path: java.nio.file.Path): List<HwtEntryInfo> {
        val results = mutableListOf<HwtEntryInfo>()
        val seenNames = mutableSetOf<String>()
        var totalUncompressed = 0L

        ZipFile(path.toFile(), ZipFile.OPEN_READ).use { zip ->
            val entries = zip.entries()
            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (results.size >= limits.maximumEntryCount) {
                    throw HwtImportException("HWT archive has more than ${limits.maximumEntryCount} entries")
                }
                validateEntryName(entry.name)
                if (!seenNames.add(entry.name)) {
                    throw HwtImportException("HWT archive contains duplicate entry '${entry.name}'")
                }
                if (entry.size > limits.maximumEntryBytes) {
                    throw HwtImportException("HWT entry '${entry.name}' exceeds the configured size limit")
                }

                val crc = CRC32()
                var entryBytes = 0L
                zip.getInputStream(entry).use { input ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        entryBytes += read
                        totalUncompressed += read
                        if (entryBytes > limits.maximumEntryBytes) {
                            throw HwtImportException("HWT entry '${entry.name}' exceeds the configured size limit")
                        }
                        if (totalUncompressed > limits.maximumTotalUncompressedBytes) {
                            throw HwtImportException("HWT archive exceeds the total uncompressed-size limit")
                        }
                        crc.update(buffer, 0, read)
                    }
                }
                if (entry.size >= 0 && entry.size != entryBytes) {
                    throw HwtImportException("HWT entry '${entry.name}' has a size mismatch")
                }
                if (entry.crc >= 0 && entry.crc != crc.value) {
                    throw HwtImportException("HWT entry '${entry.name}' failed its CRC32 check")
                }
                results += HwtEntryInfo(
                    name = entry.name,
                    uncompressedBytes = entryBytes,
                    compressedBytes = entry.compressedSize,
                    crc32 = crc.value,
                    compressionMethod = entry.method,
                    isDirectory = entry.isDirectory,
                )
            }
        }
        return results
    }

    private fun validateEntryName(name: String) {
        if (name.isBlank() || name.startsWith('/') || '\\' in name ||
            (name.length >= 2 && name[0].isLetter() && name[1] == ':')
        ) {
            throw HwtImportException("HWT archive contains an unsafe entry path")
        }
        val normalized = name.removeSuffix("/")
        val segments = normalized.split('/')
        if (segments.any { it.isEmpty() || it == ".." || it == "." }) {
            throw HwtImportException("HWT archive contains an unsafe entry path '$name'")
        }
    }

    private companion object {
        val REQUIRED_ENTRIES = setOf(
            "description.xml",
            "preview/cover.jpg",
            "preview/icon_small.jpg",
            "com.huawei.watchface",
        )
    }
}
