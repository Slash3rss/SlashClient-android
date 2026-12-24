package pl.slashclient.launcher

import android.content.Context
import android.net.ConnectivityManager
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.IDN
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.UnknownHostException
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.time.Instant
import java.time.LocalTime
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A server from our list (api.slash3rss.dev). */
class Server(j: JSONObject) {
    val id = j.text("id").ifEmpty { j.text("_id") }
    val ip = j.text("ip")
    val name = j.text("customName").ifEmpty { j.text("name") }.ifEmpty { ip }
    val description = j.text("customDescription").ifEmpty { j.text("description") }
    val motd = j.optJSONArray("motdClean").words().joinToString("\n") { it.trim() }
    val modes = j.optJSONArray("modes").words()
    val versions = j.optJSONArray("versions").words()
    val votes = j.optInt("votes")
    val online = j.optBoolean("online")
    val players = j.optInt("playersOnline")
    val most = j.optInt("playersMax")
    val promoted = j.optBoolean("promoted")
    val icon = if (j.optBoolean("hasIcon")) "${Servers.API}/servers/$id/icon" else ""
    val banner = if (j.optBoolean("hasBanner")) "${Servers.API}/servers/$id/banner" else ""
    val website = j.text("website").takeIf { it.startsWith("https://") }
    val discord = j.text("discord").takeIf { it.startsWith("https://") }
    // only a server's own page says these
    val views = j.optInt("views")
    val record = j.optInt("peakPlayersRecord")
    val since = j.text("createdAt")
}

class Review(val user: String, val picture: String, val rating: Int, val text: String, val date: String)

object Servers {
    const val API = "https://api.slash3rss.dev"
    private const val MINUTE = 60_000L

    fun list(cache: File): List<Server> = WebText.json { JSONArray(WebText.get(cache, "$API/servers", MINUTE)).rows().map(::Server).filter(::fine).distinctBy { it.id } }

    /** Its address goes to the game as it is, so it must be one. */
    private fun fine(s: Server) = s.id.matches(Regex("[\\w.:-]{1,100}")) && s.ip.matches(Regex("[\\p{L}\\p{N}][\\p{L}\\p{N}._-]{0,252}(:\\d{1,5})?"))

    fun page(cache: File, id: String) = WebText.json { Server(JSONObject(WebText.get(cache, "$API/servers/$id", MINUTE))) }

    /** When and how many players there were, over the last 30 days, the oldest first. */
    fun history(cache: File, id: String): List<Pair<Long, Int>> = WebText.json {
        JSONArray(WebText.get(cache, "$API/servers/$id/history", MINUTE)).rows().mapNotNull { h -> time(h.text("timestamp"))?.let { it to h.optInt("playersOnline") } }.sortedBy { it.first }
    }

    fun reviews(cache: File, id: String): List<Review> = WebText.json {
        JSONArray(WebText.get(cache, "$API/servers/$id/reviews", MINUTE)).rows().take(50).map { r ->
            val who = r.optJSONObject("user") ?: r
            val discord = who.text("discordId")
            val avatar = who.text("avatar")
            Review(
                who.text("username").ifEmpty { "?" }.take(40),
                if (discord.matches(Regex("\\d{5,25}")) && avatar.matches(Regex("(a_)?[0-9a-f]{32}"))) "https://cdn.discordapp.com/avatars/$discord/$avatar.png?size=64" else "",
                r.optInt("rating").coerceIn(0, 5), r.text("content").take(2000), r.text("createdAt"),
            )
        }
    }

    fun time(iso: String): Long? = try {
        Instant.parse(iso).toEpochMilli()
    } catch (e: java.time.format.DateTimeParseException) {
        null
    }

    /** Players on average in each of `parts` equal parts of the time up to now; 0 where the list knows nothing. */
    fun bars(history: List<Pair<Long, Int>>, now: Long, span: Long, parts: Int): List<Float> {
        val all = Array(parts) { mutableListOf<Int>() }
        for ((at, n) in history) if (at > now - span && at <= now) all[((at - now + span) * parts / span).toInt().coerceAtMost(parts - 1)].add(n)
        return all.map { if (it.isEmpty()) 0f else it.average().toFloat() }
    }

