package io.github.excusemi.pulsesquared.conditions

import android.content.Context
import io.github.excusemi.pulsesquared.phoneevents.PhoneEventsRuntime
import io.github.excusemi.pulsesquared.phoneevents.PhonePlaces
import io.github.excusemi.pulsesquared.phoneevents.PhoneSource
import io.github.excusemi.pulsesquared.providers.core.FactStore
import io.github.excusemi.pulsesquared.providers.core.ProviderRegistry
import io.github.excusemi.pulsesquared.smartalarm.SmartAlarmRunner

/** What a value rules page gives its editor: the places, the phone sources that are off, the providers' facts. */
object RuleContext {
    private val PHONE_SOURCES = listOf(PhoneSource.SLEEP, PhoneSource.DRIVING, PhoneSource.HOME, PhoneSource.DND)

    /** [WhenUi] of [feature] without a choice (each rule brings its own). Reads stores: not on the main thread. */
    fun base(context: Context, feature: WhenFeature, rules: List<Rule> = emptyList()): WhenUi {
        val sources = runCatching { PhoneEventsRuntime.settings(context) }.getOrNull()
        val off = PHONE_SOURCES.filter { s -> sources?.state(s)?.on != true }
        val facts = if (ConditionKind.PROVIDER_FACT !in feature.allowed) emptyList() else runCatching {
            val reg = ProviderRegistry.app
            FactRows.of(reg.refresh().let { reg.conditions() }, FactStore.app.all.value, Rule(rules.flatMap { it.all }), System.currentTimeMillis())
        }.getOrDefault(emptyList())
        return WhenUi(feature, WhenChoice(on = true), SmartAlarmRunner.live != null,
            places = runCatching { PhonePlaces.of(context).all() }.getOrDefault(emptyList()), sourcesOff = off,
            notInBuild = io.github.excusemi.pulsesquared.phoneevents.SensingSupport.missing(), facts = facts,
            weekend = io.github.excusemi.pulsesquared.watch.AppStores.phoneNotifications(context).weekend(io.github.excusemi.pulsesquared.session.ScreenWatch.key()))
    }
}
