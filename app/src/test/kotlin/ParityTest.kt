package pl.slashclient.launcher

import java.io.File
import java.time.LocalDate
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** What came to the phone from the launcher on a PC: themes, project details, texture previews, the skin editor, copies of profiles, the speed limit. */
class ParityTest {
    @get:Rule
    val folder = TemporaryFolder()
    private fun file(at: File, text: String) = at.apply { parentFile!!.mkdirs(); writeText(text) }

    // ---- themes

    @Test
    fun aHolidayCoversTheThemeUnlessItIsOff() {
        val eve = LocalDate.of(2026, 12, 24)
        val june = LocalDate.of(2026, 6, 1)
        fun worn(day: LocalDate, theme: String, seasonal: Boolean = true, picked: String = "", off: Set<String> = emptySet()) = Themes.worn(day, theme, "#ff0000", seasonal, picked, off)
        assertSame(Look.CHRISTMAS, worn(eve, "light"))
        assertTrue(worn(eve, "light", seasonal = false).paper.light)
        assertTrue(worn(eve, "light", off = setOf("seasonal")).paper.light)
        assertSame(Look.HALLOWEEN, worn(june, "red", seasonal = false, picked = "halloween"))
        assertFalse(worn(june, "red", picked = "halloween", off = setOf("seasonalPick")) === Look.HALLOWEEN)
        assertSame(Look.USUAL, worn(june, "from-a-newer-launcher"))
    }

    @Test
    fun whiteIsReadOnEveryButton() {
        for (l in Themes.all.drop(1).map { it.look } + listOf("#ffffff", "#ffff00", "#000000", "nonsense").map(Themes::own)) assertTrue(l.button.all { Themes.contrast(it) >= 4.5 })
        assertEquals("#3b82f6", Themes.hex(Themes.colour("#3B82F6")!!))
        assertNull(Themes.colour("#3b82f"))
    }

    // ---- details and textures

    @Test
    fun picturesOfAProjectComeChosenFirst() {
        val m = About.modrinth(JSONObject("""{"slug":"sodium","project_type":"mod","gallery":[{"url":"https://a/2","ordering":2,"title":null},{"url":"https://a/1","raw_url":"https://a/1r","ordering":1,"title":"Jeden"},{"url":"https://a/3","ordering":9,"featured":true},{"url":"http://a/4"}]}"""))
        assertEquals("https://modrinth.com/mod/sodium", m.page)
        assertEquals(listOf("https://a/3", "https://a/1", "https://a/2"), m.pictures.map { it.small })
        assertEquals("https://a/1r" to "Jeden", m.pictures[1].let { it.full to it.title })
        assertEquals("", m.pictures[2].title)
        val c = About.curse(JSONObject("""{"links":{"websiteUrl":"https://evil.example/x"},"screenshots":[{"url":"https://a/f","thumbnailUrl":"https://a/t"},{"url":null}]}"""))
        assertEquals("", c.page)
        assertEquals(listOf("https://a/t" to "https://a/f"), c.pictures.map { it.small to it.full })
    }

    private fun zip(name: String, vararg files: Pair<String, String>) = File(folder.root, name).also { f -> ZipOutputStream(f.outputStream()).use { z -> for ((n, text) in files) { z.putNextEntry(ZipEntry(n)); z.write(text.toByteArray()); z.closeEntry() } } }

    @Test
    fun aPackIsComparedWithTheGame() {
        val t = "assets/minecraft/textures"
        val game = zip("game.jar", "$t/block/stone.png" to "s", "$t/block/dirt.png" to "d", "$t/block/oak_planks.png" to "o", "$t/item/apple.png" to "a", "$t/block/azalea_top.png" to "z")
        // inside a folder of its own, with an old name, one picture the same as the game's and one the game does not have
        val pack = zip("pack.zip", "My/pack.mcmeta" to "{}", "My/$t/blocks/planks_oak.png" to "O", "My/$t/block/stone.png" to "S", "My/$t/block/dirt.png" to "d", "My/$t/block/other.png" to "x", "My/$t/item/apple.png" to "A", "My/$t/block/azalea_top.png" to "Z", "My/assets/minecraft/sounds/a.ogg" to "")
        val l = Textures.compare(pack, game)
        assertEquals(listOf("stone", "oak planks", "apple", "azalea top"), l.pairs.map { it.name })
        assertEquals("O", String(l.pairs[1].pack))
        assertEquals("o", String(l.pairs[1].game))
        assertEquals(Triple(4, 1, listOf("sounds")), Triple(l.blocks, l.items, l.other))
    }

    // ---- drawing a skin

