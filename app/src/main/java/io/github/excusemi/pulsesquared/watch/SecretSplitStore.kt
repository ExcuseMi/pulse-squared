package io.github.excusemi.pulsesquared.watch

/**
 * The app's key-value store with the plugins' secrets (a key whose name says token or password: the Home Assistant
 * token, the MQTT password) kept in [secrets], a file outside Android's cloud backup, and everything
 * else in [main]. Reads, keys and writes see one store. Android-free.
 */
class SecretSplitStore(private val main: KeyValueStore, private val secrets: KeyValueStore) : KeyValueStore {
    override fun get(key: String): String? = if (isSecret(key)) secrets.get(key) else main.get(key)

    override fun put(key: String, value: String) {
        if (isSecret(key)) secrets.put(key, value) else main.put(key, value)
    }

    override fun delete(key: String) {
        if (isSecret(key)) secrets.delete(key) else main.delete(key)
    }

    override fun keys(): Set<String> = main.keys() + secrets.keys()

    override fun putAll(values: Map<String, String?>) {
        val (secret, plain) = values.entries.partition { isSecret(it.key) }
        secret.forEach { (k, v) -> if (v == null) secrets.delete(k) else secrets.put(k, v) }
        if (plain.isNotEmpty()) main.putAll(plain.associate { it.key to it.value })
    }

    companion object {
        /** The prefs file of the plugins' secrets; left out in backup_rules.xml and in the cloud section of data_extraction_rules.xml. */
        const val FILE = "plugin_secrets"

        /** A plugin's key (also the old Home Assistant layout "ha.") whose name says secret; a JS plugin's code never. */
        fun isSecret(key: String): Boolean =
            (key.startsWith("plugin.") || key.startsWith("ha.")) && !io.github.excusemi.pulsesquared.backup.ExportRules.isJsCode(key) &&
                io.github.excusemi.pulsesquared.events.EventRedaction.isSecretName(key.substringBefore('@'))
    }
}
