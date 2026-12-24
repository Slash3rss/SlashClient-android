package pl.slashclient.launcher

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/** The player's choices in this app. The game's own process reads them when it starts. */
class Settings(private val context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun totalMemory() = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }.totalMem

    /** Colours of the time of year, like in the launcher on a PC. */
    var seasonal: Boolean
        get() = prefs.getBoolean("seasonal", true)
        set(v) = prefs.edit().putBoolean("seasonal", v).apply()
    /** The line with temperatures over the game. */
    var heat: Boolean
        get() = prefs.getBoolean("heat", false)
        set(v) = prefs.edit().putBoolean("heat", v).apply()
    /** Fewer animations in the launcher. */
    var calm: Boolean
        get() = prefs.getBoolean("calm", false)
        set(v) = prefs.edit().putBoolean("calm", v).apply()
    /** A summary of the game right after it. */
    var summary: Boolean
        get() = prefs.getBoolean("summary", true)
        set(v) = prefs.edit().putBoolean("summary", v).apply()
    /** The guide for a new player was shown or is not needed. */
    var wizardDone: Boolean
        get() = prefs.getBoolean("wizardDone", false)
        set(v) = prefs.edit().putBoolean("wizardDone", v).apply()
    /** "pl", "en", or empty for the language of the phone. */
    var language: String
        get() = prefs.getString("language", "")!!
        set(v) = prefs.edit().putString("language", v).apply()
    /** Whether a newer launcher downloads on its own. */
    var updates: Boolean
        get() = prefs.getBoolean("updates", true)
        set(v) = prefs.edit().putBoolean("updates", v).apply()
    /** How big everything in the launcher is, in percent of what Android would draw. */
    var scale: Int
        get() = prefs.getInt("scale", 80).coerceAtMost(100) // 115 was once the largest
        set(v) = prefs.edit().putInt("scale", v).apply()
    // a phone sold with 6 GB reports a little less
    var memory: Int
        get() = prefs.getInt("memory", if (totalMemory() <= 6L shl 30) 1536 else 2048)
        set(v) = prefs.edit().putInt("memory", v).apply()
    var resolution: Int
        get() = prefs.getInt("resolution", 100)
        set(v) = prefs.edit().putInt("resolution", v).apply()
    var look: Int
        get() = prefs.getInt("look", 100)
        set(v) = prefs.edit().putInt("look", v).apply()
    /** The launcher's own look (Themes); `season` is a holiday's look put on by hand, or empty. */
    var theme: String
        get() = prefs.getString("theme", null) ?: Themes.USUAL
        set(v) = prefs.edit().putString("theme", v).apply()
    var themeAccent: String
        get() = prefs.getString("themeAccent", null) ?: Themes.ACCENT
        set(v) = prefs.edit().putString("themeAccent", v).apply()
    var season: String
        get() = prefs.getString("season", null).orEmpty()
        set(v) = prefs.edit().putString("season", v).apply()
    /** In MB a second; 0 for no limit. */
    var downloads: Float
        get() = prefs.getFloat("downloads", 0f)
        set(v) = prefs.edit().putFloat("downloads", v).apply()
    /** In the game's menus fingers move an arrow, as on a laptop's touchpad. */
    var touchpad: Boolean
        get() = prefs.getBoolean("touchpad", false)
        set(v) = prefs.edit().putBoolean("touchpad", v).apply()
    var vibration: Boolean
        get() = prefs.getBoolean("vibration", true)
        set(v) = prefs.edit().putBoolean("vibration", v).apply()
    var shape: ButtonShape
        get() = ButtonShape.entries.find { it.name == prefs.getString("buttonShape", null) } ?: ButtonShape.ROUND
        set(v) = prefs.edit().putString("buttonShape", v.name).apply()
    var style: ButtonStyle
        get() = ButtonStyle.entries.find { it.name == prefs.getString("buttonStyle", null) } ?: ButtonStyle.DARK
        set(v) = prefs.edit().putString("buttonStyle", v.name).apply()
    var colour: ButtonColour
        get() = ButtonColour.entries.find { it.name == prefs.getString("buttonColour", null) } ?: ButtonColour.BLUE
        set(v) = prefs.edit().putString("buttonColour", v.name).apply()
    var opacity: Int
        get() = prefs.getInt("opacity", 60)
        set(v) = prefs.edit().putInt("opacity", v).apply()
    var buttons: String?
        get() = prefs.getString("buttons", null)
        set(v) = prefs.edit().putString("buttons", v).apply()
    /** Notifications about messages and invitations from friends. */
    var friendNotes: Boolean
        get() = prefs.getBoolean("friendNotes", true)
        set(v) = prefs.edit().putBoolean("friendNotes", v).apply()
    var chatNotes: Boolean
        get() = prefs.getBoolean("chatNotes", true)
        set(v) = prefs.edit().putBoolean("chatNotes", v).apply()
    /** When a benchmark ended whose result the player has not seen yet; 0 for none. */
    var benchmark: Long
        get() = File(context.filesDir, "benchmark-new").let { if (it.exists()) it.lastModified() else 0 }
        set(v) { File(context.filesDir, "benchmark-new").run { if (v == 0L) delete() else writeText("") } }
    var seenExit: Long
        get() = prefs.getLong("seenExit", 0)
        set(v) = prefs.edit().putLong("seenExit", v).apply()

    /** The game's own limit, so a change made in the game stays. */
    var fps: Int
        get() = Options.read(optionsFile())["maxFps"]?.toIntOrNull() ?: 60
        set(v) = Options.change(optionsFile(), mapOf("maxFps" to "$v"))

    fun optionsFile() = File(Install.gameDir(context), "options.txt")
}

