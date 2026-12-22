package pl.slashclient.launcher

import java.net.MalformedURLException
import java.net.URL
import java.net.URLDecoder

/**
 * Pages from the internet (news, wikis, release notes) as simple blocks the launcher draws itself. Nothing of the page
 * runs or styles anything here: only the parts below come out of it, links lead to https or to another article, and
 * pictures load only from where the site keeps them.
 */
object Article {
    /** Where a link leads: to another article of the same wiki, a place on this one, or a page in the browser. */
    data class Link(val page: String? = null, val anchor: String? = null, val url: String? = null)
    data class Pic(val url: String, val alt: String, val w: Int, val h: Int)
    data class Span(val text: String, val bold: Boolean, val italic: Boolean, val struck: Boolean, val code: Boolean, val link: Link?, val pic: Pic? = null)

    sealed interface Block
    class Head(val level: Int, val text: String, val anchor: String?, val link: Link?) : Block
    /** `depth` 0 is a paragraph, more is an item of a list; its mark stands only before its first paragraph. */
    class Para(val spans: List<Span>, val depth: Int, val mark: String) : Block
    class Shot(val pic: Pic) : Block
    /** One row of a table; the rows of one table share it, so they scroll sideways together. */
    class Row(val table: Table, val cells: List<Cell>) : Block
    /** Widths of its columns in dp. */
    class Table(val widths: IntArray)
    /** `cols`: how many columns it goes across. */
    class Cell(val spans: List<Span>, val head: Boolean, val cols: Int)

    /** What differs between the sites: the base of their links, which of them are articles, and which pictures may load. */
    class Site(val origin: String, val page: (URL) -> String?, val image: (URL) -> Boolean) {
        fun link(href: String): Link? {
            if (href.startsWith("#")) return Link(anchor = decode(href.drop(1)))
            val url = resolve(href) ?: return null
            page(url)?.let { return Link(it, url.ref?.let(::decode)) }
            return if (url.protocol == "https" && url.userInfo == null) Link(url = url.toString()) else null
        }

        fun picture(src: String): String? {
            val url = resolve(src) ?: return null
            return if (url.protocol == "https" && url.userInfo == null && url.port == -1 && !vector.containsMatchIn(url.path) && image(url)) url.toString() else null
        }

        private fun resolve(href: String) = try {
            URL(URL(origin), href)
        } catch (e: MalformedURLException) {
            null
        }
    }

    /** Drawings Android cannot read; the wikis' smaller copies of them are ordinary pictures. */
    private val vector = Regex("\\.svg(/revision/latest)?$")

    /** "%C4%85" to "ą"; the text as it was when it is not valid. */
    fun decode(s: String): String = try {
        URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
    } catch (e: IllegalArgumentException) {
        s
    }

    fun read(html: String, site: Site): List<Block> = Reader(site).also { r -> scan(html, r) }.finish()

    /** Words without any markup, like a search result's. */
    fun plain(html: String) = entities(html.replace(Regex("<[^>]*>"), "")).replace(Regex("\\s+"), " ").trim()

    private val names = mapOf(
        "amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "ndash" to "–", "mdash" to "—", "hellip" to "…", "times" to "×",
        "rarr" to "→", "larr" to "←", "lsquo" to "‘", "rsquo" to "’", "ldquo" to "“", "rdquo" to "”", "bdquo" to "„", "copy" to "©", "laquo" to "«",
        "raquo" to "»", "middot" to "·", "bull" to "•", "deg" to "°",
    )
    private val entity = Regex("&(#[xX][0-9a-fA-F]{1,6}|#[0-9]{1,7}|[a-zA-Z]+);")

    fun entities(s: String): String = if ('&' !in s) s else entity.replace(s) { m ->
        val e = m.groupValues[1]
        if (e[0] != '#') return@replace names[e] ?: m.value
        val code = if (e[1] in "xX") e.drop(2).toInt(16) else e.drop(1).toInt()
        if (code == 160) " " else if (code > 0 && Character.isValidCodePoint(code)) String(Character.toChars(code)) else m.value
    }

    // ---- reading HTML, also Mojang's, which leaves out closing tags and quotes