    @Test
    fun thePenStaysOnTheBodyAndCanBeTakenBack() {
        val p = SkinPaint(IntArray(64 * 64), false)
        p.begin()
        p.fill(8, 8, 7) // the front of the head
        assertEquals(64, p.pixels.count { it == 7 })
        p.dot(0, 0, 7) // beside the head's box
        assertEquals(0, p.pixels[0])
        p.begin()
        p.line(8, 8, 15, 15, 9)
        assertEquals(8, p.pixels.count { it == 9 })
        p.back()
        assertEquals(0, p.pixels.count { it == 9 })
        p.again()
        assertEquals(8, p.pixels.count { it == 9 })
        p.back(); p.back()
        assertFalse(p.changed)
        p.layer = SkinPaint.Layer.OUTER
        p.dot(8, 8, 7)
        assertFalse(p.changed)
        p.dot(40, 8, 7)
        assertTrue(p.changed)
    }

    @Test
    fun sidesNeverOverlapAndSlimArmsAreNarrower() {
        for ((slim, dots) in listOf(false to 3264, true to 3136)) {
            val seen = IntArray(64 * 64)
            for (s in SkinPaint(IntArray(64 * 64), slim).sides) for (y in s.y until s.y + s.h) for (x in s.x until s.x + s.w) seen[y * 64 + x]++
            assertEquals(1, seen.max())
            assertEquals(dots, seen.sum())
        }
        assertEquals(1632, SkinPaint.blank().pixels.count { it != 0 })
    }

    @Test
    fun anOfflineSkinGoesToTheGameOnlyForItsNick() {
        file(File(folder.root, "offline-skins.json"), """[{"name":"Steve","hash":"0123456789abcdef","slim":true},{"name":"Zly","hash":"../../x"}]""")
        fun java(nick: String, offline: Boolean = true) = OfflineSkins.java(folder.root, Account(nick, "id", "0", "0", if (offline) "" else "token", 0))
        assertEquals(listOf("-Dslashclient.offlineSkin=0123456789abcdef", "-Dslashclient.offlineSkinSlim=true"), java("steve"))
        assertEquals(emptyList<String>(), java("Zly"))
        assertEquals(emptyList<String>(), java("steve", offline = false))
    }

    // ---- copies on the account

    @Test
    fun whatIsLeftOutIsNotInTheCopyNorNews() {
        val p = Profiles.save(Profile(File(folder.root, "profiles/1"), "1.21.4", "Profil", false))
        for (n in listOf("mods/a.jar", "mods/b.jar", "config/x/one.txt", "config/two.txt", "options.txt")) file(File(p.dir, n), n)
        val skip = setOf("mods/b.jar", "config/x")
        fun packed(cloud: Boolean): Pair<List<String>, JSONObject> {
            val to = File(folder.root, "out.mrpack")
            ProfilePack.write(p, "0.1", false, to.outputStream(), skip = skip, cloud = cloud) { emptyMap() }
            return ZipFile(to).use { z -> z.entries().asSequence().map { it.name }.filter { it.startsWith("overrides/") }.toList().sorted() to JSONObject(String(z.getInputStream(z.getEntry("slashclient.profile.json")).readBytes())) }
        }
        val (names, settings) = packed(true)
        assertEquals(listOf("overrides/config/two.txt", "overrides/mods/a.jar", "overrides/options.txt"), names)
        assertEquals("""["config/x","mods/b.jar"]""", settings.getJSONArray("cloudSkip").toString().replace("\\/", "/"))
        assertFalse(packed(false).second.has("cloudSkip"))

        p.dir.walkTopDown().forEach { it.setLastModified(1_000_000) }
        val link = CloudLink("id", 3, true, skip, 2_000_000)
        link.save(p)
        assertEquals(link, CloudLink.of(p))
        File(p.dir, "profile.json").setLastModified(1_000_000)
        assertFalse(Cloud.news(p, link))
        File(p.dir, "mods/b.jar").setLastModified(9_000_000)
        File(p.dir, "config/x/one.txt").setLastModified(9_000_000)
        assertFalse(Cloud.news(p, link))
        File(p.dir, "config/two.txt").setLastModified(9_000_000)
        assertTrue(Cloud.news(p, link))
        // a link from an older launcher
        file(File(p.dir, CloudLink.FILE), """{"id":"x","revision":2}""")
        assertEquals(CloudLink("x", 2), CloudLink.of(p))
    }

    // ---- the speed limit

    @Test
    fun theLimitIsSharedByAllDownloads() {
        try {
            Limit.set(0f)
            assertEquals(0, Limit.wait(1 shl 30, 0))
            Limit.set(1f)
            var now = 1_000_000_000_000L
            // four files at once, 10 MB together: about ten seconds
            repeat(160) { now += Limit.wait(64 * 1024, now) }
            assertEquals(9.75, (now - 1_000_000_000_000L) / 1e9, .1)
        } finally {
            Limit.set(0f)
        }
    }

