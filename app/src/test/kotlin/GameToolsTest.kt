package pl.slashclient.launcher

import java.io.File
import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class GameToolsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun profile(name: String = "1", version: String = "1.21.4") = Profiles.save(Profile(File(folder.root, "profiles/$name"), version, "Profil", false))
    private fun file(p: Profile, path: String, text: String) = File(p.dir, path).apply { parentFile!!.mkdirs(); writeText(text) }
    private fun again(p: Profile) = Profiles.all(folder.root, emptyList()).first { it.dir == p.dir }

    // ---- the loader's version

    @Test
    fun onlyAChosenLoaderHasFilesOfItsOwn() {
        val p = profile()
        assertEquals("1.21.4", p.game) // players have these files already
        assertEquals("1.21.4+quilt", p.copy(kind = "quilt").game)
        assertEquals("1.21.4+quilt-0.30.2", p.copy(kind = "quilt", loaderVersion = "0.30.2").game)
        assertEquals("1.21.4+fabric-0.19.5", p.copy(loaderVersion = "0.19.5").game)
        assertEquals("1.21.4", p.copy(kind = Profile.PLAIN, loaderVersion = "0.19.5").game)
        // a profile from before knows nothing of it
        File(p.dir, "profile.json").writeText("""{"name":"Stary","version":"1.21.4"}""")
        assertEquals("" to "", again(p).let { it.loaderVersion to it.java })
        File(p.dir, "profile.json").writeText("""{"name":"Zły","version":"1.21.4","loaderVersion":"../../x"}""")
        assertEquals("", again(p).loaderVersion)
    }

    @Test
    fun aChosenLoaderIsPreparedAnewAndLeftBehindWithItsGame() {
        val p = profile()
        val mark = file(p, "installed", "1")
        val now = Profiles.toLoader(p, "0.19.5")
        assertFalse(mark.exists())
        assertEquals("0.19.5", again(p).loaderVersion)
        assertEquals("0.19.5", Profiles.toKind(now, Profile.NO_HUD).first.loaderVersion)
        assertEquals("", Profiles.toKind(now, "quilt").first.loaderVersion)
        assertEquals("0.19.5", Profiles.toVersion(now, "1.21.4").loaderVersion)
        assertEquals("", Profiles.toVersion(now, "1.21.1").loaderVersion)
    }

    // ---- Java

    @Test
    fun argumentsThatStopTheGameAreFound() {
        fun wrong(text: String, old: Boolean = false) = JavaArgs.wrong(JavaArgs.split(text), 2048, old)
        assertEquals(listOf("-Da=b c", "--add-opens=java.base/x=ALL", "-Xmx3G"), JavaArgs.split("-Da=\"b c\"  --add-opens java.base/x=ALL -Xmx3G"))
        assertEquals(emptyList<String>(), wrong("-XX:+UseZGC -Xmx3G -Xms3G -Xss4M -Dfoo=1 --enable-preview --add-opens java.base/x=ALL -Xlog:gc"))
        assertEquals(listOf("-Xms3G"), wrong("-Xms3G"))
        assertEquals(listOf("-Xmx64M", "-Xmxduzo"), wrong("-Xmx64M -Xmxduzo"))
        assertEquals(listOf("--", "-jar", "x.jar", "-p", "/l", "-javaagent:x.jar", "-Djava.class.path=x"), wrong("-- -jar x.jar -p /l -javaagent:x.jar -Djava.class.path=x"))
        assertEquals(listOf("-XX:+UseG1GC"), wrong("-XX:+UseZGC -XX:+UseG1GC"))
        assertEquals(listOf("--add-opens=java.base/x=ALL"), wrong("--add-opens java.base/x=ALL", true))
        assertEquals(listOf("-XX:+IgnoreUnrecognizedVMOptions", "-Dfoo=1"), JavaArgs.of("-Dfoo=1 -jar", 2048, false))
        assertEquals(emptyList<String>(), JavaArgs.of("", 2048, false))
    }

    // ---- files of settings

    @Test
    fun settingsStayInTheirFolderAndKeepTheVersionBefore() {
        val p = profile()
        file(p, "config/sub/a.json", "\uFEFF{\r\n\"a\": 1\r\n}")
        file(p, "options.txt", "x")
        assertEquals(listOf("sub/a.json"), ConfigFiles.list(p).map { it.path })
        for (bad in listOf("../options.txt", "", "sub/../../options.txt", "/../x", "a\u0000b")) assertThrows(Problem::class.java) { ConfigFiles.resolve(p, bad) }
        val was = ConfigFiles.read(p, "sub/a.json")
        assertEquals("{\n\"a\": 1\n}", was.text)
        val now = ConfigFiles.write(p, was, "{\n}")
        assertEquals("\uFEFF{\r\n}", File(p.dir, "config/sub/a.json").readText())
        ConfigFiles.back(p, "sub/a.json")
        assertEquals(was.text, ConfigFiles.read(p, "sub/a.json").text)
        assertEquals("\uFEFF{\r\n}", ConfigFiles.previous(p, "sub/a.json").readText())
        File(p.dir, "config/sub/a.json").setLastModified(now.at + 60_000)
        assertThrows(ConfigFiles.Changed::class.java) { ConfigFiles.write(p, now, "{}") }
        ConfigFiles.write(p, now, "{}", force = true)
        assertEquals("a.json.bak", ConfigFiles.defaults(p, "sub/a.json"))
        File(p.dir, "config/b.dat").writeBytes(byteArrayOf(65, 0, 66))
        File(p.dir, "config/c.txt").writeBytes(byteArrayOf(65, 0xE6.toByte(), 66)) // another encoding
        for (f in listOf("b.dat", "c.txt")) assertThrows(Problem::class.java) { ConfigFiles.read(p, f) }
    }

    @Test
    fun syntaxIsCheckedAsOnAPc() {
        for ((name, text) in listOf(
            "a.json" to "// c\n{\"a\": [1, -2.5e3, true, null, \"x\\u00e9\"], \"b\": {}}", "a.json" to "", "a.json5" to "{a: 'x', b: [1,], c: .5, d: +Infinity, /* c */}",
            "a.toml" to "a = 1\n[t]\nb.c = \"x\" # c\nd = [1,\n 2,]\ne = { f = 1, g = 'h' }\n[[l]]\nx = 1\n[[l]]\nx = 2\nd1 = 1979-05-27 07:32:00\nm = \"\"\"a\nb\"\"\"\n", "a.txt" to "{{{",
        )) assertNull(name, ConfigFiles.problem(name, text))
        for ((name, text) in listOf(
            "a.json" to "{\"a\": 1,}", "a.json" to "{\"a\" 1}", "a.json" to "{a: 1}", "a.json" to "[1", "a.json" to "{} x", "a.json" to "[01]", "a.json" to "\"a", "a.json" to "[".repeat(5000),
            "a.toml" to "a = 1\na = 2", "a.toml" to "a = tekst", "a.toml" to "[t]\n[t]", "a.toml" to "a = \"x", "a.toml" to "a = 1 b = 2", "a.toml" to "[t",
        )) assertNotNull("$name $text", ConfigFiles.problem(name, text))
        assertTrue(ConfigFiles.problem("a.json", "{\n  \"a\": 1,\n}")!!.contains("3"))
    }

    // ---- keys

    @Test
    fun clashesOfKeysAreFixedWithoutTouchingTheRest() {
        val text = "version:4\r\nkey_key.attack:key.mouse.left\r\nkey_key.map.open:key.keyboard.m\r\nkey_key.slashclient-hud.map:key.keyboard.m\r\nkey_key.jump:key.keyboard.space\r\nkey_key.zoom.in:key.keyboard.space:SHIFT\r\n" +
            "key_key.none:key.keyboard.unknown\r\nkey_key.none2:key.keyboard.unknown\r\nkey_key.hotbar.1:key.keyboard.1\r\nkey_key.debug.reload:key.keyboard.1\r\nkey_key.spectatorHotbar:key.mouse.left\r\nfov:0.0\r\n"
        val all = Keybinds.read(text)
        val clash = Keybinds.clashes(all).single()
        // the button on the screen presses M, so ours stays
        assertEquals("key.keyboard.m" to listOf("key.slashclient-hud.map", "key.map.open"), clash.key to clash.actions)
        val to = Keybinds.fixes(all)
        assertEquals(mapOf("key.map.open" to "key.keyboard.k"), to)
        assertEquals(text.replace("key.map.open:key.keyboard.m", "key.map.open:key.keyboard.k"), Keybinds.move(text, to))
        assertEquals("key_a:key.keyboard.k:NONE", Keybinds.move("key_a:key.keyboard.m:SHIFT", mapOf("a" to "key.keyboard.k")))
        // C as it is in a real pack: the button on the screen presses it for our zoom, so only the other mod's moves
        val c = Keybinds.read("key_key.saveToolbarActivator:key.keyboard.c\nkey_key.slashclient-hud.zoom:key.keyboard.c\n")
        assertEquals(0, Keybinds.clashes(c).size)
        assertEquals(setOf("zoomify.key.zoom"), Keybinds.fixes(c + Bind("zoomify.key.zoom", "key.keyboard.c", "")).keys)
        assertEquals("Num 5", Keybinds.keyName("key.keyboard.keypad.5"))
        assertEquals("mod: open map", Keybinds.actionName("key.mod.open_map", emptyMap()))
        assertFalse(Keybinds.readable("1.12.2"))
    }

    // ---- the code of the HUD

    @Test
    fun theHudCodeIsTheOneFromAPc() {
        // made with Node as hudShare.ts of the PC launcher does, out of {"modules":{"fps":{"enabled":true}},"autoClicker":{"enabled":true}}
        val fromPc = PC_CODE
        assertTrue(HudCode.decode(" $fromPc\n").getJSONObject("modules").getJSONObject("fps").getBoolean("enabled"))
        val p = profile()
        file(p, "config/slashclient-hud.json", """{"modules":{},"assistWarned":true}""")
        HudCode.paste(p, fromPc)
        val now = JSONObject(File(p.dir, "config/slashclient-hud.json").readText())
        assertTrue(now.getBoolean("assistWarned") && now.getJSONObject("modules").has("fps"))
        assertFalse(now.has("autoClicker")) // nobody switches it on for somebody else
        assertEquals("""{"modules":{},"assistWarned":true}""", ConfigFiles.previous(p, "slashclient-hud.json").readText())
        assertEquals(now.toString(), HudCode.decode(HudCode.copy(p)).toString())
        val big = HudCode.encode("""{"modules":{"a":"${"x".repeat(300_000)}"}}""")
        for (bad in listOf("", "abc", "SCHUD1:", "SCHUD1:!!!", fromPc.dropLast(9), HudCode.encode("[]"), HudCode.encode("{}"), big, "SCHUD1:" + Base64.getUrlEncoder().encodeToString(ByteArray(40)))) assertThrows(bad.take(30), Problem::class.java) { HudCode.decode(bad) }
        assertThrows(Problem::class.java) { HudCode.copy(profile("2")) }
    }

    // ---- icons

    @Test
    fun iconsAreKeptForEveryProfile() {
        val a = profile("1")
        val b = profile("2")
        file(a, ".slashclient/icon.png", "A")
        file(b, ".slashclient/icon.webp", "B")
        val both = IconLibrary.list(folder.root, listOf(a, b))
        assertEquals(listOf(true, true), both.map { it.second })
        IconLibrary.use(b, both.first { it.first.readText() == "A" }.first)
        assertEquals("A", b.picture.readText())
        assertFalse(File(b.dir, ".slashclient/icon.webp").exists())
        assertEquals(mapOf("A" to true, "B" to false), IconLibrary.list(folder.root, listOf(a, b)).associate { it.first.readText() to it.second })
    }

    // ---- games

    @Test
    fun aGameHasOneSummary() {
        val p = profile()
        val start = System.currentTimeMillis() - 600_000
        assertNull(Sessions.finish(folder.root))
        Sessions.begin(folder.root, p, start)
        Sessions.tick(folder.root, 400_000, start + 400_000)
        file(p, "config/slashclient-session.json", """{"v":1,"startedAt":$start,"updatedAt":${start + 9},"deaths":2,"kills":{"players":1,"mobs":7},"distance":{"walk":900,"sprint":600.5},"fps":{"avg":60,"low1":31,"frames":9000},"places":[{"kind":"server","name":"","address":"a.pl","ms":60000},{"kind":"world","name":"Świat","ms":90000}]}""")
        file(p, "screenshots/x.png", "x").setLastModified(start + 1000)
        file(p, "screenshots/old.png", "x").setLastModified(start - 1000)
        val s = Sessions.finish(folder.root)!!
        assertEquals(listOf("Świat" to 90_000L, "a.pl" to 60_000L), s.places)
        assertEquals(400_000L to 1, s.ms to s.shots)
        assertEquals(listOf("2", "1"), s.lines().map { it.second }.filter { it.length == 1 })
        assertNull(Sessions.finish(folder.root))
        // a quick look is not a game, and the mod's file from the game before says nothing about this one
        Sessions.begin(folder.root, p, start + 500_000)
        Sessions.tick(folder.root, 10_000, start + 510_000)
        assertNull(Sessions.finish(folder.root))
        Sessions.begin(folder.root, p, start + 500_000)
        Sessions.tick(folder.root, 60_000, start + 560_000)
        file(p, "logs/latest.log", "[23:59:30] [Render thread/INFO]: Connecting to skyup.pl, 25565\n[23:59:31] [Render thread/INFO]: [CHAT] Connecting to x.pl, 1\n[00:00:10] [Render thread/INFO]: Connecting to b.pl, 25566\n[00:00:20] [Render thread/INFO]: end\n")
        assertEquals(listOf("skyup.pl" to 40_000L, "b.pl:25566" to 10_000L), Sessions.finish(folder.root)!!.places)
        assertEquals(2, Sessions.all(folder.root).size)
    }

    // ---- clips

    @Test
    fun aPartOfAClipIsANewClip() {
        // what the mod would write, made by the trimming itself out of a bare list of frames
        val frames = (0 until 10).map { i -> byteArrayOf(0xFF.toByte(), 0xD8.toByte()) + ByteArray(5 + i) { i.toByte() } }
        fun le(n: Int) = byteArrayOf(n.toByte(), (n shr 8).toByte(), (n shr 16).toByte(), (n shr 24).toByte())
        fun chunk(id: String, data: ByteArray) = id.toByteArray() + le(data.size) + data + ByteArray(data.size and 1)
        val avih = le(20_000) + ByteArray(28) + le(64) + le(48) + ByteArray(16)
        val body = "AVI ".toByteArray() + chunk("LIST", "hdrl".toByteArray() + chunk("avih", avih)) + chunk("LIST", frames.fold("movi".toByteArray()) { all, f -> all + chunk("00dc", f) })
        val file = File(folder.root, "clip.avi").apply { writeBytes(chunk("RIFF", body)) }
        val before = file.readBytes()
        val new = ClipTrim.save(file, 2, 5)
        assertEquals("clip-trim.avi", new.name)
        Clip(new).use { c ->
            assertEquals(listOf(4, 64, 48, 20_000), listOf(c.frames.size, c.width, c.height, c.frameUs))
            for (i in 0..3) assertArrayEquals(frames[i + 2], c.frame(i))
        }
        assertEquals("clip-trim2.avi", ClipTrim.save(new, 1, 2).name)
        assertArrayEquals(before, file.readBytes())
        assertEquals(new.length() - 8, new.readBytes().let { b -> (0..3).sumOf { (b[4 + it].toLong() and 0xFF) shl (8 * it) } })
        assertThrows(Problem::class.java) { ClipTrim.save(file, 3, 3) }
        assertTrue(folder.root.listFiles()!!.none { it.name.endsWith(".part") })
    }

    private companion object {
        const val PC_CODE = "SCHUD1:q1bKzU8pzUktVrKqVkorAFOpeYlJOakpSlYlRaWptbU6SomlJfnOOZnJ2alFWOQB"
    }
}
