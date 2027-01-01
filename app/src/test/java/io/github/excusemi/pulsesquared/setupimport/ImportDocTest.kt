package io.github.excusemi.pulsesquared.setupimport

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.watch.WatchStore
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * docs/IMPORT.md and docs/import.schema.json say what the app reads: every example there passes the schema, reads
 * without a part left out and applies; every setting and condition the page names is one the app takes.
 */
class ImportDocTest {
    private val doc = File("../docs/IMPORT.md").readText()
    private val schema = JsonParser.parseString(File("../docs/import.schema.json").readText()).asJsonObject

    private fun examples(): List<String> = Regex("```json\\n(.*?)```", RegexOption.DOT_MATCHES_ALL).findAll(doc).map { it.groupValues[1] }
        .filter { it.contains("\"pulse_squared_import\"") }.toList()

    @Test fun everyExampleValidatesReadsAndApplies() {
        val all = examples()
        assertTrue("examples in IMPORT.md: ${all.size}", all.size >= 3)
        all.forEachIndexed { i, text ->
            val json = JsonParser.parseString(text)
            assertEquals("example ${i + 1} against the schema", emptyList<String>(), Schema(schema).check(json))
            val kv = SetupApplyTest.Mem()
            val places = PhonePlaces(kotlin.io.path.createTempFile("places", ".json").toFile().also { it.delete() })
            var n = 0
            val state = SetupImportTestState.of(WatchStore(kv), places, "W1", { "area:${++n}" })
            val plan = (SetupFormat.read(text, state) as SetupRead.Ok).plan
            assertEquals("example ${i + 1} left out", emptyList<Skipped>(), plan.skipped)
            assertTrue(plan.changes.isNotEmpty())
            assertEquals(plan.changes.size, SetupApply(kv, places).apply(plan, plan.all()).done.size)
            // The same through the link.
            assertEquals(json, JsonParser.parseString(SetupLink.decode(SetupLink.of(text))))
        }
    }

    @Test fun whatThePageNamesIsWhatTheAppTakes() {
        val ids = Regex("^\\| (`[a-z_]+`(?:, `[a-z_]+`)*) \\|", RegexOption.MULTILINE).findAll(doc.substringAfter("Setting ids and values").substringBefore("## only_when"))
            .flatMap { Regex("`([a-z_]+)`").findAll(it.groupValues[1]).map { m -> m.groupValues[1] } }.toList()
        assertTrue("settings named: ${ids.size}", ids.size >= 15)
        assertEquals("settings the page names that the app does not take", emptyList<String>(), ids.filter { it !in SetupFormat.SETTABLE })
        val defs = schema.getAsJsonObject("\$defs")
        fun enum(def: String) = defs.getAsJsonObject(def).getAsJsonObject("properties").getAsJsonObject("type").getAsJsonArray("enum").map { it.asString }.toSet()
        assertEquals(SetupFormat.CONDITIONS.keys, enum("condition"))
        io.github.excusemi.pulsesquared.notifications.BuzzPattern.BUILT_IN.let { all ->
            assertEquals(all.toSet() + io.github.excusemi.pulsesquared.notifications.BuzzPattern.OLD, schema.getAsJsonObject("\$defs").getAsJsonObject("pattern").getAsJsonArray("enum").map { it.asString }.toSet())
            all.forEach { assertTrue("$it on IMPORT.md", doc.contains("`$it`")) }
        }
        SetupFormat.CONDITIONS.keys.forEach { assertTrue("$it on IMPORT.md", doc.contains("`$it`")) }
        assertFalse("the old watch button part is gone from the page", doc.contains("watch_button"))
    }

    @Test fun theSchemaRefusesAnUnknownField() {
        val bad = JsonParser.parseString("""{"pulse_squared_import":2,"places":[{"name":"Work","lat":1,"lon":2,"token":"abc"}]}""")
        assertTrue(Schema(schema).check(bad).isNotEmpty())
    }

    /** The part of JSON Schema the schema file uses: $ref, type, const, enum, required, properties, additionalProperties, items, bounds, pattern. */
    private class Schema(private val root: JsonObject) {
        fun check(e: JsonElement): List<String> = mutableListOf<String>().also { check(e, root, "$", it) }

        private fun check(e: JsonElement, s: JsonObject, at: String, out: MutableList<String>) {
            s.get("\$ref")?.asString?.let { ref -> return check(e, root.getAsJsonObject("\$defs").getAsJsonObject(ref.removePrefix("#/\$defs/")), at, out) }
            s.get("const")?.let { if (it != e) out += "$at: not $it" }
            s.getAsJsonArray("anyOf")?.let { a -> if (a.none { v -> mutableListOf<String>().also { check(e, v.asJsonObject, at, it) }.isEmpty() }) out += "$at: none of anyOf" }
            s.getAsJsonArray("enum")?.let { if (it.none { v -> v == e }) out += "$at: $e not in $it" }
            s.get("type")?.let { t ->
                val types = if (t.isJsonArray) t.asJsonArray.map { it.asString } else listOf(t.asString)
                if (types.none { typeOf(e, it) }) { out += "$at: not $types"; return }
            }
            if (e.isJsonPrimitive && e.asJsonPrimitive.isNumber) {
                s.get("minimum")?.let { if (e.asDouble < it.asDouble) out += "$at: below ${it.asDouble}" }
                s.get("maximum")?.let { if (e.asDouble > it.asDouble) out += "$at: above ${it.asDouble}" }
            }
            if (e.isJsonPrimitive && e.asJsonPrimitive.isString) {
                s.get("pattern")?.let { if (!Regex(it.asString).containsMatchIn(e.asString)) out += "$at: does not match ${it.asString}" }
                s.get("minLength")?.let { if (e.asString.length < it.asInt) out += "$at: too short" }
                s.get("maxLength")?.let { if (e.asString.length > it.asInt) out += "$at: too long" }
            }
            if (e.isJsonArray) {
                s.get("minItems")?.let { if (e.asJsonArray.size() < it.asInt) out += "$at: too few items" }
                s.getAsJsonObject("items")?.let { item -> e.asJsonArray.forEachIndexed { i, x -> check(x, item, "$at[$i]", out) } }
            }
            if (e.isJsonObject) {
                val o = e.asJsonObject
                s.getAsJsonArray("required")?.forEach { if (!o.has(it.asString)) out += "$at: no ${it.asString}" }
                val props = s.getAsJsonObject("properties")
                val extra = s.get("additionalProperties")
                o.entrySet().forEach { (k, v) ->
                    val p = props?.getAsJsonObject(k)
                    when {
                        p != null -> check(v, p, "$at.$k", out)
                        extra != null && extra.isJsonPrimitive && !extra.asBoolean -> out += "$at: unknown $k"
                        extra != null && extra.isJsonObject -> check(v, extra.asJsonObject, "$at.$k", out)
                    }
                }
            }
        }

        private fun typeOf(e: JsonElement, t: String): Boolean = when (t) {
            "object" -> e.isJsonObject
            "array" -> e.isJsonArray
            "string" -> e.isJsonPrimitive && e.asJsonPrimitive.isString
            "boolean" -> e.isJsonPrimitive && e.asJsonPrimitive.isBoolean
            "number" -> e.isJsonPrimitive && e.asJsonPrimitive.isNumber
            "integer" -> e.isJsonPrimitive && e.asJsonPrimitive.isNumber && e.asDouble % 1.0 == 0.0
            else -> false
        }
    }
}