    @Test
    fun aPaymentInWords() {
        val p = Payment(JSONObject("""{"id":"1","at":1,"amount":1999,"currency":"pln","tierName":"Złoty","tierNameEn":"Gold","kind":"one_time","days":30,"provider":"stripe","method":"blik","status":"partially_refunded","refundedAmount":500,"period":null,"refund":{"status":"rejected","answer":"bo tak"},"refundable":true,"receipt":"url","transaction":""}"""))
        assertTrue(p.amount, p.amount.contains("19") && p.amount.contains("99"))
        assertEquals("Stripe · BLIK", p.how)
        assertTrue(p.status, p.status.contains("5"))
        assertTrue(p.refund, p.refund.endsWith(": bo tak"))
        assertEquals("", p.period)
    }

    // ---- with our mod or without it

    @Test
    fun aLoaderGameCanGoWithoutOurMod() {
        val p = Profiles.save(Profile(File(folder.root, "profiles/2"), "1.21.1", "P", false, kind = Loader.NEOFORGE.kind))
        assertTrue(p.hud)
        file(File(p.dir, "installed"), "x")
        val off = Profiles.toHud(p, false)
        assertFalse(off.hud)
        // the next start has to take the mod away
        assertFalse(File(p.dir, "installed").exists())
        assertFalse(Profiles.all(folder.root, emptyList()).single().hud)
        assertTrue(Profiles.toHud(off, true).hud)
        // on Fabric the kind says it, whatever was chosen for the loader before
        assertTrue(off.copy(kind = "").hud)
        assertFalse(p.copy(kind = Profile.NO_HUD).hud)
        assertFalse(p.copy(kind = Profile.PLAIN).hud)
    }

    @Test
    fun aPackCarriesTheChoiceAndTheOptionsForJava() {
        val p = Profiles.save(Profile(File(folder.root, "profiles/3"), "1.21.1", "P", false, kind = Loader.NEOFORGE.kind, java = "-Xmx6G -XX:+UseZGC -Da=\"b c\" -Xms1024m", noHud = true))
        fun back(p: Profile, skip: Set<String> = emptySet()): ProfilePack.Pack {
            val to = File(folder.root, "out.mrpack")
            ProfilePack.write(p, "21.1.10", false, to.outputStream(), skip = skip) { emptyMap() }
            return ProfilePack.open(to, listOf("1.21.1"))
        }
        val got = back(p)
        assertEquals("-XX:+UseZGC -Da=\"b c\"", got.java)
        assertTrue(got.noHud)
        assertEquals(Loader.NEOFORGE.kind, got.kind)
        val made = ProfilePack.import(folder.root, got, emptyList()) { _, _ -> }
        assertEquals(got.java, made.java)
        assertFalse(made.hud)
        assertFalse(back(p.copy(noHud = false)).noHud)
        val secret = p.copy(java = "-Dapi.token=abcdef123")
        assertEquals(setOf(ProfilePack.SETTINGS), ProfilePack.risky(secret, false).keys)
        assertEquals("", back(secret, setOf(ProfilePack.SETTINGS)).java)
    }

    @Test
    fun buttonsOfOurModHideWithoutIt() {
        val all = Button.defaults()
        assertEquals(all, Button.inGame(all, true))
        assertEquals(listOf("SC", "Zoom"), (all - Button.inGame(all, false).toSet()).map { it.label })
        // one the player named is for another mod
        assertEquals(1, Button.inGame(listOf(Button(all.first { it.label == "Zoom" }.code, "Lupa", 0f, 0f, 46f)), false).size)
    }

    @Test
    fun theInstallersLibrariesAreFoundOnce() {
        fun lib(path: String, url: String) = """{"downloads":{"artifact":{"path":"$path","url":"$url","sha1":"ab","size":5}}}"""
        val a = JSONObject("""{"libraries":[${lib("a.jar", "https://m/a.jar")},${lib("own.jar", "")}]}""")
        val b = JSONObject("""{"libraries":[${lib("a.jar", "https://m/a.jar")},${lib("b.jar", "https://m/b.jar")},{"name":"old"}]}""")
        assertEquals(listOf("a.jar", "b.jar"), Loaders.wanted(a, b).map { it.path })
        assertEquals("https://m/b.jar", Loaders.wanted(a, b)[1].url)
    }

    @Test
    fun aGifMovesOnlyFromItsProvider() {
        fun message(a: String) = "[GIF] kot\nslashgif:{\"s\":\"https://i.giphy.com/s.gif\",\"a\":\"$a\",\"w\":2,\"h\":1}"
        assertEquals("https://media1.giphy.com/a.webp", moving(message("https://media1.giphy.com/a.webp")))
        assertNull(moving(message("https://evil.example/a.webp")))
        assertNull(moving("kot"))
    }
}
