package io.github.excusemi.pulsesquared

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import dagger.hilt.android.AndroidEntryPoint
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import io.github.excusemi.pulsesquared.theme.PulseSquaredTheme
import io.github.excusemi.pulsesquared.ui.common.AppSnackbar
import io.github.excusemi.pulsesquared.ui.common.IWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.common.LocalWatchFeatureManager
import io.github.excusemi.pulsesquared.ui.common.PopupMessageReceiver
import io.github.excusemi.pulsesquared.utils.BluetoothHelper
import io.github.excusemi.pulsesquared.utils.CheckPermissions
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    @Inject
    lateinit var watchFeatureManager: IWatchFeatureManager

    @Inject
    lateinit var pluginHub: io.github.excusemi.pulsesquared.plugins.PluginHub

    /** The plugins' permission requests, one at a time: each answer goes back to the plugin that asked. */
    private val pluginAsks = io.github.excusemi.pulsesquared.plugins.PermissionQueue<io.github.excusemi.pulsesquared.plugins.PluginHub.PermissionRequest>()

    private val application: GShockApplication
        get() = applicationContext as GShockApplication
    private lateinit var bluetoothHelper: BluetoothHelper

    // Before Android 13 the app's own language choice is applied here (AppLanguage); newer phones do it themselves.
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(io.github.excusemi.pulsesquared.i18n.AppLanguage.wrap(newBase))
    }

    override fun onStart() {
        super.onStart()
        // A new release shows soon after the app comes to the front, not only at the next periodic check.
        io.github.excusemi.pulsesquared.flavor.Flavor.updates.onForeground(applicationContext)
    }

    override fun onResume() {
        super.onResume()
        // A permission granted or revoked in the system settings shows when the app is back in front.
        pluginHub.refreshPermissions()
        pluginHub.refreshDependencies()
        io.github.excusemi.pulsesquared.wakeup.FullScreenWatch.check(this, "app back")
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        io.github.excusemi.pulsesquared.runlocation.LiveWorkoutOpen.onIntent(intent)
        io.github.excusemi.pulsesquared.wakeup.WakeUpOpen.onIntent(intent)
        io.github.excusemi.pulsesquared.ui.today.TodayOpen.onIntent(this, intent)
        takeImport(intent)
    }

    /** A link or JSON file to import: read off the main thread, then its preview opens over the app. */
    private fun takeImport(intent: android.content.Intent?) {
        if (intent == null || !io.github.excusemi.pulsesquared.setupimport.SetupImport.isImport(intent)) return
        val app = applicationContext
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            io.github.excusemi.pulsesquared.setupimport.SetupImport.text(app, intent)?.let(io.github.excusemi.pulsesquared.setupimport.SetupImport::offer)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        setupGlobalExceptionHandler()
        enableEdgeToEdge()
        val tapped = io.github.excusemi.pulsesquared.ui.today.TodayOpen.unused(intent, savedInstanceState)
        io.github.excusemi.pulsesquared.runlocation.LiveWorkoutOpen.onIntent(tapped)
        io.github.excusemi.pulsesquared.wakeup.WakeUpOpen.onIntent(tapped)
        io.github.excusemi.pulsesquared.ui.today.TodayOpen.onCreate(this, intent, savedInstanceState)
        // Once per intent: not again when the activity is made anew over the same one.
        if (savedInstanceState == null) takeImport(intent)
        // The watch opened last shows, not the watch list. Also in a new process with the state of an activity Android
        // ended: which watch was open is not in it.
        val firstOfProcess = started.compareAndSet(false, true)
        if (savedInstanceState == null || firstOfProcess) io.github.excusemi.pulsesquared.session.OpenedWatch.openAtStart()

        val requestBluetoothLauncher =
            registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
                bluetoothHelper.handleBluetoothResult(result.resultCode)
            }

        // Plugins' permissions: only the activity can ask (runtime permissions, or a plugin's own screen such as Health Connect's).
        lateinit var ask: (io.github.excusemi.pulsesquared.plugins.PluginHub.PermissionRequest) -> Unit
        // How long the answer took: one back at once was not asked (the system denies by itself after earlier denials).
        var askedAt = 0L
        val answered = { failed: Throwable? ->
            val (done, next) = pluginAsks.answered()
            done?.let { pluginHub.permissionsAnswered(it.pluginId, android.os.SystemClock.elapsedRealtime() - askedAt, failed) }
            next?.let(ask)
        }
        val pluginPermissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answered(null) }
        val pluginPermissionScreen = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { answered(null) }
        ask = { r ->
            askedAt = android.os.SystemClock.elapsedRealtime()
            runCatching { if (r.intent != null) pluginPermissionScreen.launch(r.intent) else pluginPermissions.launch(r.permissions.toTypedArray()) }
                .onFailure { answered(it) }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
                pluginHub.permissionRequests.collect { r -> pluginAsks.offer(r)?.let(ask) }
            }
        }

        bluetoothHelper =
            BluetoothHelper(
                context = this,
                activity = this,
                requestBluetooth = requestBluetoothLauncher,
                onBluetoothEnabled = {},
                onBluetoothNotEnabled = {
                    AppSnackbar(getString(R.string.bluetooth_is_not_enabled))
                    lifecycleScope.launch { kotlinx.coroutines.delay(3_000L); finish() }
                }
            )

        setContent {
            // The watch drawings' LCD shows the phone's time (screenshots and previews leave it unset: a fixed time).
            CompositionLocalProvider(
                LocalWatchFeatureManager provides watchFeatureManager,
                io.github.excusemi.pulsesquared.ui.devices.LocalLcdClock provides io.github.excusemi.pulsesquared.ui.devices.PhoneClock,
            ) {
                PulseSquaredTheme {
                    var isInitialized by remember { mutableStateOf(false) }

                    CheckPermissions {
                        LaunchedEffect(Unit) {
                            if (!isInitialized) {
                                bluetoothHelper.turnOnBLE {
                                    application.init()
                                    isInitialized = true
                                }
                            }
                        }

                        if (isInitialized) {
                            Scaffold(
                                modifier = Modifier.fillMaxSize(),
                                contentWindowInsets =
                                    androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)
                            ) { contentPadding ->
                                Surface(
                                    modifier = Modifier.fillMaxSize(),
                                    color = MaterialTheme.colorScheme.background
                                ) {
                                    AppNavigationHost(contentPadding)
                                    PopupMessageReceiver()
                                    io.github.excusemi.pulsesquared.ui.setupimport.SetupImportHost()
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        /** An activity was made in this process. */
        private val started = java.util.concurrent.atomic.AtomicBoolean(false)

        /** The uncaught-exception handler is installed once per process. */
        internal val handlerInstalled = java.util.concurrent.atomic.AtomicBoolean(false)

        internal fun setupGlobalExceptionHandler() {
            // Once per process: each new activity wrapped the handler again (the chain grew, every error logged again).
            if (!handlerInstalled.compareAndSet(false, true)) return
            val defaultHandler = Thread.getDefaultUncaughtExceptionHandler()

            Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
                try {
                    Timber.e(throwable, "Uncaught exception on thread: ${thread.name}")
                } catch (e: Exception) {
                    Timber.e(e, "Failed to log uncaught exception")
                } finally {
                    defaultHandler?.uncaughtException(thread, throwable)
                }
            }

            Timber.i("Global exception handler installed")
        }
    }
}
