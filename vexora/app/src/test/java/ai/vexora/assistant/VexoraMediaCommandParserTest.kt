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

    @Test fun parsesInstagramMessagesTabCommand() {
        val parsed = VexoraMediaCommandParser.parseForegroundNavigation(
            "mesajlar bölümünü aç", "com.instagram.android"
        )
        assertEquals("MESSAGES", parsed?.destination)
    }

    @Test fun parsesInstagramActivityNotificationsCommand() {
        val parsed = VexoraMediaCommandParser.parseForegroundNavigation(
            "bildirim bölümünü aç", "com.instagram.android"
        )
        assertEquals("ACTIVITY", parsed?.destination)
    }

    @Test fun parsesInstagramSearchTabCommand() {
        val parsed = VexoraMediaCommandParser.parseForegroundNavigation(
            "arama bölümünü aç", "com.instagram.android"
        )
        assertEquals("SEARCH", parsed?.destination)
    }

    @Test fun parsesSearchQueryWhileInstagramIsOpen() {
        val parsed = VexoraMediaCommandParser.parseForegroundNavigation(
            "Mehmet Yılmaz ara", "com.instagram.android"
        )
        assertEquals("SEARCH", parsed?.destination)
        assertEquals("mehmet yilmaz", parsed?.query)
    }

    @Test fun parsesInstagramReelsNavigationWithoutCloudAi() {
        val parsed = VexoraMediaCommandParser.parseForegroundNavigation(
            "reels aç", "com.instagram.android"
        )
        assertEquals("REELS", parsed?.destination)
    }

    @Test fun parsesLooseTurkishInstagramMessagesPhrase() {
        val parsed = VexoraMediaCommandParser.parseForegroundNavigation(
            "lütfen dm'lerimi aç", "com.instagram.android"
        )
        assertEquals("MESSAGES", parsed?.destination)
    }

    @Test fun parsesNotificationsShowPhrase() {
        val parsed = VexoraMediaCommandParser.parseForegroundNavigation(
            "bana bildirimlerimi göster", "com.instagram.android"
        )
        assertEquals("ACTIVITY", parsed?.destination)
    }

    @Test fun parsesReelsPageNavigation() {
        val parsed = VexoraMediaCommandParser.parseForegroundNavigation(
            "Reels sayfasına geç", "com.instagram.android"
        )
        assertEquals("REELS", parsed?.destination)
    }

    @Test fun parsesSearchPartNavigation() {
        val parsed = VexoraMediaCommandParser.parseForegroundNavigation(
            "arama kısmını aç", "com.instagram.android"
        )
        assertEquals("SEARCH", parsed?.destination)
    }

    @Test fun understandsTrackTitleWithOpenVerbInsideYoutube() {
        val parsed = VexoraMediaCommandParser.parseForegroundMedia(
            "Tarkan Kuzu Kuzu müziği aç", "com.google.android.youtube"
        )
        assertEquals("SEARCH_AND_OPEN", parsed?.action)
        assertEquals("tarkan kuzu kuzu", parsed?.query)
    }

    @Test fun understandsTrackTitleWithPossessiveEndingInsideYoutube() {
        val parsed = VexoraMediaCommandParser.parseForegroundMedia(
            "Tarkan Kuzu Kuzu müziğini aç", "com.google.android.youtube"
        )
        assertEquals("SEARCH_AND_OPEN", parsed?.action)
        assertEquals("tarkan kuzu kuzu", parsed?.query)
    }

    @Test fun usesBareTrackTitleWhenYoutubeIsAlreadyOpen() {
        val parsed = VexoraMediaCommandParser.parseForegroundMedia(
            "Tarkan Kuzu Kuzu", "com.google.android.youtube"
        )
        assertEquals("SEARCH_AND_OPEN", parsed?.action)
        assertEquals("tarkan kuzu kuzu", parsed?.query)
    }

    @Test fun opensFirstResultWhenUserSaysTopMusic() {
        val parsed = VexoraMediaCommandParser.parseForegroundMedia(
            "en baştaki müziği aç", "com.google.android.youtube"
        )
        assertEquals("FIRST_RESULT", parsed?.action)
    }

    @Test fun opensFirstResultWhenUserSaysFirstVideo() {
        val parsed = VexoraMediaCommandParser.parseForegroundMedia(
            "ilk videoyu aç", "com.google.android.youtube"
        )
        assertEquals("FIRST_RESULT", parsed?.action)
    }

    @Test fun understandsBareTrackTitleInSpotifyToo() {
        val parsed = VexoraMediaCommandParser.parseForegroundMedia(
            "Tarkan Kuzu Kuzu", "com.spotify.music"
        )
        assertEquals("SEARCH_AND_OPEN", parsed?.action)
        assertEquals("tarkan kuzu kuzu", parsed?.query)
    }

    @Test fun doesNotTreatUnrelatedAppsAsMediaSearchTargets() {
        assertEquals(
            null,
            VexoraMediaCommandParser.parseForegroundMedia("Tarkan Kuzu Kuzu", "com.instagram.android")
        )
    }

    @Test fun doesNotParseFirstResultWhenNoMediaAppIsOpen() {
        assertEquals(
            null,
            VexoraMediaCommandParser.parseForegroundMedia("en baştaki müziği aç", "com.whatsapp")
        )
    }

    @Test fun doesNotStealInstagramOrYoutubeSpecialSearch() {
        assertEquals(null, VexoraMediaCommandParser.parseInAppSearch("Instagram'da Ahmet ara"))
        assertEquals(null, VexoraMediaCommandParser.parseInAppSearch("YouTube'da Tarkan ara"))
    }
}
