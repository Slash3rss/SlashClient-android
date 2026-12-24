package pl.slashclient.launcher

import android.content.Context
import java.io.File
import java.io.IOException
import org.json.JSONException
import org.json.JSONObject

/** A game with its own worlds, mods and settings: one folder, described by the profile.json in it. */
data class Profile(
    val dir: File, val version: String, val name: String, val deleted: Boolean,
    /** As on a PC: empty for grass, "block:stone" and the like, or "custom" for a picture in the folder. */
    val icon: String = "",
    /** In MB; 0 when the profile takes what is in the settings. */
    val memory: Int = 0,
    /** Whose account plays here; empty for the one chosen in the launcher. */
    val account: String = "",
    /** PLAIN, NO_HUD or another loader (Loader.kind); empty for Fabric with our mod. */
    val kind: String = "",
    /** The mode for slower phones: "light", "lighter" or empty (Weak). */
    val weak: String = "",
    /** The game's settings and servers (Sync) and the folder of resource packs (SharedPacks) common with other profiles. */
    val shared: Boolean = false,
    val packs: Boolean = false,
    /** The loader's version; empty for the newest one. */
    val loaderVersion: String = "",
    /** The player's own options for Java, as they were typed (JavaArgs). */
    val java: String = "",
    /** On NeoForge, Forge and Quilt: without our mod; Fabric has NO_HUD for that. */
    val noHud: Boolean = false,
) {
    /** Whether the player wants our mod in this game; Install.withHud knows if there is one for it. */
    val hud get() = !plain && kind != NO_HUD && (loader == Loader.FABRIC || !noHud)

    /** The game itself, without Fabric and mods. */
    val plain get() = Mojang.plain(kind, version)
    val loader get() = Loader.of(kind)
    val oldJava get() = !plain && loader.oldJava(version)

    /** The name of its game's files: every loader builds its own on top of a version, and so does each version of it that a player chose. */
    val game get() = if (plain || loader == Loader.FABRIC && loaderVersion.isEmpty()) version else "$version+${loader.word}" + if (loaderVersion.isEmpty()) "" else "-$loaderVersion"

    /** For lists: the version, and the loader when it is not the usual one. */
    val about get() = "Minecraft $version" + if (plain || loader == Loader.FABRIC) "" else " ${loader.title}"

    /** What the launcher calls it in its own notes: the folder never changes, the name can. */
    fun key(files: File) = dir.relativeTo(files).invariantSeparatorsPath

    /** The player's own picture; one that came from a PC can be of another kind. */
    val picture get() = listOf("png", "webp", "gif").map { File(dir, ".slashclient/icon.$it") }.let { all -> all.firstOrNull { it.exists() } ?: all[0] }

    companion object {
        const val PLAIN = "plain"
        const val NO_HUD = "nohud"
    }
}

object Profiles {
    /** Every profile on the phone, removed ones too. There is no list that could break: the folders are the list. */
    fun all(files: File, versions: List<String>): List<Profile> {
        // from before there were profiles, each version had one folder
        val old = versions.map { v -> Install.versionDir(files, v) to v }
            .filter { (dir, _) -> File(dir, "profile.json").exists() || File(dir, "options.txt").exists() }
            .mapNotNull { (dir, v) -> read(dir, v) }
        return old + File(files, "profiles").listFiles().orEmpty().sortedBy { it.name.toIntOrNull() ?: 0 }.mapNotNull { read(it, null) }
    }

    private fun read(dir: File, version: String?): Profile? {
        val j = try {
            JSONObject(File(dir, "profile.json").readText())
        } catch (e: IOException) {
            null
        } catch (e: JSONException) {
            null
        }
        // the oldest folders are named after a version, but the profile in one can have moved to another
        val v = j?.optString("version")?.ifEmpty { null } ?: version ?: return null
        return Profile(
            dir, v, j?.optString("name")?.ifEmpty { null } ?: "Minecraft $v", j?.optBoolean("deleted") ?: false, j?.optString("icon") ?: "", j?.optInt("memory") ?: 0,
            j?.optString("account") ?: "", j?.optString("kind") ?: "", j?.optString("weak") ?: "", j?.optBoolean("shared") ?: false, j?.optBoolean("packs") ?: false,
            // it names a folder
            j?.optString("loaderVersion")?.takeIf(Regex("[\\w.+-]+")::matches) ?: "",
            j?.optString("java") ?: "", j?.optBoolean("noHud") ?: false,
        )
    }

    fun save(p: Profile): Profile {
        p.dir.mkdirs()
        val part = File(p.dir, "profile.json.part")
        part.writeText(JSONObject().put("name", p.name).put("version", p.version).put("deleted", p.deleted).put("icon", p.icon).put("memory", p.memory)
            .put("account", p.account).put("kind", p.kind).put("weak", p.weak).put("shared", p.shared).put("packs", p.packs)
            .put("loaderVersion", p.loaderVersion)
            .put("java", p.java).put("noHud", p.noHud)
            .toString())
        part.replace(File(p.dir, "profile.json"))
        return p
    }

    fun create(files: File, name: String, version: String) = save(Profile(next(files), version, name.trim().ifEmpty { "Minecraft $version" }, false))