    /** An address the way two are compared: "Play.SkyUp.pl:25565" is "play.skyup.pl". */
    fun key(address: String) = address.trim().lowercase().removeSuffix(":25565").trimEnd('.')

    /** Puts the server on the game's own list; false when it is there already. */
    fun add(context: Context, profile: Profile, name: String, address: String): Boolean {
        // a profile not played yet first gets the list it would start with
        Install.inherit(context, profile, listOf("servers.dat"))
        val file = File(profile.dir, "servers.dat")
        val old = if (file.exists()) file.readBytes() else null
        val new = ServerFile.add(old, name.replace(Regex("§.|\\p{Cc}"), "").take(100), address) ?: return false
        if (old != null) file.copyTo(File(profile.dir, "servers.dat.bak"), true)
        file.parentFile!!.mkdirs()
        val part = File(file.path + ".part")
        part.writeBytes(new)
        part.replace(file)
        return true
    }
}

/** Minecraft's servers.dat: plain NBT with a list. Only the new entry is written; everything else is copied as it was. */
object ServerFile {
    private const val END = 0
    private const val BYTE = 1
    private const val STRING = 8
    private const val LIST = 9
    private const val COMPOUND = 10

    /** The file with the server at the end of its list, or null when nothing has to change. */
    fun add(old: ByteArray?, name: String, address: String): ByteArray? {
        val entry = bytes {
            writeByte(BYTE); writeUTF("hidden"); writeByte(0)
            writeByte(STRING); writeUTF("ip"); writeUTF(address)
            writeByte(STRING); writeUTF("name"); writeUTF(name)
            writeByte(END)
        }
        fun list(count: Int, before: ByteArray) = bytes { writeByte(COMPOUND); writeInt(count + 1); write(before); write(entry) }
        val whole = bytes { writeByte(LIST); writeUTF("servers"); write(list(0, ByteArray(0))) }
        if (old == null || old.isEmpty()) return bytes { writeByte(COMPOUND); writeUTF(""); write(whole); writeByte(END) }
        val broken = Problem(t("Lista serwerów tego profilu jest uszkodzona. Uruchom grę i dodaj serwer w niej.", "This profile's server list is damaged. Start the game and add the server there."))
        try {
            val b = ByteBuffer.wrap(old)
            if (b.get().toInt() != COMPOUND) throw broken
            text(b)
            while (true) {
                val at = b.position()
                val type = b.get().toInt()
                if (type == END) return old.copyOfRange(0, at) + whole + old.copyOfRange(at, old.size)
                val tag = text(b)
                if (tag != "servers") {
                    skip(b, type)
                    continue
                }
                if (type != LIST) throw broken
                val start = b.position()
                val items = b.get().toInt()
                val count = b.getInt()
                if (count > 0 && items != COMPOUND) throw broken
                val first = b.position()
                repeat(count) {
                    var same = false
                    var hidden = -1
                    while (true) {
                        val t = b.get().toInt()
                        if (t == END) break
                        val field = text(b)
                        if (t == STRING && field == "ip") same = Servers.key(text(b)) == Servers.key(address)
                        else {
                            if (t == BYTE && field == "hidden") hidden = b.position()
                            skip(b, t)
                        }
                    }
                    // the game keeps servers joined by address here too, but does not show them until told
                    if (same) return if (hidden >= 0 && old[hidden].toInt() != 0) old.copyOf().also { it[hidden] = 0 } else null
                }
                val end = b.position()
                // the rest must be whole too: a file cut short is not one to write over
                b.position(start - "servers".length - 3)
                skip(b, COMPOUND)
                return old.copyOfRange(0, start) + list(maxOf(0, count), old.copyOfRange(first, end)) + old.copyOfRange(end, old.size)
            }
        } catch (e: BufferUnderflowException) {
            throw broken
        } catch (e: IllegalArgumentException) {
            throw broken
        }
    }

