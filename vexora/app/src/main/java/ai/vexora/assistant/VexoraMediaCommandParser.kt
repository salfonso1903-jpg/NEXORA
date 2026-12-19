package ai.vexora.assistant

import java.text.Normalizer
import java.util.Locale

internal data class YouTubeMusicIntent(
    val recognized: Boolean,
    val query: String?,
    val askForChoice: Boolean,
    val isChangeRequest: Boolean
)

internal data class InstagramSearchIntent(
    val query: String,
    val isUsername: Boolean
)

internal data class InAppSearchIntent(
    val appName: String,
    val query: String
)

internal data class AppNavigationIntent(
    val destination: String,
    val query: String? = null
)

internal data class ForegroundMediaIntent(
    val action: String,
    val query: String? = null
)


internal object VexoraMediaCommandParser {
    private fun normalize(value: String): String =
        Normalizer.normalize(value.lowercase(Locale("tr", "TR")), Normalizer.Form.NFD)
            .replace("\\p{Mn}+".toRegex(), "")
            .replace("ı", "i")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun parseYouTubeMusic(raw: String): YouTubeMusicIntent {
        val command = normalize(raw)
            .replace(Regex("^(hey\\s+)?(vexora|veksora)\\s*[,;:]?\\s*"), "")
        val changePhrases = listOf(
            "muzigi degistir", "muzik degistir", "baska muzik", "baska sarki",
            "sarki degistir", "videoyu degistir", "baska video", "baska bir sarki"
        )
        val change = changePhrases.firstOrNull { command.startsWith(it) }
        if (change != null) {
            val query = command.removePrefix(change)
                .removePrefix(" ac").removePrefix(" cal").trim()
            return YouTubeMusicIntent(
                recognized = true,
                query = query.takeIf { it.isNotBlank() },
                askForChoice = query.isBlank(),
                isChangeRequest = true
            )
        }

        val prefixes = listOf(
            "youtube'den muzik ac", "youtube den muzik ac",
            "youtube'dan muzik ac", "youtube dan muzik ac",
            "youtube'da muzik ac", "youtube da muzik ac",
            "youtube muzik ac", "youtube'dan sarki ac", "youtube dan sarki ac"
        )
        val musicPrefix = prefixes.firstOrNull { command.startsWith(it) }
        if (musicPrefix != null) {
            val query = command.removePrefix(musicPrefix).trim()
            return YouTubeMusicIntent(true, query.takeIf { it.isNotBlank() }, query.isBlank(), false)
        }

        val generalPrefixes = listOf("youtube'da ", "youtube da ", "youtube'den ", "youtube den ", "youtube'dan ", "youtube dan ")
        val prefix = generalPrefixes.firstOrNull { command.startsWith(it) }
        if (prefix != null) {
            var query = command.removePrefix(prefix).trim()
            query = query.removePrefix("ara ").removePrefix("muzik ").removePrefix("sarki ").trim()
            query = query.removeSuffix(" muzik ac").removeSuffix(" sarki ac")
                .removeSuffix(" videoyu ac").removeSuffix(" videoyu oynat")
                .removeSuffix(" ac").removeSuffix(" cal").removeSuffix(" oynat").trim()
            return YouTubeMusicIntent(true, query.takeIf { it.isNotBlank() }, query.isBlank(), false)
        }

        return YouTubeMusicIntent(false, null, false, false)
    }

    /**
     * Interprets a song/video title or a "first result" follow-up while a media app
     * is already open. The app name is not required again.
     */
    fun parseForegroundMedia(raw: String, activeApp: String): ForegroundMediaIntent? {
        val app = normalize(activeApp)
        val mediaApps = setOf(
            "com.google.android.youtube",
            "com.google.android.apps.youtube.music",
            "com.spotify.music",
            "deezer.android.app"
        )
        if (app !in mediaApps) return null

        var command = normalize(raw)
            .replace(Regex("""^(hey\\s+)?(vexora|veksora)\\s*[,;:]?\\s*"""), "")
            .replace(Regex("""^(lutfen|bana|simdi|su|bu)\\s+"""), "")
            .replace(Regex("""\\s+"""), " ")
            .trim()

        val firstResultPhrases = listOf(
            "en bastaki", "en ustteki", "ilk sonucu", "ilk sarkiyi",
            "ilk muzigi", "ilk videoyu", "birinci sonucu", "birinci sarkiyi",
            "ustteki muzik", "ustteki sarki", "bastaki muzik", "bastaki sarki"
        )
        if (firstResultPhrases.any { command.contains(it) }) {
            return ForegroundMediaIntent("FIRST_RESULT")
        }

        val hasOpenVerb = listOf("ac", "cal", "oynat", "dinle", "dinlet", "bul", "ara").any {
            command.endsWith(" $it") || command == it
        }
        val suffixes = listOf(
            "muzigini ac", "muzigi ac", "sarkisini ac", "sarkiyi ac",
            "muzik ac", "sarki ac", "videoyu ac", "video ac",
            "muzigini cal", "muzigi cal", "sarkisini cal", "sarkiyi cal",
            "muzik cal", "sarki cal", "muzigi oynat", "sarkiyi oynat",
            "videoyu oynat", "muzik dinle", "sarki dinle", "muzigi dinle",
            "sarkiyi dinle", "muzik bul", "sarki bul", "muzik ara", "sarki ara",
            "ac", "cal", "oynat", "dinle", "dinlet", "bul", "ara"
        )
        for (suffix in suffixes) {
            if (command.endsWith(" $suffix")) {
                command = command.removeSuffix(" $suffix").trim()
                break
            }
        }
        command = command
            .removePrefix("youtube'da ").removePrefix("youtube da ")
            .removePrefix("youtube'den ").removePrefix("youtube den ")
            .removePrefix("youtube'dan ").removePrefix("youtube dan ")
            .removePrefix("youtube music ").removePrefix("spotify ")
            .removePrefix("sarkisini ").removePrefix("sarkiyi ")
            .removePrefix("muzigini ").removePrefix("muzigi ")
            .trim()

        if (!hasOpenVerb && command.isBlank()) return null
        if (command in setOf("muzik", "sarki", "video", "youtube", "spotify")) return null
        return if (command.isNotBlank()) ForegroundMediaIntent("SEARCH_AND_OPEN", command) else null
    }

