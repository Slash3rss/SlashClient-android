package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.Normalizer
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** The site has no such page: an older server, or its owner switched the part off. */
class NotThere : IOException("not there")

/** Public pages, kept on the phone for a while; without the internet the last copy is better than nothing. */
object WebText {
    private const val MOST = 16 shl 20

    /** `keep`: how long, in ms, a copy is as good as a new one. */
    fun get(cache: File, url: String, keep: Long): String {
        val file = File(cache, "web/" + Install.hex(MessageDigest.getInstance("SHA-1").digest(url.toByteArray())))
        if (System.currentTimeMillis() - file.lastModified() in 0 until keep) return file.readText()
        try {
            val data = bytes(url, MOST)
            file.parentFile!!.mkdirs()
            val part = File.createTempFile("web", ".part", file.parentFile)
            part.writeBytes(data)
            part.replace(file)
            return String(data)
        } catch (e: NotThere) {
            throw e
        } catch (e: IOException) {
            return if (file.exists()) file.readText() else throw e
        }
    }

    fun bytes(url: String, most: Int): ByteArray {
        if (!url.startsWith("https://")) throw IOException("not https: $url")
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "SlashClient-Android/${BuildConfig.VERSION_NAME}")
            if (c.responseCode == 404 || c.responseCode == 503 && c.errorStream?.use { String(it.readBytes()) }.orEmpty().contains("feature_disabled")) throw NotThere()
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            return c.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(32 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > most) throw IOException("too big: $url")
                }
                out.toByteArray()
            }
        } finally {
            c.disconnect()
        }
    }

    fun enc(s: String): String = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    /** An answer that is not what it should be reads as trouble with the connection, not as a crash. */
    fun <T> json(read: () -> T): T = try {
        read()
    } catch (e: JSONException) {
        throw IOException("bad answer", e)
    }
}

internal fun JSONArray?.rows(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }
internal fun JSONArray?.words(): List<String> = if (this == null) emptyList() else (0 until length()).map { optString(it) }.filter { it.isNotEmpty() }
/** Text of a field; org.json would write a missing one as "null". */
internal fun JSONObject.text(name: String) = if (isNull(name)) "" else optString(name)

private const val MINUTE = 60_000L
private const val SLASH = "https://slashclient.pl"
private val lang get() = t("pl", "en")

class Story(val title: String, val version: String, val release: Boolean, val date: String, val picture: String?, val path: String?)

/** One release of the launcher and the mod, with what is new in it. */
class Release(val version: String, val date: String, val title: String, val notes: String)

/** Minecraft's patch notes from Mojang and SlashClient's own, from the same places as on a PC. */
object News {
    private const val MOJANG = "https://launchercontent.mojang.com"
    private val site = Article.Site(MOJANG, { null }, { it.host == "launchercontent.mojang.com" })

    fun minecraft(cache: File): List<Story> = WebText.json {
        JSONObject(WebText.get(cache, "$MOJANG/v2/javaPatchNotes.json", 30 * MINUTE)).getJSONArray("entries").rows().map { e ->
            Story(
                e.text("title"), e.text("version"), e.text("type") == "release", e.text("date"), e.optJSONObject("image")?.text("url")?.let(site::picture),
                e.text("contentPath").takeIf { it.matches(Regex("[\\w\\-/.]+\\.json")) && ".." !in it },
            )
        }.sortedByDescending { it.date }
    }

    fun article(cache: File, s: Story): List<Article.Block> = WebText.json {
        Article.read(JSONObject(WebText.get(cache, "$MOJANG/v2/${s.path ?: throw NotThere()}", 30 * MINUTE)).text("body"), site)
    }

    /** SlashClient's releases, the newest first, and whether there are older ones than these. */
    fun ours(cache: File, before: String?): Pair<List<Release>, Boolean> = WebText.json {
        val j = JSONObject(WebText.get(cache, "$SLASH/v1/changelog?limit=20&lang=$lang" + if (before != null) "&before=${WebText.enc(before)}" else "", 10 * MINUTE))
        j.optJSONArray("releases").rows().map { Release(it.text("version"), it.text("date"), it.text("title"), it.text("notes")) } to j.optBoolean("more")
    }

