package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.ZipException
import java.util.zip.ZipFile
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Modpacks from Modrinth (.mrpack) and CurseForge (.zip). Each one becomes a new profile, so nothing the player has can break. */
object Modpacks {
    /** In a profile made from a pack: which one, in which version, and the files it brought. */
    const val FILE = "modpack.json"

    /** What the launcher itself keeps in a profile's folder; a pack has no say in it. */
    private val launchers = listOf("profile.json", "installed", "modrinth.json", FILE, Hands.FILE).flatMap { listOf(it, "$it.part") }.toSet()
    private val address = Regex("^https://cdn\\.modrinth\\.com/data/([A-Za-z0-9]+)/")

    /** The pack a profile is from. `id`, `number` and `at` are of its version; empty when the launcher only guessed the pack. */
    class Origin(val project: String, val title: String, val id: String, val number: String, val at: String, val files: List<String> = emptyList()) {
        companion object {
            fun of(version: JSONObject, title: String) = Origin(version.getString("project_id"), title, version.getString("id"), version.optString("version_number"), version.optString("date_published"))
        }
    }

    /** null for a profile that is not from a pack, or was made before the launcher wrote it down. */
    fun origin(p: Profile): Origin? = try {
        JSONObject(File(p.dir, FILE).readText()).let { j -> Origin(j.getString("project"), j.optString("title"), j.optString("id"), j.optString("number"), j.optString("at"), j.optJSONArray("files").let { a -> (0 until (a?.length() ?: 0)).map(a!!::getString) }) }
    } catch (e: IOException) {
        null
    } catch (e: JSONException) {
        null
    }

    fun remember(p: Profile, o: Origin, files: Collection<String> = o.files) {
        val part = File(p.dir, "$FILE.part")
        part.writeText(JSONObject().put("project", o.project).put("title", o.title).put("id", o.id).put("number", o.number).put("at", o.at).put("files", JSONArray(files)).toString())
        part.replace(File(p.dir, FILE))
    }

    /** What a pack says about itself; `files` are its downloads as in Modrinth's index, `parts` the folders in it with files of its own. */
    private class Pack(val name: String, val version: String, val loader: Loader?, val files: List<JSONObject>, val parts: List<String>, val unpacked: Long, val hands: List<Hand>)

    /** All the pack's files in a folder: the paths of what it put there and the projects they are from (path to project). */
    private class Gathered(val paths: Set<String>, val projects: Map<String, String>)

    /**
     * Makes a profile out of the pack. Everything is gathered in a folder of its own, which becomes a profile only when whole.
     * `progress` gets the downloaded and all bytes; `from` is what the site says about this version.
     */
    @Synchronized
    fun install(files: File, pack: File, versions: List<String>, from: Origin? = null, progress: (Long, Long) -> Unit = { _, _ -> }): Profile {
        val stage = File(files, "modpack.part").apply { deleteRecursively(); mkdirs() }
        try {
            val k = read(pack, versions)
            val got = gather(files, k, pack, stage, null, progress)
            val made = Profiles.save(Profile(stage, k.version, k.name.trim().take(40).ifEmpty { "Minecraft ${k.version}" }, false, kind = k.loader?.kind ?: Profile.PLAIN))
            settle(made, k, got, from)
            val dir = Profiles.next(files)
            dir.parentFile!!.mkdirs()
            if (!stage.renameTo(dir)) throw IOException("profile not moved")
            return made.copy(dir = dir)
        } finally {
            stage.deleteRecursively()
        }
    }

