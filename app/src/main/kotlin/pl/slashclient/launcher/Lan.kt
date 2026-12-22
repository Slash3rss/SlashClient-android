package pl.slashclient.launcher

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread
import org.json.JSONObject

/**
 * Worlds opened to LAN, for friends anywhere (src/main/lan.ts on a PC): each connection of the game goes through our
 * server's relay, so nobody opens a port to the internet. The one who opened the world gets a relay connection for each
 * friend; a friend's game connects to a port on its own phone, which leads through the relay to that world.
 */
class Lan(private val server: String, private val token: () -> String?, private val send: (JSONObject) -> Unit, private val failed: (String) -> Unit) {
    private var port: Int? = null
    private var world: JSONObject? = null
    private val doors = HashMap<String, ServerSocket>()

    /** The game opened its world, its players changed, or (null) it closed the world. */
    @Synchronized
    fun host(port: Int?, world: JSONObject?) {
        if (port == this.port && world?.toString() == this.world?.toString()) return
        this.port = port
        this.world = world
        send(message())
    }

    private fun message() = JSONObject().put("type", "lan").put("open", port != null).apply { if (port != null) put("world", world?.let { JSONObject(it.toString()).put("port", port) }) }

    /** After connecting to the server anew. */
    @Synchronized
    fun say() { if (port != null) send(message()) }

    /** A friend joins the world this game opened. */
    fun accept(id: String) {
        val to = synchronized(this) { port } ?: return
        thread(isDaemon = true) {
            try {
                carry(Socket(InetAddress.getByAddress(LOCAL), to), JSONObject().put("type", "accept").put("id", id))
            } catch (e: IOException) {
                // the world was closed a moment ago: the server tells the friend after a while
            }
        }
    }

    /** The port on this phone for the game to connect to, to play in `host`'s world. */
    @Synchronized
    fun join(host: String): Int = doors.getOrPut(host) {
        ServerSocket(0, 4, InetAddress.getByAddress(LOCAL)).also { door ->
            thread(isDaemon = true) {
                try {
                    while (true) door.accept().let { game -> thread(isDaemon = true) { carry(game, JSONObject().put("type", "join").put("host", host)) } }
                } catch (e: IOException) {
                    // the game ended
                }
            }
        }
    }.localPort

    @Synchronized
    fun stop() {
        doors.values.forEach { it.close() }
        doors.clear()
        host(null, null)
    }

    /** The first message says who and what; once the server says "ok", bytes go both ways. */
    // shortcut: a player who gives up before the friend answers is noticed only after the answer; read ahead when friends complain
    private fun carry(game: Socket, first: JSONObject) = game.use {
        val paired = CountDownLatch(1)
        var ok = false
        lateinit var relay: WebSocket
        relay = WebSocket("$server/v1/lan", { game.getOutputStream().write(it) }) {
            if (JSONObject(it).optString("type") == "ok") { ok = true; paired.countDown() }
        }
        game.tcpNoDelay = true
        thread(isDaemon = true) {
            paired.await()
            try {
                val buffer = ByteArray(32 * 1024)
                while (ok) {
                    val n = game.getInputStream().read(buffer)
                    if (n < 0) break
                    relay.send(buffer.copyOf(n))
                }
            } catch (e: IOException) {
                // one of the two is gone
            }
            relay.close()
        }
        try {
            relay.run(first.put("token", token() ?: return@use).toString())
        } catch (e: IOException) {
            // the same as an end
        } finally {
            if (!ok && first.optString("type") == "join" && relay.reason in REFUSALS) failed(relay.reason)
            paired.countDown()
        }
    }

    private companion object {
        val LOCAL = byteArrayOf(127, 0, 0, 1)
        /** Why a join ends before it starts; anything else is only a lost connection. */
        val REFUSALS = setOf("refused", "full", "not_open", "no_answer", "too_many", "daily_limit")
    }
}
