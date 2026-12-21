package io.github.excusemi.pulsesquared.update

import com.google.gson.JsonObject
import com.google.gson.JsonParser

/**
 * Updates from GitHub releases of [repo] (the releases API). Two kinds, one per build:
 *
 * The github build: the latest release (drafts and pre-releases are never the latest). What it must hold
 * (tools/release/publish-github.sh makes it so):
 * - the tag `v<versionName>`, versionName `0.1.<versionCode>`: the last number of the tag is the versionCode;
 * - one APK asset, `pulse-squared-<versionName>.apk` ([apkName]; a release with a single `.apk` asset also works);
 *   the foss APK next to it (`pulse-squared-<versionName>-foss.apk`, [FOSS_SUFFIX]) is never taken: it has no updater;
 * - its sha256: the asset `<apk name>.sha256` (sha256sum's line, or the bare hex), else a line of the release notes
 *   with the APK's name or "sha256" and the 64 hex digits.
 *
 * The beta build ([testing]): the one rolling pre-release with the tag [TESTING_TAG], read by its tag (a pre-release is
 * taken here). Its tag moves with each beta, so the versionCode is in the APK's name: `pulse-squared-testing-<versionCode>.apk`
 * ([testingApkName]), its sha256 as above (tools/release/publish-testing.sh makes it so).
 *
 * A release without a checksum is refused (nothing downloads); a download link outside the repository's releases too.
 */
class GitHubReleaseSource(private val repo: String = REPO, private val tag: String? = null) : UpdateSource {
    /** The API address this source reads. */
    val url: String get() = if (tag == null) latestUrl(repo) else tagUrl(repo, tag)

    override fun latest(fetchText: (String) -> String?, installedVersionCode: Int): SourceAnswer {
        val text = runCatching { fetchText(url) }.getOrNull() ?: return SourceAnswer.Failed("no answer from GitHub")
        val release = (if (tag == null) parse(text) else parseTagged(text, tag))
            ?: return SourceAnswer.Failed(if (tag == null) "the latest release is not readable" else "the $tag release is not readable")
        if (release.versionCode <= installedVersionCode) return SourceAnswer.NotNewer
        val apk = (if (tag == null) pickApk(release) else pickTaggedApk(release, tag))
            ?: return SourceAnswer.Failed(if (tag == null) "the latest release has no APK" else "the $tag release has no APK", refused = true)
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

        /** The beta build's rolling pre-release. */
        const val TESTING_TAG = "testing"

        fun tagUrl(repo: String, tag: String) = "https://api.github.com/repos/$repo/releases/tags/$tag"

        /** The beta build's source: the pre-release [TESTING_TAG] of [repo]. */
        fun testing(repo: String = REPO) = GitHubReleaseSource(repo, TESTING_TAG)

        /** The APK's name in the release [tag] for [versionCode]: the tag moves, so the name carries the versionCode. */
        fun testingApkName(versionCode: Int, tag: String = TESTING_TAG) = "pulse-squared-$tag-$versionCode.apk"

        private fun taggedApk(tag: String) = Regex("^pulse-squared-${Regex.escape(tag)}-(\\d+)\\.apk$")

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
            Release(tag, code, versionName, o.s("body").orEmpty(), assets(o))
        }.getOrNull()

        /**
         * The release [tag] as the API answers for it, pre-release or not (a draft is never taken): its versionCode is
         * the highest of its APK names ([testingApkName]), versionName `0.1.<versionCode>`; null without such an APK.
         */
        fun parseTagged(json: String, tag: String): Release? = runCatching {
            val o: JsonObject = JsonParser.parseString(json).asJsonObject
            if (o.get("draft")?.asBoolean == true) return null
            if (o.get("tag_name")?.takeIf { it.isJsonPrimitive }?.asString?.trim() != tag) return null
            val assets = assets(o)
            val name = taggedApk(tag)
            val code = assets.filter { it.url.startsWith("https://") }
                .mapNotNull { name.find(it.name)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { c -> c > 0 } }.maxOrNull() ?: return null
            Release(tag, code, "0.1.$code", o.get("body")?.takeIf { it.isJsonPrimitive }?.asString.orEmpty(), assets)
        }.getOrNull()

        /** The APK of the release [tag] for its versionCode ([testingApkName]); no other APK of it is ever taken. */
        fun pickTaggedApk(release: Release, tag: String): Asset? =
            release.assets.firstOrNull { it.name == testingApkName(release.versionCode, tag) && it.url.startsWith("https://") }

        private fun assets(o: JsonObject): List<Asset> = o.getAsJsonArray("assets")?.mapNotNull { a ->
            val ao = a.takeIf { it.isJsonObject }?.asJsonObject ?: return@mapNotNull null
            val name = ao.get("name")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
            val url = ao.get("browser_download_url")?.takeIf { it.isJsonPrimitive }?.asString ?: return@mapNotNull null
            Asset(name, url)
        }.orEmpty()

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
