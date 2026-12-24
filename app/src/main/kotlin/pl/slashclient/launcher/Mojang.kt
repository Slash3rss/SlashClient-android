package pl.slashclient.launcher

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Game versions that did not come with the app: Mojang's own list, and for each the same two files that tools/assets.mjs makes for
 * the ones inside (files.txt and launch.json), made on the phone. What an older game needs changed shows in its libraries.
 */
object Mojang {
    /** `like`: the finished version a snapshot leads to; for a finished one, itself. */
    class Version(val id: String, val snapshot: Boolean, val url: String, val sha1: String, val like: String)

    private const val LIST = "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json"
    const val FABRIC = "https://meta.fabricmc.net/v2/versions/loader"
    private const val FRESH = 3 * 3600_000L
    /** The Java inside the app. */
    private const val JAVA = 25
    private const val JNA = "5.17.0"
    /** What starts the applets that games before 1.6 are; it does not run in a newer Java than 8. */
    private const val LAUNCHWRAPPER = "net.minecraft.launchwrapper.Launch"
    private const val LWJGL = "3.3.3"
    private val finished = Regex("\\d+(\\.\\d+)+")
    /** The first version with Fabric. */
    private const val MODS = "1.14"

    fun modless(version: String) = Install.versionOrder.compare(version, MODS) < 0 && !Loader.FORGE.may(version)

    /** Whether a profile of this kind is the game alone: before 1.14 only Forge loads mods. */
    fun plain(kind: String, version: String) = kind == Profile.PLAIN || Loader.of(kind) != Loader.FORGE && Install.versionOrder.compare(version, MODS) < 0

    @Volatile private var all = emptyList<Version>()

    /** Newest first; empty until the list was here once. */
    fun list(files: File): List<Version> {
        if (all.isEmpty()) all = try { read(File(files, "mojang/list.json").readText()) } catch (e: IOException) { emptyList() } catch (e: JSONException) { emptyList() }
        return all
    }

    /** Asks Mojang what is new; without the internet the last list stays. */
    fun refresh(files: File) {
        val file = File(files, "mojang/list.json")
        if (System.currentTimeMillis() - file.lastModified() in 0 until FRESH && list(files).isNotEmpty()) return
        try {
            val text = String(WebText.bytes(LIST, 8 shl 20))
            val new = read(text)
            if (new.isEmpty()) return
            file.parentFile!!.mkdirs()
            val part = File(file.path + ".part")
            part.writeText(text)
            part.replace(file)
            all = new
        } catch (e: IOException) {
            android.util.Log.i("SlashClient", "versions: $e")
        } catch (e: JSONException) {
            android.util.Log.i("SlashClient", "versions: $e")
        }
    }

    /** The next prepare() makes the files anew. */
    fun forget(files: File, profile: Profile) = File(dir(files, profile.game), "app").delete()

    /** Everything since the oldest version that works here; Mojang lists the newest first. */
    fun read(text: String): List<Version> {
        val out = mutableListOf<Version>()
        var next = ""
        for (j in JSONObject(text).getJSONArray("versions").objects()) {
            val id = j.getString("id")
            // it becomes the name of a folder
            if (!Regex("[\\w. -]+").matches(id) || ".." in id) continue
            val snapshot = j.getString("type") != "release"
            if (!snapshot) next = id
            out.add(Version(id, snapshot, j.getString("url"), j.getString("sha1"), finished.matchAt(id, 0)?.value ?: next))
            if (id == Install.OLDEST) return out
        }
        return emptyList()
    }

    /** The finished version by which to judge `version`: 26.5 for 26.5-snapshot-3, and by Mojang's list for names like 25w14a. */
    fun like(version: String) = when {
        else -> finished.matchAt(version, 0)?.value ?: all.firstOrNull { it.id == version }?.like?.ifEmpty { null } ?: "0"
    }

    fun snapshot(version: String) = !finished.matches(version)

    internal fun dir(files: File, version: String) = File(files, "mojang/$version")
    fun has(files: File, version: String) = File(dir(files, version), "launch.json").exists()
    fun open(files: File, version: String, name: String): InputStream = File(dir(files, version), name).inputStream()

