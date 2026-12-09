package io.github.excusemi.pulsesquared.plugin.jsruntime

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** pulsesquared.d.ts is the rendering of the Kotlin definitions: UPDATE_DTS=1 writes it again after a change. */
class JsApiDtsTest {
    @Test fun theDtsFileMatchesTheKotlinDefinitions() {
        val file = File("pulsesquared.d.ts")
        if (System.getenv("UPDATE_DTS") == "1") file.writeText(JsApi.dts())
        assertEquals("pulsesquared.d.ts drifted from JsApi.kt / plugin-api: run the test with UPDATE_DTS=1", JsApi.dts(), file.readText())
    }
}