    /** The servers in the file, each with its address and exactly as the game wrote it; null for a file that is not whole. */
    fun entries(file: ByteArray): List<Pair<String, ByteArray>>? = read(file)?.first

    /** `top` with the servers only `others` has at its end. */
    fun join(top: ByteArray, others: List<Pair<String, ByteArray>>): ByteArray {
        val (mine, place) = read(top) ?: return top
        val more = others.filter { o -> o.first.isNotEmpty() && mine.none { it.first == o.first } }
        if (more.isEmpty() || place == null) return top
        val all = mine + more
        return top.copyOfRange(0, place.first) + bytes { writeByte(COMPOUND); writeInt(all.size); all.forEach { write(it.second) } } + top.copyOfRange(place.last + 1, top.size)
    }

    /** The servers, and where their list is in the file. */
    private fun read(file: ByteArray): Pair<List<Pair<String, ByteArray>>, IntRange?>? = try {
        val b = ByteBuffer.wrap(file)
        if (b.get().toInt() != COMPOUND) throw BufferUnderflowException()
        text(b)
        val all = mutableListOf<Pair<String, ByteArray>>()
        var place: IntRange? = null
        while (true) {
            val type = b.get().toInt()
            if (type == END) break
            if (text(b) != "servers" || type != LIST) {
                skip(b, type)
                continue
            }
            val start = b.position()
            val items = b.get().toInt()
            val count = b.getInt()
            if (count > 0 && items != COMPOUND) throw BufferUnderflowException()
            repeat(count) {
                val from = b.position()
                var ip = ""
                while (true) {
                    val t = b.get().toInt()
                    if (t == END) break
                    if (text(b) == "ip" && t == STRING) ip = Servers.key(text(b)) else skip(b, t)
                }
                all += ip to file.copyOfRange(from, b.position())
            }
            place = start until b.position()
        }
        all to place
    } catch (e: BufferUnderflowException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: IOException) {
        null
    }

    private fun bytes(write: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()

    private fun text(b: ByteBuffer): String {
        val from = b.position()
        val size = b.getShort().toInt() and 0xffff
        b.position(from + 2 + size)
        return DataInputStream(b.array().inputStream(from, 2 + size)).readUTF()
    }

    private fun skip(b: ByteBuffer, type: Int, deep: Int = 0) {
        fun jump(size: Long) {
            if (size < 0 || size > b.remaining()) throw BufferUnderflowException()
            b.position(b.position() + size.toInt())
        }
        if (deep > 512) throw BufferUnderflowException()
        when (type) {
            1 -> jump(1)
            2 -> jump(2)
            3, 5 -> jump(4)
            4, 6 -> jump(8)
            7 -> jump(b.getInt().toLong())
            STRING -> jump((b.getShort().toInt() and 0xffff).toLong())
            LIST -> {
                val items = b.get().toInt()
                val count = b.getInt()
                if (items != END) repeat(count) { skip(b, items, deep + 1) }
            }
            COMPOUND -> while (true) {
                val t = b.get().toInt()
                if (t == END) break
                jump((b.getShort().toInt() and 0xffff).toLong())
                skip(b, t, deep + 1)
            }
            11 -> jump(b.getInt() * 4L)
            12 -> jump(b.getInt() * 8L)
            else -> throw BufferUnderflowException()
        }
    }
}

/** Questions to the phone's DNS servers that Android's own lookup does not answer: SRV records and names with "_". */
object Dns {
    const val A = 1
    const val SRV = 33

    fun servers(context: Context): List<InetAddress> {
        val net = context.getSystemService(ConnectivityManager::class.java)
        return net.getLinkProperties(net.activeNetwork)?.dnsServers.orEmpty().filter { !it.isLinkLocalAddress }.ifEmpty { listOf(InetAddress.getByName("1.1.1.1")) }
    }

    fun question(id: Int, name: String, type: Int): ByteArray = ByteArrayOutputStream().also { o ->
        DataOutputStream(o).run {
            writeShort(id)
            writeShort(0x100) // the server is to ask the others itself
            for (n in listOf(1, 0, 0, 0)) writeShort(n)
            for (part in name.trimEnd('.').split('.')) part.toByteArray().let { p ->
                if (p.isEmpty() || p.size > 63) throw UnknownHostException(name)
                writeByte(p.size)
                write(p)
            }
            writeByte(0)
            writeShort(type)
            writeShort(1)
        }
    }.toByteArray()

