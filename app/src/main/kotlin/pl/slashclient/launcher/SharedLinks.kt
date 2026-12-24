package pl.slashclient.launcher

import java.io.File
import org.json.JSONObject

/** The code of an invitation to a community in a message; only links to this server or our website count. */
internal fun communityCode(text: String, server: String): String? =
    Regex("(?<![\\w./-])(?:https?://)?([\\w.:-]+)/c/([A-Za-z0-9]{6,16})(?![\\w/-])").findAll(text)
        .firstOrNull { it.groupValues[1].lowercase() in setOf(server.substringAfter("://").lowercase(), "slashclient.pl", "client.slash3rss.dev") }?.groupValues?.get(2)?.lowercase()

/** "Ola, Kuba and 3 more": who gave this emoji; the server names the first 50. */
internal fun reactors(res: JSONObject, emoji: String): String {
    val r = res.optJSONArray("reactions").rows().find { it.optString("emoji") == emoji }
    val names = r?.optJSONArray("users").rows().map { it.optString("name") }
    val more = (r?.optInt("count") ?: 0) - names.size
    return if (names.isEmpty()) t("Nikt", "Nobody") else names.joinToString() + if (more > 0) t(" i $more innych", " and $more more") else ""
}

/** A point on the map a friend sent from the game (sharedWaypoint.ts on a PC). */
class Waypoint(j: JSONObject) {
    val name: String = j.text("name")
    val coords = "${j.optInt("x")} ${j.optInt("y")} ${j.optInt("z")}"
    private val dimension = j.text("dimension").let { d -> mapOf("minecraft:overworld" to "Overworld", "minecraft:the_nether" to "Nether", "minecraft:the_end" to "End")[d] ?: d.removePrefix("minecraft:") }
    private val world = j.text("world").let { w ->
        if (w.startsWith("server:")) w.substring(7) + j.text("mode").let { if (it.isEmpty()) "" else " · $it" }
        else if (w.startsWith("world:")) t("świat ${w.substring(6)}", "world ${w.substring(6)}") else ""
    }
    val where = listOf(coords, dimension, world).filter { it.isNotEmpty() }.joinToString(" · ")
}

/** A screenshot or a clip on the website, for anyone with its address. */
class MediaLink(j: JSONObject, server: String) {
    val id: String = j.getString("id")
    val url = "$server/media/$id"
    val clip = j.optString("kind") == "clip"
    val title: String = j.text("title")
    val size = j.optLong("size")
    val views = j.optInt("views")
    val expiresAt = j.optLong("expiresAt")
}

/** Links to screenshots and clips (mediaShare.ts on a PC). */
object MediaLinks {
    private fun mine(s: Social) = try {
        s.call("GET", "/v1/media")
    } catch (e: SocialError) {
        throw if (e.status == 404) Problem(t("Serwer SlashClient nie obsługuje jeszcze udostępniania zrzutów i klipów.", "The SlashClient server does not share screenshots and clips yet.")) else e
    }

    fun list(s: Social) = mine(s).optJSONArray("media").rows().map { MediaLink(it, s.server) }

    /** A file over the server's limit is not sent at all. */
    fun send(s: Social, file: File, title: String): MediaLink {
        val clip = file.extension.equals("avi", true)
        val most = mine(s).optJSONObject("limits")?.optLong(if (clip) "clipBytes" else "imageBytes") ?: 0
        val big = Problem(t("Plik jest za duży", "The file is too big") + (if (most > 0) t(" (najwyżej ${most shr 20} MB)", " (${most shr 20} MB at most)") else "") + if (clip) t(". Przytnij klip i spróbuj ponownie.", ". Trim the clip and try again.") else ".")
        if (most > 0 && file.length() > most) throw big
        val type = if (clip) "video/x-msvideo" else if (file.extension.equals("png", true)) "image/png" else "image/jpeg"
        val res = try {
            s.json(s.http("POST", "/v1/media" + if (title.isBlank()) "" else "?title=${WebText.enc(title.trim().take(80))}", null, type, send = file))
        } catch (e: SocialError) {
            throw if (e.status == 413) big else e
        }
        return MediaLink(res.optJSONObject("media") ?: throw SocialError("offline", 0), s.server)
    }

    fun remove(s: Social, m: MediaLink) = try {
        s.call("DELETE", "/v1/media/${m.id}")
    } catch (e: SocialError) {
        // it ran out meanwhile
        if (e.status != 404) throw e else JSONObject()
    }
}
