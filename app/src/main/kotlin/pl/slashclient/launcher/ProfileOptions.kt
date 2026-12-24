package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

private fun write(to: File, bytes: ByteArray) {
    to.parentFile!!.mkdirs()
    val part = File(to.path + ".part")
    part.writeBytes(bytes)
    part.replace(to)
}

/**
 * The game's settings, servers and saved hotbars shared by the profiles that want it, as the PC launcher does it (its sync.ts).
 * Android can end the game at any moment, so what was changed in one is taken over when the next game starts, not when it ends.
 */
object Sync {
    private val own = setOf("resourcePacks", "incompatibleResourcePacks")

    /** Before 1.13 the game wrote its keys in another way, so those profiles share among themselves. */
    fun dir(files: File, version: String) = File(files, if (Install.versionOrder.compare(version, "1.13") < 0) "shared/old" else "shared")

    /** Touched when a profile's files and the shared ones were last made the same. */
    private fun mark(p: Profile) = File(p.dir, ".slashclient/synced")
    private fun touch(p: Profile) = mark(p).run { parentFile!!.mkdirs(); writeText("") }

    /** Before the game of `p` starts: first what was changed in the others since, then all of it for `p`. */
    fun before(files: File, all: List<Profile>, p: Profile) {
        if (!p.shared) return
        val dir = dir(files, p.version)
        all.filter { it.shared && mark(it).exists() && dir(files, it.version) == dir }.sortedBy { File(it.dir, "options.txt").lastModified() }.forEach { push(dir, it) }
        pull(dir, p)
    }

    private fun push(dir: File, p: Profile) {
        val since = mark(p).lastModified()
        // what a benchmark borrowed is not the player's
        Options.giveBack(File(p.dir, "options.txt"))
        for (name in listOf("options.txt", "servers.dat", "hotbar.nbt")) {
            val from = File(p.dir, name)
            val to = File(dir, name)
            if (from.lastModified() > since) copy(name, from, to, p, both = to.lastModified() > since, backup = true)
        }
        touch(p)
    }

    private fun pull(dir: File, p: Profile) {
        for (name in listOf("options.txt", "servers.dat", "hotbar.nbt")) {
            val shared = File(dir, name)
            val mine = File(p.dir, name)
            // a profile that shares for the first time keeps its own servers next to the shared ones
            val first = !mark(p).exists()
            if (shared.exists()) copy(name, shared, mine, p, both = first, backup = first) else if (mine.exists()) copy(name, mine, shared, p, both = false, backup = false)
        }
        touch(p)
    }

    /** `both`: servers that only `to` has stay in it. A file that is empty or cut short never takes the place of a good one. */
    private fun copy(name: String, from: File, to: File, p: Profile, both: Boolean, backup: Boolean) {
        val new = from.readBytes()
        if (new.isEmpty()) return
        val old = if (to.exists()) to.readBytes() else null
        val result = when (name) {
            "options.txt" -> {
                val keep = own + Weak.values(p.weak).keys
                val top = Options.read(from) - keep
                // names of languages were written pl_PL once, which a newer game does not know; an older one gets its own way at its start
                val lang = top["lang"]?.lowercase()?.let { mapOf("lang" to it) }.orEmpty()
                (Options.read(to) + top + lang).map { "${it.key}:${it.value}" }.joinToString("\n", postfix = "\n").toByteArray()
            }
            "servers.dat" -> {
                val list = ServerFile.entries(new) ?: return
                val before = old?.let(ServerFile::entries)
                if (list.isEmpty() && !before.isNullOrEmpty()) return
                if (both && before != null) ServerFile.join(new, before) else new
            }
            else -> new
        }
        if (old != null && result.contentEquals(old)) return
        if (old != null && backup) write(File(to.path + ".bak"), old)
        write(to, result)
    }
}

/** One folder of resource packs for the profiles that want it; which of them are on, each profile keeps for itself. */
object SharedPacks {
    /** Laid out like a profile, so what works on a profile's packs works on it too. */
    fun root(files: File) = File(files, "shared/packs")

    /** Where the packs of this profile are. */
    fun of(files: File, p: Profile) = if (p.packs) p.copy(dir = root(files)) else p