/** The game's options.txt: `name:value` lines, of which only the named ones are touched. */
object Options {
    fun read(file: File): Map<String, String> = if (!file.exists()) emptyMap() else
        file.readLines().filter { ':' in it }.associate { it.substringBefore(':') to it.substringAfter(':') }

    fun change(file: File, values: Map<String, String>, without: Set<String> = emptySet()) {
        val lines = (if (file.exists()) file.readLines() else emptyList()).filter { it.substringBefore(':').let { k -> k !in values && k !in without } }
        file.parentFile!!.mkdirs()
        val part = File(file.path + ".part")
        part.writeText((lines + values.map { "${it.key}:${it.value}" }).joinToString("\n", postfix = "\n"))
        part.replace(file)
    }

    /** Other values for one start of the game; the player's own wait beside the file. */
    fun lend(file: File, values: Map<String, String>) {
        val own = read(file)
        val kept = org.json.JSONObject()
        for (k in values.keys) kept.put(k, own[k] ?: org.json.JSONObject.NULL)
        val part = File(file.path + ".part")
        part.writeText(kept.toString())
        part.replace(File(file.path + LENT))
        change(file, values)
    }

    /** The player's own values are back, also after a game that Android closed. */
    fun giveBack(file: File) {
        val lent = File(file.path + LENT)
        if (!lent.exists()) return
        val kept = org.json.JSONObject(lent.readText())
        val names = kept.keys().asSequence().toSet()
        change(file, names.filter { !kept.isNull(it) }.associateWith { kept.getString(it) }, names)
        lent.delete()
    }
    private const val LENT = ".lent"

    fun beforeStart(file: File, polish: Boolean, version: String) {
        giveBack(file)
        val first = mapOf(
            "maxFps" to "60", "renderDistance" to "8", "onboardAccessibility" to "false", "tutorialStep" to "none",
            "lang" to if (polish) "pl_pl" else "en_us",
        ) - read(file).keys
        // before 1.11 languages were called pl_PL, and another name stops the oldest games
        val lang = (first["lang"] ?: read(file)["lang"])?.takeIf { '_' in it && Install.versionOrder.compare(version, "1.11") < 0 }?.let { it.substringBefore('_') + "_" + it.substringAfter('_').uppercase() }
        // after an unclean end the game would switch itself to OpenGL, which it cannot use here; versions without these settings skip them
        change(file, first + (if (lang == null) emptyMap() else mapOf("lang" to lang)) + mapOf("preferredGraphicsBackend" to "\"vulkan\"", "startedCleanly" to "true"))
    }
}

object Game {
    /** Vulkan parts Minecraft needs and this phone lacks, separated by spaces; empty when it has all. */
    fun lacks(): String {
        System.loadLibrary("slashgame")
        return missingVulkan()
    }

    @JvmStatic
    private external fun missingVulkan(): String

    /** In the game's process, with libslashvulkan.so loaded: starts counting frames, or ends it and gives how many microseconds each took. */
    @JvmStatic
    external fun frames(on: Boolean): IntArray

    /** In the game's process: its focused text field as top * 65536 + height, or -1 without one. */
    @JvmStatic
    external fun textField(): Int

