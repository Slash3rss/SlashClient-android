package pl.slashclient.launcher

import android.app.AlertDialog
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructTimeval
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import org.json.JSONArray
import org.json.JSONObject

/*
 * The game runs in a process of its own, and the bridge its mod talks to in the launcher's: only one process may hold
 * the session, the chat keys and the live connection, and it is there before and after the game. The game's process
 * holds on to the launcher's (BIND_AUTO_CREATE), so Android keeps it while the game is on screen and starts it again if
 * it ends. The port belongs to the game's process and is only lent: it stays the same for a launcher started again, the
 * mod's requests wait in it meanwhile, and no other app can take it over and read the key.
 */

// from the game's process
private const val HELLO = 1
private const val FRONT = 2
private const val SAID = 3
// from the launcher's
private const val ASK = 4
private const val ACCOUNT = 5

/** In the game's process: opens the port and keeps the launcher's side running. */
object GameLink : ServiceConnection, Handler.Callback {
    private val me by lazy { Messenger(Handler(Looper.getMainLooper(), this)) }
    private val hello = Bundle()
    private var arguments: List<String>? = null
    private var launcher: Messenger? = null

    /** The game while it is on screen. */
    var screen: GameActivity? = null
        set(v) { field = v; tell(FRONT) { arg1 = if (v != null) 1 else 0 } }

    /** What tells the mod where the launcher is. Never holds the game back: when something fails, it plays without friends. */
    fun start(context: Context, profile: Profile, account: Account): List<String> = arguments ?: try {
        // the mod asks the server about other players' looks by itself, and reads its address here
        val info = File(profile.dir, "config/slashclient-launcher.json").apply { parentFile!!.mkdirs() }
        val part = File(info.path + ".part")
        part.writeText(JSONObject().put("socialUrl", Social.address(context)).apply { if (!Settings(context).seasonal) put("seasonal", false) }.toString())
        part.replace(info)
        // the last game's places are not this one's
        Game.log(context).delete()

        val port = Os.socket(OsConstants.AF_INET, OsConstants.SOCK_STREAM, 0)
        Os.bind(port, InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1)), 0)
        Os.listen(port, 64)
        val key = Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(24).also(SecureRandom()::nextBytes))
        val game = profile.key(context.filesDir).replace(Regex("[^\\w-]"), "-").take(64)
        hello.putParcelable("port", ParcelFileDescriptor.dup(port))
        hello.putString("key", key)
        hello.putString("version", profile.version)
        hello.putString("mod", Mods.describe(File(profile.dir, "mods/slashclient-hud.jar"))?.version ?: "0")
        account(account.uuid, account.name, account.refresh.isEmpty())
        context.applicationContext.run { bindService(Intent(this, BridgeService::class.java), this@GameLink, Context.BIND_AUTO_CREATE) }
        listOf("-Dslashclient.bridge=http://127.0.0.1:${(Os.getsockname(port) as InetSocketAddress).port}", "-Dslashclient.bridgeKey=$key", "-Dslashclient.game=$game")
    } catch (e: Exception) {
        android.util.Log.w("SlashClient", "bridge", e)
        emptyList()
    }.also { arguments = it }

    private fun account(uuid: String, name: String, offline: Boolean) {
        hello.putString("uuid", uuid)
        hello.putString("name", name)
        hello.putBoolean("offline", offline)
    }

    private fun tell(what: Int, fill: Message.() -> Unit) = try {
        launcher?.send(Message.obtain(null, what).apply(fill))
    } catch (e: RemoteException) {
        // the launcher ended; Android starts it again and calls onServiceConnected
    }

    override fun onServiceConnected(name: ComponentName, binder: IBinder) {
        launcher = Messenger(binder)
        tell(HELLO) { data = hello; replyTo = me; arg1 = if (screen != null) 1 else 0 }
    }

    override fun onServiceDisconnected(name: ComponentName) { launcher = null }

    override fun handleMessage(m: Message): Boolean {
        when (m.what) {
            ACCOUNT -> account(m.data.getString("uuid")!!, m.data.getString("name")!!, m.data.getBoolean("offline"))
            ASK -> {
                fun say(yes: Boolean) = tell(SAID) { arg1 = if (yes) 1 else 0 }
                val on = screen ?: return true.also { say(false) }
                val name = m.data.getString("name")
                val d = AlertDialog.Builder(on).setTitle(t("Zmienić konto?", "Change the account?"))
                    .setMessage(t("Gra chce przełączyć się na konto $name.", "The game wants to switch to the account $name."))
                    .setPositiveButton(t("Przełącz", "Switch")) { _, _ -> say(true) }.setNegativeButton(t("Anuluj", "Cancel")) { _, _ -> say(false) }
                    .setOnCancelListener { say(false) }.show()
                // the mod does not wait any longer than that
                Handler(Looper.getMainLooper()).postDelayed({ if (!on.isDestroyed && d.isShowing) d.cancel() }, CONFIRM * 1000)
            }
        }
        return true
    }
}

