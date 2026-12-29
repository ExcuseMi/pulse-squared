package io.github.excusemi.pulsesquared.update

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.os.Build
import io.github.excusemi.pulsesquared.BuildConfig
import io.github.excusemi.pulsesquared.log.AppLog
import io.github.excusemi.pulsesquared.log.LogSource
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Where "Switch to stable" is, as its dialog shows it. */
sealed interface StableState {
    /** No dialog. */
    data object Idle : StableState
    data object Looking : StableState
    /** [info] can be installed over this build; [mobileData]: the download would use a metered network, and the dialog says so. */
    data class Offer(val info: UpdateInfo, val mobileData: Boolean) : StableState
    /** The newest stable release, [version], is older than this build. */
    data class Older(val version: String) : StableState
    /** GitHub did not answer, or has no stable release that can be installed. */
    data object NoRelease : StableState
    /** A build made on a computer: no updates. */
    data object LocalBuild : StableState
    data class Downloading(val version: String, val percent: Int) : StableState
    data class Failed(val why: Why) : StableState
    /** Another install runs. */
    data object Busy : StableState
    data class Installing(val version: String) : StableState

    enum class Why { NETWORK, WIFI_GONE, CHECKSUM, OTHER_KEY }
}

/** What an APK says it is: its package, versionCode and the SHA-256 of its signing certificates. */
data class ApkIdentity(val packageName: String, val versionCode: Long, val certificates: Set<String>) {
    companion object {
        /** The APK in [file]; null when Android cannot read it. */
        fun of(context: Context, file: File): ApkIdentity? = runCatching {
            read { flags -> context.packageManager.getPackageArchiveInfo(file.path, flags) }
        }.getOrNull()

        /** This app as it is installed. */
        fun ofThisApp(context: Context): ApkIdentity? = runCatching {
            read { flags -> context.packageManager.getPackageInfo(context.packageName, flags) }
        }.getOrNull()

        /** Some Android versions leave the new signing info of a file empty: the old field then. */
        @Suppress("DEPRECATION")
        private fun read(info: (Int) -> PackageInfo?): ApkIdentity? {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val p = info(PackageManager.GET_SIGNING_CERTIFICATES)
                val signers = p?.signingInfo?.apkContentsSigners?.map { sha256(it.toByteArray()) }?.toSet().orEmpty()
                if (p != null && signers.isNotEmpty()) return ApkIdentity(p.packageName, p.longVersionCode, signers)
            }
            val p = info(PackageManager.GET_SIGNATURES) ?: return null
            val signers = p.signatures?.map { sha256(it.toByteArray()) }?.toSet().orEmpty()
            val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) p.longVersionCode else p.versionCode.toLong()
            return ApkIdentity(p.packageName, code, signers).takeIf { signers.isNotEmpty() }
        }

        private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}

/**
 * "Switch to stable" (Settings > About, the testing build only): the newest stable release, as the github build reads
 * it ([GitHubReleaseSource]: never a pre-release, never the foss APK), installed over this build. Only when it is not
 * older: Android takes the same versionCode or a higher one. [look] asks, [take] downloads after the person's tap,
 * checks the file (its checksum, then that it is this app signed with this app's key) and hands it to the updater's
 * own install. The file lies in a folder of its own, so the ordinary check neither replaces nor removes it. Blocking,
 * no Android: tests run it without a network.
 */
