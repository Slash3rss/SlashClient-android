package pl.slashclient.launcher

import android.content.Context
import java.io.File
import java.nio.file.Files

/** What takes space on the phone, and what of it can go because the launcher would simply download it again. */
object Storage {
    class Use(val game: Long, val worlds: Long, val mods: Long, val copies: Long, val other: Long, val unused: List<File>) {
        val free = unused.sumOf { it.length() }
    }

    fun size(f: File) = f.walkTopDown().filter { it.isFile && !Files.isSymbolicLink(it.toPath()) }.sumOf { it.length() }

    fun full(need: Long, files: File) =
        Problem(t("Za mało miejsca: potrzeba ${need shr 20} MB, a wolne jest ${files.usableSpace shr 20} MB.", "Not enough space: ${need shr 20} MB needed, ${files.usableSpace shr 20} MB free."))

    fun use(context: Context): Use {
        val files = context.filesDir
        val versions = Install.versions(context)
        // removed profiles too: their worlds are still here
        val profiles = Profiles.all(files, versions)
        fun all(folder: String) = profiles.sumOf { size(File(it.dir, folder)) }
        val game = listOf("assets", "libraries").sumOf { size(File(Install.shared(files), it)) } + clients(files).values.sumOf { it.length() } + size(Install.javaDir(context))
        val worlds = all("saves")
        val mods = all("mods")
        val copies = all("backups") + all(Snapshots.FOLDER)
        val used = profiles.filter { !it.deleted && it.version in versions }.groupBy { it.version }.mapValues { (_, same) -> same.map { it.game }.distinct().flatMap { Install.files(context, it) } }
        return Use(game, worlds, mods, copies, (size(files) - game - worlds - mods - copies).coerceAtLeast(0), unused(files, used))
    }

    /** Version -> the game itself. */
    private fun clients(files: File) = (File(files, "versions").list().orEmpty().toSet() + "26.3").associateWith { File(Install.versionDir(files, it), "client.jar") }.filterValues { it.exists() }

    /**
     * Files of the game that no profile's version needs. Looks only where nothing but downloaded files can be, so a world,
     * a mod or a setting is never among them.
     */
    fun unused(files: File, used: Map<String, List<GameFile>>): List<File> {
        val keep = used.values.flatten().map { it.path }.toSet()
        val shared = Install.shared(files)
        return clients(files).filterKeys { it !in used }.values + listOf("assets/indexes", "assets/objects", "libraries").flatMap { dir ->
            File(shared, dir).walkTopDown().filter { it.isFile && it.relativeTo(shared).invariantSeparatorsPath !in keep }
        }
    }
}