/** For the player to agree to another account, in seconds; the mod gives up at 30. */
private const val CONFIRM = 25L

/** In the launcher's process, as long as a game runs. */
class BridgeService : Service(), Handler.Callback {
    private val messenger by lazy { Messenger(Handler(Looper.getMainLooper(), this)) }

    override fun onBind(intent: Intent?): IBinder = messenger.binder

    override fun handleMessage(m: Message): Boolean {
        when (m.what) {
            HELLO -> {
                m.data.classLoader = classLoader
                @Suppress("DEPRECATION") val port = m.data.getParcelable<ParcelFileDescriptor>("port") ?: return true
                // the port is one and the same for a game: closing it would leave that game without friends
                if (running?.key == m.data.getString("key")) return true
                running?.end()
                running = Run(applicationContext, port, m.data, m.replyTo, m.arg1 == 1, running)
            }
            FRONT -> running?.front = m.arg1 == 1
            SAID -> running?.said?.offer(m.arg1 == 1)
        }
        return true
    }

    /** The game ended: it was the only one holding on to this. */
    override fun onDestroy() {
        running?.end()
        running = null
        super.onDestroy()
    }

    /** One game. */
    private class Run(private val app: Context, private val port: ParcelFileDescriptor, hello: Bundle, private val game: Messenger, @Volatile var front: Boolean, before: Run?) : Phone {
        @Volatile private var ended = false
        @Volatile var bridge: Bridge? = null
        /** Of the account the game plays as; a test account that never was at Microsoft counts as offline. */
        @Volatile private var uuid = hello.getString("uuid")!!
        @Volatile private var name = hello.getString("name")!!
        @Volatile private var offline = hello.getBoolean("offline")
        private val allowed = mutableSetOf(uuid)
        val key = hello.getString("key")!!
        private val version = hello.getString("mod")!!
        private val playing = Playing(hello.getString("version")!!)
        private var forced = 0L
        /** When our server last heard which player this is; 0 when it does not know. */
        @Volatile private var linked = 0L
        val said = ArrayBlockingQueue<Boolean>(1)

        private val work: Thread = thread(name = "bridge", isDaemon = true) {
            // the last game's end must not undo this one's start
            before?.work?.join()
            accept()
        }

        fun end() {
            ended = true
            // wakes the thread that waits for a connection
            try { Os.shutdown(port.fileDescriptor, OsConstants.SHUT_RDWR) } catch (e: ErrnoException) { /* it had stopped */ }
        }

        private fun accept() {
            val social = Social.of(app)
            val b = Bridge(social, key, this, playing)
            social.playing(playing.now(false))
            social.quiet = { front && System.currentTimeMillis() - b.asked < 40_000 }
            b.start()
            social.start()
            bridge = b
            val watch = thread(name = "game-log", isDaemon = true) { watch(social) }
            val free = Semaphore(64)
            try {
                while (!ended) {
                    val c = Os.accept(port.fileDescriptor, InetSocketAddress(0))
                    free.acquire()
                    thread(isDaemon = true) {
                        try {
                            // another app that only connects and says nothing does not hold a place for long
                            Os.setsockoptTimeval(c, OsConstants.SOL_SOCKET, OsConstants.SO_RCVTIMEO, StructTimeval.fromMillis(10_000))
                            b.serve(Incoming(c), FileOutputStream(c))
                        } catch (e: Exception) {
                            // the game closed it
                        } finally {
                            free.release()
                            try { Os.close(c) } catch (e: ErrnoException) { /* closed */ }
                        }
                    }
                }
            } catch (e: ErrnoException) {
                if (!ended) android.util.Log.w("SlashClient", "bridge", e)
            }
            b.stop()
            social.quiet = { false }
            synchronized(this) { ended = true; social.playing(null) }
            watch.interrupt()
            port.close()
        }