    /** The profile's packs go to the common folder too. Its own stay, so switching it off brings them back; one already there is never replaced. */
    fun join(files: File, p: Profile) {
        val to = File(root(files), Kind.PACKS.folder).apply { mkdirs() }
        val there = to.list().orEmpty().map { it.removeSuffix(Mods.OFF).lowercase() }
        val new = File(p.dir, Kind.PACKS.folder).listFiles().orEmpty().filter { !it.name.endsWith(".part") && it.name.removeSuffix(Mods.OFF).lowercase() !in there }
        val need = new.sumOf(Storage::size) + (100L shl 20)
        if (new.isNotEmpty() && files.usableSpace < need) throw Storage.full(need, files)
        for (f in new) {
            // under its own name only when whole
            val part = File(to, f.name + ".part").apply { deleteRecursively() }
            f.copyRecursively(part)
            if (!part.renameTo(File(to, f.name))) throw IOException("pack not moved")
        }
    }
}

/** The mode for slower phones: the PC launcher's presets that make sense here (its perfPresets.ts). */
object Weak {
    const val STATE = ".slashclient/perf-preset.json"

    fun values(mode: String): Map<String, String> = when (mode) {
        "light" -> mapOf("renderDistance" to "8", "simulationDistance" to "6", "graphicsMode" to "0", "renderClouds" to "\"fast\"", "particles" to "1", "entityShadows" to "false", "biomeBlendRadius" to "1", "mipmapLevels" to "2")
        "lighter" -> mapOf(
            "renderDistance" to "6", "simulationDistance" to "5", "graphicsMode" to "0", "renderClouds" to "\"false\"", "particles" to "2", "entityShadows" to "false", "ao" to "false",
            "biomeBlendRadius" to "0", "mipmapLevels" to "0", "entityDistanceScaling" to "0.75", "maxFps" to "60",
        )
        else -> emptyMap()
        // the game's own set of graphics settings would write over ours at every start
    }.let { if (it.isEmpty()) it else it + ("graphicsPreset" to "\"custom\"") }

    /** In MB; the lightest mode leaves more memory to Android. */
    fun memory(mode: String, asked: Int) = if (mode == "lighter") minOf(asked, 2048) else asked

    /** What fits a phone with this much memory. */
    fun fitting(memory: Long) = if (memory <= 9L shl 29) "lighter" else if (memory <= 13L shl 29) "light" else ""

    /**
     * Before a start: writes the mode's settings when it was just picked, and keeps what they were, so switching it off brings
     * the player's own back. What the player changes in the game after that stays.
     */
    fun apply(dir: File, mode: String) {
        val state = File(dir, STATE)
        val was = try { JSONObject(state.readText()) } catch (e: IOException) { JSONObject() } catch (e: JSONException) { JSONObject() }
        if (was.optString("preset") == mode) return
        val options = File(dir, "options.txt")
        val before = was.optJSONObject("before") ?: JSONObject()
        val names = before.keys().asSequence().toSet()
        val (kept, added) = names.partition { !before.isNull(it) }
        val mine = Options.read(options) - added.toSet() + kept.associateWith(before::getString)
        val values = values(mode)
        // first the note: cut short after the settings, it would take them for the player's own
        write(state, JSONObject().put("preset", mode).put("before", JSONObject().apply { for (k in values.keys) put(k, mine[k] ?: JSONObject.NULL) }).toString().toByteArray())
        Options.change(options, kept.associateWith(before::getString) + values, names)
    }
}

/** A profile's mods and their settings as they were at `at`. */
class Snapshot(val dir: File, val at: Long, val label: String, val version: String, val size: Long, val kind: String = "")

/** Copies of a profile's mods and settings of mods, made by hand and before a change of the version; worlds have copies of their own. */
object Snapshots {
    const val FOLDER = "snapshots"
    private const val MOST = 5
    private val parts = listOf("mods", "config", "defaultconfigs", "kubejs", "scripts", "modrinth.json", Modpacks.FILE, Hands.FILE)

    fun list(p: Profile): List<Snapshot> = File(p.dir, FOLDER).listFiles().orEmpty().mapNotNull { d ->
        try {
            JSONObject(File(d, "snapshot.json").readText()).let { Snapshot(d, it.getLong("at"), it.optString("label"), it.getString("version"), it.optLong("size"), if (it.has("kind")) it.getString("kind") else p.kind) }
        } catch (e: IOException) {
            null
        } catch (e: JSONException) {
            null
        }
    }.sortedByDescending { it.at }

