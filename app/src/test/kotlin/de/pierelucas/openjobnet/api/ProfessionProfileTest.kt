package de.pierelucas.openjobnet.api

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.Assert.*
import org.junit.Test

class ProfessionProfileTest {
    @Test
    fun patchContainsOnlyChangedMatchingFieldsAndPreservesLegacyData() {
        val original = ProfessionProfile(objectFrom(
            """{"email":"private@example.org","free_defined_jobagent":[{"existing":"preserve"}],"profession_groups":{"other":[1],"vam":[{"group":"63301","rating":2,"training":1,"name":"Service"}]},"ready_move":0,"working_conditions":["1","2"]}""",
        ))
        val updated = original.addOccupation(ProfessionOption("5", "26212", "Bauelektrik"))
            .set("ready_move", JsonPrimitive(1))
            .set("email", JsonPrimitive("ignore@example.org"))
        val patch = updated.patchFrom(original)
        assertEquals(setOf("profession_groups", "ready_move"), patch.keys)
        assertEquals(original.occupations.single(), updated.occupations.first())
        val rated = updated.setExperience("63301", 1).occupations.first()
        assertEquals("1", rated.field("rating"))
        assertEquals("1", rated.field("training"))
        assertEquals(original.objectAt("profession_groups")["other"], updated.objectAt("profession_groups")["other"])
        assertEquals(setOf(1, 2), updated.workingConditions)
        assertEquals(updated, updated.addOccupation(ProfessionOption("5", "26212", "Bauelektrik")))
        assertTrue(original.patchFrom(original).isEmpty())
    }

    @Test
    fun selectionEnforcesLimitAndRejectsCategories() {
        val empty = ProfessionProfile(JsonObject(emptyMap()))
        assertEquals(empty, empty.addOccupation(ProfessionOption("1", "3", "Bau")))
        val full = (1..11).fold(empty) { profile, index ->
            profile.addOccupation(ProfessionOption("$index", "${10000 + index}", "Beruf $index"))
        }
        assertEquals(ProfessionProfile.LIMIT, full.occupations.size)
    }

    @Test
    fun catalogUsesVerifiedPostAndParsesNestedBranchResponse() = runBlocking {
        MockWebServer().use { server ->
            server.start()
            server.enqueue(MockResponse.Builder().body(
                """[[{"id":21,"code":"26","name":"Elektroberufe","childs":[{"id":22,"code":"26212","name":"Fachkräfte","count":20}]}]]""",
            ).build())
            val client = JobnetClient(baseUrl = server.url("/v1/").toString())
            val options = client.professionCatalog("mi", "Elektriker", "1", setOf(2), false)
            assertFalse(options.single().selectable)
            assertTrue(options.single().children.single().selectable)
            val request = server.takeRequest()
            assertEquals("POST", request.method)
            assertEquals("/v1/professions/vam", request.url.encodedPath)
            assertNull(request.headers["Authorization"])
            val body = objectFrom(request.body?.utf8().orEmpty())
            assertEquals("Elektriker", body.field("filter"))
            assertEquals("1", body.field("parent_id"))
            assertEquals("[2]", body["filter_cb[]"].toString())
        }
    }

    private fun objectFrom(json: String) = Json.parseToJsonElement(json) as JsonObject
}