class StableSwitch(
    private val installed: Int,
    private val dir: File,
    private val fetchText: (String) -> String?,
    /** Downloads the address into the file; told the percent, stops on its false. */
    private val download: (String, File, (Int) -> Boolean) -> Boolean,
    private val identity: (File) -> ApkIdentity?,
    private val thisApp: () -> ApkIdentity?,
    private val metered: () -> Boolean,
    private val installRuns: () -> Boolean,
    /** The updater's install ([Updater.installChosen]); false when another install runs. */
    private val install: (File, UpdateInfo) -> Boolean,
    private val log: (String) -> Unit,
    private val localBuild: Boolean = false,
    private val source: UpdateSource = GitHubReleaseSource(),
) {
    private val _state = MutableStateFlow<StableState>(StableState.Idle)
    val state: StateFlow<StableState> = _state

    private val runs = AtomicBoolean()
    @Volatile private var cancelled = false

    /** The dialog was closed: what runs stops, nothing installs. */
    fun cancel() {
        cancelled = true
        _state.value = StableState.Idle
    }

    /** An answer was read: its dialog closes. An install that started goes on. */
    fun hide() { if (!runs.get()) _state.value = StableState.Idle }

    /** Asks for the newest stable release and says what can be done with it. */
    fun look() = once {
        if (localBuild) return@once end(StableState.LocalBuild, "a local build has no updates")
        _state.value = StableState.Looking
        // 0: also an older release is named, for the line that says from which version on it goes.
        val answer = runCatching { source.latest(fetchText, 0) }.getOrElse { SourceAnswer.Failed("no answer from GitHub") }
        if (cancelled) return@once
        val info = (answer as? SourceAnswer.Newest)?.info
            ?: return@once end(StableState.NoRelease, "no stable release to install (${(answer as? SourceAnswer.Failed)?.reason ?: "none"})")
        if (info.versionCode < installed) end(StableState.Older(info.versionName), "the newest stable ${info.versionName} is older than this build ($installed), nothing downloaded")
        else end(StableState.Offer(info, metered()), "${info.versionName} can be installed over this build ($installed), offered")
    }

    /** The person's tap on "Download and install" of [offer]. */
    fun take(offer: StableState.Offer) = once {
        val info = offer.info
        val v = info.versionName
        if (installRuns()) return@once end(StableState.Busy, "$v not downloaded, another install runs")
        // The network changed since the dialog came: said first.
        if (metered() && !offer.mobileData) return@once end(StableState.Offer(info, mobileData = true), "$v not downloaded yet, the network is metered now and the dialog says so")
        _state.value = StableState.Downloading(v, 0)
        var wifiGone = false
        // The updater's own check of a download, for this one release; one lower, so the same versionCode counts too.
        val result = UpdateCheck(dir, installed - 1, fetchText, { url, to ->
            download(url, to) { percent ->
                wifiGone = !offer.mobileData && metered()
                if (cancelled || wifiGone) false
                else { if (percent > 0) _state.value = StableState.Downloading(v, percent); true }
            }
        }).run(UpdateSource { _, _ -> SourceAnswer.Newest(info) })
        if (cancelled) {
            _state.value = StableState.Idle
            return@once log("Switch to stable: $v cancelled, nothing installed")
        }
        val file = when (result) {
            is CheckResult.Ready -> result.file
            is CheckResult.Refused -> return@once end(StableState.Failed(StableState.Why.CHECKSUM), "$v refused, ${result.reason}")
            else -> return@once if (wifiGone) end(StableState.Failed(StableState.Why.WIFI_GONE), "$v download stopped, the phone left Wi-Fi")
                else end(StableState.Failed(StableState.Why.NETWORK), "$v download failed")
        }
        val problem = problem(identity(file), thisApp(), info.versionCode)
        if (problem != null) {
            file.delete()
            return@once end(StableState.Failed(StableState.Why.OTHER_KEY), "$v refused and deleted, $problem")
        }
        _state.value = StableState.Installing(v)
        if (install(file, info)) log("Switch to stable: $v downloaded and checked, its install starts")
        else end(StableState.Busy, "$v not installed, another install runs")
    }

    private fun end(state: StableState, line: String) {
        _state.value = state
        log("Switch to stable: $line")
    }

    private fun once(block: () -> Unit) {
        if (!runs.compareAndSet(false, true)) return
        cancelled = false
        try { block() } finally { runs.set(false) }
    }

    companion object {
        /** Pure: why [apk] is not this app's own ([app]) release [versionCode]; null: it is. */
        fun problem(apk: ApkIdentity?, app: ApkIdentity?, versionCode: Int): String? = when {
            apk == null -> "the file is not a readable app"
            app == null -> "this app's own signing certificate could not be read"
            apk.packageName != app.packageName -> "the file is another app"
            apk.versionCode != versionCode.toLong() -> "the file is build ${apk.versionCode}, not $versionCode"
            apk.certificates != app.certificates -> "the file is signed with another certificate"
            else -> null
        }

        @Volatile private var live: StableSwitch? = null
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** The app's one, over the updater's network, folder and install. */
        fun of(context: Context): StableSwitch = live ?: synchronized(this) { live ?: make(context.applicationContext).also { live = it } }

        fun look(context: Context) { of(context).let { s -> scope.launch { s.look() } } }

        fun take(context: Context, offer: StableState.Offer) { of(context).let { s -> scope.launch { s.take(offer) } } }

        private fun make(app: Context) = StableSwitch(
            installed = BuildConfig.VERSION_CODE,
            dir = Updater.chosenDir(app),
            fetchText = Updater::fetchText,
            download = { url, to, percent ->
                var last = -1
                Updater.download(url, to) { done, all ->
                    val p = if (all > 0) (done * 100 / all).toInt().coerceIn(0, 100) else 0
                    // Each percent once; without a length each MB, so a lost Wi-Fi still stops it.
                    val step = if (all > 0) p else (done shr 20).toInt()
                    if (step == last) true else { last = step; percent(p) }
                }
            },
            identity = { ApkIdentity.of(app, it) },
            thisApp = { ApkIdentity.ofThisApp(app) },
            // Not known counts as metered: said before the download.
            metered = { runCatching { app.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered }.getOrDefault(true) },
            installRuns = { Updater.otherInstallRuns(app) },
            install = { file, info -> Updater.installChosen(app, file, info) },
            log = { AppLog.log(LogSource.App, it) },
            localBuild = BuildConfig.LOCAL_BUILD,
        )
    }
}
