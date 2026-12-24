package pl.slashclient.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicLong
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject

/** One line of a version's files.txt: what the game needs, with its hash, listed when the app was built. */
class GameFile(line: String) {
    val sha1: String
    val size: Long
    val path: String
    val url: String

    init {
        val p = line.split(' ', limit = 4)
        sha1 = p[0]
        size = p[1].toLong()
        path = p[2]
        url = p[3]
    }
}

object Install {
    sealed interface State {
        data object Idle : State
        class Working(val done: Long, val total: Long, /** What it does when it is not a download. */ val note: String = "") : State
        class Failed(val message: String) : State
        data object Ready : State
    }

    val state = MutableStateFlow<State>(State.Idle)

    /** The oldest version that works here; those before it want other libraries. */
    const val OLDEST = "1.0"

    fun older(version: String) = versionOrder.compare(version, OLDEST) < 0

    /** Versions whose files came with the app and that were tried on phones, the newest first. */
    fun own(context: Context) = context.assets.list("versions")!!.filter { !older(it) }.sortedWith(compareByDescending(versionOrder) { it })

    /** Finished versions this app can start, the newest first: its own and what Mojang lists. */
    fun releases(context: Context) = (own(context) + Mojang.list(context.filesDir).filter { !it.snapshot }.map { it.id }).distinct().sortedWith(compareByDescending(versionOrder) { it })

    /** The same with the snapshots after them. */
    fun versions(context: Context) = releases(context) + Mojang.list(context.filesDir).filter { it.snapshot }.map { it.id }

    private fun open(context: Context, version: String, name: String) =
        if (version in own(context)) context.assets.open("versions/$version/$name") else Mojang.open(context.filesDir, version, name)

    /** How to start a version (launch.json). */
    fun launch(context: Context, version: String) = JSONObject(open(context, version, "launch.json").bufferedReader().use { it.readText() })

    private const val HUD = "hud.txt"

    /** The version inside the app whose build of our mod also runs in this one; null when there is none. */
    fun hud(context: Context, version: String) = own(context).filter { HUD in context.assets.list("versions/$it")!! }.let { all -> all.firstOrNull { it == version } ?: all.firstOrNull { Mojang.within(version, launch(context, it).optString("mod")) } }

    /** A build of our mod for NeoForge or Forge: the versions of the game it runs in, and the oldest loader that starts with it. */
    class Build(val game: String, val loader: String)

    /** Those that came with the app, the newest first. */
    fun builds(context: Context, loader: Loader): Map<String, Build> {
        val all = JSONObject(context.assets.open("mod/builds.json").bufferedReader().use { it.readText() }).optJSONObject(loader.word) ?: return emptyMap()
        return all.keys().asSequence().sortedWith(compareByDescending(versionOrder) { it }).associateWith { v -> all.getJSONObject(v).let { Build(it.getString("game"), it.getString("loader")) } }
    }

    /** The one of `builds` for this version of the game: its own, else the newest that says it runs there. */
    fun buildFor(version: String, builds: Map<String, Build>) = version.takeIf { it in builds } ?: builds.entries.firstOrNull { Mojang.within(version, it.value.game) }?.key

    /** The oldest loader our mod starts with, when the one of this profile is older; the game then starts without our mod. */
    fun needsLoader(context: Context, p: Profile): String? {
        if (!p.loader.installer) return null
        val has = Loaders.installed(context.filesDir, p) ?: return null
        return builds(context, p.loader).let { all -> buildFor(p.version, all)?.let { all.getValue(it).loader } }?.takeIf { Loaders.order.compare(has, it) < 0 }
    }

    /** The list of our mod's parts for this version and loader; null when there is no such build. */
    private fun hud(context: Context, version: String, loader: Loader) =
        if (loader.installer) buildFor(version, builds(context, loader))?.let { "mod/${loader.word}-$it.txt" } else hud(context, version)?.let { "versions/$it/$HUD" }

    fun hasHud(context: Context, version: String, loader: Loader) = hud(context, version, loader) != null

    /** Whether the game of this profile has our mod. */
    fun withHud(context: Context, p: Profile) = p.hud && hasHud(context, p.version, p.loader) && needsLoader(context, p) == null

    /** Those of `versions` in which our mod runs. */
    fun modded(context: Context, versions: List<String>) = own(context).map { launch(context, it).optString("mod") }.let { ranges -> versions.filter { v -> ranges.any { Mojang.within(v, it) } } }

