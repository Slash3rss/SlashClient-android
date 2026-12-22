package pl.slashclient.launcher

import java.io.File
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

/** The launcher's wikis for the mod's own wiki screens: the same pages, as the blocks the game draws (src/shared/skyupWikiGame.ts). */
object GameWiki {
    /** The game names a picture only by its id, so it can load no other address than one from a page it opened. */
    private val pictures = object : LinkedHashMap<String, String>() {
        override fun removeEldestEntry(eldest: Map.Entry<String, String>) = size > 5000
    }

    fun picture(id: String): ByteArray = WebText.bytes(synchronized(pictures) { pictures[id] } ?: throw NotThere(), 4 shl 20)

    fun contents(cache: File): List<JSONObject> = Wiki.SKYUP.contents(cache).map { (name, pages) ->
        JSONObject().put("name", name).put("articles", JSONArray(pages.map { JSONObject().put("slug", it.page).put("title", it.title) }))
    }

    fun search(cache: File, wiki: Wiki, text: String): List<JSONObject> {
        val hits = wiki.search(cache, text)
        if (wiki != Wiki.SKYUP) return hits.map { JSONObject().put("title", it.title).put("snippet", it.text) }
        val names = if (hits.isEmpty()) emptyMap() else wiki.contents(cache).flatMap { it.second }.associate { it.page to it.title }
        return hits.map { JSONObject().put("slug", it.page).put("article", names[it.page] ?: "").put("anchor", it.anchor ?: "").put("title", it.title).put("snippet", it.text) }
    }

    fun article(cache: File, wiki: Wiki, page: String): JSONObject {
        val p = try {
            if (page.isBlank()) throw NotThere()
            wiki.article(cache, page)
        } catch (e: NotThere) {
            throw Problem(t("Na wiki nie ma takiej strony.", "The wiki has no such page."))
        }
        val j = JSONObject().put("title", p.title).put("url", p.url).put("blocks", JSONArray(blocks(p.blocks)))
        return if (wiki == Wiki.SKYUP) j.put("slug", page) else j.put("lang", lang(wiki))
    }

    private fun lang(wiki: Wiki) = if (wiki == Wiki.POLISH) "pl" else "en"

    internal fun blocks(page: List<Article.Block>): List<JSONObject> {
        val out = mutableListOf<JSONObject>()
        var table: Article.Table? = null
        for (b in page) {
            if (b is Article.Row) {
                if (b.table !== table) out.add(JSONObject().put("k", "table").put("rows", JSONArray()))
                table = b.table
                out.last().getJSONArray("rows").put(JSONArray(b.cells.map { c ->
                    JSONObject().put("spans", spans(c.spans)).apply { if (c.head) put("head", 1); if (c.cols > 1) put("cols", c.cols) }
                }))
                continue
            }
            table = null
            out.add(
                when (b) {
                    is Article.Head -> JSONObject().put("k", "h").put("level", (b.level - 1).coerceIn(1, 3)).put("text", b.text).put("anchor", b.anchor)
                    is Article.Para -> JSONObject().put("spans", spans(b.spans)).apply { if (b.depth > 0) put("k", "li").put("depth", b.depth).put("mark", b.mark) else put("k", "p") }
                    is Article.Shot -> JSONObject().put("k", "img").put("img", picture(b.pic))
                    is Article.Row -> continue
                },
            )
        }
        // what works only on the website (videos, boxes at the end) would leave its heading over nothing
        return out.foldRight(emptyList()) { b, rest ->
            val next = rest.firstOrNull()
            if (b.getString("k") == "h" && (next == null || next.getString("k") == "h" && next.getInt("level") <= b.getInt("level"))) rest else listOf(b) + rest
        }
    }

    private fun spans(list: List<Article.Span>) = JSONArray().also { out ->
        for (s in list) {
            fun styled() = JSONObject().apply {
                if (s.bold) put("b", 1)
                if (s.italic) put("i", 1)
                if (s.struck) put("s", 1)
                if (s.code) put("code", 1)
                s.link?.let { put("wiki", it.page).put("anchor", it.anchor).put("url", it.url) }
            }
            if (s.pic != null) {
                if (s.pic.url.isNotEmpty()) out.put(styled().put("img", picture(s.pic)))
            } else s.text.split('\n').forEachIndexed { i, line ->
                if (i > 0) out.put(JSONObject().put("br", 1))
                if (line.isNotEmpty()) out.put(styled().put("t", line))
            }
        }
    }

    private fun picture(p: Article.Pic): JSONObject {
        val id = Install.hex(MessageDigest.getInstance("SHA-1").digest(p.url.toByteArray())).take(20)
        synchronized(pictures) { pictures.remove(id); pictures[id] = p.url }
        return JSONObject().put("id", id).put("w", p.w).put("h", p.h)
    }

    /** "minecraft:oak_planks" to "Oak Planks". */
    internal fun titleOf(id: String): String = Regex("(?:[a-z0-9_.-]{1,64}:)?([a-z0-9_./-]{1,100})").matchEntire(id.trim())?.groupValues?.get(1).orEmpty()
        .substringAfterLast('/').split(Regex("[_.-]+")).filter { it.isNotEmpty() }.joinToString(" ") { it.replaceFirstChar(Char::uppercase) }

    /**
     * The article about what the player holds or looks at. For a Polish player the Polish wiki by the item's name, by its
     * English name, by the English article's link to it, and then the English article; null when neither wiki has one.
     */
    fun lookup(cache: File, wiki: Wiki, id: String, name: String): JSONObject? {
        val english = titleOf(id)
        val named = name.replace(Regex("[|#<>\\[\\]\\{\\}_]"), " ").replace(Regex("\\s+"), " ").trim()
        fun found(wiki: Wiki, title: String?) = title?.let { JSONObject().put("title", it).put("lang", lang(wiki)) }
        if (wiki == Wiki.POLISH) {
            found(wiki, wiki.first(cache, listOf(named, english))?.first)?.let { return it }
            val there = Wiki.ENGLISH.first(cache, listOf(english), "pl")
            found(wiki, there?.second?.let { wiki.first(cache, listOf(it))?.first })?.let { return it }
            found(Wiki.ENGLISH, there?.first)?.let { return it }
            return if (english.isEmpty()) null else found(Wiki.ENGLISH, Wiki.ENGLISH.search(cache, english).firstOrNull()?.title)
        }
        return found(wiki, wiki.first(cache, listOf(english, named))?.first ?: wiki.search(cache, named.ifEmpty { english }).firstOrNull()?.title)
    }
}
