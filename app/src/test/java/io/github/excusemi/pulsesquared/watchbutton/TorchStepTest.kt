package io.github.excusemi.pulsesquared.watchbutton

import io.github.excusemi.pulsesquared.providers.builtin.automations.AutomationsProvider
import io.github.excusemi.pulsesquared.routine.live.AppRoutineCatalog
import io.github.excusemi.pulsesquared.routine.model.Arg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** T5: the Flashlight step is On, Off or Toggle; a step kept without the choice toggles, as before. */
class TorchStepTest {
    @Test fun theChoiceIsTheStateAsked() {
        assertEquals(true, TorchRule.want(AutomationsProvider.TORCH_ON))
        assertEquals(false, TorchRule.want(AutomationsProvider.TORCH_OFF))
        assertNull(TorchRule.want(AutomationsProvider.TORCH_TOGGLE))
        assertNull("an older step: toggles", TorchRule.want(null))
    }

    @Test fun theStepOffersOnOffAndToggleWithToggleFirstChosen() {
        val p = AutomationsProvider.provider(object : AutomationsProvider.Words { override fun t(key: String) = key })
        val a = p.actions.first { it.id == AutomationsProvider.FLASHLIGHT }
        val f = a.fields.single()
        assertEquals(AutomationsProvider.F_TORCH, f.id)
        assertEquals(AutomationsProvider.TORCH_TOGGLE, f.default)
        assertEquals(listOf(AutomationsProvider.TORCH_ON, AutomationsProvider.TORCH_OFF, AutomationsProvider.TORCH_TOGGLE), f.choices.map { it.first })
        assertEquals(Arg.Ids(listOf(AutomationsProvider.TORCH_TOGGLE)), AppRoutineCatalog.param(f).default)
    }
}
