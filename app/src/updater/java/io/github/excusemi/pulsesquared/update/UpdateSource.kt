package io.github.excusemi.pulsesquared.update

/** What a source said about the newest build. */
sealed interface SourceAnswer {
    /** Nothing to check (no channel set). */
    data object NoChannel : SourceAnswer

    /** The newest build the source offers; [UpdateCheck] compares it with the installed one. */
    data class Newest(val info: UpdateInfo) : SourceAnswer

    /** The source saw itself that its newest build is not newer than the installed one. */
    data object NotNewer : SourceAnswer

    /** No usable answer: [refused] when the source answered with something not taken (shown), else tried again later. */
    data class Failed(val reason: String, val refused: Boolean = false) : SourceAnswer
}

/**
 * Where the updater learns of the newest build. Each build names its own in [UpdateSources]: the testing build the
 * repository's pre-release "testing", the github build its latest release ([GitHubReleaseSource]); [ChannelSource]
 * reads an update.json channel.
 */
fun interface UpdateSource {
    /** One look with [fetchText] (null: failed); [installedVersionCode] lets a source skip reads only an update needs. */
    fun latest(fetchText: (String) -> String?, installedVersionCode: Int): SourceAnswer
}

/** An update.json channel ([UpdateManifest]) at [url]; blank: no checks. */
class ChannelSource(private val url: String) : UpdateSource {
    override fun latest(fetchText: (String) -> String?, installedVersionCode: Int): SourceAnswer {
        if (url.isBlank()) return SourceAnswer.NoChannel
        val text = runCatching { fetchText(url) }.getOrNull() ?: return SourceAnswer.Failed("no answer from the update channel")
        val info = UpdateManifest.parse(text) ?: return SourceAnswer.Failed("update.json is not readable")
        return SourceAnswer.Newest(info)
    }
}
