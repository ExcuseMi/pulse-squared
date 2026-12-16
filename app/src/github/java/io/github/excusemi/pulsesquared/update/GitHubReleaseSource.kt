package io.github.excusemi.pulsesquared.update

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * The github build's updates: the latest release of [repo] on GitHub (the releases API; drafts and pre-releases are
 * never the latest). What a release must hold (tools/release/publish-github.sh makes it so):
 * - the tag `v<versionName>`, versionName `0.1.<versionCode>`: the last number of the tag is the versionCode;
 * - one APK asset, `pulse-squared-<versionName>.apk` ([apkName]; a release with a single `.apk` asset also works);
 *   the foss APK next to it (`pulse-squared-<versionName>-foss.apk`, [FOSS_SUFFIX]) is never taken: it has no updater;
 * - its sha256: the asset `<apk name>.sha256` (sha256sum's line, or the bare hex), else a line of the release notes
 *   with the APK's name or "sha256" and the 64 hex digits.
 * A release without a checksum is refused (nothing downloads); a download link outside the repository's releases too.
 */
class GitHubReleaseSource(private val repo: String = REPO) : UpdateSource {
    override fun latest(fetchText: (String) -> String?, installedVersionCode: Int): SourceAnswer {
        val text = runCatching { fetchText(latestUrl(repo)) }.getOrNull() ?: return SourceAnswer.Failed("no answer from GitHub")
        val release = parse(text) ?: return SourceAnswer.Failed("the latest release is not readable")
        if (release.versionCode <= installedVersionCode) return SourceAnswer.NotNewer
        val apk = pickApk(release) ?: return SourceAnswer.Failed("the latest release has no APK", refused = true)
        if (!apk.url.startsWith("https://github.com/$repo/releases/download/")) {
            return SourceAnswer.Failed("the APK is not one of the repository's releases", refused = true)
        }
        val sha = checksum(release, apk, fetchText) ?: return SourceAnswer.Failed("the release names no sha256 for ${apk.name}", refused = true)
        return SourceAnswer.Newest(UpdateInfo(release.versionCode, release.versionName, apk.url, sha, release.notes.take(MAX_NOTES)))
    }

    data class Asset(val name: String, val url: String)
    data class Release(val tag: String, val versionCode: Int, val versionName: String, val notes: String, val assets: List<Asset>)

    companion object {
        const val REPO = "ExcuseMi/pulse-squared"
        val LATEST_URL = latestUrl(REPO)
        private const val MAX_NOTES = 300
        private val HEX = Regex("\\b([0-9a-fA-F]{64})\\b")
        private val TAG = Regex("^v?(\\d+(?:\\.\\d+)*)$")

        fun latestUrl(repo: String) = "https://api.github.com/repos/$repo/releases/latest"

        /** The foss build's APK name ends so: the updater never installs it over this build. */
        const val FOSS_SUFFIX = "-foss.apk"

        /** The APK's name for [versionName]. */
        fun apkName(versionName: String) = "pulse-squared-$versionName.apk"

        /** The releases API's answer for one release; null when it is not one or its tag holds no versionCode. */
        fun parse(json: String): Release? = runCatching {
            val o: JsonObject = JsonParser.parseString(json).asJsonObject
            fun JsonObject.s(k: String) = get(k)?.takeIf { it.isJsonPrimitive }?.asString
            if (o.get("draft")?.asBoolean == true || o.get("prerelease")?.asBoolean == true) return null
            val tag = o.s("tag_name") ?: return null
            val versionName = TAG.find(tag.trim())?.groupValues?.get(1) ?: return null
            val code = versionName.substringAfterLast('.').toIntOrNull()?.takeIf { it > 0 } ?: return null
            val assets = o.getAsJsonArray("assets")?.mapNotNull { a ->
                val ao = a.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
                val name = ao.s("name") ?: return@mapNotNull null
                val url = ao.s("browser_download_url") ?: return@mapNotNull null
                Asset(name, url)
            }.orEmpty()
            Release(tag, code, versionName, o.s("body").orEmpty(), assets)
        }.getOrNull()

        /** The release's APK: `pulse-squared-<versionName>.apk`, else its only `.apk` asset that is not the foss one. */
        fun pickApk(release: Release): Asset? = pickApk(release.assets, release.versionName)

        private fun pickApk(assets: List<Asset>, versionName: String? = null): Asset? {
            val apks = assets.filter {
                it.name.endsWith(".apk", ignoreCase = true) && !it.name.endsWith(FOSS_SUFFIX, ignoreCase = true) && it.url.startsWith("https://")
            }
            return versionName?.let { v -> apks.firstOrNull { it.name == apkName(v) } } ?: apks.singleOrNull()
        }

        /** The sha256 of [apk]: its `.sha256` asset, else the release text. Lowercase hex, or null. */
        fun checksum(release: Release, apk: Asset, fetchText: (String) -> String?): String? {
            release.assets.firstOrNull { it.name.equals(apk.name + ".sha256", ignoreCase = true) && it.url.startsWith("https://") }?.let { a ->
                val text = runCatching { fetchText(a.url) }.getOrNull() ?: return null
                return HEX.find(text)?.groupValues?.get(1)?.lowercase()
            }
            return fromBody(release.notes, apk.name)
        }

        /**
         * A line of the release text that holds one 64 hex digit value: first one that names [apkName], else one about
         * sha256 that names no other APK (the foss APK's line never stands in for this one).
         */
        fun fromBody(body: String, apkName: String): String? {
            fun sha(line: String) = HEX.find(line)?.groupValues?.get(1)?.lowercase()
            val lines = body.lineSequence().toList()
            lines.filter { apkName in it }.firstNotNullOfOrNull(::sha)?.let { return it }
            return lines.filter { (it.contains("sha256", ignoreCase = true) || it.contains("sha-256", ignoreCase = true)) && !it.contains(".apk", ignoreCase = true) }
                .firstNotNullOfOrNull(::sha)
        }
    }

}
