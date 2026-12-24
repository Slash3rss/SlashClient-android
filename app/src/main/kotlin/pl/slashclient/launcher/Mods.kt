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
    MODPACKS("modpack", "fabric", "", ".mrpack");

    /** For which loaders to look on Modrinth, for this profile. */
    fun loaders(p: Profile) = if (this == MODS) p.loader.mods else if (this == MODPACKS) Loader.entries.flatMap { it.mods }.distinct() else listOf(loader)
}

/** A mod or a pack in a profile. */
class Mod(
    val file: File, val id: String, val name: String, val version: String, val on: Boolean,
    /** Whose mod it says it is; empty when that is not known. */ val loaders: Set<Loader> = emptySet(),
    /** The mods without which it does not start. */ val needs: Set<String> = emptySet(),
) {
    /** The file's name whether it is on or off. */
    val key get() = file.name.removeSuffix(Mods.OFF)
}

class Found(val project: String, val title: String, val text: String, val author: String, val icon: String, val downloads: Long)

/** A newer version of something in the profile; `file` is its Mod.key, `version` what Modrinth says about the new one. */
class Update(val file: String, val project: String, val version: JSONObject)

/** Mods and resource packs of one profile. Fabric API and our own mod come with the app and are not in the list. */
object Mods {
    private const val API = "https://api.modrinth.com/v2"
    const val FABRIC_API = "P7dR8mSH"
    const val OFF = ".disabled"
    /** The same mod on both sites; the launcher brings its own. */
    val fabricApi = setOf(FABRIC_API, Curse.FABRIC_API)

