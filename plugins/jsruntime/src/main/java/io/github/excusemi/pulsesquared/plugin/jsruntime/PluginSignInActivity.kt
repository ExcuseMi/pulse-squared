package io.github.excusemi.pulsesquared.plugin.jsruntime

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import timber.log.Timber

/**
 * Where the browser comes back after a plugin's sign-in (`pulsesquared://plugin-signin/<plugin id>?code=...`): the
 * answer goes to the waiting sign-in ([JsSignIn.shared]) and the app comes to the front. The address is never logged
 * (it holds the code).
 */
class PluginSignInActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handle(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        val uri = intent?.data?.toString().orEmpty()
        val plugin = intent?.data?.path.orEmpty().trim('/').take(40)
        val result = JsSignIn.shared.redirect(uri)
        Timber.tag(if (Manifest.validId(plugin)) plugin else "App").i("Plugin sign-in: answer for ${plugin.ifEmpty { "no plugin" }}: ${result.name.lowercase().replace('_', ' ')}")
        packageManager.getLaunchIntentForPackage(packageName)?.let { runCatching { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        finish()
    }
}