    /** The answers of one type as (place in the message, size). */
    private fun answers(m: ByteArray, type: Int): List<Pair<Int, Int>> {
        val b = ByteBuffer.wrap(m)
        val questions = b.getShort(4).toInt() and 0xffff
        val count = b.getShort(6).toInt() and 0xffff
        b.position(12)
        repeat(questions) { b.position(name(m, b.position()).second + 4) }
        return (0 until count).mapNotNull {
            b.position(name(m, b.position()).second)
            val kind = b.getShort().toInt() and 0xffff
            b.position(b.position() + 6)
            val size = b.getShort().toInt() and 0xffff
            val at = b.position()
            b.position(at + size)
            if (kind == type) at to size else null
        }
    }

    /** A name at a place in the message (its end may lie elsewhere in it), and where the next thing begins. */
    private fun name(m: ByteArray, from: Int): Pair<String, Int> {
        val b = ByteBuffer.wrap(m)
        b.position(from)
        val parts = mutableListOf<String>()
        var next = -1
        repeat(128) {
            val n = b.get().toInt() and 0xff
            if (n == 0) return parts.joinToString(".") to if (next < 0) b.position() else next
            if (n >= 0xc0) {
                val to = (n and 0x3f shl 8) or (b.get().toInt() and 0xff)
                if (next < 0) next = b.position()
                b.position(to)
            } else {
                parts.add(String(ByteArray(n).also { b.get(it) }))
            }
        }
        throw BufferUnderflowException() // a name that leads to itself
    }

    private fun <T> read(m: ByteArray, get: () -> T): T? = try {
        get()
    } catch (e: BufferUnderflowException) {
        null
    } catch (e: IllegalArgumentException) {
        null
    } catch (e: IndexOutOfBoundsException) {
        null
    }

    /** Where an SRV answer leads, the most important place. */
    fun srv(m: ByteArray): Pair<String, Int>? = read(m) {
        answers(m, SRV).map { (at, _) -> ByteBuffer.wrap(m).let { b -> Triple(b.getShort(at).toInt() and 0xffff, name(m, at + 6).first, b.getShort(at + 4).toInt() and 0xffff) } }
            .filter { it.second.isNotEmpty() }.minByOrNull { it.first }?.let { it.second to it.third }
    }

    fun addresses(m: ByteArray, host: String): List<InetAddress> = read(m) { answers(m, A).filter { it.second == 4 }.map { (at, size) -> InetAddress.getByAddress(host, m.copyOfRange(at, at + size)) } }.orEmpty()

    /** The first answer any of the servers gives, or null. */
    fun ask(servers: List<InetAddress>, name: String, type: Int): ByteArray? {
        val id = SecureRandom().nextInt(0x10000)
        val q = question(id, name, type)
        repeat(2) {
            for (s in servers.take(3)) try {
                DatagramSocket().use { socket ->
                    socket.soTimeout = 1500
                    socket.connect(InetSocketAddress(s, 53))
                    socket.send(DatagramPacket(q, q.size))
                    val p = DatagramPacket(ByteArray(4096), 4096)
                    socket.receive(p)
                    val m = p.data.copyOf(p.length)
                    if (m.size >= 12 && ByteBuffer.wrap(m).getShort(0) == id.toShort()) return m
                }
            } catch (e: IOException) {
                // no answer: the next one
            }
        }
        return null
    }
}

/** What a server says about itself when asked, like in the game's own list of servers. */
class Status(val ping: Int, val version: String, val players: Int, val most: Int, val motd: List<Words>, val icon: ByteArray?) {
    /** A piece of the server's text; `color` as 0xRRGGBB, or null for the usual one. */
    class Words(val text: String, val color: Int?, val bold: Boolean, val italic: Boolean)

