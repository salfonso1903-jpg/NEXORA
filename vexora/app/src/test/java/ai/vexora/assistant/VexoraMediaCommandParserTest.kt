package ai.vexora.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VexoraMediaCommandParserTest {
    @Test fun asksWhichSongWhenYoutubeMusicHasNoTitle() {
        val parsed = VexoraMediaCommandParser.parseYouTubeMusic("YouTube'den müzik aç")
        assertTrue(parsed.recognized)
        assertTrue(parsed.askForChoice)
        assertEquals(null, parsed.query)
    }

    @Test fun extractsSongTitleFromYoutubeMusicCommand() {
        val parsed = VexoraMediaCommandParser.parseYouTubeMusic("YouTube'dan müzik aç Tarkan Kuzu Kuzu")
        assertTrue(parsed.recognized)
        assertFalse(parsed.askForChoice)
        assertEquals("tarkan kuzu kuzu", parsed.query)
    }

    @Test fun asksForNewSongWhenUserSaysChangeMusic() {
        val parsed = VexoraMediaCommandParser.parseYouTubeMusic("Müziği değiştir")
        assertTrue(parsed.isChangeRequest)
        assertTrue(parsed.askForChoice)
    }

    @Test fun acceptsReplacementSongInChangeCommand() {
        val parsed = VexoraMediaCommandParser.parseYouTubeMusic("Müziği değiştir Sezen Aksu")
        assertEquals("sezen aksu", parsed.query)
        assertFalse(parsed.askForChoice)
    }

    @Test fun searchesInstagramByExactUsername() {
        val parsed = VexoraMediaCommandParser.parseInstagramSearch("Instagram'da @ornek.hesap ara")
        assertEquals("ornek.hesap", parsed?.query)
        assertTrue(parsed?.isUsername == true)
    }

    @Test fun searchesInstagramByDisplayName() {
        val parsed = VexoraMediaCommandParser.parseInstagramSearch("Instagram'da Mehmet Yılmaz ara")
        assertEquals("mehmet yilmaz", parsed?.query)
        assertFalse(parsed?.isUsername ?: true)
    }

    @Test fun doesNotTreatReelsNavigationAsAUserSearch() {
        assertEquals(null, VexoraMediaCommandParser.parseInstagramSearch("Instagram'da Reels aç"))
    }

    @Test fun recognizesInstagramLaunchThenSearchCommand() {
        val parsed = VexoraMediaCommandParser.parseInstagramSearch("Instagram'a gir Ahmet Yılmaz ara")
        assertEquals("ahmet yilmaz", parsed?.query)
    }

    @Test fun recognizesYoutubeDenMusicCommand() {
        val parsed = VexoraMediaCommandParser.parseYouTubeMusic("YouTube'den müzik aç")
        assertTrue(parsed.recognized)
        assertTrue(parsed.askForChoice)
    }

    @Test fun parsesGenericTikTokSearch() {
        val parsed = VexoraMediaCommandParser.parseInAppSearch("TikTok'ta yemek tarifi ara")
        assertEquals("tiktok", parsed?.appName)
        assertEquals("yemek tarifi", parsed?.query)
    }

    @Test fun parsesTelegramSearch() {
        val parsed = VexoraMediaCommandParser.parseInAppSearch("Telegram'da VEXORA grubu ara")
        assertEquals("telegram", parsed?.appName)
        assertEquals("vexora grubu", parsed?.query)
    }

    @Test fun doesNotStealInstagramOrYoutubeSpecialSearch() {
        assertEquals(null, VexoraMediaCommandParser.parseInAppSearch("Instagram'da Ahmet ara"))
        assertEquals(null, VexoraMediaCommandParser.parseInAppSearch("YouTube'da Tarkan ara"))
    }
}
