package io.github.excusemi.pulsesquared.plugin.jsruntime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Base64

/** The signing of the app's signed files (the watch definitions): only the key's own signature verifies. */
class ChannelTest {
    private fun keys() = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()

    @Test fun onlyTheKeysOwnSignatureVerifies() {
        val k = keys(); val other = keys()
        val data = "index".toByteArray()
        val sig = Base64.getEncoder().encodeToString(Signature.getInstance("SHA256withECDSA").run { initSign(k.private); update(data); sign() })
        assertTrue(Channels.verify(data, sig, Base64.getEncoder().encodeToString(k.public.encoded)))
        assertFalse(Channels.verify(data, sig, Base64.getEncoder().encodeToString(other.public.encoded)))
        assertFalse(Channels.verify("other".toByteArray(), sig, Base64.getEncoder().encodeToString(k.public.encoded)))
    }

    @Test fun theOfficialKeyIsAValidPublicKey() {
        assertTrue(runCatching { java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(Base64.getDecoder().decode(Channels.OFFICIAL_KEY))) }.isSuccess)
        assertEquals("Official", PluginSource(PluginSource.Kind.CHANNEL, "Pulse Squared", Channels.OFFICIAL_ID).label)
    }
}
