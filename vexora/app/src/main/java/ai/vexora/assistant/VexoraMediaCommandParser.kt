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
     * Interprets common in-app navigation requests without a cloud API.
     * This is intentionally limited to deterministic navigation/search intents;
     * it does not pretend to understand arbitrary tasks.
     */
    fun parseForegroundNavigation(raw: String, activeApp: String): AppNavigationIntent? {
        val app = normalize(activeApp)
        if (app !in setOf("instagram", "com.instagram.android", "whatsapp", "com.whatsapp",
                "facebook", "com.facebook.katana", "tiktok", "com.zhiliaoapp.musically")) return null
        var command = normalize(raw)
            .replace(Regex("""^(hey\\s+)?(vexora|veksora)\\s*[,;:]?\\s*"""), "")
            .replace(Regex("""\\s+"""), " ").trim()

        // A bare "X ara/bul" while inside Instagram means search for X.
        if (app in setOf("instagram", "com.instagram.android") &&
            (command.endsWith(" ara") || command.endsWith(" bul")) &&
            !listOf("arama bolumu", "arama sekmesi", "bildirim", "mesaj", "reels", "hikaye", "profil").any { command.contains(it) }) {
            val query = command.removeSuffix(" ara").removeSuffix(" bul")
                .removePrefix("instagramda ").removePrefix("instagram'da ").trim()
            if (query.isNotBlank() && query !in setOf("instagram", "kullanici", "hesap")) {
                return AppNavigationIntent("SEARCH", query)
            }
        }

        val words = command
        return when {
            app in setOf("instagram", "com.instagram.android", "facebook", "com.facebook.katana") &&
                listOf("reels", "reel", "kisa videolar", "kisa video").any { words.contains(it) } ->
                AppNavigationIntent("REELS")
            listOf("mesajlar", "mesajlarim", "mesaj kutusu", "gelen kutusu", "dm", "direct", "inbox").any { words.contains(it) } ->
                AppNavigationIntent("MESSAGES")
            listOf("bildirim", "hareketler", "activity", "notifications", "etkilesim").any { words.contains(it) } ->
                AppNavigationIntent("ACTIVITY")
            listOf("hikaye", "hikayeler", "story", "stories").any { words.contains(it) } ->
                AppNavigationIntent("STORIES")
            listOf("arama bolumu", "arama sekmesi", "arama sayfasi", "kesfet", "search bolumu", "search tab").any { words.contains(it) } ->
                AppNavigationIntent("SEARCH")
            listOf("profilim", "profil bolumu", "profil sayfasi", "profile").any { words.contains(it) } ->
                AppNavigationIntent("PROFILE")
            listOf("ana sayfa", "anasayfa", "ana akis", "akis", "home", "feed").any { words.contains(it) } ->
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