    private fun scan(html: String, out: Reader) {
        var i = 0
        val n = html.length
        while (i < n) {
            val lt = html.indexOf('<', i).let { if (it < 0) n else it }
            if (lt > i) out.text(html.substring(i, lt))
            if (lt == n) break
            i = lt + 1
            if (html.startsWith("!--", i)) {
                i = html.indexOf("-->", i).let { if (it < 0) n else it + 3 }
                continue
            }
            val close = i < n && html[i] == '/'
            if (close) i++
            if (i >= n || !(html[i] in 'a'..'z' || html[i] in 'A'..'Z')) {
                if (!close && i < n && html[i] == '!') i = html.indexOf('>', i).let { if (it < 0) n else it + 1 } else out.text(if (close) "</" else "<")
                continue
            }
            val start = i
            while (i < n && (html[i].isLetterOrDigit() || html[i] == '-')) i++
            val name = html.substring(start, i).lowercase()
            val attrs = HashMap<String, String>()
            var self = false
            while (i < n && html[i] != '>') {
                if (html[i].isWhitespace() || html[i] == '/') {
                    self = html[i] == '/'
                    i++
                    continue
                }
                self = false
                val from = i
                i++
                while (i < n && !html[i].isWhitespace() && html[i] !in "=/>") i++
                val key = html.substring(from, i).lowercase()
                while (i < n && html[i].isWhitespace()) i++
                var value = ""
                if (i < n && html[i] == '=') {
                    i++
                    while (i < n && html[i].isWhitespace()) i++
                    if (i < n && html[i] in "\"'") {
                        val end = html.indexOf(html[i], i + 1).let { if (it < 0) n else it }
                        value = html.substring(i + 1, end)
                        i = minOf(end + 1, n)
                    } else {
                        val v = i
                        while (i < n && !html[i].isWhitespace() && html[i] != '>') i++
                        value = html.substring(v, i)
                    }
                }
                attrs.putIfAbsent(key, entities(value))
            }
            i++
            if (close) out.close(name) else out.open(name, attrs, self || name in void)
        }
    }

    private val void = setOf("br", "hr", "img", "wbr", "col", "area", "source", "track", "input", "link", "meta", "base", "embed", "param")
    private val dropped = setOf(
        "script", "style", "noscript", "iframe", "object", "embed", "form", "input", "button", "textarea", "select", "option",
        "svg", "math", "template", "audio", "video", "canvas", "link", "meta", "head", "title", "frame", "frameset", "applet", "base",
    )
    /** Parts of a wiki's page that make no sense outside it, the same as on a PC (wikiHtml.ts). */
    private val droppedClasses = setOf(
        "mw-editsection", "navbox", "navbox-wrapper", "reference", "mw-references-wrap", "references", "noprint", "toc", "mw-empty-elt",
        "printfooter", "catlinks", "mw-cite-backlink", "hidden-alt-text", "msgbox", "navbox-navbar", "navbar-mini", "navbar", "history-json", "chest-json",
    )
    private val blocks = setOf("p", "div", "ul", "ol", "li", "blockquote", "pre", "hr", "figure", "figcaption", "dl", "dt", "dd", "caption", "section", "center")
    private val hidden = Regex("display\\s*:\\s*none", RegexOption.IGNORE_CASE)
    // zero-width marks and soft hyphens
    private val invisible = Regex("[\u200b-\u200d\u2060\ufeff\u00ad]")

    private class Count(val ordered: Boolean, val depth: Int, var n: Int = 0)
    private class Item(val depth: Int, var mark: String)
    private data class Style(
        val bold: Boolean = false, val italic: Boolean = false, val struck: Boolean = false, val code: Boolean = false, val pre: Boolean = false,
        val link: Link? = null, val list: Count? = null, val item: Item? = null, val pictures: Boolean = false,
    )
    /** An open element. `frames`: of its children, shown one at a time by the wiki, only the first is kept. */
    private class Open(val name: String, val style: Style, val frames: Boolean, val slot: Int) {
        var seen = false
    }
    private class Raw(val head: Boolean, val cols: Int, val down: Int, val spans: MutableList<Span> = mutableListOf())
    private class Title(val level: Int, var anchor: String?, val text: StringBuilder = StringBuilder(), var link: Link? = null)

