package pl.slashclient.launcher

import org.json.JSONObject

/** The server's search for GIFs: whose they are, and whether the pictures come through our server. */
class Gifs(val provider: String, val proxy: Boolean) {
    /** The provider wants its name shown by the search. */
    val sign get() = if (provider == "tenor") "Powered by Tenor" else "Powered by GIPHY"
}

/** A GIF or a sticker found, and the message that carries it; the same text as gifMessage.ts on a PC. */
class Gif private constructor(val id: String, val title: String, val still: String, val moving: String, val shape: Float, val message: String) {
    companion object {
        private val HOST = Regex("https://((media\\d?|i)\\.giphy\\.com|(media\\d?|c)\\.tenor\\.com)/[^\\s]*")
        fun fine(url: String) = url.length <= 500 && HOST.matches(url)

        /** Null for a result with an address no launcher would show. */
        fun of(provider: String, j: JSONObject): Gif? {
            val id = j.optString("id")
            val title = j.text("title").replace(Regex("[\\p{Cntrl}\\u2028\\u2029\\s]+"), " ").trim().take(100)
            val preview = j.text("preview")
            val full = j.text("full")
            val still = j.text("still").takeIf(::fine)
            val mp4 = j.text("mp4").takeIf(::fine)
            val w = j.optInt("w").coerceIn(1, 4096)
            val h = j.optInt("h").coerceIn(1, 4096)
            if (provider != "giphy" && provider != "tenor" || !Regex("[\\w-]{1,64}").matches(id) || !fine(preview) || !fine(full)) return null
            // written by hand, for the order of the fields is the same everywhere
            fun text(still: String?, mp4: String?) = "[GIF]" + (if (title.isEmpty()) "" else " $title") + "\nslashgif:" + listOfNotNull(
                "\"v\":1", "\"p\":\"$provider\"", "\"k\":\"${if (j.optString("kind") == "sticker") "sticker" else "gif"}\"", "\"id\":\"$id\"", "\"t\":${JSONObject.quote(title)}", "\"w\":$w", "\"h\":$h",
                still?.let { "\"s\":${JSONObject.quote(it)}" }, "\"a\":${JSONObject.quote(preview)}", "\"f\":${JSONObject.quote(full)}", mp4?.let { "\"m\":${JSONObject.quote(it)}" },
            ).joinToString(",", "{", "}").replace("\\/", "/")
            // the chat needs neither the film nor the still one
            val message = listOf(text(still, mp4), text(still, null), text(null, null)).firstOrNull { it.length <= Social.MAX_TEXT } ?: return null
            return Gif(id, title, still ?: preview, preview, w.toFloat() / h, message)
        }
    }
}

/** What a list or a quote shows of a text: of a GIF only its first line. */
internal fun gifless(text: String) = text.substringBefore("\nslashgif:")