    /** What to tell a player whose profile, modpack or copy is for a version this app cannot start; null when it can. */
    fun unsupported(version: String, versions: List<String>) = when {
        version in versions -> null
        older(version) -> t("Minecraft $version jeszcze nie działa na telefonie. Na razie działają wersje od $OLDEST do ${versions.first()}.", "Minecraft $version does not work on a phone yet. For now those from $OLDEST to ${versions.first()} do.")
        else -> t("Launcher nie zna Minecrafta $version. Połącz się z internetem, żeby pobrał nową listę wersji. Teraz zna wersje od $OLDEST do ${versions.first()}.", "The launcher does not know Minecraft $version. Connect to the internet so it can get the new list of versions. For now it knows those from $OLDEST to ${versions.first()}.")
    }

    val versionOrder = Comparator<String> { a, b ->
        // a snapshot, like 25w14a or 26.5-snapshot-1, counts as the version it leads to
        val x = Mojang.like(a).split('.').map { it.toIntOrNull() ?: 0 }
        val y = Mojang.like(b).split('.').map { it.toIntOrNull() ?: 0 }
        (0 until maxOf(x.size, y.size)).map { (x.getOrElse(it) { 0 }).compareTo(y.getOrElse(it) { 0 }) }.firstOrNull { it != 0 } ?: 0
    }

    /** Libraries and sounds, which the versions share. 26.3 also has its own files here, from when it was the only one. */
    fun shared(files: File) = File(files, "game")
    fun shared(context: Context) = shared(context.filesDir)

    /** The version's game itself; from before there were profiles, also its worlds and settings. */
    fun versionDir(files: File, version: String) = if (version == "26.3") shared(files) else File(files, "versions/$version")

    /** The chosen profile's worlds, settings and mods. */
    fun gameDir(context: Context) = Profiles.current(context).dir

    fun place(files: File, profile: Profile, path: String) = File(
        if (path.startsWith("assets/") || path.startsWith("libraries/")) shared(files) else if (path == "client.jar") versionDir(files, profile.version) else profile.dir, path,
    )
    fun javaDir(context: Context, old: Boolean = false) = File(context.filesDir, if (old) "jre8" else "jre")

    /** Empty while a version that did not come with the app was not prepared. */
    internal fun listed(context: Context, version: String) =
        if (version !in own(context) && !Mojang.has(context.filesDir, version)) emptyList() else open(context, version, "files.txt").bufferedReader().use { it.readLines() }.filter { it.isNotBlank() }.map(::GameFile)
    private fun GameFile.isIndex() = path.startsWith("assets/indexes/")

    /** Everything a version needs; before its index is here (fetchIndex), without the sounds, languages and the like. */
    fun files(context: Context, version: String) = listed(context, version).let { all -> all + all.filter { it.isIndex() }.flatMap { objects(File(shared(context), it.path), it.size) } }

    /** The files in Mojang's index, whose own hash came with the app: it names each by its hash and size. */
    fun objects(index: File, size: Long): List<GameFile> {
        if (index.length() != size) return emptyList()
        val all = JSONObject(index.readText()).getJSONObject("objects")
        return all.keys().asSequence().map { name -> all.getJSONObject(name).let { it.getString("hash") to it.getLong("size") } }.distinct()
            .map { (hash, bytes) -> "${hash.take(2)}/$hash".let { GameFile("$hash $bytes assets/objects/$it https://resources.download.minecraft.net/$it") } }.toList()
    }

    /** The landscape from the game's own menu, out of the files a version downloaded; null before the first one. */
    fun landscape(files: File): File? = File(shared(files), "assets/indexes").listFiles { f -> f.name.endsWith(".json") }.orEmpty().sortedByDescending { it.lastModified() }.firstNotNullOfOrNull { index ->
        JSONObject(index.readText()).getJSONObject("objects").optJSONObject("minecraft/textures/gui/title/background/panorama_0.png")?.getString("hash")
            ?.let { File(shared(files), "assets/objects/${it.take(2)}/$it") }?.takeIf { it.exists() }
    }

    @Synchronized
    fun fetchIndex(context: Context, profile: Profile) {
        Mojang.prepare(context, profile, build(context))
        missing(context.filesDir, profile, listed(context, profile.game).filter { it.isIndex() }).forEach { download(it, place(context.filesDir, profile, it.path)) {} }
    }

    /** A file gets its name only after its hash was checked, so its size is enough to know it is whole. */
    fun missing(files: File, profile: Profile, list: List<GameFile>) = list.filter { place(files, profile, it.path).length() != it.size }