    fun notes(r: Release) = Article.read(Article.markdown(r.notes), site)
}

/** A page of a wiki as a list shows it: what opens it, and the place on it. */
class Hit(val page: String, val title: String, val text: String = "", val picture: String? = null, val anchor: String? = null)

class WikiPage(val title: String, val url: String, val blocks: List<Article.Block>)

/** The wikis from the launcher on a PC. The Polish Minecraft Wiki lives on Fandom, as in the game's own wiki screen. */
enum class Wiki(private val english: String, private val site: Article.Site, private val base: String) {
    SLASHCLIENT("SlashClient", Article.Site(SLASH, { u -> if (u.host == "slashclient.pl") slug(u, Regex("/(?:en/)?wiki/([a-z0-9-]{1,64})/?")) else null }, { it.host == "slashclient.pl" && it.path.startsWith("/wiki/img/") }), "$SLASH/v1/wiki"),
    // its "…CSS.png" are sheets of hundreds of little signs, of which the website shows a piece
    POLISH(
        "Minecraft", Article.Site("https://minecraft.fandom.com", { u -> if (u.host == "minecraft.fandom.com") title(u, "/pl/wiki/") else null }, { it.host == "static.wikia.nocookie.net" && it.path.startsWith("/minecraft_pl_gamepedia/images/") && "CSS" !in it.path }),
        "https://minecraft.fandom.com/pl",
    ),
    ENGLISH("Minecraft", Article.Site("https://minecraft.wiki", { u -> if (u.host == "minecraft.wiki") title(u, "/w/") else null }, { it.host == "minecraft.wiki" && it.path.startsWith("/images/") }), "https://minecraft.wiki"),
    SKYUP("SkyUp.pl", Article.Site("https://skyup.pl", { u -> if (u.host == "skyup.pl" || u.host == "wiki.skyup.pl") slug(u, Regex("/wiki/([^/]+)/?")) else null }, { it.host in SKYUP_PICTURES }), "https://skyup.pl/wiki");

    val title get() = if (this == ENGLISH) t("Minecraft (po angielsku)", english) else english
    private val minecraft get() = this == POLISH || this == ENGLISH

    /** What to read before searching for anything: the wiki's list of pages, or a few ideas from a wiki too big for one. */
    fun contents(cache: File): List<Pair<String, List<Hit>>> = WebText.json {
        when (this) {
            SLASHCLIENT -> index(cache).map { s -> s.text("title") to s.optJSONArray("pages").rows().map { Hit(it.text("slug"), it.text("title"), it.text("description")) } }
            POLISH -> listOf(t("Na przykład", "For example") to listOf("Stół rzemieślniczy", "Creeper", "Diament", "Zaklinanie", "Mikstury", "Osadnik", "Redstone").map { Hit(it, it) })
            ENGLISH -> listOf(t("Na przykład", "For example") to listOf("Crafting Table", "Creeper", "Diamond", "Enchanting", "Brewing", "Villager", "Netherite Ingot", "Redstone Dust").map { Hit(it, it) })
            SKYUP -> menu(WebText.get(cache, base, KEEP)).ifEmpty { throw IOException("no list of pages") }
        }
    }

    private fun index(cache: File) = JSONObject(WebText.get(cache, "$base?lang=$lang", 5 * MINUTE)).optJSONArray("sections").rows()

    fun search(cache: File, text: String): List<Hit> = WebText.json {
        val q = text.trim().replace(Regex("\\s+"), " ").take(100)
        when {
            q.isEmpty() -> emptyList()
            this == SLASHCLIENT -> best(index(cache).flatMap { it.optJSONArray("pages").rows() }, q)
            this == SKYUP -> if (q.length < 3) emptyList() else found(WebText.get(cache, query("type" to "search", "part" to "content", "search" to q), KEEP), q)
            else -> {
                val e = WebText.enc(q)
                // the Polish wiki has no pictures for a list
                val pictures = if (this == ENGLISH) "&generator=search&gsrsearch=$e&gsrnamespace=0&gsrlimit=20&prop=pageimages&piprop=thumbnail&pithumbsize=64" else ""
                val r = JSONObject(WebText.get(cache, "$base/api.php?format=json&formatversion=2&action=query&list=search&srsearch=$e&srnamespace=0&srlimit=20&srprop=snippet$pictures", KEEP)).optJSONObject("query") ?: JSONObject()
                val thumbs = r.optJSONArray("pages").rows().associate { it.text("title") to it.optJSONObject("thumbnail")?.text("source")?.let(site::picture) }
                r.optJSONArray("search").rows().map { Hit(it.text("title"), it.text("title"), Article.plain(it.text("snippet")), thumbs[it.text("title")]) }
            }
        }
    }

