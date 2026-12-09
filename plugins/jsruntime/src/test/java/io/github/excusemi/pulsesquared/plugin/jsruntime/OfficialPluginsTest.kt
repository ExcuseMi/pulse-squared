package io.github.excusemi.pulsesquared.plugin.jsruntime

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The JS plugins in plugins-js/ pass the same checks as any plugin of a repository. */
class OfficialPluginsTest {
    private val src = File("../../plugins-js")

    @Test fun everyOfficialPluginIsValid() = runBlocking {
        val tree = src.walkTopDown().filter { it.isFile }.associate { it.relativeTo(src).invariantSeparatorsPath to it.readBytes() }
        val scan = PluginTree.scan(tree)
        assertEquals(emptyList<ManifestError>(), scan.errors)
        assertTrue(scan.plugins.isNotEmpty())
        scan.plugins.forEach { p -> val r = PluginCheck.check(p.files, QuickJsEngine()); assertTrue(p.id + r.lines(), r.ok && r.undeclared.isEmpty()) }
    }
}
