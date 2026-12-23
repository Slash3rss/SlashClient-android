package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.zip.ZipException
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** What comes from Modrinth: its name and loader there, the profile's folder it goes to and how its files end. */
enum class Kind(val type: String, val loader: String, val folder: String, val end: String) {
    MODS("mod", "fabric", "mods", ".jar"),
    PACKS("resourcepack", "minecraft", "resourcepacks", ".zip"),
    SHADERS("shader", "iris", "shaderpacks", ".zip"),
    /** They live in one world, so for them the functions below take the profile as `within` gives it. */
    DATAPACKS("datapack", "datapack", "datapacks", ".zip"),
    /** Not files in a profile: each one makes a profile (Modpacks). */
    MODPACKS("modpack", "fabric", "", ".mrpack"),
}

/** A mod or a pack in a profile. */
class Mod(val file: File, val id: String, val name: String, val version: String, val on: Boolean) {
    /** The file's name whether it is on or off. */
    val key get() = file.name.removeSuffix(Mods.OFF)
}

class Found(val project: String, val title: String, val text: String, val author: String, val icon: String, val downloads: Long)

/** A newer version of something in the profile; `file` is its Mod.key, `version` what Modrinth says about the new one. */
class Update(val file: String, val project: String, val version: JSONObject)

/** Fabric mods and resource packs of one profile. Fabric API and our own mod come with the app and are not in the list. */
object Mods {
    private const val API = "https://api.modrinth.com/v2"
    const val FABRIC_API = "P7dR8mSH"
    const val OFF = ".disabled"

    /** Mods the launcher itself puts in every profile; a second copy would stop the game. */
    val oursIds = setOf("fabric-api", "fabric", "slashclient-hud")

    /** A world as the place where files go, for datapacks. */
    fun within(profile: Profile, world: File) = profile.copy(dir = world)

    fun ours(name: String) = name.startsWith("fabric-api-") || name.startsWith("slashclient-hud")

    fun list(profile: Profile, kind: Kind = Kind.MODS): List<Mod> = File(profile.dir, kind.folder).listFiles().orEmpty()
        .filter { f -> f.name.removeSuffix(OFF).endsWith(kind.end) && !ours(f.name) || f.isDirectory && kind != Kind.MODS && describe(f, kind) != null }
        .map { f -> describe(f, kind) ?: Mod(f, "", f.name.removeSuffix(OFF), t("nieznany plik", "unknown file"), !f.name.endsWith(OFF)) }
        .sortedBy { it.name.lowercase() }

    /** What the file says about itself; null when it is not what `kind` says. */
    fun describe(f: File, kind: Kind = Kind.MODS): Mod? = try {
        val plain = f.name.removeSuffix(OFF).removeSuffix(kind.end)
        if (kind == Kind.SHADERS) {
            if (holds(f, "shaders/")) Mod(f, f.name, plain, "", !f.name.endsWith(OFF)) else null
        } else if (kind == Kind.PACKS || kind == Kind.DATAPACKS) {
            if (kind == Kind.DATAPACKS && !holds(f, "data/")) null else inside(f, "pack.mcmeta")?.let { text ->
                val about = JSONObject(text).getJSONObject("pack").opt("description") as? String ?: ""
                Mod(f, f.name, plain, about.replace(Regex("§.|\\s+"), " ").trim(), !f.name.endsWith(OFF))
            }
        } else {
            inside(f, "fabric.mod.json")?.let { text ->
                val j = JSONObject(text)
                Mod(f, j.getString("id"), j.optString("name").ifEmpty { j.getString("id") }, j.optString("version"), !f.name.endsWith(OFF))
            }
        }
    } catch (e: ZipException) {
        null
    } catch (e: JSONException) {
        null
    }