    /**
     * Before the mod's first start, a HUD for a phone: no keyboard and clicks modules, which make no sense here, and nothing
     * on the right, where our buttons are. What is left stands in the top left corner; the rest waits in the mod's menu.
     */
    fun firstHud(dir: File) {
        val file = File(dir, "config/slashclient-hud.json")
        if (file.length() > 0) return // empty: the phone went off before it was on the disk
        file.parentFile!!.mkdirs()
        fun at(on: Boolean, ax: Double, ay: Double, dx: Int, dy: Int) = JSONObject().put("enabled", on).put("ax", ax).put("ay", ay).put("dx", dx).put("dy", dy).put("scale", 1.0)
        // the ping shows only on servers, so it is last: without it there is no gap
        file.writeText(JSONObject().put("modules", JSONObject()
            .put("fps", at(true, .0, .0, 2, 2)).put("coords", at(true, .0, .0, 2, 17)).put("ping", at(true, .0, .0, 2, 44)).put("effects", at(true, .25, .0, 0, 2))
            .put("armor", at(false, 1.0, .5, -2, 20)).put("items", at(false, 1.0, 1.0, -2, -2))
            .put("keystrokes", at(false, .0, .5, 2, 20)).put("cps", at(false, .0, .0, 2, 74))).toString())
    }

    /**
     * Fabric keeps its own copies of the game and the mods, and never looks whether they are whole. After a phone that went off
     * during the first start the game would not start again, so with a broken copy all go and Fabric makes them anew.
     */
    fun mendFabric(dir: File) {
        val copies = File(dir, ".fabric")
        fun whole(jar: File) = try { ZipFile(jar).use { true } } catch (e: IOException) { false }
        if (copies.walk().any { it.isFile && it.extension == "jar" && !whole(it) }) copies.deleteRecursively()
    }

    fun running(context: Context) = context.getSystemService(ActivityManager::class.java).runningAppProcesses.orEmpty().any { it.processName.endsWith(":game") }

    fun log(context: Context) = File(context.filesDir, "game-log.txt")