    fun missing(context: Context, profile: Profile) = missing(context.filesDir, profile, files(context, profile.game))

    /** Downloads what is missing and unpacks Java; blocks until done. Interrupted, it goes on from the last whole file. */
    fun run(context: Context, profile: Profile) {
        val dir = profile.dir
        unsupported(profile.version, versions(context))?.let { throw Problem(it) }
        fetchIndex(context, profile)
        val files = files(context, profile.game)
        val (made, todo) = missing(context, profile).partition { it.url == Loaders.MADE }
        val left = todo.sumOf { it.size }
        val total = files.sumOf { it.size }
        val old = profile.oldJava
        val needJava = !javaReady(context) || old && !javaReady(context, true)
        val need = left + (if (needJava) 180L shl 20 else 0) + (300L shl 20)
        if ((left > 0 || needJava) && context.filesDir.usableSpace < need) {
            throw Problem(t("Za mało miejsca: potrzeba ${need shr 20} MB, a wolne jest ${context.filesDir.usableSpace shr 20} MB.", "Not enough space: ${need shr 20} MB needed, ${context.filesDir.usableSpace shr 20} MB free."))
        }
        val done = AtomicLong(total - left)
        fun report() {
            state.value = State.Working(done.get(), total)
        }
        report()
        if (!javaReady(context)) unpackJava(context)
        if (old && !javaReady(context, true)) unpackJava(context, true)
        downloadAll(todo.map { it to place(context.filesDir, profile, it.path) }) { done.addAndGet(it.toLong()); report() }
        copyAsset(context, "boot.jar", File(context.filesDir, "boot.jar"))
        if (old) copyAsset(context, "boot8.jar", File(context.filesDir, "boot8.jar"))
        if (made.isNotEmpty() || !Loaders.built(context.filesDir, profile)) {
            state.value = State.Working(0, 0, t("Instalowanie ${profile.loader.title}. Za pierwszym razem trwa to kilka minut…", "Installing ${profile.loader.title}. The first time it takes a few minutes…"))
            Loaders.install(context, profile)
            Mojang.forget(context.filesDir, profile)
            Mojang.prepare(context, profile, build(context))
            // the installer has downloaded nearly all of it itself
            downloadAll(missing(context, profile).map { it to place(context.filesDir, profile, it.path) }) {}
        }
        // an older Fabric API of ours next to the new one would stop the game
        val ours = files.map { place(context.filesDir, profile, it.path) }.toSet()
        File(dir, "mods").listFiles { f -> f.name.startsWith("fabric-api-") }?.filter { it !in ours }?.forEach { it.delete() }
        val hud = File(dir, "mods/slashclient-hud.jar")
        // a version for which our mod was not built starts without it
        val mod = (if (profile.loader == Loader.FABRIC || profile.hud) hud(context, profile.version, profile.loader) else null)
            // which it needs, but not on NeoForge and Forge
            ?.takeIf { if (profile.loader.installer) needsLoader(context, profile) == null else files.any { it.path.startsWith("mods/fabric-api-") } }
        if (mod != null) putHud(context.assets.open("hud.zip"), context.assets.open(mod).bufferedReader().use { it.readLines() }, hud)
        else hud.delete()
        val launch = launch(context, profile.game)
        if (launch.optBoolean("lwjgl2")) listOf("lwjgl2.jar", "applet.jar").forEach { copyAsset(context, it, File(context.filesDir, it)) }
        if (launch.optBoolean("named")) launch.getString("assetIndex").let { index ->
            // before 1.6 they lie in the profile, where the game itself used to download them
            nameAssets(context.filesDir, index, if (index == "pre-1.6") File(dir, "resources") else named(context.filesDir))
        }
        inherit(context, profile, listOf("options.txt", "servers.dat", "config/slashclient-hud.json"))
        marker(dir).writeText(build(context))
    }

    /** Before 1.7.3 the game looks for sounds and languages under their names, not hashes; each name leads to the file with the hash. */
    fun nameAssets(files: File, index: String, to: File) {
        val all = JSONObject(File(shared(files), "assets/indexes/$index.json").readText()).getJSONObject("objects")
        for (name in all.keys()) {
            val link = File(to, name)
            if (!link.canonicalPath.startsWith(files.canonicalPath) || Files.isSymbolicLink(link.toPath())) continue
            link.parentFile!!.mkdirs()
            Files.createSymbolicLink(link.toPath(), all.getJSONObject(name).getString("hash").let { File(shared(files), "assets/objects/${it.take(2)}/$it") }.toPath())
        }
    }