    /**
     * Another version of the pack in the same profile. Worlds, the game's settings, the list of servers and what the player added
     * stay, and mods the player switched off stay off. All is downloaded before anything changes, and the mods from before are
     * among the copies of mods; when something fails, they come back by themselves.
     */
    @Synchronized
    fun update(files: File, p: Profile, pack: File, versions: List<String>, from: Origin, progress: (Long, Long) -> Unit = { _, _ -> }): Profile {
        val stage = File(files, "modpack.part").apply { deleteRecursively(); mkdirs() }
        try {
            val k = read(pack, versions)
            val got = gather(files, k, pack, stage, p, progress)
            val was = origin(p)?.files.orEmpty()
            val before = Snapshots.make(p, t("Przed zmianą paczki na ${from.number}", "Before the pack's change to ${from.number}"))
            try {
                val ids = got.paths.filter { it.startsWith("mods/") }.mapNotNull { path -> Mods.describe(File(stage, path))?.id?.let { path to it } }.toMap()
                val mods = Mods.list(p)
                val off = mods.filter { !it.on && it.id.isNotEmpty() }.map { it.id }.toSet()
                for (path in was) if (path !in got.paths) inside(p.dir, path)?.let { f -> listOf(f, File(f.path + Mods.OFF)).filter { it.isFile }.forEach { it.delete() } }
                // the same mod in another file, like one the player updated alone: twice it would stop the game
                mods.filter { it.id.isNotEmpty() && it.id in ids.values && "mods/${it.key}" !in got.paths }.forEach { it.file.delete() }
                // decided before the first file moves: a new world of the pack must not look like the player's halfway
                val new = stage.walkTopDown().filter { it.isFile }.map { it to it.relativeTo(stage).invariantSeparatorsPath }.filterNot { keeps(p.dir, it.second) }.toList()
                for ((f, path) in new) {
                    val to = File(p.dir, path)
                    val closed = File(to.path + Mods.OFF)
                    val target = if (closed.exists() && !to.exists() || ids[path] in off) closed else to
                    target.parentFile!!.mkdirs()
                    if (target == closed) to.delete()
                    f.replace(target)
                }
                val kind = k.loader?.kind ?: Profile.PLAIN
                // new mods can need a newer loader than the one the player chose for the old ones
                val now = p.copy(version = k.version, loaderVersion = "", kind = if (k.loader == Loader.FABRIC && p.kind == Profile.NO_HUD) p.kind else kind)
                settle(now, k, got, from)
                if (p.packs) SharedPacks.join(files, p)
                File(p.dir, "installed").delete()
                return Profiles.save(now)
            } catch (e: Exception) {
                Snapshots.restore(p, before, keep = false)
                throw e
            }
        } finally {
            stage.deleteRecursively()
        }
    }

    /** What the player has of their own and an update never takes: worlds, the game's settings and the servers. */
    fun keeps(dir: File, path: String): Boolean {
        val parts = path.split('/')
        return if (parts[0] == "saves") parts.size > 2 && File(dir, "saves/${parts[1]}").exists() else path in setOf("options.txt", "optionsof.txt", "servers.dat") && File(dir, path).exists()
    }

    /** Newer versions of the profile's pack: for the game it has now, and for a newer game when there is one. */
    fun newer(o: Origin, all: List<JSONObject>, game: String, games: List<String>): List<JSONObject> {
        val new = all.filter { it.getString("id") != o.id && it.optString("date_published") > o.at && !Curse.byHand(it) }.let { l -> l.filter { it.optString("version_type") == "release" }.ifEmpty { l } }
        fun best(some: List<String>) = new.filter { v -> on(v).any { it in some } }.let { l -> Mods.forNewest(l, some) }
        return listOfNotNull(best(listOf(game)), best(games.takeWhile { it != game })).distinctBy { it.getString("id") }
    }

    private fun on(version: JSONObject) = version.getJSONArray("game_versions").let { a -> (0 until a.length()).map(a::getString) }

    fun versions(project: String, games: List<String>) = Mods.versions(project, Kind.MODPACKS, games, Loader.entries.flatMap { it.mods }.distinct())

    /** Mods into the profile's notes, the pack's own note and what the player still has to get. */
    private fun settle(p: Profile, k: Pack, got: Gathered, from: Origin?) {
        Mods.remember(p, got.projects.mapNotNull { (path, project) ->
            val f = File(p.dir, path).let { if (it.exists()) it else File(it.path + Mods.OFF) }
            (if (path.startsWith("mods/")) Mods.describe(f)?.id else f.name)?.let { project to it }
        }.toMap())
        if (from != null) remember(p, from, got.paths)
        Hands.save(p, k.hands.filter { !File(p.dir, "${it.folder}/${it.name}").exists() })
    }