    /**
     * What native/game.cpp takes: log file, Java home, working folder, main class, Java's options, "--", the game's arguments.
     * `quick`: straight to a server or a world. `bridge`: how the mod finds the launcher (GameLink).
     */
    fun arguments(context: Context, account: Account, width: Int, height: Int, dns: File, quick: List<String> = emptyList(), bridge: List<String> = emptyList()): Array<String> {
        val profile = Profiles.current(context)
        val version = profile.version
        val dir = profile.dir
        val shared = Install.shared(context)
        val libs = context.applicationInfo.nativeLibraryDir
        val launch = Install.launch(context, profile.game)
        if (!profile.plain) Loaders.calm(profile)
        val jars = launch.getJSONArray("classpath")
        // what an older version needs besides, from the table in tools/assets.mjs
        val old = profile.oldJava
        // Java 8 has no modules and stops at options about them
        fun own(what: String) = launch.getJSONArray(what).let { a -> (0 until a.length()).map(a::getString) }.filter { !old || what == "game" || !it.startsWith("--") }.toTypedArray()
        val memory = Weak.memory(profile.weak, profile.memory.takeIf { it > 0 } ?: Settings(context).memory)
        val lwjgl2 = launch.optBoolean("lwjgl2")
        val named = (if (lwjgl2) listOf(File(context.filesDir, "lwjgl2.jar")) else emptyList()) + (0 until jars.length()).map { Install.place(context.filesDir, profile, jars.getString(it)) }
        // Forge before 1.13 looks for mods in all the game's jars and stops at the newer classes in our LWJGL, so that one comes as a part of Java
        val apart = if (old && lwjgl2) named.filter { it.name == "lwjgl2.jar" || "/org/lwjgl/" in it.path } else emptyList()
        val beside = File(context.filesDir, "lwjgl2-ext")
        if (apart.isNotEmpty()) {
            beside.deleteRecursively()
            beside.mkdirs()
            apart.forEach { Files.createSymbolicLink(File(beside, it.name).toPath(), it.toPath()) }
        }
        val classpath = (listOf(File(context.filesDir, if (old) "boot8.jar" else "boot.jar")) + (named - apart.toSet())).joinToString(":")
        return arrayOf(
            log(context).path, Install.javaDir(context, old).path, dir.path, "pl/slashclient/boot/Main",
            "-Djava.class.path=$classpath",
            *(if (apart.isEmpty()) emptyArray() else arrayOf("-Djava.ext.dirs=$beside:${Install.javaDir(context, true)}/lib/ext")),
            "-Dslash.main=" + launch.getString("mainClass").let { if (profile.plain && "fabricmc" in it) "net.minecraft.client.main.Main" else it },
            *(if (profile.kind == Profile.NO_HUD) arrayOf("-Dfabric.debug.disableModIds=slashclient-hud") else emptyArray()),
            // our mod: there is no mouse wheel here
            "-Dslashclient.touch=true",
            "-Dslash.dns=$dns",
            "-Xmx${memory}M",
            // here, so the player's own -Xmx wins over the one above and what the launcher needs wins over theirs, as on a PC
            *JavaArgs.of(profile.java, memory, old).toTypedArray(),
            "-XX:StackShadowPages=32",
            *(if (old) emptyArray() else arrayOf("--enable-native-access=ALL-UNNAMED", "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED")),
            "-Djava.io.tmpdir=${context.cacheDir}",
            "-Djava.awt.headless=true",
            "-Djava.library.path=$libs",
            "-Dorg.lwjgl.librarypath=$libs",
            "-Dorg.lwjgl.vulkan.libname=libslashvulkan.so",
            // the game checks that some OpenGL can be loaded, even when it draws with Vulkan
            "-Dorg.lwjgl.egl.libname=libEGL.so",
            // the phone's own allocator, instead of one more library to build
            "-Dorg.lwjgl.system.allocator=system",
            "-Djna.boot.library.path=$libs",
            "-Djna.nosys=true",
            "-DFabricMcEmu=net.minecraft.client.main.Main",
            "-Dminecraft.launcher.brand=SlashClient",
            *own("jvm"),
            *(if (launch.optBoolean("applet") && !old) arrayOf("--patch-module=java.desktop=${context.filesDir}/applet.jar") else emptyArray()),
            *launch.optString("log").let { if (it.isEmpty()) emptyArray() else arrayOf("-Dlog4j.configurationFile=$shared/$it", "-Dlog4j2.formatMsgNoLookups=true") },
            *bridge.toTypedArray(),
            *OfflineSkins.java(context.filesDir, account).toTypedArray(),
            "--",
            // without the real size the game assumes 854x480 and puts every touch in the wrong place
            "--width", "$width", "--height", "$height",
            "--username", account.name, "--uuid", account.uuid.replace("-", ""), "--accessToken", account.token,
            "--xuid", account.xuid, "--clientId", Accounts.CLIENT_ID,
            "--version", launch.getString("version"), "--gameDir", dir.path, "--assetsDir", if (launch.optBoolean("named")) Install.named(context.filesDir).path else "$shared/assets",
            *(if (profile.packs) arrayOf("--resourcePackDir", File(SharedPacks.root(context.filesDir), Kind.PACKS.folder).apply { mkdirs() }.path) else emptyArray()),
            "--assetIndex", launch.getString("assetIndex"), "--versionType", "release", *own("game"),
            *(if (launch.optBoolean("session")) arrayOf("--session", "token:${account.token}:${account.uuid.replace("-", "")}") else emptyArray()), *straight(version, quick).toTypedArray(),
        )
    }

    /** Before 1.20 the game could go straight only to a server, and asked for it in another way; to a world the player goes from its menu. */
    fun straight(version: String, quick: List<String>): List<String> {
        if (quick.isEmpty() || Install.versionOrder.compare(version, "1.20") >= 0) return quick
        if (quick[0] != "--quickPlayMultiplayer") return emptyList()
        val port = quick[1].substringAfterLast(':', "").takeIf { it.toIntOrNull() != null && (quick[1].count { c -> c == ':' } == 1 || "]:" in quick[1]) }
        return listOf("--server", if (port == null) quick[1] else quick[1].removeSuffix(":$port")) + if (port == null) emptyList() else listOf("--port", port)
    }

    /** The Fabric that comes with a version of the game. */
    fun loader(context: Context, version: String) =
        (if (Install.listed(context, version).isEmpty()) Install.own(context).first() else version).let { v -> Install.listed(context, v).firstNotNullOf { Regex("/fabric-loader/([^/]+)/").find(it.path)?.groupValues?.get(1) } }

    enum class End { CRASH, SYSTEM }

