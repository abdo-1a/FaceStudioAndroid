package com.facestudio.core.storage

import com.facestudio.core.model.ProjectSchemaVersion
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Result of upgrading a raw `project.json` payload to [ProjectSchemaVersion.CURRENT].
 */
data class MigrationResult(
    val fromVersion: Int,
    val toVersion: Int,
    val migratedJson: String,
    val appliedSteps: List<String>,
)

/**
 * Extensible schema migrator for `.fsproj` `project.json` payloads.
 * Handles legacy/missing `schemaVersion` (treated as v0 -> v1) and future versions
 * registered in [migrations].
 */
class ProjectSchemaMigrator(
    private val targetVersion: Int = ProjectSchemaVersion.CURRENT,
) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }

    private val migrations: Map<Int, (JsonObject) -> JsonObject> = mapOf(
        0 to { obj ->
            val updated = obj.toMutableMap()
            updated["schemaVersion"] = JsonPrimitive(1)
            if ("designer" !in updated) {
                updated["designer"] = JsonPrimitive("FaceStudio")
            }
            if ("deviceProfileId" !in updated) {
                updated["deviceProfileId"] = JsonPrimitive("huawei_watch_fit_5_pro")
            }
            JsonObject(updated)
        },
    )

    fun migrate(rawJson: String): MigrationResult {
        var obj = json.parseToJsonElement(rawJson).jsonObject
        val initialVersion = obj["schemaVersion"]?.jsonPrimitive?.intOrNull ?: 0
        if (initialVersion > targetVersion) {
            throw FsprojException(
                "Project schemaVersion $initialVersion is newer than supported version $targetVersion"
            )
        }

        var current = initialVersion
        val steps = mutableListOf<String>()
        while (current < targetVersion) {
            val step = migrations[current]
                ?: throw FsprojException("No migration path from schemaVersion $current to ${current + 1}")
            obj = step(obj)
            steps.add("v$current->v${current + 1}")
            current += 1
        }
        return MigrationResult(
            fromVersion = initialVersion,
            toVersion = current,
            migratedJson = json.encodeToString(JsonObject.serializer(), obj),
            appliedSteps = steps,
        )
    }
}
