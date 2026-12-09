package io.github.excusemi.pulsesquared.catalog

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The colour variants in the watch definitions: checked like the rest, layered like the rest. */
class WatchVariantsTest {
    private val builtIn = File("src/main/assets/${FamilyProfiles.ASSET}").readText()
    private val profiles = FamilyProfiles.parse(builtIn)

    @Test fun theBuiltInFamiliesHaveVariants() {
        val gbx = FamilyProfiles.family(profiles, "CASIO GBX-H5600")!!
        assertTrue(gbx.variants.any { it.code == "GBX-H5600KI-5" })
        assertEquals(emptyList<String>(), WatchVariants.problems(profiles))
    }

    // The Dutch model picker once showed "Black": every built-in colour has its Dutch name.
    @Test fun everyBuiltInColourHasADutchName() {
        val missing = profiles.flatMap { f -> f.variants.filter { it.nameNl.isNullOrBlank() }.map { it.code } }
        assertEquals(emptyList<String>(), missing)
    }

    @Test fun theSchemaCheckCoversVariants() {
        val bad = builtIn
            .replace("\"code\": \"GBX-H5600-2\"", "\"code\": \"GBX-H5600-1\"")
            .replace("\"code\": \"DW-H5600-7\"", "\"code\": \"GW-B5600-7\"")
            .replace("\"#7FA7D9\"", "\"blue\"")
            .replace("\"name\": \"White\"", "\"name\": \"\"")
        val p = FamilyProfiles.problems(FamilyProfiles.parse(bad))
        assertTrue(p.toString(), p.any { "variant GBX-H5600-1: listed twice" in it })
        assertTrue(p.toString(), p.any { "GW-B5600-7: the code does not name the family" in it })
        assertTrue(p.toString(), p.any { "colour accent \"blue\" is not #RRGGBB" in it })
        assertTrue(p.toString(), p.any { "no colour name" in it })
    }

    @Test fun aBadVariantInALayerLeavesTheLayerOut() {
        val user = """{"schema":1,"kind":"watch-families","families":[{"id":"gbx_h5600","variants":[
            {"code":"GBX-H5600-9","name":"Yellow","colors":{"case":"#FFFF00","bezel":"#FFFF00","band":"#FFFF00","dial":"#FFFF00","accent":"nope"}}]}]}"""
        val (kept, why) = FamilyProfiles.layered(builtIn, user = user)
        assertEquals(why.toString(), 1, why.size)
        assertEquals(profiles, kept)
    }

    @Test fun aLayerReplacesAVariantByCodeAndAddsNewOnes() {
        val official = """{"schema":1,"kind":"watch-families","families":[{"id":"gbx_h5600","variants":[
            {"code":"GBX-H5600-1","name":"Jet black","colors":{"case":"#000000","bezel":"#000000","band":"#000000","dial":"#AAAAAA","accent":"#888888"}},
            {"code":"GBX-H5600-9","name":"Yellow","edition":"Limited","colors":{"case":"#FFEE00","bezel":"#FFEE00","band":"#FFEE00","dial":"#AAAAAA","accent":"#222222"}}]}]}"""
        val (layered, why) = FamilyProfiles.layered(builtIn, official)
        assertEquals(emptyList<String>(), why)
        val v = FamilyProfiles.family(layered, "GBX-H5600")!!.variants
        assertEquals(listOf("GBX-H5600-1", "GBX-H5600-2", "GBX-H5600KI-5", "GBX-H5600-9"), v.map { it.code })
        assertEquals("Jet black", v.first().name)
        assertEquals("the measurements stay", Gathering.MANUAL, FamilyProfiles.family(layered, "GBX-H5600")!!.of("blood_oxygen")?.gathering)
    }
}