    companion object {
        private val colors = intArrayOf(0x000000, 0x0000AA, 0x00AA00, 0x00AAAA, 0xAA0000, 0xAA00AA, 0xFFAA00, 0xAAAAAA, 0x555555, 0x5555FF, 0x55FF55, 0x55FFFF, 0xFF5555, 0xFF55FF, 0xFFFF55, 0xFFFFFF)
        private val named = listOf("black", "dark_blue", "dark_green", "dark_aqua", "dark_red", "dark_purple", "gold", "gray", "dark_gray", "blue", "green", "aqua", "red", "light_purple", "yellow", "white")
        private const val WAIT = 6000

        /** Asks the server; the address is looked up the way the game does it. */
        fun of(address: String, dns: List<InetAddress>): Status {
            val typed = address.trim()
            val name = try {
                IDN.toASCII(typed.substringBefore(':'))
            } catch (e: IllegalArgumentException) {
                throw UnknownHostException(typed)
            }
            val (host, port) = if (':' in typed) name to (typed.substringAfterLast(':').toIntOrNull()?.takeIf { it in 1..65535 } ?: 25565)
            else Dns.ask(dns, "_minecraft._tcp.$name", Dns.SRV)?.let(Dns::srv) ?: (name to 25565)
            val at = try {
                InetAddress.getByName(host)
            } catch (e: UnknownHostException) {
                // Android refuses names with "_", to which some servers' SRV records lead
                (if ('_' in host) Dns.ask(dns, host, Dns.A)?.let { Dns.addresses(it, host).firstOrNull() } else null) ?: throw e
            }
            return Socket().use { ask(it, at, host, port) }
        }

        private fun ask(socket: Socket, at: InetAddress, host: String, port: Int): Status {
            socket.soTimeout = WAIT
            socket.connect(InetSocketAddress(at, port), WAIT)
            val out = socket.getOutputStream()
            val input = DataInputStream(socket.getInputStream().buffered())
            // "just asking" instead of a version, then 1: the status
            out.write(packet { writeByte(0); number(-1); host.toByteArray().let { number(it.size); write(it) }; writeShort(port); number(1) } + packet { writeByte(0) })
            val json = read(input).let { p -> if (number(p) != 0) throw IOException("bad answer"); String(ByteArray(number(p).also { if (it < 0 || it > p.available()) throw IOException("bad answer") }).also { p.readFully(it) }) }
            val sent = System.nanoTime()
            try {
                out.write(packet { writeByte(1); writeLong(sent) })
                read(input)
            } catch (e: IOException) {
                // some servers hang up here; the status alone is still useful
            }
            return parse(json, ((System.nanoTime() - sent) / 1_000_000).toInt())
        }

        private fun packet(write: DataOutputStream.() -> Unit): ByteArray {
            val body = ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()
            return ByteArrayOutputStream().also { o -> DataOutputStream(o).run { number(body.size); write(body) } }.toByteArray()
        }

        private fun read(input: DataInputStream): DataInputStream {
            val size = number(input)
            if (size < 1 || size > 2 shl 20) throw IOException("bad answer")
            return DataInputStream(ByteArray(size).also { input.readFully(it) }.inputStream())
        }

        /** Minecraft's numbers: seven bits in a byte, the smallest first. */
        private fun DataOutputStream.number(n: Int) {
            var left = n
            while (left and 0x7f.inv() != 0) {
                writeByte(left and 0x7f or 0x80)
                left = left ushr 7
            }
            writeByte(left)
        }

        private fun number(i: DataInputStream): Int {
            var n = 0
            for (k in 0 until 5) {
                val b = i.read()
                if (b < 0) throw EOFException()
                n = n or (b and 0x7f shl 7 * k)
                if (b and 0x80 == 0) return n
            }
            throw IOException("bad answer")
        }

        fun parse(json: String, ping: Int): Status = try {
            val j = JSONObject(json)
            val players = j.optJSONObject("players")
            val words = mutableListOf<Words>()
            flatten(j.opt("description"), Words("", null, false, false), words)
            val icon = j.text("favicon").replace("\n", "")
            Status(
                ping, j.optJSONObject("version")?.text("name").orEmpty().replace(Regex("§."), ""), players?.optInt("online") ?: 0, players?.optInt("max") ?: 0, words,
                if (icon.startsWith("data:image/png;base64,")) java.util.Base64.getMimeDecoder().decode(icon.substringAfter(',')) else null,
            )
        } catch (e: JSONException) {
            throw IOException("bad answer", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("bad answer", e)
        }

        /** The game's text, with its parts inside each other and old "§" codes, as pieces in a row. */
        private fun flatten(chat: Any?, above: Words, out: MutableList<Words>, deep: Int = 0) {
            if (deep > 50) return
            if (chat is JSONArray) return (0 until chat.length()).forEach { flatten(chat.opt(it), above, out, deep + 1) }
            val j = chat as? JSONObject ?: JSONObject().put("text", (chat as? String).orEmpty())
            val c = j.text("color")
            val color = named.indexOf(c).let { if (it >= 0) colors[it] else null } ?: c.takeIf { it.matches(Regex("#[0-9a-fA-F]{6}")) }?.drop(1)?.toInt(16) ?: above.color
            val own = Words("", color, j.optBoolean("bold", above.bold), j.optBoolean("italic", above.italic))
            var now = own
            j.text("text").ifEmpty { j.text("translate") }.split('§').forEachIndexed { i, part ->
                if (i > 0 && part.isNotEmpty()) {
                    val code = part[0].lowercaseChar()
                    val n = "0123456789abcdef".indexOf(code)
                    now = if (n >= 0) Words("", colors[n], false, false) else when (code) {
                        'l' -> Words("", now.color, true, now.italic)
                        'o' -> Words("", now.color, now.bold, true)
                        'r' -> own
                        else -> now
                    }
                }
                val text = if (i > 0) part.drop(1) else part
                if (text.isNotEmpty()) out.add(Words(text, now.color, now.bold, now.italic))
            }
            j.optJSONArray("extra")?.let { flatten(it, own, out, deep + 1) }
        }
    }
}

/** Where the player was last: a server or a world of the profile. */
class LastPlace(val server: String?, val world: String?) {
    /** What the game takes to go right there. */
    val arguments get() = if (server != null) listOf("--quickPlayMultiplayer", server) else listOf("--quickPlaySingleplayer", world!!)