    /** The folder of the next new profile. */
    fun next(files: File): File {
        val root = File(files, "profiles")
        return File(root, "${(root.listFiles().orEmpty().maxOfOrNull { it.name.toIntOrNull() ?: 0 } ?: 0) + 1}")
    }

    /** The same profile in another version; at the next start it gets the Fabric API and our mod for it, and the newest loader, as the chosen one can be only for the version before. */
    fun toVersion(p: Profile, version: String): Profile {
        File(p.dir, "installed").delete()
        return save(p.copy(version = version, loaderVersion = if (version == p.version) p.loaderVersion else "", name = if (p.name == "Minecraft ${p.version}") "Minecraft $version" else p.name))
    }

    /** The same profile with other mods. Those for another loader are switched off, or the game would stop at them; returns their names too. */
    fun toKind(p: Profile, kind: String): Pair<Profile, List<String>> {
        File(p.dir, "installed").delete()
        val now = save(p.copy(kind = kind, loaderVersion = if (Loader.of(kind) == p.loader) p.loaderVersion else ""))
        val off = if (now.plain) emptyList() else Mods.list(now).filter { it.on && !Mods.fits(it, now) }
        off.forEach { Mods.turn(it, false) }
        return now to off.map { it.name }
    }

    /** The same profile with our mod or without it; it comes or goes at the next start. */
    fun toHud(p: Profile, on: Boolean): Profile {
        File(p.dir, "installed").delete()
        return save(p.copy(noHud = !on))
    }

    /** The same profile with another version of its loader; empty for the newest. */
    fun toLoader(p: Profile, version: String): Profile {
        File(p.dir, "installed").delete()
        return save(p.copy(loaderVersion = version))
    }

    fun rename(p: Profile, name: String) = save(p.copy(name = name.trim().ifEmpty { "Minecraft ${p.version}" }))

    /** A new profile with files in it. They are gathered aside, so one that was cut short never shows up in the list. */
    @Synchronized
    fun build(files: File, like: Profile, fill: (File) -> Unit): Profile {
        val stage = File(files, "profile.part").apply { deleteRecursively(); mkdirs() }
        try {
            fill(stage)
            save(like.copy(dir = stage))
            val dir = next(files)
            dir.parentFile!!.mkdirs()
            if (!stage.renameTo(dir)) throw IOException("profile not moved")
            return like.copy(dir = dir)
        } finally {
            stage.deleteRecursively()
        }
    }

    /** `name`, or "name (2)" and so on when a profile is already called that. */
    fun freeName(name: String, taken: List<String>) = generateSequence(1) { it + 1 }.map { if (it == 1) name else "${name.take(34).trimEnd()} ($it)" }.first { n -> taken.none { it.equals(n, true) } }

    /** What a copy does without: notes of each game, pictures and old copies of worlds, which can be huge. */
    private val left = setOf("logs", "crash-reports", "screenshots", "backups", "debug", "profile.json", Snapshots.FOLDER, CloudLink.FILE)

    fun duplicate(files: File, versions: List<String>, p: Profile, worlds: Boolean): Profile {
        val copied = p.dir.listFiles().orEmpty().filter { it.name !in common(files, p) && it.name !in left && (worlds || it.name != "saves") }
        val need = copied.sumOf(Storage::size) + (100L shl 20)
        if (files.usableSpace < need) throw Storage.full(need, files)
        return build(files, p.copy(name = freeName(t("${p.name.take(32)} (kopia)", "${p.name.take(32)} (copy)"), all(files, versions).map { it.name }))) { to -> copied.forEach { it.copyRecursively(File(to, it.name)) } }
    }

    /** What lies in the oldest folders but belongs to every profile. */
    private fun common(files: File, p: Profile) =
        if (p.dir == Install.shared(files)) setOf("assets", "libraries", "client.jar") else if (p.dir.parentFile == File(files, "profiles")) emptySet() else setOf("client.jar")

    /** Only marks it: the worlds stay on the phone until the player erases them. */
    fun delete(p: Profile, deleted: Boolean = true) = save(p.copy(deleted = deleted))

    /** For good. The oldest folders also hold files that other profiles use, and those stay. */
    fun erase(files: File, p: Profile) {
        // first, so an erase that is cut short leaves a removed profile, not a half empty one in the list
        val last = listOf("options.txt", "profile.json")
        val shared = common(files, p)
        p.dir.listFiles().orEmpty().filter { it.name !in shared && it.name !in last }.forEach { it.deleteRecursively() }
        last.forEach { File(p.dir, it).delete() }
        // the empty folder stays: a new profile with the same number would inherit the play time of this one
    }

    fun visible(context: Context) = all(context.filesDir, Install.versions(context)).filter { !it.deleted }

    /** The profile to play. A new player gets one with the newest game. */
    fun current(context: Context): Profile {
        val list = visible(context)
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val path = prefs.getString("profile", null) ?: prefs.getString("version", null)?.let { Install.versionDir(context.filesDir, it).relativeTo(context.filesDir).path }
        return list.firstOrNull { it.key(context.filesDir) == path } ?: list.firstOrNull()
            ?: Install.own(context).first().let { create(context.filesDir, "", it) }
    }

    fun choose(context: Context, p: Profile) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("profile", p.key(context.filesDir)).apply()
}