    /** Makes the two files of a profile's game, again after each update of the app, whose Fabric can be a newer one. */
    @Synchronized
    fun prepare(context: Context, profile: Profile, app: String) {
        val files = context.filesDir
        val version = profile.version
        val game = profile.game
        val loader = if (game == version) Loader.FABRIC else profile.loader
        if (game in Install.own(context)) return
        val stamp = File(dir(files, game), "app")
        if (has(files, game) && stamp.exists() && stamp.readText() == app) return
        try {
            refresh(files)
            val v = list(files).firstOrNull { it.id == version } ?: throw IOException("Mojang does not list $version")
            val text = WebText.bytes(v.url, 4 shl 20)
            if (Install.hex(MessageDigest.getInstance("SHA-1").digest(text)) != v.sha1) throw IOException("bad hash: ${v.url}")
            val own = Install.own(context)
            val fabric = if (Install.versionOrder.compare(version, MODS) < 0 || loader.installer) null else if (loader == Loader.QUILT && profile.loaderVersion.isEmpty()) Loaders.quilt(version) else try {
                if (loader == Loader.QUILT) Loaders.quilt(version, profile.loaderVersion)
                else JSONObject(String(WebText.bytes("$FABRIC/${version.replace(" ", "%20")}/${if (game == version) Game.loader(context, own.first()) else profile.loaderVersion}/profile/json", 4 shl 20)))
            } catch (e: IOException) {
                if (e !is NotThere && e.message?.startsWith("HTTP 4") != true) throw e // no connection, or their trouble
                if (game != version) throw Loaders.gone(profile)
                null // out for a few hours, or a snapshot from before Fabric: better without mods than not at all
            }
            val api = if (fabric == null) null else Mods.versions(Mods.FABRIC_API, Kind.MODS, listOf(version)).firstOrNull()?.getJSONArray("files")?.objects()?.let { all -> all.firstOrNull { it.optBoolean("primary") } ?: all.firstOrNull() }
                ?.let { GameFile("${it.getJSONObject("hashes").getString("sha1")} ${it.getLong("size")} mods/${it.getString("filename")} ${it.getString("url")}") }
            val known = own.flatMap { Install.listed(context, it) }.associateBy { it.path }
            val to = dir(files, game).apply { mkdirs() }
            val (list, launch) = describe(version, JSONObject(String(text)), fabric, api, known).let { if (loader.installer) Loaders.join(to, "${Install.shared(files)}/libraries", it, if (loader.oldJava(version)) emptyList() else known.values) else it }
            fun put(name: String, what: String) = File(to, "$name.part").let { it.writeText(what); it.replace(File(to, name)) }
            put("files.txt", list.joinToString("\n") { "${it.sha1} ${it.size} ${it.path} ${it.url}" })
            put("launch.json", launch.toString())
            // when Fabric comes to a new version, the next download brings it
            if (fabric != null || Install.versionOrder.compare(version, MODS) < 0 || loader.installer) put("app", app)
        } catch (e: Problem) {
            throw e
        } catch (e: IOException) {
            if (!has(files, game)) throw e // else what worked yesterday works without the internet
        } catch (e: JSONException) {
            if (!has(files, game)) throw IOException(e)
        }
    }