    companion object {
        // right after the thread's name: a chat message with these words is not a join
        internal val join = Regex("^\\[(\\d\\d:\\d\\d:\\d\\d)\\] \\[[^\\]]*\\]: Connecting to ([^,\\s]+), (\\d+)$")
        internal val clock = Regex("^\\[(\\d\\d:\\d\\d:\\d\\d)\\]")

        /**
         * The later of the last server joined (from the log of the profile's last game) and the last world saved.
         * shortcut: a game that joined nothing starts a new log and the server before it is forgotten; keep it in profile.json if players miss it.
         */
        fun of(dir: File): LastPlace? {
            val world = File(dir, "saves").listFiles().orEmpty().filter { it.name != Benchmark.WORLD }.map { it.name to File(it, "level.dat").lastModified() }.filter { it.second > 0 }.maxByOrNull { it.second }
            val log = File(dir, "logs/latest.log")
            var server: String? = null
            var joined = 0
            var last = 0
            if (log.exists()) log.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val time = clock.find(line)?.groupValues?.get(1) ?: continue
                    last = try { LocalTime.parse(time).toSecondOfDay() } catch (e: java.time.format.DateTimeParseException) { continue }
                    if ("Connecting to " !in line) continue
                    join.find(line)?.let { m ->
                        server = m.groupValues[2] + if (m.groupValues[3] == "25565") "" else ":" + m.groupValues[3]
                        joined = last
                    }
                }
            }
            // the clock in the log may be of another time zone: only how long before its end counts
            val at = log.lastModified() - Math.floorMod(last - joined, 86_400) * 1000L
            return if (server != null && at >= (world?.second ?: 0)) LastPlace(server, null) else world?.let { LastPlace(null, it.first) }
        }
    }
}