    /** Mods the launcher itself puts in every profile; a second copy would stop the game. */
    val oursIds = setOf("fabric-api", "fabric", "slashclient-hud", "slashclient_hud")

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
            mod(f, plain)
        }
    } catch (e: ZipException) {
        null
    } catch (e: JSONException) {
        null
    }

    /** A mod can be for a few loaders at once, and says so in a file for each. */
    private fun mod(f: File, plain: String): Mod? {
        val on = !f.name.endsWith(OFF)
        val all = mutableListOf<Mod>()
        inside(f, "fabric.mod.json")?.let(::JSONObject)?.let { j ->
            all += Mod(f, j.getString("id"), j.optString("name").ifEmpty { j.getString("id") }, j.optString("version"), on, setOf(Loader.FABRIC), j.optJSONObject("depends")?.keys()?.asSequence().orEmpty().toSet())
        }
        inside(f, "quilt.mod.json")?.let { JSONObject(it).getJSONObject("quilt_loader") }?.let { j ->
            val needs = j.optJSONArray("depends")?.let { a -> (0 until a.length()).mapNotNull { i -> a.get(i).let { d -> d as? String ?: (d as? JSONObject)?.takeIf { !it.optBoolean("optional") }?.optString("id") } } }.orEmpty()
            all += Mod(f, j.getString("id"), j.optJSONObject("metadata")?.optString("name").orEmpty().ifEmpty { j.getString("id") }, j.optString("version"), on, setOf(Loader.QUILT), needs.toSet())
        }
        for ((name, loader) in listOf("META-INF/neoforge.mods.toml" to Loader.NEOFORGE, "META-INF/mods.toml" to Loader.FORGE)) inside(f, name)?.let { all += toml(f, it, loader, on, plain) ?: return@let }
        // Forge before 1.13; people wrote this file by hand, and Forge itself forgives mistakes in it
        inside(f, "mcmod.info")?.takeIf { all.isEmpty() }?.let { text ->
            val about = try { (if (text.trim().startsWith("[")) JSONArray(text) else JSONObject(text).getJSONArray("modList")).getJSONObject(0) } catch (e: JSONException) { JSONObject() }
            all += Mod(f, about.optString("modid").ifEmpty { plain.lowercase() }, about.optString("name").ifEmpty { plain }, about.optString("version").takeIf { "\${" !in it }.orEmpty(), on, setOf(Loader.FORGE))
        }
        // mods without it, and libraries for these two, only say what they are in the jar's manifest
        val manifest = if (all.isEmpty()) inside(f, "META-INF/MANIFEST.MF").orEmpty() else ""
        if ("FMLCorePlugin" in manifest || "TweakClass" in manifest) return Mod(f, plain.lowercase(), plain, "", on, setOf(Loader.FORGE))
        if ("FMLModType" in manifest) return Mod(f, plain.substringBefore("-1").lowercase(), plain, "", on, setOf(Loader.FORGE, Loader.NEOFORGE))
        return all.firstOrNull()?.let { Mod(f, it.id, it.name, it.version, on, all.flatMap { m -> m.loaders }.toSet(), it.needs) }
    }

    /** The [[parts]] of a mods.toml, and one setting out of a part. */
    fun parts(text: String) = text.lines().map { it.trim() }.filter { !it.startsWith("#") }.joinToString("\n").split(Regex("(?m)^(?=\\[\\[)"))
    fun value(part: String, name: String) = Regex("(?m)^$name\\s*=\\s*(?:\"([^\"\n]*)\"|'([^'\n]*)'|(\\w+))").find(part)?.groupValues?.drop(1)?.firstOrNull { it.isNotEmpty() }.orEmpty()

    /** What is needed out of a mods.toml, which is all written in short lines: name = "value". */
    fun toml(f: File, text: String, loader: Loader, on: Boolean, plain: String): Mod? {
        val parts = parts(text)
        val about = parts.firstOrNull { it.startsWith("[[mods]]") } ?: return null
        val id = value(about, "modId").ifEmpty { return null }
        val needs = parts.filter { it.startsWith("[[dependencies") && value(it, "mandatory") != "false" && value(it, "type").lowercase().let { t -> t.isEmpty() || t == "required" } }.map { value(it, "modId") }
        val version = value(about, "version").takeIf { "\${" !in it }.orEmpty()
        return Mod(f, id, value(about, "displayName").ifEmpty { plain }, version, on, setOf(loader), needs.toSet())
    }

    /** Whether the profile's loader runs it. NeoForge took Forge's description of mods until 1.20.5. */
    fun fits(m: Mod, p: Profile) = m.loaders.isEmpty() || p.loader in m.loaders || p.loader == Loader.QUILT && Loader.FABRIC in m.loaders ||
        p.loader == Loader.NEOFORGE && Loader.FORGE in m.loaders && Install.versionOrder.compare(p.version, "1.20.5") < 0

    /** One file of a zip or of a folder, which a resource pack can also be. */
    private fun inside(f: File, name: String): String? =
        if (f.isDirectory) File(f, name).let { if (it.exists()) it.readText() else null } else ZipFile(f).use { zip -> zip.getEntry(name)?.let { e -> zip.getInputStream(e).use { String(it.readBytes()) } } }

    /** Whether it has anything in this folder. */
    private fun holds(f: File, folder: String) =
        if (f.isDirectory) File(f, folder).isDirectory else ZipFile(f).use { zip -> zip.entries().asSequence().any { it.name.startsWith(folder) } }

    /** Those of `mods` that do not start without the mods called `gone`. */
    fun stranded(mods: List<Mod>, gone: Set<String>) = mods.filter { m -> m.needs.any { it in gone } }

    /** All that stops working without these, also through one another. */
    fun dependent(mods: List<Mod>, leaving: List<Mod>): List<Mod> {
        val out = mutableListOf<Mod>()
        var next = leaving
        while (next.isNotEmpty()) {
            val left = mods.filter { it.on && it !in leaving && it !in out }
            // the same mod in another file still does the job
            next = stranded(left, next.map { it.id }.filter { id -> left.none { it.id == id } }.toSet())
            out += next
        }
        return out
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
        // what the copy on the account leaves out is left out in its new version too
        CloudLink.of(profile)?.let { l -> before.map { "${kind.folder}/${it.key}" }.filter { it in l.skip }.let { gone -> if (gone.isNotEmpty()) l.copy(skip = l.skip - gone.toSet() + "${kind.folder}/$key").save(profile) } }
        return key
    }

    /** Files the player got from CurseForge's page go where they were missing; each is known by its sum. Returns how many fitted. */
    fun byHand(cache: File, profile: Profile, files: List<() -> InputStream>): Int {
        var fitted = 0
        for (open in files) {
            val part = File(cache, "added.part")
            try {
                open().use { i -> part.outputStream().use { i.copyTo(it) } }
                val sum = sha1(part)
                val hand = Hands.of(profile).firstOrNull { it.sha1 == sum } ?: continue
                val kind = Kind.entries.firstOrNull { it.folder == hand.folder && it != Kind.MODPACKS } ?: continue
                val named = File(cache, "added${kind.end}")
                part.replace(named)
                try {
                    val m = describe(named, kind) ?: Mod(named, "", hand.name, "", true)
                    val key = put(profile, kind, named, m, hand.name)
                    remember(profile, mapOf(hand.project to if (kind == Kind.MODS) m.id else key))
                } finally {
                    named.delete()
                }
                Hands.save(profile, Hands.of(profile).filter { it.sha1 != sum })
                fitted++
            } finally {
                part.delete()
            }
        }
        return fitted
    }

    /** Adds a file the player picked. */
    fun add(cache: File, profile: Profile, kind: Kind, name: String, open: () -> InputStream) {
        val part = File(cache, "added${kind.end}")
        try {
            open().use { i -> part.outputStream().use { i.copyTo(it) } }
            val m = describe(part, kind) ?: throw notOne(kind)
            if (kind == Kind.MODS && m.id in oursIds) throw Problem(t("${m.name} jest już częścią launchera.", "${m.name} is already part of the launcher."))
            if (kind == Kind.MODS && !fits(m, profile)) throw Problem(t("${m.name} to mod dla: ${m.loaders.joinToString { it.title }}. Ten profil ma ${profile.loader.title}.", "${m.name} is a mod for ${m.loaders.joinToString { it.title }}. This profile has ${profile.loader.title}."))
            put(profile, kind, part, m, name)
        } finally {
            part.delete()
        }
    }

    private fun notOne(kind: Kind) = Problem(when (kind) {
        Kind.PACKS -> t("To nie jest paczka zasobów do Minecrafta Java.", "This is not a resource pack for Minecraft Java.")
        Kind.SHADERS -> t("To nie jest paczka shaderów.", "This is not a shader pack.")
        Kind.DATAPACKS -> t("To nie jest datapack.", "This is not a datapack.")
        else -> t("To nie jest mod do Minecrafta.", "This is not a Minecraft mod.")
    })

    fun search(query: String, kind: Kind, versions: List<String>, offset: Int = 0, loaders: List<String> = listOf(kind.loader), curse: Boolean = false): List<Found> {
        if (curse) return Curse.search(query, kind, versions, offset, loaders)
        val facets = JSONArray().put(JSONArray().put("project_type:${kind.type}")).put(JSONArray(versions.map { "versions:$it" }))
        if (kind != Kind.PACKS && kind != Kind.SHADERS) facets.put(JSONArray(loaders.map { "categories:$it" }))
        val hits = JSONObject(ask("/search?query=${enc(query)}&facets=${enc(facets.toString())}&limit=20&offset=$offset&index=${if (query.isBlank()) "downloads" else "relevance"}")).getJSONArray("hits")
        return hits.objects().filter { it.getString("project_id") != FABRIC_API }
            .map { Found(it.getString("project_id"), it.getString("title"), it.optString("description"), it.optString("author"), it.optString("icon_url"), it.optLong("downloads")) }
    }

    /** What these projects are, for the ones that friends use; in the order asked. */
    fun named(projects: List<String>): List<Found> {
        val (curse, modrinth) = projects.partition(Curse::has)
        val all = (if (modrinth.isEmpty()) emptyList() else JSONArray(ask("/projects?ids=${enc(JSONArray(modrinth).toString())}")).objects())
            .map { Found(it.getString("id"), it.getString("title"), it.optString("description"), "", it.text("icon_url"), it.optLong("downloads")) }
        // without one of the sites there is still what the other has
        val more = try { Curse.named(curse) } catch (e: IOException) { emptyList() } catch (e: Problem) { emptyList() }
        return (all + more).associateBy { it.project }.let { found -> projects.mapNotNull(found::get) }
    }

    /** The project's page and pictures. */
    fun about(project: String): About = if (Curse.has(project)) Curse.about(project) else About.modrinth(JSONObject(ask("/project/${enc(project)}")))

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
    fun versions(project: String, kind: Kind, games: List<String>, loaders: List<String> = listOf(kind.loader)): List<JSONObject> = if (Curse.has(project)) Curse.versions(project, kind, games, loaders) else
        JSONArray(ask("/project/$project/version?game_versions=${enc(JSONArray(games).toString())}&loaders=${enc(JSONArray(loaders).toString())}")).objects()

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
     * Returns what only the player can download; the profile remembers it (Hands).
     */
    @Synchronized
    fun install(cache: File, profile: Profile, kind: Kind, project: String, update: Update? = null, sharing: List<Profile> = listOf(profile)): List<Hand> {
        val work = File(cache, "mods").apply { deleteRecursively(); mkdirs() }
        try {
            val queue = ArrayDeque(listOf(project))
            val seen = fabricApi + projects(profile) - project
            val done = seen.toMutableSet()
            val ready = mutableListOf<Triple<String, File, String>>()
            val hands = mutableListOf<Hand>()
            while (queue.isNotEmpty()) {
                val id = queue.removeFirst()
                if (!done.add(id)) continue
                val v = (if (id == project) update?.version else null) ?: versions(id, kind, listOf(profile.version), kind.loaders(profile)).firstOrNull()
                    ?: throw Problem(t("Potrzebny plik nie ma wersji dla: ${profile.about}.", "A file this needs has no version for ${profile.about}."))
                val part = File(work, "${ready.size}${kind.end}")
                if (Curse.byHand(v)) hands += Curse.hand(v, kind.folder)
                else ready.add(Triple(id, part, download(v, part, kind.end)))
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
            Hands.add(profile, hands)
            return hands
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
            val new = JSONObject(ask("/version_files/update", question(these).put("loaders", JSONArray(kind.loaders(profile))).put("game_versions", JSONArray(listOf(profile.version))).put("version_types", JSONArray(steps.take(i + 1)))))
            for (h in these) new.optJSONObject(h)?.let { if (it.getString("id") != now.getJSONObject(h).getString("id")) out.add(Update(files.getValue(h).key, it.getString("project_id"), it)) }
        }
        for ((h, project) in curse(profile, kind, files.filterKeys { !now.has(it) })) {
            val all = Curse.versions(project, kind, listOf(profile.version), kind.loaders(profile))
            newer(all, h)?.let { out.add(Update(files.getValue(h).key, project, it)) }
        }
        return out
    }

    /** The pack a file from the phone is, when it is one from Modrinth; without a connection it stays unknown. */
    fun known(pack: File): Modpacks.Origin? = try {
        val sum = sha1(pack)
        JSONObject(ask("/version_files", JSONObject().put("hashes", JSONArray(listOf(sum))).put("algorithm", "sha1"))).optJSONObject(sum)?.let { v -> Modpacks.Origin.of(v, named(listOf(v.getString("project_id"))).firstOrNull()?.title.orEmpty()) }
    } catch (e: IOException) {
        null
    }

    /** Which of these files came from CurseForge, by their sums, with their projects there. */
    private fun curse(profile: Profile, kind: Kind, files: Map<String, Mod>): Map<String, String> {
        val from = added(profile).let { j -> j.keys().asSequence().filter(Curse::has).associateBy { j.optString(it) } }
        return files.mapNotNull { (h, m) -> from[if (kind == Kind.MODS) m.id else m.key]?.let { h to it } }.toMap()
    }

    /** A version newer than the file with this sum and at least as finished; `all` go from the newest. A file so old that it is not among them gets the newest release. */
    fun newer(all: List<JSONObject>, sha1: String): JSONObject? {
        val steps = listOf("release", "beta", "alpha")
        val at = all.indexOfFirst { it.optString("sha1") == sha1 }
        val step = if (at < 0) 0 else steps.indexOf(all[at].getString("version_type"))
        return (if (at < 0) all else all.take(at)).firstOrNull { steps.indexOf(it.getString("version_type")) <= step && !Curse.byHand(it) }
    }

    /** What each mod has for another version of the game: like updates(), but what fits it already stays. */
    fun move(profile: Profile, to: String): Move {
        val there = profile.copy(version = to)
        if (!there.plain && Loaders.newest(there.loader, to) == null) throw Loaders.none(there.loader, to)
        val mods = list(profile).filter { it.file.isFile }
        if (mods.isEmpty() || there.plain) return Move(to, emptyList(), mods.size, emptyList(), emptyList())
        val files = mods.associateBy { sha1(it.file) }
        fun question(hashes: Collection<String>) = JSONObject().put("hashes", JSONArray(hashes)).put("algorithm", "sha1")
        val now = JSONObject(ask("/version_files", question(files.keys)))
        val (known, strange) = files.keys.partition(now::has)
        val (fine, others) = known.partition { h -> now.getJSONObject(h).getJSONArray("game_versions").let { a -> (0 until a.length()).any { a.getString(it) == to } } }
        val ready = mutableMapOf<String, JSONObject>()
        // a beta only for what has no finished version yet
        for (types in listOf(listOf("release"), listOf("release", "beta", "alpha"))) {
            val left = others - ready.keys
            if (left.isEmpty()) break
            val new = JSONObject(ask("/version_files/update", question(left).put("loaders", JSONArray(Kind.MODS.loaders(profile))).put("game_versions", JSONArray(listOf(to))).put("version_types", JSONArray(types))))
            for (h in left) new.optJSONObject(h)?.let { ready[h] = it }
        }
        // those from CurseForge, which Modrinth does not know
        val curse = curse(profile, Kind.MODS, files.filterKeys { it in strange })
        var same = 0
        val none = mutableListOf<String>()
        for ((h, project) in curse) {
            val all = Curse.versions(project, Kind.MODS, listOf(to), Kind.MODS.loaders(profile))
            val new = all.filterNot(Curse::byHand)
            if (all.any { it.optString("sha1") == h }) same++
            else (new.firstOrNull { it.getString("version_type") == "release" } ?: new.firstOrNull())?.let { ready[h] = it } ?: none.add(h)
        }
        return Move(
            to, ready.map { (h, v) -> Update(files.getValue(h).key, v.getString("project_id"), v) }, fine.size + same,
            (others - ready.keys + none).map(files::getValue), (strange - curse.keys).map(files::getValue),
        )
    }

    /** The mods that make the game faster, as on a PC. Fabric: Sodium, Lithium, FerriteCore, Entity Culling, ImmediatelyFast; and Mod Menu. */
    private val faster = listOf("AANobbMI", "gvQqBUqZ", "uXXizFIs", "NNAgCjsB", "5ZwdcRci", "mOgUt4GM").map(::listOf)

    /** The other two: Sodium (or Embeddium, Rubidium), FerriteCore, ModernFix, Entity Culling, ImmediatelyFast. The first of a few that has a version wins. */
    private fun faster(p: Profile) = if (!p.loader.installer) faster else
        listOf(if (p.loader == Loader.FORGE) listOf("sk9rgfiA", "4ZqxOvjD") else listOf("AANobbMI", "sk9rgfiA"), listOf("uXXizFIs"), listOf("nmDcB62a"), listOf("NNAgCjsB"), listOf("5ZwdcRci"))

    fun missingFaster(profile: Profile) = projects(profile).let { here -> faster(profile).filter { some -> some.none { it in here } } }

    /** One without a version for this game is left out. */
    fun installFaster(cache: File, profile: Profile, progress: (Int, Int) -> Unit = { _, _ -> }) = missingFaster(profile).let { all ->
        all.forEachIndexed { i, some ->
            progress(i, all.size)
            some.firstOrNull { versions(it, Kind.MODS, listOf(profile.version), Kind.MODS.loaders(profile)).isNotEmpty() }?.let { install(cache, profile, Kind.MODS, it) }
        }
    }

    fun sha1(f: File): String {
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
