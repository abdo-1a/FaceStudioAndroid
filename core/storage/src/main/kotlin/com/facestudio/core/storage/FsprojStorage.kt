package com.facestudio.core.storage

import com.facestudio.core.model.ProjectSchemaVersion
import com.facestudio.core.model.WatchfaceProject
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.ByteArrayOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

class FsprojException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

@Serializable
data class FsprojManifest(
    val format: String = "fsproj",
    val schemaVersion: Int = ProjectSchemaVersion.CURRENT,
    val projectId: String,
    val projectJsonSha256: String,
    val assetChecksums: Map<String, String> = emptyMap(),
)

data class LoadedFsproj(
    val project: WatchfaceProject,
    val manifest: FsprojManifest,
    val assets: Map<String, ByteArray>,
    val migration: MigrationResult,
)

/**
 * Validates archive entry paths and project internal integrity.
 */
object ProjectIntegrityValidator {
    fun validateSafeArchivePath(rawPath: String): String {
        val normalized = rawPath.replace('\\', '/')
        if (normalized.isBlank() ||
            normalized.startsWith("/") ||
            normalized.contains('\u0000') ||
            Regex("^[a-zA-Z]:").containsMatchIn(normalized)
        ) {
            throw FsprojException("Unsafe archive path: '$rawPath'")
        }
        val segments = normalized.split("/")
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) {
            throw FsprojException("Path traversal or invalid segment in archive path: '$rawPath'")
        }
        return normalized
    }

    fun validateProject(project: WatchfaceProject): List<String> {
        val errors = mutableListOf<String>()
        val duplicateLayers = project.layers.groupBy { it.id }.filter { it.value.size > 1 }.keys
        if (duplicateLayers.isNotEmpty()) {
            errors.add("Duplicate layer IDs: ${duplicateLayers.sorted()}")
        }
        val duplicateAssets = project.assets.groupBy { it.id }.filter { it.value.size > 1 }.keys
        if (duplicateAssets.isNotEmpty()) {
            errors.add("Duplicate asset IDs: ${duplicateAssets.sorted()}")
        }
        val assetIds = project.assets.map { it.id }.toSet()
        project.layers.forEach { layer ->
            val aid = layer.assetId
            if (aid != null && aid !in assetIds) {
                errors.add("Layer '${layer.id}' references missing asset '$aid'")
            }
        }
        project.assets.forEach { asset ->
            runCatching { validateSafeArchivePath(asset.archivePath) }
                .onFailure { errors.add("Asset '${asset.id}': ${it.message}") }
        }
        return errors
    }

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }
}

/**
 * Safe reader/writer for independent `.fsproj` project archives.
 *
 * Guarantees:
 * - Atomic save via sibling temp file + move.
 * - Zip-Slip / Path Traversal protection on every entry.
 * - Bounded decompression size to defend against malformed archives.
 * - SHA-256 integrity checks for `project.json` and every bundled asset.
 * - Automatic schema migration via [ProjectSchemaMigrator].
 */
