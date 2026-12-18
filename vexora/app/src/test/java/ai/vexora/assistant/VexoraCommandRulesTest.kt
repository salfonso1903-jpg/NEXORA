package ai.vexora.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VexoraRequestPolicyTest {
    @Test fun allowsOnlyConversationRoles() {
        assertTrue(VexoraRequestPolicy.isAllowedRole("user"))
        assertTrue(VexoraRequestPolicy.isAllowedRole("assistant"))
        assertFalse(VexoraRequestPolicy.isAllowedRole("system"))
        assertFalse(VexoraRequestPolicy.isAllowedRole("developer"))
    }

    @Test fun rejectsBlankOrOversizedMessages() {
        assertFalse(VexoraRequestPolicy.isValidMessage("user", "  "))
        assertFalse(VexoraRequestPolicy.isValidMessage("user", "x".repeat(6001)))
        assertFalse(VexoraRequestPolicy.isValidMessage("system", "hello"))
        assertTrue(VexoraRequestPolicy.isValidMessage("assistant", "Merhaba"))
    }

    @Test fun boundsUserInputAndHistory() {
        assertEquals(6000, VexoraRequestPolicy.trimUserText("x".repeat(7000)).length)
        assertEquals(6000, VexoraRequestPolicy.trimUserText("  " + "x".repeat(6000) + "  ").length)
        assertEquals(10, VexoraRequestPolicy.trimHistoryCount(15))
        assertEquals(3, VexoraRequestPolicy.trimHistoryCount(3))
    }
}


class VexoraCommandRulesTest {
    @org.junit.Test fun recognizesStopCommandsWithTurkishSpeechVariants() {
        org.junit.Assert.assertTrue(VexoraCommandRules.isStopCommand("sus"))
        org.junit.Assert.assertTrue(VexoraCommandRules.isStopCommand("süs"))
        org.junit.Assert.assertTrue(VexoraCommandRules.isStopCommand("VEXORA, sessiz ol!"))
        org.junit.Assert.assertTrue(VexoraCommandRules.isStopCommand("hey Veksora dur"))
    }

    @org.junit.Test fun doesNotStopForOrdinaryCommands() {
        org.junit.Assert.assertFalse(VexoraCommandRules.isStopCommand("WhatsApp'ı aç"))
        org.junit.Assert.assertFalse(VexoraCommandRules.isStopCommand("müziği aç"))
    }
}