    private class Reader(private val site: Site) {
        private val out = mutableListOf<Block>()
        private val stack = ArrayDeque<Open>()
        private var spans = mutableListOf<Span>()
        private var title: Title? = null
        private var section: String? = null
        private var rows: MutableList<MutableList<Raw>>? = null
        private var deep = 0
        private var cell: Raw? = null
        private var skip: String? = null
        private var skipped = 0

        private val style get() = stack.lastOrNull()?.style ?: Style()
        private val target get() = cell?.spans ?: spans

        private fun add(text: String, pic: Pic? = null) {
            val s = style
            val last = target.lastOrNull()
            // spaces and lines fold as on a page
            val t = if (pic == null && !s.pre && (last == null || last.pic == null && last.text.last().isWhitespace())) text.trimStart(' ') else text
            if (t.isNotEmpty() || pic != null) target.add(Span(t, s.bold, s.italic, s.struck, s.code, s.link, pic))
        }

        private fun newLine() {
            if (target.isNotEmpty()) add("\n")
        }

        fun text(raw: String) {
            if (skip != null) return
            val s = entities(raw).replace(invisible, "").let { if (style.pre) it else it.replace(Regex("\\s+"), " ") }
            title?.let { it.text.append(s) } ?: add(s)
        }

        fun open(name: String, attrs: Map<String, String>, self: Boolean) {
            if (skip != null) {
                if (name == skip && !self) skipped++
                return
            }
            val classes = attrs["class"].orEmpty().split(' ', '\n', '\t')
            val parent = stack.lastOrNull()
            val later = parent != null && parent.frames && parent.seen
            parent?.seen = true
            if (later || name in dropped || classes.any { it in droppedClasses } || hidden.containsMatchIn(attrs["style"].orEmpty())) {
                if (!self) {
                    skip = name
                    skipped = 1
                }
                return
            }
            var s = style
            if (rows == null && title == null && (name in blocks || name == "table" || name.length == 2 && name[0] == 'h' && name[1] in '1'..'6')) flush()
            when (name) {
                "b", "strong", "th", "dt" -> s = s.copy(bold = true)
                "i", "em" -> s = s.copy(italic = true)
                "s", "del" -> s = s.copy(struck = true)
                "code", "kbd" -> s = s.copy(code = true)
                "pre" -> s = s.copy(code = true, pre = true)
                "a" -> {
                    s = s.copy(link = attrs["href"]?.let { site.link(it) })
                    title?.link = s.link
                }
                // Fandom loads pictures later: the real address waits in data-src
                "img" -> (site.picture(attrs["src"].orEmpty()) ?: attrs["data-src"]?.let { site.picture(it) })?.let { url ->
                    fun size(side: String) = attrs[side]?.toIntOrNull() ?: Regex("(?:^|;)\\s*$side\\s*:\\s*(\\d{1,4})px").find(attrs["style"].orEmpty())?.groupValues?.get(1)?.toInt() ?: 0
                    if (title == null) add("", Pic(url, attrs["alt"].orEmpty(), size("width"), size("height")))
                }
                "br" -> title?.text?.append(' ') ?: add("\n")
                "section" -> section = attrs["id"]
                "h1", "h2", "h3", "h4", "h5", "h6" -> if (rows == null) {
                    title = Title(name[1] - '0', attrs["id"] ?: section)
                    section = null
                }
                "ul", "ol" -> s = s.copy(list = Count(name == "ol", (s.list?.depth ?: 0) + 1), item = null)
                "li" -> if (rows == null) s.list.let { l ->
                    if (l != null) l.n++
                    s = s.copy(item = Item(l?.depth ?: 1, if (l?.ordered == true) "${l.n}." else "•"))
                }
                "table" -> if (++deep == 1) rows = mutableListOf()
                "tr" -> if (deep == 1) rows!!.add(mutableListOf())
                "td", "th" -> {}
                "span" -> {
                    // older MediaWiki keeps a heading's place on the span inside it
                    if ("mw-headline" in classes) title?.let { it.anchor = attrs["id"] ?: it.anchor }
                    // a crafting grid: its rows under each other, an arrow, and what is made
                    if ("mcui-row" in classes) newLine()
                    if ("mcui-arrow" in classes) add(" → ")
                    // Fandom's items are pieces of one big picture: their names instead
                    if ("sprite" in classes) attrs["title"]?.let { add("$it ") }
                }
            }
            if (rows != null) {
                if (deep == 1 && (name == "td" || name == "th")) {
                    val r = rows!!
                    if (r.isEmpty()) r.add(mutableListOf())
                    fun span(a: String, most: Int) = (attrs[a]?.toIntOrNull() ?: 1).coerceIn(1, most)
                    cell = Raw(name == "th", span("colspan", 12), span("rowspan", 50)).also { r.last().add(it) }
                } else if (cell != null && (name in blocks || name == "tr" && deep > 1)) newLine()
                else if (cell != null && (name == "td" || name == "th")) add(" ")
            }
            if (self) return
            val pictures = s.pictures || "infobox-imagearea" in classes
            stack.add(Open(name, s.copy(pictures = pictures), "animated" in classes || pictures && "tabber" in classes, if ("invslot" in classes) target.size else -1))
        }

