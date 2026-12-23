package pl.slashclient.launcher

import android.app.ActivityManager
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Process
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.jar.JarFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What loads the mods. `kind` is how a profile remembers it, `mods` whose mods it runs (Modrinth's names), `pack` its name in an .mrpack. */
enum class Loader(val kind: String, val title: String, val mods: List<String>, val pack: String, private val from: String) {
    FABRIC("", "Fabric", listOf("fabric"), "fabric-loader", "1.14"),
    QUILT("quilt", "Quilt", listOf("quilt", "fabric"), "quilt-loader", "1.14"),
    NEOFORGE("neoforge", "NeoForge", listOf("neoforge"), "neoforge", "1.20.2"),
    FORGE("forge", "Forge", listOf("forge"), "forge", "1.17.1");

    /** As the server and the PC launcher call it. */
    val word = name.lowercase()

    /** It comes as a program that builds its own game out of Mojang's. */
    val installer get() = this == NEOFORGE || this == FORGE

    /** Whether it can be there for a version at all; Loaders.newest knows for sure. */
    fun may(version: String) = Install.versionOrder.compare(version, from) >= 0 && !(installer && Mojang.snapshot(version))

    companion object {
        fun of(kind: String) = entries.firstOrNull { it.kind == kind } ?: FABRIC

        /** The one an .mrpack asks for; null for the plain game. */
        fun of(needs: JSONObject) = entries.firstOrNull { needs.has(it.pack) }
    }
}

object Loaders {
    private const val QUILT = "https://meta.quiltmc.org/v3/versions/loader"
    private const val FORGE = "https://maven.minecraftforge.net/net/minecraftforge/forge"
    private const val NEOFORGE = "https://maven.neoforged.net/releases/net/neoforged/neoforge"
    private const val NOTE = "loader.json"
    private const val JNA = "5.17.0"

    private fun text(url: String) = String(WebText.bytes(url, 8 shl 20))

    /** "0.20.0-beta.9" and the like, by their numbers; a finished one is newer than its own betas. */
    val order = Comparator<String> { a, b ->
        fun numbers(s: String) = s.substringBefore('-').split('.').map { it.toIntOrNull() ?: 0 }
        val x = numbers(a)
        val y = numbers(b)
        (0 until maxOf(x.size, y.size)).map { x.getOrElse(it) { 0 }.compareTo(y.getOrElse(it) { 0 }) }.firstOrNull { it != 0 }
            ?: ('-' !in a).compareTo('-' !in b).takeIf { it != 0 } ?: Regex("\\d+").findAll(a.substringAfter('-', "")).lastOrNull()?.value.orEmpty().padStart(6, '0').compareTo(Regex("\\d+").findAll(b.substringAfter('-', "")).lastOrNull()?.value.orEmpty().padStart(6, '0'))
    }

    /** The newest finished one, or the newest of all when none is finished yet. */
    fun best(all: List<String>) = all.filter { '-' !in it }.maxWithOrNull(order) ?: all.maxWithOrNull(order)

    /** NeoForge's numbers follow the game: 21.1.x for 1.21.1, 21.0.x for 1.21 and 26.4.0.x for 26.4. */
    fun neoForgeFor(version: String) = version.split('.').let { v -> (if (v[0] == "1") v.drop(1) + if (v.size == 2) listOf("0") else emptyList() else v + if (v.size == 2) listOf("0") else emptyList()).joinToString(".", postfix = ".") }

    /** The loader's version for a version of the game; null when there is none yet. */
    fun newest(loader: Loader, version: String): String? = if (!loader.may(version)) null else try {
        when (loader) {
            Loader.FABRIC -> ""
            Loader.QUILT -> best(JSONArray(text("$QUILT/$version")).objects().map { it.getJSONObject("loader").getString("version") })?.also { quilt(version, it) }
            Loader.NEOFORGE -> JSONObject(text("https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge")).getJSONArray("versions")
                .let { a -> best((0 until a.length()).map(a::getString).filter { it.startsWith(neoForgeFor(version)) }) }
            Loader.FORGE -> JSONObject(text("https://files.minecraftforge.net/net/minecraftforge/forge/promotions_slim.json")).getJSONObject("promos")
                .let { it.optString("$version-recommended").ifEmpty { it.optString("$version-latest") } }.ifEmpty { null }
        }
    } catch (e: NotThere) {
        null
    } catch (e: JSONException) {
        throw IOException(e)
    }

    fun none(loader: Loader, version: String) =
        Problem(t("${loader.title} nie ma jeszcze wersji dla Minecrafta $version. Wybierz inną wersję gry albo Fabric.", "${loader.title} has no version for Minecraft $version yet. Choose another version of the game, or Fabric."))

    /**
     * Quilt says what it needs the same way as Fabric. For a new version of the game its list is full at once, but this file of the
     * newest one is not there until it is ready; the older ones have it and then Fabric API and our mod refuse to start with them.
     */
    private fun quilt(version: String, loader: String) = JSONObject(text("$QUILT/$version/$loader/profile/json"))
    fun quilt(version: String) = quilt(version, newest(Loader.QUILT, version) ?: throw none(Loader.QUILT, version))

    /** The version a profile has, for its copies and packs. */
    fun version(context: Context, p: Profile): String = when {
        p.loader == Loader.FABRIC -> Game.loader(context, p.version)
        p.loader.installer -> note(Mojang.dir(context.filesDir, p.game))?.getString("version")
        else -> Install.listed(context, p.game).firstNotNullOfOrNull { Regex("/quilt-loader/([^/]+)/").find(it.path)?.groupValues?.get(1) }
    } ?: newest(p.loader, p.version).orEmpty()

    private fun note(dir: File) = try {
        JSONObject(File(dir, NOTE).readText())
    } catch (e: IOException) {
        null
    } catch (e: JSONException) {
        null
    }

    /** Whether the installer already built this profile's game. */
    fun built(files: File, p: Profile) = !p.loader.installer || p.plain || note(Mojang.dir(files, p.game)) != null

    // ---- Forge and NeoForge

    /** Mojang's files and start with what the loader's installer left on top of them; without the installer's note as they were. */
    fun join(dir: File, libraries: String, game: Pair<List<GameFile>, JSONObject>, known: Collection<GameFile>) = note(dir)?.let { join(it, libraries, game, known) } ?: game

    /** `known`: files of the versions inside the app, with an ASM that can read our Java. */
    fun join(note: JSONObject, libraries: String, game: Pair<List<GameFile>, JSONObject>, known: Collection<GameFile>): Pair<List<GameFile>, JSONObject> {
        val (files, launch) = game
        fun library(path: String) = path.split('/').dropLast(2).joinToString("/")
        fun number(path: String) = path.split('/').let { it[it.size - 2] }
        var text = note.getJSONObject("json").toString().replace("\\/", "/")
        // ASM before 9.8 stops at the classes of Java 25, so an older loader gets ours, everywhere it is named
        val newer = known.filter { it.path.startsWith("libraries/org/ow2/asm/") }.groupBy { library(it.path) }.mapValues { (_, all) -> all.maxWith { a, b -> order.compare(number(a.path), number(b.path)) } }
        val swapped = mutableMapOf<String, GameFile>()
        for (old in Regex("org/ow2/asm/[\\w-]+/[\\d.]+/[\\w.-]+\\.jar").findAll(text).map { "libraries/" + it.value }.toSet()) {
            val ours = newer[library(old)] ?: continue
            if (order.compare(number(old), "9.8") >= 0) continue
            swapped[ours.path] = ours
            text = text.replace(old.removePrefix("libraries/"), ours.path.removePrefix("libraries/")).replace(old.substringAfterLast('/'), ours.path.substringAfterLast('/'))
        }
        val json = JSONObject(text)
        // JNA goes with our library for Android, of the same version
        val theirs = json.getJSONArray("libraries").objects().map { it.getJSONObject("downloads").getJSONObject("artifact") }.filter { "net/java/dev/jna/" !in it.getString("path") }
        val names = theirs.map { library("libraries/" + it.getString("path")) }.toSet()
        // of a library in two versions the loader's wins, as in other launchers
        val classpath = launch.getJSONArray("classpath").let { a -> (0 until a.length()).map(a::getString) }.filter { it == "client.jar" || library(it) !in names } + theirs.map { "libraries/" + it.getString("path") }
        val all = LinkedHashMap(files.associateBy { it.path })
        for (a in theirs) if (a.optString("url").isNotEmpty()) "libraries/${a.getString("path")}".let { all[it] = swapped[it] ?: GameFile("${a.getString("sha1")} ${a.getLong("size")} $it ${a.getString("url")}") }
        // what the installer made cannot be downloaded: without it the installer runs again
        for (m in note.getJSONArray("made").objects()) all[m.getString("path")] = GameFile("- ${m.getLong("size")} ${m.getString("path")} $MADE")
        val arguments = json.optJSONObject("arguments")
        fun own(what: String) = arguments?.optJSONArray(what)?.let { a -> (0 until a.length()).mapNotNull { a.get(it) as? String } }.orEmpty()
        fun add(to: String, more: List<String>) = launch.getJSONArray(to).let { a -> JSONArray((0 until a.length()).map(a::getString) + more) }
        return all.values.toList() to JSONObject(launch.toString()).put("mainClass", json.getString("mainClass")).put("classpath", JSONArray(classpath.distinct()))
            .put("jvm", add("jvm", options(own("jvm"), libraries) + OURS)).put("game", add("game", own("game")))
    }

    const val MADE = "-"

    /** Forge up to 1.18 keeps its start to itself, and up to 1.19 this is how its early window is switched off (see calm). */
    private val OURS = listOf("--add-exports=cpw.mods.bootstraplauncher/cpw.mods.bootstraplauncher=ALL-UNNAMED", "-Dfml.earlyprogresswindow=false")

    /** Switches off the loader's own window with a progress bar. It draws from a second thread while the loader still writes its settings, and on a phone the game sometimes stopped there. */
    fun calm(p: Profile) {
        if (!p.loader.installer) return
        val file = File(p.dir, "config/fml.toml")
        val now = if (file.exists()) file.readText() else ""
        val new = calm(now)
        if (new != now) {
            file.parentFile!!.mkdirs()
            file.writeText(new)
        }
    }

    fun calm(toml: String) = Regex("(?m)^\\s*earlyWindowControl\\s*=.*$").let { if (it in toml) it.replace(toml, "earlyWindowControl = false") else "earlyWindowControl = false\n$toml" }

    /** The last words of both installers when all went well. */
    private const val END = "You can delete this installer"

    /** The loader's options for Java, which here gets them without a command line: every one is a single word. */
    fun options(list: List<String>, libraries: String): List<String> {
        val words = list.map {
            it.replace("\${library_directory}", libraries).replace("\${classpath_separator}", ":")
                // jars the loader must not take for mods or parts of the game; ours are named otherwise than on a PC
                .replace("\${version_name}.jar", "client.jar,boot.jar").replace(Regex("jna-(platform-)?[\\d.]+\\.jar"), "jna-$1$JNA.jar")
        }
        val out = mutableListOf<String>()
        var i = 0
        while (i < words.size) {
            val w = words[i++]
            out += when {
                w == "-p" -> "--module-path=" + words[i++]
                w.startsWith("--") && '=' !in w && i < words.size && !words[i].startsWith("-") -> w + "=" + words[i++]
                else -> w
            }
        }
        return out.filter { "\${" !in it }
    }

    /** Runs the loader's own installer. It takes Mojang's game, which is here already, and downloads the rest itself. */
    fun install(context: Context, p: Profile) {
        val files = context.filesDir
        val version = newest(p.loader, p.version) ?: throw none(p.loader, p.version)
        val url = if (p.loader == Loader.FORGE) "$FORGE/${p.version}-$version/forge-${p.version}-$version-installer.jar" else "$NEOFORGE/$version/neoforge-$version-installer.jar"
        val sha1 = text("$url.sha1").trim().take(40).lowercase()
        val root = File(files, "loader")
        val links = listOf(File(root, "libraries"), File(root, "versions/${p.version}/${p.version}.jar"))
        // the links go first: what they lead to is the game's
        fun clean() {
            links.forEach { Files.deleteIfExists(it.toPath()) }
            root.deleteRecursively()
        }
        clean()
        try {
            links[1].parentFile!!.mkdirs()
            val libraries = File(Install.shared(files), "libraries").apply { mkdirs() }
            Files.createSymbolicLink(links[0].toPath(), libraries.toPath())
            Files.createSymbolicLink(links[1].toPath(), Install.place(files, p, "client.jar").toPath())
            File(root, "launcher_profiles.json").writeText("""{"profiles":{}}""")
            val jar = File(root, "installer.jar")
            Install.download(GameFile("$sha1 0 installer.jar $url"), jar) {}
            val (main, id) = JarFile(jar).use { j -> j.manifest.mainAttributes.getValue("Main-Class") to JSONObject(j.getInputStream(j.getEntry("install_profile.json")).use { String(it.readBytes()) }).getString("version") }
            val log = File(root, "log.txt")
            JavaService.run(
                context, log, root,
                listOf("-Djava.class.path=$files/boot.jar:$jar", "-Dslash.main=$main", "-Xmx1024M", "-XX:StackShadowPages=32", "-Djava.io.tmpdir=${context.cacheDir}", "-Djava.awt.headless=true"),
                listOf("--installClient", root.path), END,
            )
            val json = File(root, "versions/$id/$id.json")
            // its last step is to add itself to the list of profiles; the end of the log can be lost when the program ends
            if (!json.exists() || id !in File(root, "launcher_profiles.json").readText()) {
                android.util.Log.w("SlashClient", "installer: " + if (log.exists()) log.readText().takeLast(3000) else "no log")
                throw Problem(t("Instalator ${p.loader.title} nie skończył pracy. Sprawdź internet i wolne miejsce, a potem dotknij GRAJ jeszcze raz.", "The installer of ${p.loader.title} did not finish. Check your connection and free space, then tap PLAY again."))
            }
            val made = JSONArray()
            for (f in listOf("net/minecraft/client", "net/minecraftforge", "net/neoforged").flatMap { File(libraries, it).walkTopDown() }) {
                val folder = f.parentFile!!.name
                if (f.isFile && f.extension == "jar" && (folder == p.version || folder.startsWith("${p.version}-") || version in folder)) made.put(JSONObject().put("path", "libraries/" + f.relativeTo(libraries).invariantSeparatorsPath).put("size", f.length()))
            }
            val json1 = JSONObject(json.readText())
            // those with an address can be downloaded again one by one
            val sources = json1.getJSONArray("libraries").objects().map { it.getJSONObject("downloads").getJSONObject("artifact") }.filter { it.optString("url").isNotEmpty() }.map { "libraries/" + it.getString("path") }.toSet()
            val note = JSONObject().put("version", version).put("json", json1).put("made", JSONArray(made.objects().filter { it.getString("path") !in sources }))
            val part = File(Mojang.dir(files, p.game), "$NOTE.part")
            part.writeText(note.toString())
            part.replace(File(Mojang.dir(files, p.game), NOTE))
        } finally {
            clean()
        }
    }
}

/**
 * Runs a Java program to its end. Android lets an app start no other programs, and Java can be started only once in a process
 * and takes it along when it ends: so each program gets this process of its own.
 */
class JavaService : Service() {
    override fun onBind(intent: Intent): IBinder {
        val args = intent.getStringArrayExtra("args")!!
        // Android starts a service that ended again while someone holds on to it; the program runs once
        if (File(args[1] + ".go").delete()) Thread(null, {
            // before Java, which then packs files as on a PC; Forge compares them (native/CMakeLists.txt)
            System.loadLibrary("slashz")
            System.loadLibrary("c++_shared")
            System.loadLibrary("slashgame")
            java(args)
        }, "java", 16L shl 20).start()
        return Binder()
    }

    private external fun java(args: Array<String>)

    companion object {
        private const val LONGEST = 30 * 60

        /** `end`: what the program writes when it is done. NeoForge's installer then stays, with nothing more to do. */
        fun run(context: Context, log: File, dir: File, options: List<String>, program: List<String>, end: String) {
            val ended = CountDownLatch(1)
            val hold = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) = Unit
                override fun onServiceDisconnected(name: ComponentName) = ended.countDown()
                override fun onBindingDied(name: ComponentName) = ended.countDown()
            }
            File("$log.go").writeText("")
            val args = arrayOf("java", log.path, Install.javaDir(context).path, dir.path, "pl/slashclient/boot/Main") + options + "--" + program
            context.bindService(Intent(context, JavaService::class.java).putExtra("args", args), hold, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)
            try {
                var left = LONGEST
                while (!ended.await(1, TimeUnit.SECONDS) && !(log.exists() && end in log.readText())) if (--left == 0) throw IOException("Java program did not end")
            } finally {
                context.unbindService(hold)
                // the next program needs a new process
                context.getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty().filter { it.processName.endsWith(":java") }.forEach { Process.killProcess(it.pid) }
            }
        }
    }
}