    /** `known`: files of the versions inside the app, for what lists no size or hash of its own. */
    fun describe(id: String, game: JSONObject, fabric: JSONObject?, api: GameFile?, known: Map<String, GameFile>): Pair<List<GameFile>, JSONObject> {
        val java = game.optJSONObject("javaVersion")?.optInt("majorVersion") ?: 0
        if (java > JAVA) throw Problem(t("Minecraft $id potrzebuje Javy $java. Będzie działać po aktualizacji launchera.", "Minecraft $id needs Java $java. It will work after an update of the launcher."))
        val files = LinkedHashMap<String, GameFile>()
        val classpath = LinkedHashSet<String>()
        fun add(path: String, url: String, sha1: String, size: Long) { files[path] = GameFile("$sha1 $size $path $url") }
        val client = game.getJSONObject("downloads").getJSONObject("client")
        add("client.jar", client.getString("url"), client.getString("sha1"), client.getLong("size"))
        classpath.add("client.jar")
        val theirs = game.getJSONArray("libraries").objects()
        val names = theirs.filter { allowed(it.optJSONArray("rules")) }.map { it.getString("name").split(':') }
        fun version(library: String) = names.firstOrNull { "${it[0]}:${it[1]}" == library && it.getOrNull(3)?.startsWith("natives-") != true }?.get(2)
        // before 1.13 the game knows only LWJGL 2: ours (lwjgl2/) offers it on top of LWJGL 3, which has the natives for Android
        val second = version("org.lwjgl:lwjgl") == null
        val lwjgl = version("org.lwjgl:lwjgl")?.substringBefore('-') ?: ""
        val old = Install.versionOrder.compare(lwjgl, "3.4") < 0
        // libjnidispatch.so is from this JNA and refuses the Java part of an older one
        val jna = if (old || Install.versionOrder.compare(version("net.java.dev.jna:jna")?.substringBefore('-') ?: JNA, JNA) < 0) listOf("jna", "jna-platform") else emptyList()
        // Fabric does not start with two copies of a library, so of those that both list only its own stays
        val loaders = fabric?.getJSONArray("libraries")?.objects().orEmpty()
        fun short(name: String) = name.split(':').take(2).joinToString(":")
        val swapped = loaders.map { short(it.getString("name")) }.toSet() + jna.map { "net.java.dev.jna:$it" } + (if (jna.isEmpty()) emptySet() else setOf("net.java.dev.jna:platform")) + listOf("org.lwjgl.lwjgl:lwjgl", "org.lwjgl.lwjgl:lwjgl-platform") // its name before 1.17
        fun third(name: String) = "libraries/org/lwjgl/$name/$LWJGL/$name-$LWJGL.jar".let { classpath.add(it); files[it] = known.getValue(it) }
        if (second) listOf("lwjgl", "lwjgl-glfw", "lwjgl-opengl", "lwjgl-openal").forEach(::third)
        for (l in theirs) {
            val name = l.getString("name")
            if (!allowed(l.optJSONArray("rules"))) continue
            // our own Android natives replace these; Netty's hold nothing but libraries for a desktop Linux and it does without
            if ("natives-" in name || ":linux-" in name || short(name) in swapped) continue
            if (name.startsWith("org.lwjgl:") && !second && Install.versionOrder.compare(lwjgl, "3.3") < 0) {
                // the natives of 3.3.3 are the oldest in the app, and its Java side has all that 3.1 and 3.2 had
                third(name.split(':')[1])
                continue
            }
            val a = l.getJSONObject("downloads").optJSONObject("artifact") ?: continue // only natives
            val path = "libraries/" + a.getString("path")
            classpath.add(path)
            add(path, a.getString("url"), a.getString("sha1"), a.getLong("size"))
        }
        for (name in jna) "libraries/net/java/dev/jna/$name/$JNA/$name-$JNA.jar".let { classpath.add(it); files[it] = known.getValue(it) }
        for (l in loaders) {
            val (group, name, v) = l.getString("name").split(':')
            val path = "${group.replace('.', '/')}/$name/$v/$name-$v.jar"
            val url = l.getString("url") + path
            classpath.add("libraries/$path")
            if (l.has("sha1") && l.has("size")) add("libraries/$path", url, l.getString("sha1"), l.getLong("size"))
            else files["libraries/$path"] = known["libraries/$path"] ?: WebText.bytes(url, 32 shl 20).let { GameFile("${Install.hex(MessageDigest.getInstance("SHA-1").digest(it))} ${it.size} libraries/$path $url") }
        }
        if (api != null) files[api.path] = api
        // before 1.18.2 a line of chat could run foreign code through the game's log (Log4Shell); with Mojang's settings for the log it cannot
        val log = version("org.apache.logging.log4j:log4j-core")?.takeIf { Install.versionOrder.compare(it, "2.17") < 0 }?.let {
            val f = game.getJSONObject("logging").getJSONObject("client").getJSONObject("file")
            "assets/log_configs/${f.getString("id")}".also { path -> add(path, f.getString("url"), f.getString("sha1"), f.getLong("size")) }
        }
        val index = game.getJSONObject("assetIndex")
        add("assets/indexes/${index.getString("id")}.json", index.getString("url"), index.getString("sha1"), index.getLong("size"))
        // before 26.3 the window is GLFW's, and 26.2 can already draw with Vulkan in it
        val glfw = second || version("org.lwjgl:lwjgl-glfw") != null
        val vulkan = glfw && version("org.lwjgl:lwjgl-vulkan") != null
        val options = listOfNotNull(if (glfw) "-Dorg.lwjgl.opengl.libname=libglfw.so" else null, if (old) "-Dslash.lwjgl=333" else if (vulkan) "-Dslash.lwjgl=341" else null)
        // what the game asked its launcher for before 1.13
        val asks = game.optString("minecraftArguments")
        val more = (if (vulkan) listOf("--graphicsBackend", "vulkan") else emptyList()) + (if ("--userProperties" in asks) listOf("--userProperties", "{}") else emptyList()) + if ("--userType" in asks) listOf("--userType", "mojang") else emptyList()
        return files.values.toList() to JSONObject().put("mainClass", (fabric ?: game).getString("mainClass").let { if (it == LAUNCHWRAPPER) "pl.slashclient.boot.AppletGame" else it }).put("applet", game.getString("mainClass") == LAUNCHWRAPPER).put("classpath", JSONArray(classpath.toList())).put("assetIndex", index.getString("id")).put("version", id).put("log", log)
            .put("jvm", JSONArray(options)).put("game", JSONArray(more)).put("lwjgl2", second).put("named", "{game_assets}" in asks).put("session", "{auth_session}" in asks)
    }

    private fun allowed(rules: JSONArray?) = rules == null || rules.objects().any { it.getString("action") == "allow" && (it.optJSONObject("os")?.optString("name") ?: "linux") == "linux" }

    /** Whether a mod whose fabric.mod.json asks for `range` ("~1.21.4", ">=1.21.6 <1.21.9") runs in a finished `version`. */
    fun within(version: String, range: String) = range.isNotEmpty() && !snapshot(version) && range.split(' ').all { r ->
        when {
            r.startsWith("~") -> version == r.drop(1) || version.startsWith(r.drop(1) + ".")
            r.startsWith(">=") -> Install.versionOrder.compare(version, r.drop(2)) >= 0
            r.startsWith("<=") -> Install.versionOrder.compare(version, r.drop(2)) <= 0
            r.startsWith("<") -> Install.versionOrder.compare(version, r.drop(1)) < 0
            else -> false
        }
    }
}