    fun named(files: File) = File(files, "named-assets")

    /** A new profile starts with the servers and settings of the one played last; those of a newer game it could not read. */
    fun inherit(context: Context, profile: Profile, names: List<String>) {
        Profiles.visible(context).filter { it != profile && versionOrder.compare(it.version, profile.version) <= 0 }.map { it.dir }
            .filter { File(it, "options.txt").exists() }.maxByOrNull { File(it, "options.txt").lastModified() }?.let { old ->
            for (name in names) {
                val from = File(old, name)
                val to = File(profile.dir, name)
                if (from.exists() && !to.exists()) {
                    from.copyTo(to)
                    // and what the mode for slower phones changed in them, or the new profile would take that for the player's own
                    if (name == "options.txt") File(old, Weak.STATE).let { if (it.exists()) it.copyTo(File(profile.dir, Weak.STATE), true) }
                }
            }
        }
    }

    /** Our mod's jar out of the parts that all versions share: `list` has a part's name in the zip and its path in the jar. */
    fun putHud(parts: InputStream, list: List<String>, to: File) {
        val paths = list.groupBy({ it.substringBefore(' ') }, { it.substringAfter(' ') })
        to.parentFile!!.mkdirs()
        val part = File(to.path + ".part")
        val found = HashMap<String, ByteArray>()
        ZipInputStream(parts.buffered()).use { zip ->
            while (found.size < paths.size) {
                val e = zip.nextEntry ?: throw IOException("parts of our mod missing: ${paths.size - found.size}")
                if (e.name in paths) found[e.name] = zip.readBytes()
            }
        }
        ZipOutputStream(part.outputStream().buffered()).use { out ->
            out.setLevel(Deflater.BEST_SPEED)
            // Java reads the manifest of a jar only from its start, and without it Forge leaves out a library our mod needs
            for ((sha, path) in paths.flatMap { (sha, all) -> all.map { sha to it } }.sortedBy { it.second != "META-INF/MANIFEST.MF" }) {
                out.putNextEntry(ZipEntry(path))
                out.write(found.getValue(sha))
                out.closeEntry()
            }
        }
        part.replace(to)
    }

    /** Everything is on the phone and from this version of the app. */
    fun ready(context: Context, profile: Profile) = profile.version in versions(context) && listed(context, profile.game).isNotEmpty() && Loaders.built(context.filesDir, profile) && javaReady(context) && (!profile.oldJava || javaReady(context, true)) && marker(profile.dir).let { it.exists() && it.readText() == build(context) } &&
        missing(context, profile).isEmpty()

    private fun marker(dir: File) = File(dir, "installed")
    private fun build(context: Context) = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime.toString()
    private fun javaReady(context: Context, old: Boolean = false) = File(javaDir(context, old), "slash-size").let { it.exists() && it.readText() == javaSize(context, old) }
    private fun javaSize(context: Context, old: Boolean) = context.assets.openFd(javaDir(context, old).name + ".zip").use { it.length.toString() }

    private fun unpackJava(context: Context, old: Boolean = false) {
        val fresh = File(context.filesDir, "jre.new")
        fresh.deleteRecursively()
        unzip(context.assets.open(javaDir(context, old).name + ".zip"), fresh)
        File(fresh, "slash-size").writeText(javaSize(context, old))
        javaDir(context, old).deleteRecursively()
        if (!fresh.renameTo(javaDir(context, old))) throw IOException("Java not unpacked")
    }

    private fun copyAsset(context: Context, name: String, to: File) {
        to.parentFile!!.mkdirs()
        val part = File(to.path + ".part")
        context.assets.open(name).use { i -> part.outputStream().use { i.copyTo(it) } }
        part.replace(to)
    }

    /** Many files at once; the first one that fails stops the rest. */
    fun downloadAll(files: List<Pair<GameFile, File>>, progress: (Int) -> Unit) {
        System.setProperty("http.maxConnections", "12")
        val pool = Executors.newFixedThreadPool(12)
        try {
            val jobs: List<Future<*>> = files.map { (f, to) -> pool.submit { download(f, to, progress) } }
            for (j in jobs) {
                try {
                    j.get()
                } catch (e: java.util.concurrent.ExecutionException) {
                    throw e.cause ?: e
                }
            }
        } finally {
            pool.shutdownNow()
        }
    }