class FsprojStorage(
    private val migrator: ProjectSchemaMigrator = ProjectSchemaMigrator(),
    private val maxEntryBytes: Long = 64L * 1024L * 1024L,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
    }

    companion object {
        const val MANIFEST_ENTRY = "manifest.json"
        const val PROJECT_ENTRY = "project.json"
    }

    fun save(
        project: WatchfaceProject,
        assetBytesByPath: Map<String, ByteArray>,
        targetFile: Path,
    ) {
        val validationErrors = ProjectIntegrityValidator.validateProject(project)
        if (validationErrors.isNotEmpty()) {
            throw FsprojException("Project integrity validation failed: ${validationErrors.joinToString("; ")}")
        }

        val normalizedAssets = linkedMapOf<String, ByteArray>()
        assetBytesByPath.forEach { (path, bytes) ->
            val safe = ProjectIntegrityValidator.validateSafeArchivePath(path)
            normalizedAssets[safe] = bytes
        }

        val projectJsonBytes = json.encodeToString(project).toByteArray(Charsets.UTF_8)
        val manifest = FsprojManifest(
            schemaVersion = project.schemaVersion,
            projectId = project.id,
            projectJsonSha256 = ProjectIntegrityValidator.sha256Hex(projectJsonBytes),
            assetChecksums = normalizedAssets.mapValues { ProjectIntegrityValidator.sha256Hex(it.value) },
        )
        val manifestBytes = json.encodeToString(manifest).toByteArray(Charsets.UTF_8)

        val parent = targetFile.toAbsolutePath().parent
        if (parent != null) {
            Files.createDirectories(parent)
        }
        val tmpFile = Files.createTempFile(parent, "fsproj-", ".tmp")
        try {
            ZipOutputStream(Files.newOutputStream(tmpFile)).use { zos ->
                writeEntry(zos, MANIFEST_ENTRY, manifestBytes)
                writeEntry(zos, PROJECT_ENTRY, projectJsonBytes)
                normalizedAssets.forEach { (safePath, bytes) ->
                    writeEntry(zos, safePath, bytes)
                }
            }
            try {
                Files.move(tmpFile, targetFile, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(tmpFile, targetFile, StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (exc: Exception) {
            Files.deleteIfExists(tmpFile)
            throw exc
        }
    }

    fun load(sourceFile: Path): LoadedFsproj {
        if (!Files.isRegularFile(sourceFile)) {
            throw FsprojException("Project file does not exist: $sourceFile")
        }

        val entries = linkedMapOf<String, ByteArray>()
        ZipInputStream(Files.newInputStream(sourceFile)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val safeName = ProjectIntegrityValidator.validateSafeArchivePath(entry.name)
                if (!entry.isDirectory) {
                    if (safeName in entries) {
                        throw FsprojException("Duplicate archive entry: '$safeName'")
                    }
                    entries[safeName] = readBounded(zis, safeName)
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }

        val manifestBytes = entries[MANIFEST_ENTRY]
            ?: throw FsprojException("Missing $MANIFEST_ENTRY in .fsproj archive")
        val projectBytes = entries[PROJECT_ENTRY]
            ?: throw FsprojException("Missing $PROJECT_ENTRY in .fsproj archive")

        val manifest = json.decodeFromString<FsprojManifest>(manifestBytes.toString(Charsets.UTF_8))
        if (manifest.format != "fsproj") {
            throw FsprojException("Unsupported archive format: '${manifest.format}'")
        }
        val actualProjectSha = ProjectIntegrityValidator.sha256Hex(projectBytes)
        if (actualProjectSha != manifest.projectJsonSha256) {
            throw FsprojException("Checksum mismatch for $PROJECT_ENTRY")
        }

        val assets = linkedMapOf<String, ByteArray>()
        entries.forEach { (name, bytes) ->
            if (name != MANIFEST_ENTRY && name != PROJECT_ENTRY) {
                assets[name] = bytes
            }
        }
        manifest.assetChecksums.forEach { (path, expectedSha) ->
            val actualBytes = assets[path]
                ?: throw FsprojException("Missing asset referenced in manifest: '$path'")
            val actualSha = ProjectIntegrityValidator.sha256Hex(actualBytes)
            if (actualSha != expectedSha) {
                throw FsprojException("Checksum mismatch for asset '$path'")
            }
        }

        val migration = migrator.migrate(projectBytes.toString(Charsets.UTF_8))
        val project = json.decodeFromString<WatchfaceProject>(migration.migratedJson)
        val validationErrors = ProjectIntegrityValidator.validateProject(project)
        if (validationErrors.isNotEmpty()) {
            throw FsprojException("Loaded project failed integrity validation: ${validationErrors.joinToString("; ")}")
        }

        return LoadedFsproj(
            project = project,
            manifest = manifest,
            assets = assets,
            migration = migration,
        )
    }

    private fun writeEntry(zos: ZipOutputStream, name: String, bytes: ByteArray) {
        val entry = ZipEntry(name)
        zos.putNextEntry(entry)
        zos.write(bytes)
        zos.closeEntry()
    }

    private fun readBounded(zis: ZipInputStream, entryName: String): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = zis.read(buf)
            if (read == -1) break
            total += read
            if (total > maxEntryBytes) {
                throw FsprojException("Archive entry '$entryName' exceeds max allowed size ($maxEntryBytes bytes)")
            }
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}