        fun close(name: String) {
            if (skip != null) {
                if (name == skip && --skipped == 0) skip = null
                return
            }
            // a closing tag without its element is left out; others also close what was left open inside
            val at = stack.indexOfLast { it.name == name }
            if (at >= 0) while (stack.size > at) end()
        }

        private fun end() {
            val o = stack.last()
            when (o.name) {
                "h1", "h2", "h3", "h4", "h5", "h6" -> title?.let { h ->
                    title = null
                    val text = h.text.toString().replace(Regex("\\s+"), " ").trim()
                    if (text.isNotEmpty()) out.add(Head(h.level, text, h.anchor, h.link))
                }
                "td", "th" -> if (deep == 1) cell = null
                "table" -> if (--deep == 0) endTable()
                "span" -> if (o.slot == target.size) add("", Pic("", "", 32, 32))
                else -> if (o.name in blocks) flush()
            }
            stack.removeLast()
        }

        /** Without spaces and empty lines at the ends. */
        private fun tidy(list: MutableList<Span>): List<Span> {
            fun blank(s: Span) = s.pic == null && s.text.isBlank()
            while (list.isNotEmpty() && blank(list.first())) list.removeAt(0)
            while (list.isNotEmpty() && blank(list.last())) list.removeAt(list.lastIndex)
            if (list.isNotEmpty()) {
                list[0] = list[0].let { it.copy(text = it.text.trimStart()) }
                list[list.lastIndex] = list.last().let { it.copy(text = it.text.trimEnd()) }
            }
            return list
        }

        private fun flush() {
            if (rows != null) return
            val list = tidy(spans)
            spans = mutableListOf()
            if (list.isEmpty()) return
            val item = style.item
            val only = list.singleOrNull()?.pic
            if (only != null && item == null) {
                if (only.url.isNotEmpty()) out.add(Shot(only))
                return
            }
            out.add(Para(list, item?.depth ?: 0, item?.mark.orEmpty()))
            item?.mark = ""
        }

        private fun endTable() {
            val all = rows!!
            rows = null
            cell = null
            flush() // its title
            // cells that go down over the next rows keep their place there, so columns stay under their headings
            val down = IntArray(MAX_COLUMNS)
            val lines = all.map { row ->
                val line = mutableListOf<Cell>()
                var col = 0
                fun above() {
                    while (col < MAX_COLUMNS && down[col] > 0) {
                        down[col++]--
                        line.add(Cell(emptyList(), false, 1))
                    }
                }
                for (c in row) {
                    above()
                    if (col >= MAX_COLUMNS) break
                    val cols = minOf(c.cols, MAX_COLUMNS - col)
                    for (i in col until col + cols) down[i] = c.down - 1
                    line.add(Cell(tidy(c.spans), c.head, cols))
                    col += cols
                }
                above()
                line
            }.filter { r -> r.any { it.spans.isNotEmpty() } }
            val count = lines.maxOfOrNull { r -> r.sumOf { it.cols } } ?: return
            // one column is a frame around something, not a table
            if (count == 1) return lines.forEach { r -> r[0].spans.let { s -> out.add(s.singleOrNull()?.pic?.let(::Shot) ?: Para(s, 0, "")) } }
            val widths = IntArray(count)
            for (wide in listOf(false, true)) for (r in lines) {
                var col = 0
                for (c in r) {
                    val need = need(c.spans)
                    if (!wide && c.cols == 1) widths[col] = maxOf(widths[col], need)
                    if (wide && c.cols > 1) (need - widths.slice(col until col + c.cols).sum()).let { if (it > 0) widths[col + c.cols - 1] += it }
                    col += c.cols
                }
            }
            val table = Table(widths)
            lines.forEach { out.add(Row(table, it)) }
        }