    fun article(cache: File, page: String): WikiPage = WebText.json {
        when {
            this == SLASHCLIENT -> JSONObject(WebText.get(cache, "$base/${WebText.enc(page)}?lang=$lang", 5 * MINUTE)).let { WikiPage(it.text("title"), "$SLASH/" + t("wiki/", "en/wiki/") + WebText.enc(page), Article.read(it.text("html"), site)) }
            this == SKYUP -> {
                val blocks = Article.read(WebText.get(cache, query("type" to "open-page", "part" to "content", "identifier" to page), KEEP), site)
                if (blocks.isEmpty()) throw NotThere()
                val name = contents(cache).flatMap { it.second }.firstOrNull { it.page == page }?.title ?: page
                WikiPage(name, "$base/${WebText.enc(page)}", blocks)
            }
            else -> {
                val j = JSONObject(WebText.get(cache, "$base/api.php?format=json&formatversion=2&action=parse&page=${WebText.enc(page)}&redirects=1&prop=text&disableeditsection=1&disablelimitreport=1&disabletoc=1", KEEP))
                val p = j.optJSONObject("parse") ?: throw if (j.optJSONObject("error")?.text("code") == "missingtitle") NotThere() else IOException("wiki: ${j.optJSONObject("error")}")
                WikiPage(p.text("title"), base + (if (this == POLISH) "/wiki/" else "/w/") + WebText.enc(p.text("title").replace(' ', '_')), Article.read(p.text("text"), site))
            }
        }
    }

    /** For a Minecraft wiki: the first of the titles it has a page of, and that page's name on the wiki in the language `other`. */
    fun first(cache: File, titles: List<String>, other: String = ""): Pair<String, String?>? = WebText.json {
        val asked = titles.filter { it.isNotEmpty() }.distinct().ifEmpty { return@json null }
        val more = if (other.isEmpty()) "" else "&prop=langlinks&lllang=$other"
        val q = JSONObject(WebText.get(cache, "$base/api.php?format=json&formatversion=2&action=query&redirects=1&titles=${WebText.enc(asked.joinToString("|"))}$more", KEEP)).optJSONObject("query") ?: return@json null
        fun step(list: String, title: String) = q.optJSONArray(list).rows().firstOrNull { it.text("from") == title }?.text("to") ?: title
        asked.firstNotNullOfOrNull { title ->
            val real = step("redirects", step("normalized", title))
            q.optJSONArray("pages").rows().firstOrNull { it.text("title") == real && !it.optBoolean("missing") && !it.optBoolean("invalid") }
        }?.let { p -> p.text("title") to p.optJSONArray("langlinks").rows().firstOrNull()?.text("title") }
    }

    private fun query(vararg q: Pair<String, String>) = "$base/query/" + WebText.enc(JSONObject(q.toMap()).toString())

    /** The categories and pages from the side menu of SkyUp's wiki. */
    internal fun menu(html: String): List<Pair<String, List<Hit>>> {
        val from = html.indexOf("id=\"wiki-toc\"")
        if (from < 0) return emptyList()
        val out = mutableListOf<Pair<String, MutableList<Hit>>>()
        for (m in Regex("<i>([\\s\\S]*?)</i>|<a\\s[^>]*href=\"([^\"]*)\"[^>]*>([\\s\\S]*?)</a>").findAll(html.substring(from, html.indexOf("</div>", from).let { if (it < 0) html.length else it }))) {
            val (group, href, name) = m.destructured
            if (href.isEmpty()) out.add(Article.plain(group) to mutableListOf())
            else site.link(Article.entities(href))?.page?.let { page ->
                if (out.isEmpty()) out.add("" to mutableListOf())
                out.last().second.add(Hit(page, Article.plain(name)))
            }
        }
        return out.filter { it.second.isNotEmpty() }
    }

