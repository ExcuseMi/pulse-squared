package io.github.excusemi.pulsesquared.catalog

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import io.github.excusemi.pulsesquared.plugin.jsruntime.Channels
import io.github.excusemi.pulsesquared.plugin.jsruntime.Fetch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** The signed definitions channel: only a newer valid set signed with the key is taken; else the set in use stays. */
@RunWith(RobolectricTestRunner::class)
class DefinitionsUpdateTest {
    private val gen = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }
    private val keys = gen.generateKeyPair()
    private val other = gen.generateKeyPair()
    private val key = Base64.getEncoder().encodeToString(keys.public.encoded)
    private val url = "https://defs.test/pulsesquared/definitions/index.json"
    private val served = mutableMapOf<String, ByteArray>()
    private val fetch = Fetch { u, max -> served[u]?.takeIf { it.size <= max } }
    private val builtIn = File("src/main/assets/${FamilyProfiles.ASSET}").readText()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val official get() = FamilyProfiles.officialFile(context)

    @Before @After fun clean() { official.delete(); FamilyProfiles.reload() }

    private fun sign(data: ByteArray, k: PrivateKey) =
        Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run { initSign(k); update(data); sign() })

    private fun version(v: Int, text: String = builtIn) = text.replace("\"version\": 1,", "\"version\": $v,")

    /** Serves [text] as [version] with a signed index; [sha] and [signer] can lie. */
    private fun publish(version: Int, text: String = version(version), sha: String? = null, signer: PrivateKey? = keys.private) {
        served["https://defs.test/pulsesquared/definitions/watch-families-$version.json"] = text.toByteArray()
        val index = """{"kind":"watch-definitions","version":$version,"url":"watch-families-$version.json","sha256":"${sha ?: Channels.sha256(text.toByteArray())}"}""".toByteArray()
        served[url] = index
        if (signer == null) served.remove("$url.sig") else served["$url.sig"] = sign(index, signer).toByteArray()
    }

    private fun check() = WatchDefinitions.checkOnce(builtIn, official, fetch, url, key).also { FamilyProfiles.reload() }

    /** A new variant only the channel's set has. */
    private val yellow = builtIn.replace("{ \"code\": \"GBX-H5600-1\",",
        "{ \"code\": \"GBX-H5600-9\", \"name\": \"Yellow\", \"colors\": { \"case\": \"#FFEE00\", \"bezel\": \"#FFEE00\", \"band\": \"#FFEE00\", \"dial\": \"#AAAAAA\", \"accent\": \"#222222\" } },\n        { \"code\": \"GBX-H5600-1\",")
    private val withYellow = version(2, yellow)

    private fun gbxCodes() = FamilyProfiles.family(FamilyProfiles.get(context), "GBX-H5600")!!.variants.map { it.code }

    @Test fun aNewerValidSetIsTakenAndUsedAtOnce() {
        assertFalse("GBX-H5600-9" in gbxCodes())
        publish(2, withYellow)
        assertEquals(DefinitionsCheck.Taken(2, withYellow), check())
        assertEquals(withYellow, official.readText())
        assertTrue("GBX-H5600-9" in gbxCodes())
        assertEquals(DefinitionsCheck.UpToDate(2), check())
    }

    @Test fun anOlderUnsignedTamperedOrInvalidSetIsRefusedAndTheLastGoodOneStays() {
        publish(3, version(3, yellow))
        assertTrue(check() is DefinitionsCheck.Taken)
        val good = official.readText()
        fun refused(why: String) {
            val r = check()
            assertTrue("$r", r is DefinitionsCheck.Refused && why in r.reason)
            assertEquals(good, official.readText())
            assertTrue("GBX-H5600-9" in gbxCodes())
        }
        publish(2); refused("older than 3")
        publish(4, signer = null); refused("not signed")
        publish(4, signer = other.private); refused("signature")
        publish(4, sha = "0".repeat(64)); refused("not the one the signed index names")
        // The index is signed, then the set changed on the server.
        publish(4); served["https://defs.test/pulsesquared/definitions/watch-families-4.json"] = version(5).toByteArray(); refused("not the one")
        publish(4, version(4).replace("\"schema\": 1,", "\"schema\": 9,")); refused("schema 9 is newer")
        publish(4, version(4).replace("\"kind\": \"watch-families\"", "\"kind\": \"faces\"")); refused("not a watch families file")
        publish(4, version(4).replace("\"id\": \"dw_h5600\"", "\"id\": \"dw-h5600\"")); refused("families missing: dw_h5600")
        publish(4, version(4).replace("\"press\": \"C\"", "\"press\": \"E\"")); refused("button E")
        publish(4, version(3)); refused("says version 3")
        publish(4, "not json"); refused("")
    }

    /** The set check refuses a set no newer than the one in use on its own, whatever the index said. */
    @Test fun theSetCheckRefusesASetNoNewerThanTheOneInUse() {
        assertEquals("version 1 is not newer than 1 in use", FamilyProfiles.refusal(builtIn, 1, builtIn, null))
        assertEquals("version 2 is not newer than 2 in use", FamilyProfiles.refusal(version(2), 2, builtIn, version(2)))
        assertEquals(null, FamilyProfiles.refusal(version(3), 3, builtIn, version(2)))
    }

    @Test fun withNoNetworkTheBundledSetWorks() {
        served.clear()
        assertTrue(check() is DefinitionsCheck.Unreachable)
        assertFalse(official.exists())
        val gbx = FamilyProfiles.family(FamilyProfiles.get(context), "CASIO GBX-H5600")!!
        assertEquals("3586", gbx.module)
        assertEquals(FamilyProfiles.parse(builtIn), FamilyProfiles.get(context))
    }

    @Test fun anOfficialSetNoNewerThanTheBuiltInIsLeftOut() {
        official.parentFile!!.mkdirs()
        official.writeText(yellow)
        assertFalse("GBX-H5600-9" in gbxCodes())
    }

    /** Run with DEFINITIONS_CHANNEL_DIR=<publish.py --definitions --out DIR>, or a copy of the live channel. */
    @Test fun aPublishedChannelIsTakenThroughTheAppsFetchPathWithTheOfficialKey() {
        val dir = System.getenv("DEFINITIONS_CHANNEL_DIR")?.let(::File)
        assumeTrue(dir != null)
        val live = Fetch { u, max -> File(dir, u.removePrefix(DefinitionsUpdate.URL.substringBeforeLast('/') + "/")).takeIf { it.isFile }?.readBytes()?.takeIf { it.size <= max } }
        val published = FamilyProfiles.version(File(dir, "index.json").readText().let { Regex("\"url\": \"([^\"]+)\"").find(it)!!.groupValues[1] }.let { File(dir, it).readText() })
        val r = WatchDefinitions.checkOnce(version(0), official, live)
        assertEquals(published, (r as DefinitionsCheck.Taken).version)
    }
}