    /**
     * Interprets common in-app navigation requests without a cloud API.
     * This is intentionally limited to deterministic navigation/search intents;
     * it does not pretend to understand arbitrary tasks.
     */
    fun parseForegroundNavigation(raw: String, activeApp: String): AppNavigationIntent? {
        val app = normalize(activeApp)
        if (app.isBlank() || app == "ai.vexora.assistant") return null
        var command = normalize(raw)
            .replace(Regex("""^(hey\s+)?(vexora|veksora)\s*[,;:]?\s*"""), "")
            .replace(Regex("""^(lutfen|bana|simdi|bir de)\s+"""), "")
            .replace(Regex("""\s+"""), " ").trim()

        // A bare "X ara/bul" while inside an app means search for X, not open a tab.
        if ((command.endsWith(" ara") || command.endsWith(" bul")) &&
            !listOf("arama bolumu", "arama sekmesi", "arama sayfasi", "arama ekrani",
                "bildirim", "mesaj", "reels", "hikaye", "profil").any { command.contains(it) }) {
            val query = command.removeSuffix(" ara").removeSuffix(" bul")
                .removePrefix("instagramda ").removePrefix("instagram'da ").trim()
            if (query.isNotBlank() && query !in setOf("instagram", "kullanici", "hesap")) {
                return AppNavigationIntent("SEARCH", query)
            }
        }

        val words = command
        fun hasAny(vararg phrases: String): Boolean = phrases.any { words.contains(it) }
        return when {
            app in setOf("instagram", "com.instagram.android", "facebook", "com.facebook.katana") &&
                hasAny("reels", "reel", "kisa video", "kisa videolari") ->
                AppNavigationIntent("REELS")
            hasAny("mesaj", "sohbet", "dm", "direct", "gelen kutu", "inbox", "chats", "messages") ->
                AppNavigationIntent("MESSAGES")
            hasAny("bildirim", "hareket", "activity", "notifications", "etkilesim", "begeni", "likes") ->
                AppNavigationIntent("ACTIVITY")
            hasAny("hikaye", "story", "stories") ->
                AppNavigationIntent("STORIES")
            hasAny("arama bolumu", "arama sekmesi", "arama sayfasi", "arama ekrani",
                "arama kis", "arama ac", "aramayi ac", "kesfet", "search") ->
                AppNavigationIntent("SEARCH")
            hasAny("profilim", "profil bolumu", "profil sayfasi", "profile") ->
                AppNavigationIntent("PROFILE")
            hasAny("ana sayfa", "anasayfa", "ana akis", "akis", "home", "feed") ->
                AppNavigationIntent("HOME")
            else -> null
        }
    }

    fun parseInAppSearch(raw: String): InAppSearchIntent? {
        val command = normalize(raw)
            .replace(Regex("""^(hey\s+)?(vexora|veksora)\s*[,;:]?\s*"""), "")
        val match = Regex(
            """^(.+?)(?:['’](?:da|de|ta|te)|\s+(?:da|de|ta|te))\s+(.+?)\s+(?:ara|bul)$"""
        ).find(command) ?: return null
        val app = match.groupValues[1].trim()
        val query = match.groupValues[2].trim()
        if (app.isBlank() || query.isBlank()) return null
        if (app in setOf("instagram", "insta", "youtube", "google", "play store", "google play")) return null
        return InAppSearchIntent(app, query)
    }

    fun parseInstagramSearch(raw: String): InstagramSearchIntent? {
        var command = normalize(raw)
            .replace(Regex("^(hey\\s+)?(vexora|veksora)\\s*[,;:]?\\s*"), "")
        val prefixes = listOf(
            "instagram'da ", "instagram da ", "instagramda ",
            "instagram'a gir ", "instagram a gir ", "instagram'a ", "instagram a ", "instagrama ",
            "insta'da ", "insta da ", "instada "
        )
        val prefix = prefixes.firstOrNull { command.startsWith(it) } ?: return null
        command = command.removePrefix(prefix).trim()
        val isSearchPhrase = command.endsWith(" ara") || command.endsWith(" bul") ||
            command.endsWith(" profilini ara") || command.endsWith(" profilini bul") ||
            command.endsWith(" kullanici adini ara") || command.endsWith(" kullanici adini bul")
        if (!isSearchPhrase) return null
        command = command.removePrefix("kullanici adini ").removePrefix("kullanici adi ")
            .removePrefix("isim ").removePrefix("hesabi ").trim()
        command = command.removeSuffix(" kullanici adini ara")
            .removeSuffix(" kullanici adi ara").removeSuffix(" profilini bul")
            .removeSuffix(" profilini ara").removeSuffix(" ara").removeSuffix(" bul").trim()
        command = command.removePrefix("@").trim()
        if (command.isBlank()) return null
        val isUsername = !command.contains(' ') &&
            Regex("^[a-z0-9._]{1,30}$").matches(command)
        return InstagramSearchIntent(command, isUsername)
    }
}