    /** SkyUp's search answers with whole sections; the heading of each leads to its place on its page. */
    internal fun found(html: String, q: String): List<Hit> {
        // the site paints what it found yellow, also inside addresses
        val clean = html.replace(Regex("<span\\s+style\\s*=\\s*\"background-color:\\s*yellow;?\\s*\">([\\s\\S]*?)</span>", RegexOption.IGNORE_CASE), "$1")
            .replace(Regex("&lt;span style=&quot;background-color:\\s*yellow;?\\s*&quot;&gt;|&lt;/span&gt;", RegexOption.IGNORE_CASE), "")
        val out = mutableListOf<Pair<Article.Head, StringBuilder>>()
        for (b in Article.read(clean, site)) when (b) {
            is Article.Head -> if (b.level == 1) out.add(b to StringBuilder())
            is Article.Para -> out.lastOrNull()?.second?.append(b.spans.joinToString("") { it.text })?.append(' ')
            is Article.Row -> out.lastOrNull()?.second?.append(b.cells.joinToString(" ") { c -> c.spans.joinToString("") { it.text } })?.append(' ')
            is Article.Shot -> {}
        }
        return out.mapNotNull { (h, text) -> h.link?.page?.let { Hit(it, h.text, around(text.toString().trim(), q), anchor = h.link.anchor) } }.take(40)
    }

    /** A bit of the text around the first place the words are in. */
    private fun around(text: String, q: String): String {
        val from = maxOf(0, text.indexOf(q, ignoreCase = true) - 50)
        return (if (from > 0) "…" else "") + text.drop(from).take(160).trim() + if (text.length > from + 160) "…" else ""
    }

    /** SlashClient's pages with all the words, the title counting most, as on the website. */
    internal fun best(pages: List<JSONObject>, q: String): List<Hit> {
        val words = fold(q).split(' ').filter { it.isNotEmpty() }.take(8)
        return pages.map { p ->
            val parts = listOf(fold(p.text("title")) to 10, fold(p.text("description")) to 4, fold(p.optJSONArray("headings").words().joinToString(" ")) to 2, p.text("slug") to 1)
            val scores = words.map { w -> parts.sumOf { (text, worth) -> if (w in text) worth else 0 } }
            p to if (scores.any { it == 0 }) 0 else scores.sum()
        }.filter { it.second > 0 }.sortedByDescending { it.second }.map { (p, _) -> Hit(p.text("slug"), p.text("title"), p.text("description")) }
    }

    companion object {
        private const val KEEP = 3 * 24 * 60 * MINUTE

        /** The wikis for the player's language: Polish players also get the English one, which knows more. */
        fun all() = entries.filter { it != POLISH || lang == "pl" }

        /** Lower case without accents, so "wlacz" finds "Włącz". */
        private fun fold(s: String) = Normalizer.normalize(s.lowercase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")
    }
}

private val SKYUP_PICTURES = setOf("skyup.pl", "i.imgur.com", "img.ssrv.it", "s.namemc.com", "static.wikia.nocookie.net", "minecraft.wiki", "minewiki.pl")

private fun slug(u: URL, path: Regex) = path.matchEntire(u.path)?.let { Article.decode(it.groupValues[1]).lowercase() }?.takeIf { it.matches(Regex("[a-z0-9][a-z0-9-]{0,79}")) }

/** The article a wiki's address is about; not files, categories and pages nobody wrote yet, which open in the browser. */
private fun title(u: URL, path: String) = if (!u.path.startsWith(path) || Regex("(^|&)action=").containsMatchIn(u.query.orEmpty())) null
else Article.decode(u.path.removePrefix(path)).replace('_', ' ').takeIf { it.isNotEmpty() && !it.contains(Regex("^[\\p{L} ]+:")) }
