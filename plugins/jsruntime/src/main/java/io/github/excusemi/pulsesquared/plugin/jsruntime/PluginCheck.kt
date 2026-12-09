package io.github.excusemi.pulsesquared.plugin.jsruntime

/** A JS plugin's files: `manifest.yaml` and its code files by name. */
data class PluginFiles(val files: Map<String, String>) {
    val manifestText: String? get() = files[Manifest.FILE]
    fun code(m: Manifest): String? = files[m.main]
}

/**
 * What "Check" says: the manifest's and the code's errors (file, line, field), the events the code listens to, the
 * actions it calls (read from the code) and how both compare with the manifest's permissions.
 */
data class CheckReport(
    val manifest: Manifest?,
    val errors: List<ManifestError>,
    val listens: Set<String> = emptySet(),
    val calls: Set<String> = emptySet(),
) {
    val ok: Boolean get() = errors.isEmpty()
    val undeclared: List<String> get() = manifest?.let { m -> (listens.filter { !it.startsWith(JsMessages.KIND_PREFIX) && it !in m.events && it !in JsTexts.LOCALE_KINDS && it !in JsUi.KINDS }.map { Manifest.EVENT_PREFIX + it } +
        listens.filter { it.startsWith(JsMessages.KIND_PREFIX) && it.removePrefix(JsMessages.KIND_PREFIX) !in m.listens }.map { JsMessages.LISTEN_PREFIX + it.removePrefix(JsMessages.KIND_PREFIX) } + calls.filter { it !in m.actions }) }.orEmpty()

    /** The report's lines in the language of [words]; the errors themselves and the names from the code stay as they are. */
    fun lines(words: Words = Words.ENGLISH): List<String> = buildList {
        if (errors.isNotEmpty()) errors.forEach { add(it.toString()) } else add(words.tr("check_no_errors"))
        if (manifest != null && errors.isEmpty()) {
            add(words.tr("check_listens", "list" to listens.ifEmpty { setOf(words.tr("check_nothing")) }.joinToString()))
            add(words.tr("check_calls", "list" to calls.ifEmpty { setOf(words.tr("check_nothing")) }.joinToString()))
            undeclared.forEach { add(words.tr("check_undeclared", "what" to it)) }
        }
    }
}

object PluginCheck {
    /** watch.notify and watch.rhythm (a pattern of notifications) both need watch.notify. */
    private val NOTIFY = Regex("""\bwatch\s*\.\s*(notify|rhythm)\s*\(""")
    private val PHONE_NOTIFY = Regex("""\bphone\s*\.\s*notify\s*\(""")
    private val SET_LITERAL = Regex("""\bwatch\s*\.\s*setSetting\s*\(\s*['"]([a-z0-9_.]+)['"]""")
    private val SET_ANY = Regex("""\bwatch\s*\.\s*setSetting\s*\(""")

    /** Parses the manifest, runs the code's top level in a fresh context (no actions run) and reads the calls. */
    suspend fun check(files: PluginFiles, engine: JsEngine, limits: JsLimits = JsLimits()): CheckReport {
        val text = files.manifestText ?: return CheckReport(null, listOf(ManifestError(Manifest.FILE, null, null, "missing")))
        val m = when (val r = ManifestParser.parse(text)) {
            is ManifestResult.Invalid -> return CheckReport(null, r.errors)
            is ManifestResult.Ok -> r.manifest
        }
        val code = files.code(m) ?: return CheckReport(m, listOf(ManifestError(m.main, null, null, "missing (manifest.yaml main)")))
        val kinds = linkedSetOf<String>()
        val bridge = object : JsBridge {
            override fun listen(kind: String) { kinds += kind }
            override fun act(name: String, argsJson: String) = throw JsRefused("no actions at the top level: call them in a handler")
            override fun log(text: String) {}
            // The top level may declare timers and MQTT subscriptions: checked for their form, nothing runs or is kept.
            private var n = 0
            override fun timer(kind: String, value: String): String = JsTimers.parse((++n).toString(), kind, value).id
            override fun after(ms: String): String = throw JsRefused("after(): only inside a handler or timer, not at the top level")
            override fun service(name: String, argsJson: String): String = when (name) {
                "mqtt.subscribe" -> "{\"value\":\"c${++n}\"}"
                "mqtt.connected", "mqtt.hasWill" -> "{\"value\":false}"
                "storage.keys" -> "{\"keys\":[]}"
                JsState.NAME -> "{\"watches\":[]}"
                else -> "{}"
            }
        }
        val modules = JsModules.modules(files.files)
        val loadError = runCatching { engine.create(limits, bridge).use { it.load(code, m.main, modules) } }.exceptionOrNull()
        val errors = mutableListOf<ManifestError>()
        if (loadError != null) {
            val msg = loadError.message ?: loadError.javaClass.simpleName
            val line = Regex(Regex.escape(m.main) + """:(\d+)""").find(msg)?.groupValues?.get(1)?.toIntOrNull()
            errors += ManifestError(m.main, line, null, msg)
        }
        val calls = linkedSetOf<String>()
        // The calls of every file it may import too.
        val all = modules.values.joinToString("\n").ifEmpty { code }
        if (NOTIFY.containsMatchIn(all)) calls += JsApi.NOTIFY
        if (PHONE_NOTIFY.containsMatchIn(all)) calls += JsApi.PHONE_NOTIFY
        SET_LITERAL.findAll(all).forEach { calls += JsApi.permissionOf(JsApi.SET_SETTING, it.groupValues[1]) }
        val dynamic = SET_ANY.findAll(all).count() - SET_LITERAL.findAll(all).count()
        if (dynamic > 0) errors += ManifestError(m.main, null, null, "watch.setSetting needs the setting key as a text in quotes")
        errors += JsTexts.badFiles(files)
        if (m.uses.isNotEmpty()) {
            val vars = PluginSettings.of(m, files.files).variables.map { it.key }.toSet()
            m.uses.filter { it !in vars }.forEach { errors += ManifestError(Manifest.FILE, null, "uses", "$it: not a variable of the pack's ${PackParser.FILE}") }
        }
        kinds.filter { it.startsWith(JsMessages.KIND_PREFIX) && !JsMessages.validName(it.removePrefix(JsMessages.KIND_PREFIX)) }.forEach { errors += ManifestError(m.main, null, null, "on(): not a message name $it") }
        kinds.filter { k -> !k.startsWith(JsMessages.KIND_PREFIX) && k !in JsTexts.LOCALE_KINDS && k != JsCalendar.SOON && k !in JsUi.KINDS && io.github.excusemi.pulsesquared.plugin.api.EventKind.entries.none { it.name == k } }.forEach { errors += ManifestError(m.main, null, null, "on(): unknown event kind $it") }
        return CheckReport(m, errors, kinds, calls)
    }
}
