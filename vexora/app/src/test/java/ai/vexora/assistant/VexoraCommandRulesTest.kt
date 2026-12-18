package ai.vexora.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VexoraCommandRulesTest {
    @Test fun recognizesStopCommandsWithTurkishSpeechVariants() {
        assertTrue(VexoraCommandRules.isStopCommand("sus"))
        assertTrue(VexoraCommandRules.isStopCommand("süs"))
        assertTrue(VexoraCommandRules.isStopCommand("VEXORA, sessiz ol!"))
        assertTrue(VexoraCommandRules.isStopCommand("hey Veksora dur"))
    }

    @Test fun doesNotStopForOrdinaryCommands() {
        assertFalse(VexoraCommandRules.isStopCommand("WhatsApp'ı aç"))
        assertFalse(VexoraCommandRules.isStopCommand("müziği aç"))
    }
}
