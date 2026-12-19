package ai.vexora.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VexoraMessageCommandParserTest {
    @Test fun parsesWhatsappMessageAndMarksExplicitSend() {
        val parsed = VexoraMessageCommandParser.parse("WhatsApp'a gir Ahmet'e mesaj gönder: Merhaba, nasılsın?")
        assertEquals("Ahmet", parsed?.contact)
        assertEquals("Merhaba, nasılsın?", parsed?.message)
        assertEquals("whatsapp", parsed?.channel)
        assertTrue(parsed?.requestSend == true)
    }

    @Test fun parsesContactMessageWithoutSayingWhatsapp() {
        val parsed = VexoraMessageCommandParser.parse("Elif'e mesaj at: Eve geliyorum")
        assertEquals("Elif", parsed?.contact)
        assertEquals("Eve geliyorum", parsed?.message)
        assertTrue(parsed?.requestSend == true)
    }

    @Test fun parsesMessageDraftWithoutSending() {
        val parsed = VexoraMessageCommandParser.parse("Mehmet'e mesaj yaz: Toplantı saat kaçta?")
        assertEquals("Mehmet", parsed?.contact)
        assertFalse(parsed?.requestSend ?: true)
    }

    @Test fun keepsRecipientWhenUserHasNotDictatedMessageYet() {
        val parsed = VexoraMessageCommandParser.parse("WhatsApp'ta Davşan'a mesaj gönder")
        assertEquals("Davşan", parsed?.contact)
        assertEquals("", parsed?.message)
        assertEquals("whatsapp", parsed?.channel)
    }

    @Test fun recognizesTheGenericRecipientFollowUp() {
        assertTrue(VexoraMessageCommandParser.isRecipientPromptRequest("Şu kişiye mesaj gönder"))
        assertTrue(VexoraMessageCommandParser.isRecipientPromptRequest("WhatsApp'ta şu kişiye mesaj gönder"))
        assertTrue(VexoraMessageCommandParser.isRecipientPromptRequest("Birine mesaj at"))
    }

    @Test fun rejectsGenericPronounAsAContactName() {
        assertEquals(null, VexoraMessageCommandParser.parse("Şu kişiye mesaj gönder"))
        assertEquals(null, VexoraMessageCommandParser.parse("Bu kişiye mesaj at"))
    }

    @Test fun rejectsMissingRecipient() {
        assertEquals(null, VexoraMessageCommandParser.parse("mesaj gönder: Merhaba"))
    }

    @Test fun detectsSmsChannel() {
        val parsed = VexoraMessageCommandParser.parse("SMS ile Ayşe'ye mesaj gönder: Tamam")
        assertEquals("sms", parsed?.channel)
    }

    @Test fun parsesWhatsappTaAndWhatsappTanPhrasing() {
        val from = VexoraMessageCommandParser.parse("WhatsApp'tan Mehmet'e mesaj at: Geliyorum")
        val on = VexoraMessageCommandParser.parse("WhatsApp'ta Ahmet'e mesaj yaz: Selam")
        assertEquals("Mehmet", from?.contact)
        assertEquals("Ahmet", on?.contact)
        assertFalse(on?.requestSend ?: true)
    }
}
