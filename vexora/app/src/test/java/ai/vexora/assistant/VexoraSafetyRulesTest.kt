package ai.vexora.assistant

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VexoraSafetyRulesTest {
    @Test fun blocksKnownFinancialAppPackages() {
        assertTrue(VexoraSafetyRules.isFinancialContext("com.ziraat.mobile", ""))
        assertTrue(VexoraSafetyRules.isFinancialContext("com.papara", ""))
    }

    @Test fun blocksFinancialScreensEvenWhenPackageNameIsUnknown() {
        assertTrue(VexoraSafetyRules.isFinancialContext("com.example.unknown", "Alıcı IBAN ve gönderilecek tutar"))
        assertTrue(VexoraSafetyRules.isFinancialContext("com.example.unknown", "Hesap hareketleri ve bakiye"))
    }

    @Test fun doesNotBlockOrdinaryMessagingScreen() {
        assertFalse(VexoraSafetyRules.isFinancialContext("com.whatsapp", "Sohbetler, mesaj yaz"))
    }

    @Test fun blocksPasswordAndVerificationFields() {
        assertTrue(VexoraSafetyRules.isSensitiveField(true, ""))
        assertTrue(VexoraSafetyRules.isSensitiveField(false, "textInputEditText_password"))
        assertTrue(VexoraSafetyRules.isSensitiveField(false, "SMS doğrulama kodu"))
    }

    @Test fun allowsOrdinaryMessageComposer() {
        assertFalse(VexoraSafetyRules.isSensitiveField(false, "WhatsApp mesaj yaz"))
    }

    @Test fun filtersLikelyCodesAndLongNumericIdentifiersFromScreenSharing() {
        assertTrue(VexoraSafetyRules.isSensitiveDisplayText("Doğrulama kodu 482913"))
        assertTrue(VexoraSafetyRules.isSensitiveDisplayText("Kart numarası 4111111111111111"))
        assertFalse(VexoraSafetyRules.isSensitiveDisplayText("Yeni mesaj geldi"))
    }
}