        /** How wide a cell wants to be: its longest line, but not wider than most of a phone. */
        private fun need(spans: List<Span>): Int {
            var most = 0
            var now = 0
            for (s in spans) {
                if (s.pic != null) now += inline(s.pic).first + 2
                else s.text.split('\n').forEachIndexed { i, line ->
                    if (i > 0) { most = maxOf(most, now); now = 0 }
                    now += line.length * 8
                }
            }
            return (maxOf(most, now) + 20).coerceIn(48, 230)
        }

        fun finish(): List<Block> {
            while (stack.isNotEmpty()) end()
            flush()
            // headings of parts that work only on the website would be left with nothing under them
            val kept = ArrayDeque<Block>()
            for (b in out.asReversed()) {
                val next = kept.firstOrNull()
                if (b is Head && b.link == null && (next == null || next is Head && next.level <= b.level)) continue
                kept.addFirst(b)
            }
            return kept.toList()
        }
    }

    private const val MAX_COLUMNS = 40

    /** The size in dp of a picture in a line of text. */
    fun inline(p: Pic): Pair<Int, Int> {
        val w = if (p.w > 0) p.w else if (p.h > 0) p.h else 24
        val h = if (p.h > 0) p.h else w
        return if (w <= 160) w to h else 160 to maxOf(1, h * 160 / w)
    }

    // ---- release notes

    private val inlineMark = Regex("`([^`]+)`|\\*\\*(?=\\S)(.+?)\\*\\*|(?<!\\w)\\*(?=[^\\s*])([^*]+?)\\*(?!\\w)|\\[([^\\]]+)\\]\\(((?:[^()\\s]|\\([^()\\s]*\\))+)\\)")
    private val listMark = Regex("^([ \\t]*)([-*+]|\\d{1,3}[.)])[ \\t]+(.*)$")
    private val headMark = Regex("^\\s{0,3}(#{1,6})[ \\t]+(.+?)[ \\t#]*$")
    private val lineMark = Regex("^\\s*(-{3,}|\\*{3,}|_{3,})\\s*$")

    /** The small part of Markdown our release notes use (releaseNotes.ts), as HTML for read(). */
    fun markdown(md: String): String {
        fun inline(s: String): String = inlineMark.replace(s) { m ->
            val (code, bold, italic, name, to) = m.destructured
            when {
                code.isNotEmpty() -> "<code>$code</code>"
                bold.isNotEmpty() -> "<b>${inline(bold)}</b>"
                italic.isNotEmpty() -> "<i>${inline(italic)}</i>"
                else -> "<a href=\"$to\">${inline(name)}</a>"
            }
        }
        val out = StringBuilder()
        val lists = ArrayDeque<Pair<Int, String>>()
        var words = ""
        fun flush() {
            if (words.isNotEmpty()) out.append(inline(words))
            words = ""
        }
        fun endLists() {
            flush()
            while (lists.isNotEmpty()) out.append("</${lists.removeLast().second}>")
        }
        val text = md.replace(Regex("<!--[\\s\\S]*?(?:-->|$)"), "").replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        for (line in text.lines()) {
            val head = headMark.find(line)
            val item = listMark.find(line)
            if (line.isBlank() || lineMark.matches(line)) {
                endLists()
                out.append("<p>")
            } else if (head != null) {
                endLists()
                val (level, name) = head.destructured
                out.append("<h${level.length}>${inline(name)}</h${level.length}>")
            } else if (item != null) {
                flush()
                val (space, mark, rest) = item.destructured
                val indent = space.replace("\t", "  ").length
                while (lists.size > 1 && indent < lists.last().first) out.append("</${lists.removeLast().second}>")
                if (lists.isEmpty() || indent >= lists.last().first + 2) {
                    lists.add(indent to if (mark[0].isDigit()) "ol" else "ul")
                    out.append("<${lists.last().second}>")
                }
                out.append("<li>")
                words = rest.trim()
            } else {
                words = "$words ${line.trim().removePrefix("&gt;").trim()}".trim()
            }
        }
        endLists()
        return out.toString()
    }
}