        /** Where the player is, from the game's own words. A launcher started again reads them from the start. */
        private fun watch(social: Social) {
            var at = 0L
            var rest = ""
            val log = Game.log(app)
            while (!ended) {
                try {
                    if (log.length() > at) RandomAccessFile(log, "r").use { f ->
                        f.seek(at)
                        val data = ByteArray(minOf(f.length() - at, 1L shl 20).toInt()).also(f::readFully)
                        at += data.size
                        // the places are in plain letters: a longer one cut in half does no harm
                        val lines = (rest + String(data)).split('\n')
                        rest = lines.last().takeLast(4096)
                        lines.dropLast(1).forEach(playing::line)
                    }
                    synchronized(this) { if (!ended) social.playing(playing.now(social.state.value.me?.showServer == true)) }
                    // our server learns which Minecraft player this account is now: for the looks, emotes and waypoints
                    if (!social.state.value.connected) linked = 0
                    else if (System.currentTimeMillis() - linked > 4 * 60_000) {
                        linked = System.currentTimeMillis()
                        val body = JSONObject().put("uuid", uuid)
                        social.call("POST", "/v1/mc/link", if (offline) body.put("name", name).put("offline", true) else body)
                    }
                } catch (e: IOException) {
                    // an account that is not this player's, or no connection: again in a while
                }
                try { Thread.sleep(3000) } catch (e: InterruptedException) { return }
            }
        }

        // ---- what the bridge needs from the phone

        override val cache: File get() = app.cacheDir
        override val mod get() = version

        override fun accounts() = JSONArray(Accounts.saved(app).all.map {
            JSONObject().put("id", it.uuid).put("name", it.name).put("type", if (it.refresh.isEmpty()) "offline" else "msa").put("current", it.uuid == uuid)
        })

        override fun use(id: String): JSONObject {
            val a = Accounts.saved(app).all.firstOrNull { it.uuid == id } ?: throw SocialError("no_account", 0)
            if (id !in allowed) {
                said.clear()
                game.send(Message.obtain(null, ASK).apply { data = Bundle().apply { putString("name", a.name) } })
                if (said.poll(CONFIRM, TimeUnit.SECONDS) != true) throw Problem(t("Nie potwierdzono zmiany konta.", "The change of account was not confirmed."))
                allowed += id
            }
            val now = Accounts.fresh(app, id) ?: throw SocialError("no_account", 0)
            Accounts.choose(app, id)
            uuid = id
            name = now.name
            offline = now.refresh.isEmpty()
            linked = 0
            game.send(Message.obtain(null, ACCOUNT).apply { data = Bundle().apply { putString("uuid", id); putString("name", name); putBoolean("offline", offline) } })
            return session(now)
        }

        private fun session(a: Account) = JSONObject().put("type", if (a.refresh.isEmpty()) "offline" else "msa").put("name", a.name).put("uuid", a.uuid).put("accessToken", a.token).put("xuid", a.xuid)

        override fun session(force: Boolean, uuid: String?): JSONObject? {
            if (uuid != null && uuid.replace("-", "") != this.uuid.replace("-", "")) return null
            if (offline) return JSONObject().put("type", "offline")
            // a server that refuses again and again does not make the phone ask Microsoft each time
            val now = System.currentTimeMillis()
            val renew = force && now - forced > 5 * 60_000
            if (renew) forced = now
            return Accounts.fresh(app, this.uuid, if (renew) Long.MAX_VALUE else 2 * 3600_000L)?.let { session(it).put("expiresAt", it.expiresAt) }
        }

        override fun notify(title: String, text: String) = Social.of(app).onNews(Ping(SocialNotes.GAME, false, title, text))

        /** The path comes from the game, so any mod could name any file: only a picture among a profile's screenshots goes out. */
        override fun screenshot(path: String): Triple<ByteArray, Int, Int> {
            val file = File(path).canonicalFile
            if (Profiles.visible(app).none { file.parentFile == File(it.dir, "screenshots").canonicalFile } || !file.isFile) throw SocialError("not_a_screenshot", 0)
            return packPicture(ImageDecoder.createSource(file), Social.of(app))
        }

        override fun png(picture: ByteArray, side: Int): ByteArray =
            ByteArrayOutputStream().also { readPicture(ImageDecoder.createSource(ByteBuffer.wrap(picture)), side).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    /** Android's own stream over a socket takes a wait that ran out for a byte 0. */
    private class Incoming(private val from: FileDescriptor) : InputStream() {
        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 0) -1 else it[0].toInt() and 255 }
        override fun read(to: ByteArray, at: Int, size: Int): Int = try {
            Os.read(from, to, at, size).let { if (it <= 0) -1 else it }
        } catch (e: ErrnoException) {
            throw IOException(e)
        }
    }

    companion object {
        @Volatile private var running: Run? = null

        /** The player picked a server in the launcher while the game runs: the game goes there. */
        fun join(server: String) { running?.bridge?.push(JSONObject().put("type", "join").put("server", server)) }
    }
}