    fun download(f: GameFile, to: File, progress: (Int) -> Unit) {
        var tries = 0
        while (true) {
            var got = 0
            try {
                to.parentFile!!.mkdirs()
                val part = File(to.path + ".part")
                val sha = MessageDigest.getInstance("SHA-1")
                val c = URL(f.url).openConnection() as HttpURLConnection
                c.connectTimeout = 15_000
                c.readTimeout = 30_000
                Slow(c.inputStream).use { input ->
                    part.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            if (Thread.interrupted()) throw InterruptedException()
                            out.write(buffer, 0, n)
                            sha.update(buffer, 0, n)
                            got += n
                            progress(n)
                        }
                    }
                }
                if (hex(sha.digest()) != f.sha1) throw IOException("bad hash: ${f.path}")
                part.replace(to)
                return
            } catch (e: IOException) {
                progress(-got)
                if (++tries == 4) throw e
                Thread.sleep(1000L * tries)
            }
        }
    }

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
}

/** The player's limit for everything the launcher downloads together, so that others at home have internet too. */
object Limit {
    /** Bytes per second; 0 for none. */
    @Volatile var rate = 0L
    private var free = 0L

    /** How long to wait after `bytes` came at `now` (both times in nanoseconds). A quarter of a second goes at once. */
    @Synchronized
    fun wait(bytes: Int, now: Long): Long {
        val r = rate
        if (r <= 0) return 0
        free = maxOf(free, now - 250_000_000) + bytes * 1_000_000_000L / r
        return maxOf(0, free - now)
    }

    val options = listOf(0f, .5f, 1f, 2f, 5f, 10f, 25f)
    fun set(mb: Float) { rate = (mb * (1 shl 20)).toLong() }
}

/** Bytes from the internet, no faster than the player lets them. */
class Slow(from: java.io.InputStream) : java.io.FilterInputStream(from) {
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { n -> if (n > 0) Limit.wait(n, System.nanoTime()).let { if (it > 0) Thread.sleep(it / 1_000_000, (it % 1_000_000).toInt()) } }
}

/** Takes the other file's name and place in one step, so a crash leaves either the old or the new one whole. */
fun File.replace(to: File) {
    Files.move(toPath(), to.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
}

/** Unpacks a zip; a name that leads outside the folder stops it. */
fun unzip(input: InputStream, to: File, rename: (String) -> String? = { it }) {
    val root = to.canonicalPath + File.separator
    ZipInputStream(input.buffered()).use { zip ->
        while (true) {
            val e = zip.nextEntry ?: break
            val file = File(to, rename(e.name) ?: continue)
            if (!(file.canonicalPath + File.separator).startsWith(root)) throw IOException("bad path in zip: ${e.name}")
            if (e.isDirectory) {
                file.mkdirs()
            } else {
                file.parentFile!!.mkdirs()
                file.outputStream().use { zip.copyTo(it) }
            }
        }
    }
}

private fun notification(context: Context, text: String, open: Class<*>): Notification {
    context.getSystemService(NotificationManager::class.java)
        .createNotificationChannel(NotificationChannel("work", t("Gra i pobieranie", "Game and downloads"), NotificationManager.IMPORTANCE_LOW))
    return Notification.Builder(context, "work").setSmallIcon(android.R.drawable.stat_sys_download_done).setContentTitle("SlashClient").setContentText(text).setOngoing(true)
        .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, open), PendingIntent.FLAG_IMMUTABLE)).build()
}

/** Keeps the download going with the screen off. */
class InstallService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = notification(this, t("Pobieranie Minecrafta", "Downloading Minecraft"), MainActivity::class.java)
        if (Build.VERSION.SDK_INT >= 34) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(1, n)
        if (Install.state.value is Install.State.Working) return START_NOT_STICKY
        Install.state.value = Install.State.Working(0, 0)
        Thread {
            Install.state.value = try {
                Install.run(this, Profiles.current(this))
                Install.State.Ready
            } catch (e: Problem) {
                Install.State.Failed(e.message!!)
            } catch (e: Throwable) {
                android.util.Log.w("SlashClient", "install", e)
                Install.State.Failed(t("Pobieranie przerwane. Sprawdź internet i dotknij Graj, a ruszy od tego miejsca.", "The download stopped. Check your connection and tap Play to go on."))
            }
            stopSelf()
        }.start()
        return START_NOT_STICKY
    }
}

/** Keeps the game (and its server connection) alive for a few minutes after the player leaves it. */
class GameService : Service() {
    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val n = notification(this, t("Gra działa", "The game is running"), GameActivity::class.java)
        if (Build.VERSION.SDK_INT >= 34) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(2, n)
        return START_NOT_STICKY
    }
}
