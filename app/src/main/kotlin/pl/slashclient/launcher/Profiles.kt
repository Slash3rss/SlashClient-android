package pl.slashclient.launcher

import android.content.Context
import java.io.File
import org.json.JSONException
import org.json.JSONObject

/** A game with its own worlds, mods and settings: one folder, described by the profile.json in it. */
class Profile(val dir: File, val version: String, val name: String, val deleted: Boolean) {
    override fun equals(other: Any?) = other is Profile && dir == other.dir && version == other.version && name == other.name && deleted == other.deleted
    override fun hashCode() = dir.hashCode()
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
        } catch (e: java.io.IOException) {
            null
        } catch (e: JSONException) {
            null
        }
        val v = version ?: j?.optString("version")?.ifEmpty { null } ?: return null
        return Profile(dir, v, j?.optString("name")?.ifEmpty { null } ?: "Minecraft $v", j?.optBoolean("deleted") ?: false)
    }

    fun save(p: Profile): Profile {
        p.dir.mkdirs()
        val part = File(p.dir, "profile.json.part")
        part.writeText(JSONObject().put("name", p.name).put("version", p.version).put("deleted", p.deleted).toString())
        part.replace(File(p.dir, "profile.json"))
        return p
    }

    fun create(files: File, name: String, version: String) = save(Profile(next(files), version, name.trim().ifEmpty { "Minecraft $version" }, false))

    /** The folder of the next new profile. */
    fun next(files: File): File {
        val root = File(files, "profiles")
        return File(root, "${(root.listFiles().orEmpty().maxOfOrNull { it.name.toIntOrNull() ?: 0 } ?: 0) + 1}")
    }

    fun rename(p: Profile, name: String) = save(Profile(p.dir, p.version, name.trim().ifEmpty { "Minecraft ${p.version}" }, p.deleted))

    /** Only marks it: the worlds stay on the phone until the player erases them. */
    fun delete(p: Profile, deleted: Boolean = true) = save(Profile(p.dir, p.version, p.name, deleted))

    /** For good. The oldest folders also hold files that other profiles use, and those stay. */
    fun erase(files: File, p: Profile) {
        // first, so an erase that is cut short leaves a removed profile, not a half empty one in the list
        val last = listOf("options.txt", "profile.json")
        val shared = if (p.dir == Install.shared(files)) setOf("assets", "libraries", "client.jar") else if (p.dir.parentFile == File(files, "profiles")) emptySet() else setOf("client.jar")
        p.dir.listFiles().orEmpty().filter { it.name !in shared && it.name !in last }.forEach { it.deleteRecursively() }
        last.forEach { File(p.dir, it).delete() }
        if (shared.isEmpty()) p.dir.delete()
    }

    fun visible(context: Context) = all(context.filesDir, Install.versions(context)).filter { !it.deleted }

    /** The profile to play. A new player gets one with the newest game. */
    fun current(context: Context): Profile {
        val list = visible(context)
        val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val path = prefs.getString("profile", null) ?: prefs.getString("version", null)?.let { Install.versionDir(context.filesDir, it).relativeTo(context.filesDir).path }
        return list.firstOrNull { it.dir.relativeTo(context.filesDir).path == path } ?: list.firstOrNull()
            ?: Install.versions(context).first().let { create(context.filesDir, "", it) }
    }

    fun choose(context: Context, p: Profile) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("profile", p.dir.relativeTo(context.filesDir).path).apply()
}