    fun make(p: Profile, label: String, now: Long = System.currentTimeMillis()): Snapshot {
        val root = File(p.dir, FOLDER).apply { mkdirs() }
        val from = parts.map { File(p.dir, it) }.filter { it.exists() }
        val size = from.sumOf(Storage::size)
        if (p.dir.usableSpace < size + (100L shl 20)) throw Storage.full(size + (100L shl 20), p.dir)
        val part = File(root, "new.part").apply { deleteRecursively(); mkdirs() }
        try {
            for (f in from) f.copyRecursively(File(part, "files/${f.name}"))
            File(part, "snapshot.json").writeText(JSONObject().put("at", now).put("label", label).put("version", p.version).put("kind", p.kind).put("size", size).toString())
            val to = File(root, "$now")
            if (!part.renameTo(to)) throw IOException("snapshot not moved")
            list(p).drop(MOST).forEach { it.dir.deleteRecursively() }
            return Snapshot(to, now, label, p.version, size, p.kind)
        } finally {
            part.deleteRecursively()
        }
    }

    /** The mods as they were, with the version they were for. How it is now goes to a snapshot of its own first, unless `keep` is off. */
    fun restore(p: Profile, s: Snapshot, keep: Boolean = true): Profile {
        val stage = File(p.dir, ".slashclient/restore").apply { deleteRecursively() }
        val new = File(stage, "new").apply { mkdirs() }
        val old = File(stage, "old").apply { mkdirs() }
        if (p.dir.usableSpace < s.size + (100L shl 20)) throw Storage.full(s.size + (100L shl 20), p.dir)
        File(s.dir, "files").let { if (it.exists()) it.copyRecursively(new, true) }
        // only now: with five of them the new one pushes out the oldest, which can be this one
        if (keep) make(p, t("Przed przywróceniem", "Before restoring"))
        val moved = mutableListOf<String>()
        fun move(from: File, to: File) { if (from.exists() && !from.renameTo(to)) throw IOException("not moved: ${from.name}") }
        try {
            for (name in parts) {
                move(File(p.dir, name), File(old, name))
                moved += name
                move(File(new, name), File(p.dir, name))
            }
        } catch (e: IOException) {
            for (name in moved) {
                File(p.dir, name).deleteRecursively()
                File(old, name).renameTo(File(p.dir, name))
            }
            throw e
        }
        stage.deleteRecursively()
        return Profiles.toVersion(p.copy(kind = s.kind, loaderVersion = if (Loader.of(s.kind) == p.loader) p.loaderVersion else ""), s.version)
    }
}

/** What happens to a profile's mods in another version of the game. */
class Move(val to: String, val ready: List<Update>, val fine: Int, /** Without a version for it yet. */ val missing: List<Mod>, /** Modrinth does not know them. */ val unknown: List<Mod>)

object Moves {
    /** Moves the profile; when something fails on the way, it is as it was. Returns it with the names of the mods that had to be switched off. */
    fun run(cache: File, p: Profile, move: Move, worlds: Boolean): Pair<Profile, List<String>> {
        val saves = if (worlds) File(p.dir, "saves").listFiles { f -> File(f, "level.dat").exists() }.orEmpty().toList() else emptyList()
        val need = saves.sumOf(Storage::size) + (100L shl 20)
        if (saves.isNotEmpty() && p.dir.usableSpace < need) throw Storage.full(need, p.dir)
        val before = Snapshots.make(p, t("Przed zmianą wersji na ${move.to}", "Before the change to ${move.to}"))
        saves.forEach { Worlds.backup(p, it) }
        val there = p.copy(version = move.to)
        val names = Mods.list(p).associateBy { it.key }
        val off = (move.missing + move.unknown).toMutableList()
        try {
            for (u in move.ready) try {
                Mods.install(cache, there, Kind.MODS, u.project, u)
            } catch (e: Problem) {
                // something it needs has no version yet, so neither has it
                names[u.file]?.let(off::add)
            }
            val here = Mods.list(p).associateBy { it.key }
            val done = mutableListOf<String>()
            var next = off.mapNotNull { here[it.key] }.filter { it.on }
            // a library that goes off takes along the mods that need it, or the game would not start at all
            while (next.isNotEmpty()) {
                next.forEach { Mods.turn(it, false) }
                done += next.map { it.name }
                next = Mods.stranded(Mods.list(p).filter { it.on }, next.map { it.id }.toSet())
            }
            return Profiles.toVersion(p, move.to) to done
        } catch (e: Exception) {
            Snapshots.restore(p, before, keep = false)
            throw e
        }
    }
}