    /** How the last game ended, when the player should hear about it; each end is told once. */
    fun lastEnd(context: Context): End? {
        if (Build.VERSION.SDK_INT < 30) return null
        val settings = Settings(context)
        val last = context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10)
            .firstOrNull { it.processName.endsWith(":game") } ?: return null
        if (last.timestamp <= settings.seenExit) return null
        settings.seenExit = last.timestamp
        return when (last.reason) {
            ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> End.CRASH
            ApplicationExitInfo.REASON_EXIT_SELF -> if (last.status != 0) End.CRASH else null
            ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> End.SYSTEM
            else -> null
        }
    }

    /** The last game's log, fit to be shown and shared. */
    fun readLog(context: Context) = log(context).let { if (it.exists()) clean(it.readText()) else "" }

    /** Session tokens must not leave the phone with a shared log. */
    fun clean(log: String) = log.replace(Regex("eyJ[\\w-]+\\.[\\w.-]+"), "[token]").replace(Regex("(?i)(accessToken[\"'=:, ]+)[^\\s,\"']+"), "$1[token]")
}

/** A world as it was at `at`, in a zip. */
class Backup(val file: File, val world: String, val at: Long)

/** The player's worlds as zip files, to keep or to move to a PC and back. */
object Worlds {
    fun dir(context: Context) = File(Install.gameDir(context), "saves")

    fun list(context: Context): List<File> =
        dir(context).listFiles { f -> File(f, "level.dat").exists() }.orEmpty().sortedByDescending { File(it, "level.dat").lastModified() }

    fun export(world: File, to: OutputStream) = ZipOutputStream(to.buffered()).use { zip ->
        world.walkTopDown().filter { it.isFile && it.name != "session.lock" }.forEach { f ->
            zip.putNextEntry(ZipEntry(world.name + "/" + f.relativeTo(world).invariantSeparatorsPath))
            f.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    /** Copies of worlds in the profile; the game's own "make a backup" puts them in the same folder, named the same way. */
    fun backups(profile: Profile): List<Backup> = File(profile.dir, "backups").listFiles { f -> f.name.endsWith(".zip") }.orEmpty()
        .map { f -> Backup(f, f.name.removeSuffix(".zip").replace(Regex("^\\d{4}(-\\d\\d){2}_\\d\\d(-\\d\\d){2}_"), ""), f.lastModified()) }.sortedByDescending { it.at }

    fun backup(profile: Profile, world: File) {
        val dir = File(profile.dir, "backups").apply { mkdirs() }
        val part = File(dir, "world.part")
        try {
            part.outputStream().use { export(world, it) }
            part.replace(File(dir, "${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"))}_${world.name}.zip"))
        } finally {
            part.delete()
        }
    }

    /**
     * Brings a copy back as one more world, or with `instead` under the name of the world it was made of. That one is never
     * lost: it stays in the list under a new name. Returns the name of the world brought back.
     */
    fun restore(profile: Profile, b: Backup, instead: Boolean): String {
        val saves = File(profile.dir, "saves")
        val name = import(saves) { b.file.inputStream() }
        val now = File(saves, b.world)
        if (!instead || name == b.world || !now.exists()) return name
        val kept = File(saves, free(saves, b.world + t(" (sprzed przywrócenia)", " (before restoring)")))
        if (!now.renameTo(kept)) throw IOException("world not moved")
        if (!File(saves, name).renameTo(now)) {
            kept.renameTo(now)
            throw IOException("world not moved")
        }
        return b.world
    }

    private fun free(saves: File, wanted: String) = generateSequence(1) { it + 1 }.map { if (it == 1) wanted else "$wanted ($it)" }.first { !File(saves, it).exists() }

    /** Adds the world from a zip under a free name; a world already here is never written over. Returns the name. */
    fun import(saves: File, open: () -> InputStream): String {
        val level = java.util.zip.ZipInputStream(open().buffered()).use { zip ->
            generateSequence { zip.nextEntry }.map { it.name.replace('\\', '/') }.filter { it == "level.dat" || it.endsWith("/level.dat") }.minByOrNull { it.length }
        } ?: throw Problem(t("W tym pliku nie ma świata Minecrafta.", "There is no Minecraft world in this file."))
        val prefix = level.removeSuffix("level.dat")
        val wanted = prefix.trimEnd('/').substringAfterLast('/').replace(Regex("[^\\p{L}\\p{N} ._()-]"), "_").trim('.', ' ').ifEmpty { t("Świat", "World") }
        val name = free(saves, wanted)
        val part = File(saves.parentFile, "world.part")
        part.deleteRecursively()
        try {
            unzip(open(), part) { n -> n.replace('\\', '/').let { if (it.startsWith(prefix) && it != prefix) it.removePrefix(prefix) else null } }
            saves.mkdirs()
            if (!part.renameTo(File(saves, name))) throw IOException("world not moved")
        } finally {
            part.deleteRecursively()
        }
        return name
    }
}
