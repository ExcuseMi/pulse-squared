package io.github.excusemi.pulsesquared.plugin.jsruntime

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The files for a plugin repository, kept in the repo (`folder/`) so they can be copied from there:
 * UPDATE_DTS=1 writes them again after a change. The schemas name exactly the fields the parsers accept.
 */
class FolderDocsTest {
    @Test fun theRepoCopyMatchesWhatTheAppWrites() {
        val dir = File("folder")
        PluginDocs.files().forEach { (name, text) ->
            val f = File(dir, name)
            if (System.getenv("UPDATE_DTS") == "1") { dir.mkdirs(); f.writeText(text) }
            assertEquals("folder/$name drifted from PluginDocs.kt: run the test with UPDATE_DTS=1", text, f.readText())
        }
    }

    @Test fun theSchemasNameTheFieldsTheParsersAccept() {
        fun props(json: String) = JsonParser.parseString(json).asJsonObject.getAsJsonObject("properties")
        assertEquals(ManifestParser.FIELDS, props(PluginDocs.manifestSchema()).keySet())
        assertEquals(ManifestParser.PERMISSION_FIELDS, props(PluginDocs.manifestSchema()).getAsJsonObject("permissions").getAsJsonObject("properties").keySet())
        assertEquals(PackParser.FIELDS, props(PluginDocs.packSchema()).keySet())
        fun item(json: String, f: String) = props(json).getAsJsonObject(f).getAsJsonObject("items").getAsJsonObject("properties").keySet()
        assertEquals(SettingField.FIELDS, item(PluginDocs.manifestSchema(), "settings"))
        // per_watch and shared are for a plugin's own settings only.
        assertEquals(SettingField.FIELDS - SettingField.PER_WATCH - SettingField.SHARED, item(PluginDocs.packSchema(), "variables"))
    }
}
