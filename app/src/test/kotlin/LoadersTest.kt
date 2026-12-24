package pl.slashclient.launcher

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LoadersTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun newestVersionIsPicked() {
        assertEquals(listOf("21.1.", "21.0.", "26.4.0.", "26.4.1."), listOf("1.21.1", "1.21", "26.4", "26.4.1").map(Loaders::neoForgeFor))
        assertEquals("21.1.200", Loaders.best(listOf("21.1.9", "21.1.200", "21.1.201-beta", "21.1.70")))
        assertEquals("26.4.0.34-beta", Loaders.best(listOf("26.4.0.4-beta", "26.4.0.34-beta")))
        assertEquals("0.31.0-beta.10", Loaders.best(listOf("0.31.0-beta.9", "0.31.0-beta.10")))
        assertFalse(Loader.NEOFORGE.may("1.20.1") || Loader.FORGE.may("1.7.2") || Loader.FORGE.may("26.5-snapshot-1"))
    }

    @Test
    fun optionsBecomeSingleWords() {
        assertEquals(
            listOf("-Da=client-extra,client.jar,boot.jar", "-Dm=jna-5.17.0.jar,jna-platform-5.17.0.jar", "--module-path=/l/a.jar:/l/b.jar", "--add-modules=ALL-MODULE-PATH", "--add-opens=java.base/x=y"),
            Loaders.options(listOf("-Da=client-extra,\${version_name}.jar", "-Dm=jna-5.10.0.jar,jna-platform-5.10.0.jar", "-p", "\${library_directory}/a.jar\${classpath_separator}\${library_directory}/b.jar", "--add-modules", "ALL-MODULE-PATH", "--add-opens", "java.base/x=y", "-Dnatives=\${natives_directory}"), "/l"),
        )
    }

    @Test
    fun oldForgeNamesItsLibraries() {
        val profile = JSONObject("""{"versionInfo":{"libraries":[{"name":"a.b:c:1","url":"http://files.minecraftforge.net/maven/","checksums":["ab","cd"]},{"name":"d:e:2"},
            {"name":"only:server:1","clientreq":false},{"name":"org.lwjgl.lwjgl:lwjgl:2.9.1"},{"name":"net.java.jinput:jinput:2.0.5"},{"name":"f:g:3","url":"http://other.example/"}]}}""")
        val mojang = "https://libraries.minecraft.net"
        val forge = "https://maven.minecraftforge.net"
        assertEquals(listOf(Triple("a/b/c/1/c-1.jar", listOf(forge, mojang), "ab"), Triple("d/e/2/e-2.jar", listOf(mojang, forge), null), Triple("f/g/3/g-3.jar", listOf(mojang, forge), null)), Loaders.sources(profile))
    }

    @Test
    fun earlyWindowIsOff() {
        assertEquals("earlyWindowControl = false\n", Loaders.calm(""))
        assertEquals("a = 1\nearlyWindowControl = false\nearlyWindowHeight = 2", Loaders.calm("a = 1\nearlyWindowControl = true\nearlyWindowHeight = 2"))
    }

    @Test
    fun loaderComesOnTopOfTheGame() {
        fun library(path: String, url: String) = JSONObject().put("downloads", JSONObject().put("artifact", JSONObject().put("path", path).put("url", url).put("sha1", "ab").put("size", 5)))
        val note = JSONObject().put("version", "1").put("made", JSONArray().put(JSONObject().put("path", "libraries/net/x/forge/1/forge-1-client.jar").put("size", 9)))
            .put("json", JSONObject().put("mainClass", "Boot").put("libraries", JSONArray().put(library("org/asm/2/asm-2.jar", "https://m/asm")).put(library("net/x/forge/1/forge-1-client.jar", "")))
                .put("arguments", JSONObject().put("game", JSONArray().put("--fml").put("1")).put("jvm", JSONArray().put("-Dx=1").put(JSONObject()))))
        val launch = JSONObject().put("mainClass", "Main").put("classpath", JSONArray(listOf("client.jar", "libraries/org/asm/1/asm-1.jar", "libraries/org/log/1/log-1.jar"))).put("jvm", JSONArray(listOf("-Da"))).put("game", JSONArray())
        val (files, start) = Loaders.join(note, "/l", listOf(GameFile("cd 3 client.jar https://m/c")) to launch, emptyList())
        assertEquals(listOf("client.jar https://m/c", "libraries/org/asm/2/asm-2.jar https://m/asm", "libraries/net/x/forge/1/forge-1-client.jar -"), files.map { "${it.path} ${it.url}" })
        assertEquals("""["client.jar","libraries/org/log/1/log-1.jar","libraries/org/asm/2/asm-2.jar","libraries/net/x/forge/1/forge-1-client.jar"]""", start.getJSONArray("classpath").toString().replace("\\/", "/"))
        assertEquals("Boot [\"-Da\",\"-Dx=1\" [\"--fml\",\"1\"]", "${start.getString("mainClass")} ${start.getJSONArray("jvm").toString().take(14)} ${start.getJSONArray("game")}")
    }

    @Test
    fun oldAsmIsReplacedEverywhere() {
        fun library(path: String) = JSONObject().put("downloads", JSONObject().put("artifact", JSONObject().put("path", path).put("url", "https://m/$path").put("sha1", "ab").put("size", 5)))
        fun joined(v: String) = Loaders.join(
            JSONObject().put("made", JSONArray()).put("json", JSONObject().put("mainClass", "B").put("libraries", JSONArray().put(library("org/ow2/asm/asm-tree/$v/asm-tree-$v.jar")).put(library("net/java/dev/jna/jna/5.12.1/jna-5.12.1.jar")))
                .put("arguments", JSONObject().put("jvm", JSONArray().put("-DignoreList=asm-tree-$v.jar").put("-p").put("\${library_directory}/org/ow2/asm/asm-tree/$v/asm-tree-$v.jar")))),
            "/l", emptyList<GameFile>() to JSONObject().put("classpath", JSONArray(listOf("libraries/net/java/dev/jna/jna/5.17.0/jna-5.17.0.jar"))).put("jvm", JSONArray()).put("game", JSONArray()),
            listOf(GameFile("n 7 libraries/org/ow2/asm/asm-tree/9.10.1/asm-tree-9.10.1.jar https://o/n"), GameFile("n 7 libraries/org/ow2/asm/asm-tree/9.9/asm-tree-9.9.jar https://o/n")),
        )
        val (files, start) = joined("9.7.1")
        assertEquals(listOf("n libraries/org/ow2/asm/asm-tree/9.10.1/asm-tree-9.10.1.jar"), files.map { "${it.sha1} ${it.path}" })
        assertEquals("""["libraries/net/java/dev/jna/jna/5.17.0/jna-5.17.0.jar","libraries/org/ow2/asm/asm-tree/9.10.1/asm-tree-9.10.1.jar"]""", start.getJSONArray("classpath").toString().replace("\\/", "/"))
        assertTrue("9.7.1" !in start.toString() && "ignoreList=asm-tree-9.10.1.jar" in start.toString())
        assertEquals("ab", joined("9.8").first.single().sha1)
    }

    @Test
    fun modsOfAnotherLoaderAreSwitchedOff() {
        val files = folder.newFolder()
        val p = Profiles.create(files, "a", "1.21.1")
        fun jar(name: String, vararg inside: Pair<String, String>) = ZipOutputStream(File(p.dir, "mods/$name.jar").apply { parentFile!!.mkdirs() }.outputStream()).use { zip ->
            inside.forEach { (path, text) -> zip.putNextEntry(ZipEntry(path)); zip.write(text.toByteArray()) }
        }
        val fabric = "fabric.mod.json" to """{"id":"f"}"""
        val toml = "modLoader=\"javafml\"\n[[mods]] #comment\nmodId = \"n\"\nversion=\"\${file.jarVersion}\"\ndisplayName='The N'\n[[dependencies.n]]\nmodId=\"lib\"\ntype=\"required\"\n[[dependencies.n]]\nmodId=\"other\"\ntype=\"optional\"\n"
        jar("f", fabric)
        jar("n", "META-INF/neoforge.mods.toml" to toml)
        jar("o", "META-INF/mods.toml" to toml.replace("\"n\"", "\"o\"").replace("type=\"optional\"", "mandatory=false"))
        jar("both", "fabric.mod.json" to """{"id":"both"}""", "META-INF/neoforge.mods.toml" to toml.replace("\"n\"", "\"both\""))
        val n = Mods.list(p).first { it.id == "n" }
        jar("old", "mcmod.info" to """[{"modid":"jei","name":"JEI","version":"4.1"}]""")
        jar("odd", "mcmod.info" to "[{ broken")
        assertEquals(listOf("jei JEI 4.1 [FORGE]", "odd odd  [FORGE]"), listOf("old", "odd").map { Mods.describe(File(p.dir, "mods/$it.jar"))!!.let { m -> "${m.id} ${m.name} ${m.version} ${m.loaders}" } })
        listOf("old", "odd").forEach { File(p.dir, "mods/$it.jar").delete() }
        assertEquals("The N  [lib] [NEOFORGE]", "${n.name} ${n.version} ${n.needs} ${n.loaders}")
        val (now, off) = Profiles.toKind(p, Loader.NEOFORGE.kind)
        assertEquals("1.21.1+neoforge", now.game)
        assertEquals(setOf("f", "The N"), off.toSet())
        assertEquals(setOf("n", "both"), Mods.list(now).filter { it.on }.map { it.id }.toSet())
        // before 1.20.5 NeoForge read what was written for Forge
        assertTrue(Mods.fits(Mods.list(now).first { it.id == "o" }, now.copy(version = "1.20.4")))
        assertEquals(Loader.NEOFORGE, Profiles.all(files, emptyList()).single().loader)
    }
}
