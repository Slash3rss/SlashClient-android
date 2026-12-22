package pl.slashclient.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ArticleTest {
    private val site = Article.Site("https://wiki.test", { if (it.host == "wiki.test" && it.path.startsWith("/w/")) it.path.drop(3) else null }, { it.host == "wiki.test" })
    private fun read(html: String) = Article.read(html, site)
    private fun words(b: Article.Block) = when (b) {
        is Article.Head -> "h${b.level} ${b.text}"
        is Article.Para -> "${b.depth}${b.mark} " + b.spans.joinToString("") { it.text }
        is Article.Shot -> "pic ${b.pic.url}"
        is Article.Row -> b.cells.joinToString("|") { c -> c.spans.joinToString("") { it.text } }
    }
    private fun lines(html: String) = read(html).map(::words)

    @Test
    fun mojangsHtmlWithoutClosingTags() {
        assertEquals(
            listOf("0 Hello & hi", "0 Bye", "h1 New", "1• one", "2• deep", "1• two"),
            lines("<p>Hello &amp; <b>hi</b><p>Bye<h1>New</h1><ul><li>one<ul><li>deep</ul><li>two</ul><h1>Empty</h1>"),
        )
        val link = (read("<p><a href=https://bugs.test/MC-1 rel=\"noopener noreferrer\"target=_blank>MC-1</a>").single() as Article.Para).spans.single()
        assertEquals("https://bugs.test/MC-1", link.link!!.url)
    }

    @Test
    fun onlyTextGoodLinksAndTheSitesPictures() {
        assertEquals(listOf("0 a 1 < 2 b"), lines("<p>a <script>alert('<p>x')</script><style>p{}</style><span style=\"display: none\">no<span>pe</span></span>1 < 2 <!-- c --> b</p>"))
        fun link(href: String) = (read("<a href=\"$href\">x</a>").single() as Article.Para).spans.single().link
        for (bad in listOf("javascript:alert(1)", "http://a.test/", "data:text/html,x", "intent://x", "file:///x", "https://a@b.test/")) assertNull(bad, link(bad))
        assertEquals(Article.Link("Oak", "Crafting"), link("/w/Oak#Crafting"))
        assertEquals(Article.Link(anchor = "ą"), link("#%C4%85"))
        assertEquals(emptyList<String>(), lines("<img src=https://evil.test/a.png><img src='http://wiki.test/a.png'><img src=/a.svg>"))
        assertEquals(listOf("pic https://wiki.test/a.png"), lines("<div><img src=data:image/gif;base64,x data-src=/a.png></div>"))
    }

    @Test
    fun tablesKeepTheirColumns() {
        val b = read("<table><caption>T</caption><tr><th>A<th>B<th>C<tr><td rowspan=2>1<td>2<td>3<tr><td colspan=2>4</table><p>after")
        assertEquals(listOf("0 T", "A|B|C", "1|2|3", "|4", "0 after"), b.map(::words))
        assertEquals(3, (b[1] as Article.Row).table.widths.size)
        assertEquals("a frame is no table", listOf("0 x\ny"), lines("<table><tr><td><p>x</p><p>y</p></td></tr></table>"))
    }

    @Test
    fun craftingGridShowsOneKindOfEachItem() {
        val slot = "<span class=\"invslot\"></span>"
        val b = read("<span class=mcui><span class=\"mcui-row\">$slot<span class=\"invslot animated\"><span class=invslot-item><img src=/a.png width=32></span><span class=invslot-item><img src=/b.png></span></span></span><span class=\"mcui-row\">$slot</span></span>")
        assertEquals(listOf("", "https://wiki.test/a.png", null, ""), (b.single() as Article.Para).spans.map { it.pic?.url })
    }

    @Test
    fun releaseNotes() {
        assertEquals(
            listOf("h3 Nowe", "1• Mapa ma tryb <b> i code", "2• głębiej", "1• druga linia", "0 Koniec"),
            lines(Article.markdown("<!-- nowosc: x -->\n### Nowe\n- **Mapa** ma *tryb* <b> i `code`\n  - głębiej\n- druga\n  linia\n\nKoniec [x](javascript:1)".replace(" [x](javascript:1)", ""))),
        )
        val s = (read(Article.markdown("**a** [b](https://c.test/x_(y)) [z](http://no.test)")).single() as Article.Para).spans
        assertTrue(s[0].bold)
        assertEquals("https://c.test/x_(y)", s.first { it.text == "b" }.link!!.url)
        assertNull(s.last().link)
    }

    @Test
    fun skyupMenuAndSearch() {
        val menu = Wiki.SKYUP.menu("<div id=\"wiki-toc\" class=\"container\"><i>Ogólne</i><ul><li><a href=\"/wiki/anyblock\">AnyBlock</a></li></ul><i>Puste</i></div><a href=\"/wiki/x\">x</a>")
        assertEquals(listOf("Ogólne" to listOf("anyblock")), menu.map { (n, h) -> n to h.map { it.page } })
        val hits = Wiki.SKYUP.found("<h1 id=\"wyszukiwanie\">Wyszukiwanie: lej</h1><h1 id=\"[a](b)\"><a href=\"/wiki/leje#czym-są\">Czym są <span style=\"background-color: yellow\">lej</span>e?</a></h1><p>To jest lej.</p>", "lej")
        assertEquals(listOf("leje", "czym-są", "Czym są leje?", "To jest lej."), hits.single().let { listOf(it.page, it.anchor, it.title, it.text) })
    }

    @Test
    fun ownWikiIsSearchedByAllWords() {
        val pages = listOf("""{"slug":"a","title":"Znajomi","description":"mapa"}""", """{"slug":"b","title":"Włącz mapę","headings":["Znajomi"]}""", """{"slug":"c","title":"Mapa znajomych","headings":["Znajomi"]}""").map(::JSONObject)
        assertEquals(listOf("b"), Wiki.SLASHCLIENT.best(pages, "wlacz MAPE").map { it.page })
        assertEquals(listOf("c", "a"), Wiki.SLASHCLIENT.best(pages, "mapa znajom").map { it.page })
    }
}
