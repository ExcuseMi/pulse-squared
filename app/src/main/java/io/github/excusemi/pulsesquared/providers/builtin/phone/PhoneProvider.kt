package io.github.excusemi.pulsesquared.providers.builtin.phone

import io.github.excusemi.pulsesquared.Screens
import io.github.excusemi.pulsesquared.conditions.WhenFeature
import io.github.excusemi.pulsesquared.plugin.api.NotificationKind
import io.github.excusemi.pulsesquared.providers.core.Provider
import io.github.excusemi.pulsesquared.providers.core.ProviderId
import io.github.excusemi.pulsesquared.providers.core.ProviderSupplier
import io.github.excusemi.pulsesquared.providers.core.Role
import io.github.excusemi.pulsesquared.providers.core.SourceSpec
import io.github.excusemi.pulsesquared.providers.core.WhenRef

/**
 * Phone forwarding as a provider (app:phone), declared like any plugin's: one source, `apps`, the phone apps whose
 * notifications go to the watch. Its settings and its rule stay on the Phone notifications page ([ownPage]); the
 * forwarder itself (services/NotificationMonitorService and phonenotify) stays as it is.
 */
object PhoneProvider : ProviderSupplier {
    val ID = ProviderId.PHONE
    const val APPS = "apps"

    val apps = SourceSpec(APPS, "Phone apps", kind = NotificationKind.MESSAGE, whenRef = WhenRef(WhenFeature.NOTIFICATIONS, null))

    val provider = Provider(ID, "Phone", setOf(Role.SOURCE), listOf(apps), ownPage = Screens.PhoneNotifications.route, logLabel = "Phone notifications")

    override fun providers(): List<Provider> = listOf(provider)
}