    /** One file of a zip or of a folder, which a resource pack can also be. */
    private fun inside(f: File, name: String): String? =
        if (f.isDirectory) File(f, name).let { if (it.exists()) it.readText() else null } else ZipFile(f).use { zip -> zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { String(it.readBytes()) } } }

    /** Whether it has anything in this folder. */
    private fun holds(f: File, folder: String) =
        if (f.isDirectory) File(f, folder).isDirectory else ZipFile(f).use { zip -> zip.entries().asSequence().any { it.name.startsWith(folder) } }

    /** Those of `mods` that do not start without the mods called `gone`. */
    fun stranded(mods: List<Mod>, gone: Set<String>) = mods.filter { m ->
        try {
            inside(m.file, "fabric.mod.json")?.let { JSONObject(it).optJSONObject("depends") }?.keys()?.asSequence().orEmpty().any { it in gone }
        } catch (e: IOException) {
            false
        } catch (e: JSONException) {
            false
        }
    }

    fun turn(m: Mod, on: Boolean) = m.file.replace(File(m.file.parentFile, m.key + if (on) "" else OFF))

    /** Puts a checked file in the profile, in place of any older one of the same mod and of the one called `old`. Returns its Mod.key. */
    private fun put(profile: Profile, kind: Kind, part: File, mod: Mod, name: String, old: String? = null, keep: Boolean = false): String {
        val dir = File(profile.dir, kind.folder).apply { mkdirs() }
        val (before, others) = list(profile, kind).partition { it.key == old || kind == Kind.MODS && it.id == mod.id }
        val clean = name.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^\\w .+()\\[\\]-]"), "_").removeSuffix(kind.end).trim('.', ' ')
            .ifEmpty { kind.type }.let { if (ours(it)) "mod-$it" else it }
        val taken = others.map { it.key }
        val key = generateSequence(1) { it + 1 }.map { if (it == 1) clean + kind.end else "$clean-$it${kind.end}" }.first { it !in taken }
        // a mod the player switched off stays off after an update
        val to = File(dir, key + if (before.isNotEmpty() && before.none { it.on }) OFF else "")
        part.replace(to)
        if (!keep) before.filter { it.file != to }.forEach { it.file.delete() }
        return key
    }

    /** Adds a file the player picked. */
    fun add(cache: File, profile: Profile, kind: Kind, name: String, open: () -> InputStream) {
        val part = File(cache, "added${kind.end}")
        try {
            open().use { i -> part.outputStream().use { i.copyTo(it) } }
            val m = describe(part, kind) ?: throw notOne(kind)
            if (kind == Kind.MODS && m.id in oursIds) throw Problem(t("${m.name} jest już częścią launchera.", "${m.name} is already part of the launcher."))
            put(profile, kind, part, m, name)
        } finally {
            part.delete()
        }
    }

    private fun notOne(kind: Kind) = Problem(when (kind) {
        Kind.PACKS -> t("To nie jest paczka zasobów do Minecrafta Java.", "This is not a resource pack for Minecraft Java.")
        Kind.SHADERS -> t("To nie jest paczka shaderów.", "This is not a shader pack.")
        Kind.DATAPACKS -> t("To nie jest datapack.", "This is not a datapack.")
        else -> t("To nie jest mod do Fabrica.", "This is not a Fabric mod.")
    })

    fun search(query: String, kind: Kind, versions: List<String>, offset: Int = 0): List<Found> {
        val facets = JSONArray().put(JSONArray().put("project_type:${kind.type}")).put(JSONArray(versions.map { "versions:$it" }))
        if (kind != Kind.PACKS && kind != Kind.SHADERS) facets.put(JSONArray().put("categories:${kind.loader}"))
        val hits = JSONObject(ask("/search?query=${enc(query)}&facets=${enc(facets.toString())}&limit=20&offset=$offset&index=${if (query.isBlank()) "downloads" else "relevance"}")).getJSONArray("hits")
        return hits.objects().filter { it.getString("project_id") != FABRIC_API }
            .map { Found(it.getString("project_id"), it.getString("title"), it.optString("description"), it.optString("author"), it.optString("icon_url"), it.optLong("downloads")) }
    }

    /** What these projects are, for the ones that friends use; in the order asked. */
    fun named(projects: List<String>): List<Found> {
        if (projects.isEmpty()) return emptyList()
        val all = JSONArray(ask("/projects?ids=${enc(JSONArray(projects).toString())}")).objects().associateBy { it.getString("id") }
        return projects.mapNotNull(all::get).map { Found(it.getString("id"), it.getString("title"), it.optString("description"), "", it.text("icon_url"), it.optLong("downloads")) }
    }

    /** Modrinth projects added from here: project -> the mod's id or the pack's file name. */
    private fun added(profile: Profile) = try {
        JSONObject(File(profile.dir, "modrinth.json").readText())
    } catch (e: IOException) {
        JSONObject()
    } catch (e: JSONException) {
        JSONObject()
    }

    fun remember(profile: Profile, known: Map<String, String>) {
        val all = added(profile)
        for ((project, id) in known) all.put(project, id)
        val part = File(profile.dir, "modrinth.json.part")
        part.writeText(all.toString())
        part.replace(File(profile.dir, "modrinth.json"))
    }

    /** This version in place of the one the profile has now, if any. */
    fun chosen(profile: Profile, project: String, version: JSONObject) = Update(added(profile).optString(project), project, version)

    fun projects(profile: Profile): Set<String> {
        val here = list(profile).map { it.id }.toSet() + listOf(Kind.PACKS, Kind.SHADERS, Kind.DATAPACKS).flatMap { k -> list(profile, k).map { it.key } }
        return added(profile).let { j -> j.keys().asSequence().filter { j.optString(it) in here }.toSet() }
    }

    /** Versions of a project for these versions of the game, the newest first. */
    fun versions(project: String, kind: Kind, games: List<String>): List<JSONObject> =
        JSONArray(ask("/project/$project/version?game_versions=${enc(JSONArray(games).toString())}&loaders=${enc(JSONArray(listOf(kind.loader)).toString())}")).objects()

    /** Those for a version of the game typed whole, or with the typed words in their numbers. */
    fun search(versions: List<JSONObject>, text: String): List<JSONObject> {
        val asked = text.trim()
        val exact = versions.filter { v -> v.getJSONArray("game_versions").let { a -> (0 until a.length()).any { a.getString(it) == asked } } }
        return exact.ifEmpty { versions.filter { v -> (v.getJSONArray("game_versions").let { a -> (0 until a.length()).map(a::getString) } + v.optString("version_number")).any { it.contains(asked, ignoreCase = true) } } }
    }

    /** The newest file for the newest of these games; `games` go from the newest too. */
    fun forNewest(versions: List<JSONObject>, games: List<String>) =
        versions.minByOrNull { v -> v.getJSONArray("game_versions").let { a -> (0 until a.length()).minOfOrNull { games.indexOf(a.getString(it)).let { i -> if (i < 0) games.size else i } } ?: games.size } }

    /** Downloads a version's main file into `to`, checked with its hash; returns the name it had. */
    fun download(version: JSONObject, to: File, end: String): String {
        val files = version.getJSONArray("files").objects().filter { it.getString("filename").endsWith(end) }
        val f = files.firstOrNull { it.optBoolean("primary") } ?: files.firstOrNull() ?: throw Problem(t("Ta wersja nie ma pliku $end.", "This version has no $end file."))
        val url = f.getString("url")
        if (!url.startsWith("https://")) throw IOException("not https: $url")
        Install.download(GameFile("${f.getJSONObject("hashes").getString("sha1")} ${f.getLong("size")} ${to.name} $url"), to) {}
        return f.getString("filename")
    }

    /**
     * Downloads the newest fitting version (or the one of an update) with the mods it needs, and puts them in place only when
     * all are here. Until then the player has what they had. `sharing`: the profiles whose packs these are.
     */
    @Synchronized
    fun install(cache: File, profile: Profile, kind: Kind, project: String, update: Update? = null, sharing: List<Profile> = listOf(profile)) {
        val work = File(cache, "mods").apply { deleteRecursively(); mkdirs() }
        try {
            val queue = ArrayDeque(listOf(project))
            val seen = mutableSetOf(FABRIC_API) + projects(profile) - project
            val done = seen.toMutableSet()
            val ready = mutableListOf<Triple<String, File, String>>()
            while (queue.isNotEmpty()) {
                val id = queue.removeFirst()
                if (!done.add(id)) continue
                val v = (if (id == project) update?.version else null) ?: versions(id, kind, listOf(profile.version)).firstOrNull()
                    ?: throw Problem(t("Potrzebny plik nie ma wersji dla Minecrafta ${profile.version}.", "A file this needs has no version for Minecraft ${profile.version}."))
                val part = File(work, "${ready.size}${kind.end}")
                ready.add(Triple(id, part, download(v, part, kind.end)))
                if (kind == Kind.MODS) v.getJSONArray("dependencies").objects().filter { it.optString("dependency_type") == "required" && !it.isNull("project_id") }.forEach { queue.add(it.getString("project_id")) }
            }
            val checked = ready.map { (id, part, name) -> Triple(id, describe(part, kind) ?: throw notOne(kind), name) }
            val here = list(profile).map { it.id }
            val known = mutableMapOf<String, String>()
            for ((id, m, name) in checked) {
                if (kind == Kind.MODS) known[id] = m.id
                // one the player already has stays the way it is
                if (id != project && m.id in here || m.id in oursIds) continue
                val key = put(profile, kind, m.file, m, name, if (id == project) update?.file else null, keep = sharing.any { it.version != profile.version })
                if (kind != Kind.MODS) known[id] = key
                if (kind == Kind.PACKS && update != null && key != update.file) sharing.filter { it.version == profile.version }.forEach { keepOn(it, update.file, key) }
            }
            remember(profile, known)
        } finally {
            work.deleteRecursively()
        }
    }

    /** The game remembers switched on packs by their file names, so an updated one would come up switched off. */
    fun keepOn(profile: Profile, old: String, new: String) {
        val options = File(profile.dir, "options.txt")
        val changed = Options.read(options).filterKeys { it == "resourcePacks" || it == "incompatibleResourcePacks" }
            .mapValues { it.value.replace("\"file/$old\"", "\"file/$new\"") }
        if (changed.isNotEmpty()) Options.change(options, changed)
    }

    /** What in the profile has a newer version on Modrinth, also files added by hand: Modrinth knows them by their hash. */
    fun updates(profile: Profile, kind: Kind): List<Update> {
        val files = list(profile, kind).filter { it.file.isFile }.associateBy { sha1(it.file) }
        if (files.isEmpty()) return emptyList()
        fun question(hashes: Collection<String>) = JSONObject().put("hashes", JSONArray(hashes)).put("algorithm", "sha1")
        val now = JSONObject(ask("/version_files", question(files.keys)))
        val out = mutableListOf<Update>()
        // a finished release is never "updated" to a beta: each file gets only versions at least as finished as it is
        val steps = listOf("release", "beta", "alpha")
        for ((i, step) in steps.withIndex()) {
            val these = files.keys.filter { h -> now.optJSONObject(h)?.optString("version_type", "release") == step }
            if (these.isEmpty()) continue
            val new = JSONObject(ask("/version_files/update", question(these).put("loaders", JSONArray(listOf(kind.loader))).put("game_versions", JSONArray(listOf(profile.version))).put("version_types", JSONArray(steps.take(i + 1)))))
            for (h in these) new.optJSONObject(h)?.let { if (it.getString("id") != now.getJSONObject(h).getString("id")) out.add(Update(files.getValue(h).key, it.getString("project_id"), it)) }
        }
        return out
    }

    /** What each mod has for another version of the game: like updates(), but what fits it already stays. */
    fun move(profile: Profile, to: String): Move {
        val mods = list(profile).filter { it.file.isFile }
        if (mods.isEmpty() || Mojang.modless(to)) return Move(to, emptyList(), mods.size, emptyList(), emptyList())
        val files = mods.associateBy { sha1(it.file) }
        fun question(hashes: Collection<String>) = JSONObject().put("hashes", JSONArray(hashes)).put("algorithm", "sha1")
        val now = JSONObject(ask("/version_files", question(files.keys)))
        val (known, unknown) = files.keys.partition(now::has)
        val (fine, others) = known.partition { h -> now.getJSONObject(h).getJSONArray("game_versions").let { a -> (0 until a.length()).any { a.getString(it) == to } } }
        val ready = mutableMapOf<String, JSONObject>()
        // a beta only for what has no finished version yet
        for (types in listOf(listOf("release"), listOf("release", "beta", "alpha"))) {
            val left = others - ready.keys
            if (left.isEmpty()) break
            val new = JSONObject(ask("/version_files/update", question(left).put("loaders", JSONArray(listOf(Kind.MODS.loader))).put("game_versions", JSONArray(listOf(to))).put("version_types", JSONArray(types))))
            for (h in left) new.optJSONObject(h)?.let { ready[h] = it }
        }
        return Move(
            to, ready.map { (h, v) -> Update(files.getValue(h).key, v.getString("project_id"), v) }, fine.size,
            (others - ready.keys).map(files::getValue), unknown.map(files::getValue),
        )
    }

    /** The mods that make the game faster, as on a PC: Sodium, Lithium, FerriteCore, Entity Culling, ImmediatelyFast; and Mod Menu. */
    private val faster = listOf("AANobbMI", "gvQqBUqZ", "uXXizFIs", "NNAgCjsB", "5ZwdcRci", "mOgUt4GM")

    fun missingFaster(profile: Profile) = projects(profile).let { here -> faster.filter { it !in here } }

    /** One without a version for this game is left out. */
    fun installFaster(cache: File, profile: Profile, progress: (Int, Int) -> Unit = { _, _ -> }) = missingFaster(profile).let { all ->
        all.forEachIndexed { i, id ->
            progress(i, all.size)
            if (versions(id, Kind.MODS, listOf(profile.version)).isNotEmpty()) install(cache, profile, Kind.MODS, id)
        }
    }

    private fun sha1(f: File): String {
        val sha = MessageDigest.getInstance("SHA-1")
        f.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; sha.update(b, 0, n) } }
        return Install.hex(sha.digest())
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    /** An answer of Modrinth's; with `body` the question goes as a POST. */
    private fun ask(path: String, body: JSONObject? = null): String {
        val c = URL(API + path).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("User-Agent", "SlashClient-Android/${BuildConfig.VERSION_NAME}")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json")
                c.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            if (c.responseCode != 200) throw IOException("Modrinth ${c.responseCode}")
            return c.inputStream.use { String(it.readBytes()) }
        } finally {
            c.disconnect()
        }
    }
}

fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
