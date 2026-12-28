package io.github.excusemi.pulsesquared.ui.routine

import android.content.Context
import io.github.excusemi.pulsesquared.R
import io.github.excusemi.pulsesquared.messages.ChannelKind
import io.github.excusemi.pulsesquared.messages.ChannelSetup
import io.github.excusemi.pulsesquared.messages.HaNotifyChannel
import io.github.excusemi.pulsesquared.messages.HttpChannel
import io.github.excusemi.pulsesquared.messages.HttpReply
import io.github.excusemi.pulsesquared.messages.HttpRequest
import io.github.excusemi.pulsesquared.messages.HttpTransport
import io.github.excusemi.pulsesquared.messages.MessageChannel
import io.github.excusemi.pulsesquared.messages.MessageStep
import io.github.excusemi.pulsesquared.messages.SmsChannel
import io.github.excusemi.pulsesquared.messages.SmsPort
import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.providers.builtin.email.EmailChannel
import io.github.excusemi.pulsesquared.routine.builtin.BuiltinRoutines
import io.github.excusemi.pulsesquared.routine.live.AppRoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.Arg
import io.github.excusemi.pulsesquared.routine.model.Call
import io.github.excusemi.pulsesquared.routine.model.Ref
import io.github.excusemi.pulsesquared.routine.model.RefResolver
import io.github.excusemi.pulsesquared.routine.model.Routine
import io.github.excusemi.pulsesquared.routine.model.RoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.StepCall

/** A phone where nothing is set up yet, but for [things] (made up): the app's own declarations with the real step "Send a message". */
class SetupFixtures(private val c: Context, private val things: List<Ref> = emptyList(), webLink: Boolean = false) {
    /** The ways to send as the app has them with no account, permission or connection. */
    val ways: List<MessageChannel> = listOf(
        EmailChannel.NoAccount(c.getString(R.string.msg_way_email)),
        HaNotifyChannel(c.getString(R.string.msg_way_ha), { false }) { null },
        SmsChannel(c.getString(R.string.msg_way_sms), object : SmsPort {
            override fun granted() = false
            override fun divide(text: String) = listOf(text)
            override suspend fun send(number: String, parts: List<String>): List<Int?> = emptyList()
        }),
        web(ChannelKind.TELEGRAM, R.string.msg_way_telegram), web(ChannelKind.NCTALK, R.string.msg_way_talk),
    ) + if (webLink) listOf(web(ChannelKind.WEB, R.string.msg_way_web)) else emptyList()

    private fun web(kind: ChannelKind, name: Int) = HttpChannel(kind.id, c.getString(name), kind.id, kind, { false }, ChannelSetup.Messages,
        { HttpTransport { _: HttpRequest -> HttpReply(0, "") } }, { _, _ -> null })

    val catalog: RoutineCatalog = BuiltinRoutines({ c.getString(it) }).let { b ->
        val app = AutomationsProvider.provider(AutomationsProvider.ResWords(c.resources), channels = ways.map { it.id to it.label })
        RoutineCatalog.of(b.triggers(), b.conditions(), b.steps() + app.actions.mapNotNull { AppRoutineCatalog.step(app, it) }, b.suggestions())
    }

    val env = RoutinePageEnv(catalog, RefResolver.of(*things.toTypedArray()), { k -> things.filter { it.kind == k } }, waysToSetUp = RoutineData.waysToSetUp(ways))

    fun on(trigger: String) = RoutineEdit.new(catalog.trigger(trigger)!!, catalog, "r1")

    /** The same phone with every way of the fixture set up. */
    val ready = ready(LocationAccess.ALWAYS)

    fun ready(location: LocationAccess) = RoutinePageEnv(catalog, env.refs, env.all, location = location)

    fun send(way: String, vararg fields: Pair<String, String>, trigger: String = BuiltinRoutines.BUTTON) = Routine("r1", trigger = Call(trigger),
        steps = listOf(StepCall("s1", Call(BuiltinRoutines.SEND, mapOf(MessageStep.CHANNEL to Arg.Ids(listOf(way))) + fields.associate { (k, v) -> k to Arg.Scalar(v) }))))
}