    /** Everything the pack has, in `stage`. What the profile `have` holds already is not downloaded again. */
    private fun gather(files: File, k: Pack, pack: File, stage: File, have: Profile?, progress: (Long, Long) -> Unit): Gathered {
        val known = mutableMapOf<String, String>()
        val todo = mutableListOf<Pair<GameFile, File>>()
        for (f in k.files) {
            if (f.optJSONObject("env")?.optString("client") == "unsupported") continue
            val links = f.getJSONArray("downloads")
            val url = (0 until links.length()).map { links.getString(it) }.firstOrNull { it.startsWith("https://") } ?: throw IOException("no https: ${f.getString("path")}")
            val from = f.optString("project").ifEmpty { address.find(url)?.groupValues?.get(1) }
            if (from in Mods.fabricApi) continue
            val to = inside(stage, f.getString("path")) ?: continue
            val path = to.relativeTo(stage).invariantSeparatorsPath
            if (from != null) known[path] = from
            todo.add(GameFile("${f.getJSONObject("hashes").getString("sha1").lowercase()} ${f.getLong("fileSize")} ${todo.size} $url") to to)
        }
        val total = todo.sumOf { it.first.size }
        val need = total + k.unpacked + (100L shl 20)
        if (files.usableSpace < need) throw Storage.full(need, files)
        val paths = todo.map { it.second.relativeTo(stage).invariantSeparatorsPath }.toMutableSet()
        val left = if (have == null) todo else todo.filterNot { (f, to) ->
            val path = to.relativeTo(stage).path
            val old = listOf(File(have.dir, path), File(have.dir, path + Mods.OFF)).firstOrNull { it.isFile && it.length() == f.size && Mods.sha1(it) == f.sha1 }
            old?.copyTo(to, true) != null
        }
        val done = AtomicLong(total - left.sumOf { it.first.size })
        Install.downloadAll(left) { progress(done.addAndGet(it.toLong()), total) }

        // the pack's files for the player's side win over those for both sides
        for (part in k.parts) unzip(pack.inputStream(), stage) { n ->
            n.replace('\\', '/').takeIf { it.startsWith(part) }?.removePrefix(part)?.takeIf { it.isNotEmpty() && File(it).normalize().invariantSeparatorsPath !in launchers }
        }
        for (f in File(stage, "mods").listFiles().orEmpty()) {
            val path = f.relativeTo(stage).invariantSeparatorsPath
            if (Mods.ours(f.name) || Mods.describe(f)?.id in Mods.oursIds) {
                f.delete()
                paths -= path
                known -= path
            } else if (f.isFile) paths += path
        }
        return Gathered(paths, known)
    }

    fun tooOld(loader: Loader, version: String) =
        Problem(t("${loader.title} dla Minecrafta $version nie działa na telefonie, bo potrzebuje starszej Javy.", "${loader.title} for Minecraft $version does not work on a phone, because it needs an older Java."))

    private fun notOne() = Problem(t("To nie jest paczka modów z Modrinth (.mrpack) ani z CurseForge (.zip).", "This is not a modpack from Modrinth (.mrpack) or CurseForge (.zip)."))

    /** The pack's list of files and how much its own files take unpacked. Stops at one this phone cannot play. */
    private fun read(pack: File, versions: List<String>): Pack = try {
        ZipFile(pack).use { zip ->
            fun json(name: String) = zip.getEntry(name)?.let { e -> JSONObject(zip.getInputStream(e).use { String(it.readBytes()) }) }
            val unpacked = zip.entries().asSequence().sumOf { it.size.coerceAtLeast(0) }
            val modrinth = json("modrinth.index.json")
            val curse = if (modrinth == null) json("manifest.json")?.takeIf { it.optString("manifestType") == "minecraftModpack" } ?: throw notOne() else null
            // before anything is asked of CurseForge
            val game = curse?.getJSONObject("minecraft")?.getString("version") ?: modrinth!!.getJSONObject("dependencies").getString("minecraft")
            Install.unsupported(game, versions)?.let { throw Problem(it) }
            val (index, hands) = if (curse == null) modrinth!! to emptyList() else Curse.index(curse)
            val loader = Loader.of(index.getJSONObject("dependencies"))
            if (loader != null && !loader.may(game)) throw tooOld(loader, game)
            val parts = if (curse == null) listOf("overrides/", "client-overrides/") else listOf(curse.optString("overrides").trim('/').ifEmpty { "overrides" } + "/")
            Pack(index.optString("name"), game, loader, index.getJSONArray("files").objects(), parts, unpacked, hands)
        }
    } catch (e: ZipException) {
        throw notOne()
    } catch (e: JSONException) {
        throw notOne()
    }

    /** Where the pack's file goes; null for the launcher's own files. A path that leads outside the profile stops the pack. */
    private fun inside(stage: File, path: String): File? {
        val file = File(stage, path.replace('\\', '/')).canonicalFile
        val root = stage.canonicalFile
        if (file == root || !file.startsWith(root)) throw IOException("bad path in modpack: $path")
        return file.relativeTo(root).invariantSeparatorsPath.let { if (it in launchers) null else File(stage, it) }
    }
}
