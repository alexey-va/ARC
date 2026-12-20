package ru.arc.util

import com.google.gson.JsonParseException
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import ru.arc.common.ServerLocation
import ru.arc.common.locationpools.LocationPool
import ru.arc.jobs.JobTarget

class CommonTest {
    @Test
    fun `a legacy pool without locations remains editable across compact and pretty saves`() {
        val location = ServerLocation("survival", "world", -17.5, 65.0, 0.5, 90f, -15f)
        for ((reader, writer) in listOf(Common.gson to Common.prettyGson, Common.prettyGson to Common.gson)) {
            val pool = reader.fromJson("""{"id":"spawn"}""", LocationPool::class.java)
            assertTrue(pool.isEmpty)
            pool.addLocation(location, 2.5)
            assertTrue(pool.isDirty)

            val json = writer.toJson(pool)
            assertEquals(writer === Common.prettyGson, '\n' in json)
            val restored = reader.fromJson(json, LocationPool::class.java)
            assertEquals("spawn", restored.id)
            assertFalse(restored.isDirty)
            val entry = restored.getWeightedLocations().single()
            assertEquals(location, entry.value)
            assertEquals(2.5, entry.weight)
            assertTrue(restored.removeLocation(location))
            assertTrue(restored.isEmpty)
        }
    }

    @Test
    fun `malformed job targets cannot silently turn a job boost into a global boost`() {
        for (codec in listOf(Common.gson, Common.prettyGson)) {
            assertEquals(JobTarget.All, codec.fromJson("{}", JobTarget::class.java))
            assertEquals(JobTarget.Specific("Miner"), codec.fromJson("""{"name":"Miner"}""", JobTarget::class.java))
            for (invalid in listOf("""{"name":42}""", "true", "[]")) {
                assertThrows(JsonParseException::class.java) { codec.fromJson(invalid, JobTarget::class.java) }
            }
        }
    }
}
