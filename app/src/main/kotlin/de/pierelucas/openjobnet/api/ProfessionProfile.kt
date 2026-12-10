package de.pierelucas.openjobnet.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

data class ProfessionOption(
    val id: String,
    val code: String,
    val name: String,
    val count: Int? = null,
    val children: List<ProfessionOption> = emptyList(),
) {
    val selectable: Boolean get() = code.length >= 5
}

data class ProfessionProfile(val values: JsonObject) {
    val occupations: List<JsonElement> get() = (objectAt("profession_groups")["vam"] as? JsonArray).orEmpty()
    val locations: List<JsonElement> get() = array("location_groups")
    val workingConditions: Set<Int> get() = array("working_conditions").mapNotNull { (it as? JsonPrimitive)?.intOrNull }.toSet()

    fun array(key: String) = (values[key] as? JsonArray).orEmpty()
    fun objectAt(key: String) = (values[key] as? JsonObject) ?: JsonObject(emptyMap())
    fun number(key: String) = (values[key] as? JsonPrimitive)?.intOrNull ?: 0
    fun checked(key: String, entry: String? = null, default: Boolean = false): Boolean {
        val value = if (entry == null) values[key] else objectAt(key)[entry]
        return when ((value as? JsonPrimitive)?.contentOrNull?.lowercase()) {
            "true", "1" -> true
            "false", "0" -> false
            else -> default
        }
    }

    fun set(key: String, value: JsonElement) = ProfessionProfile(JsonObject(values + (key to value)))

    fun changeOccupations(rows: List<JsonElement>) =
        set("profession_groups", JsonObject(objectAt("profession_groups") + ("vam" to JsonArray(rows))))

    fun addOccupation(option: ProfessionOption): ProfessionProfile {
        if (!option.selectable || occupations.size >= LIMIT || occupations.any { it.field("group") == option.code }) return this
        return changeOccupations(occupations + buildJsonObject {
            put("group", option.code)
            put("name", option.name)
            put("training", 0)
            put("rating", 0)
        })
    }

    fun setExperience(code: String, rating: Int): ProfessionProfile {
        if (rating !in 0..2) return this
        return changeOccupations(occupations.map { row ->
            if (row is JsonObject && row.field("group") == code) {
                JsonObject(row + ("rating" to JsonPrimitive(rating)))
            } else row
        })
    }

    fun addLocation(option: FilterOption): ProfessionProfile {
        if (locations.any { it.field("code") == option.id }) return this
        return set("location_groups", JsonArray(locations + buildJsonObject {
            put("code", option.id)
            put("name", option.name)
        }))
    }

    fun patchFrom(original: ProfessionProfile): JsonObject = JsonObject(
        values.filter { (key, _) -> key in editable && !matches(key, original) },
    )

    private fun matches(key: String, other: ProfessionProfile): Boolean {
        if (values[key] == other.values[key]) return true
        return when (key) {
            "working_conditions" -> workingConditions == other.workingConditions
            "ready_move", "ready_travel" -> number(key) == other.number(key)
            "temporary_work", "job_placement" -> checked(key) == other.checked(key)
            "job_levels", "management_levels" -> {
                val default = key == "job_levels"
                (objectAt(key).keys + other.objectAt(key).keys).all {
                    checked(key, it, default) == other.checked(key, it, default)
                }
            }
            "profession_groups" -> occupations.map(::selection).toSet() == other.occupations.map(::selection).toSet()
            "location_groups" -> locations.map { it.field("code") }.toSet() == other.locations.map { it.field("code") }.toSet()
            else -> false
        }
    }

    private fun selection(row: JsonElement) =
        Triple(row.field("group"), row.field("rating")?.toIntOrNull() ?: 0, row.field("training")?.toIntOrNull() ?: 0)

    companion object {
        const val LIMIT = 10
        private val editable = setOf(
            "profession_groups", "location_groups", "ready_move", "ready_travel", "working_conditions",
            "temporary_work", "job_placement", "management_levels", "job_levels",
        )
    }
}

internal fun JsonElement.field(name: String): String? =
    ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull

internal fun professionOptions(data: JsonElement): List<ProfessionOption> {
    val rows = data as? JsonArray ?: return emptyList()
    return rows.flatMap { row ->
        if (row is JsonArray) return@flatMap professionOptions(row)
        val code = row.field("code") ?: return@flatMap emptyList()
        val name = row.field("name")?.let(::htmlText) ?: return@flatMap emptyList()
        listOf(ProfessionOption(
            id = row.field("id").orEmpty(),
            code = code,
            name = name,
            count = row.field("count")?.toIntOrNull(),
            children = (row as? JsonObject)?.get("childs")?.let(::professionOptions).orEmpty(),
        ))
    }
}
