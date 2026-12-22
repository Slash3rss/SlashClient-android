package pl.slashclient.launcher

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import kotlin.concurrent.thread
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ServersTest {
    private fun bytes(write: DataOutputStream.() -> Unit) = ByteArrayOutputStream().also { DataOutputStream(it).write() }.toByteArray()
    private fun ByteArray.count(s: String) = String(this, Charsets.ISO_8859_1).split(s).size - 1

    /** Written by the game itself: two servers with fields we do not know, one with its picture. */
    private val real = javaClass.getResource("/servers.dat")!!.readBytes()

    @Test
    fun serverJoinsTheGamesOwnFileAndNothingElseChanges() {
        val new = ServerFile.add(real, "Żółw", "żółw.pl")!!
        // the type and the name of the list, then how many
        val head = 3 + 1 + 2 + "servers".length + 1
        assertEquals(real[head + 3] + 1, new[head + 3].toInt())
        assertArrayEquals(real.copyOfRange(head + 4, real.size - 1), new.copyOfRange(head + 4, real.size - 1))
        assertEquals(0, new.last().toInt())
        assertEquals(1, String(new).split("żółw.pl").size - 1)
        assertNull("the second time it is there", ServerFile.add(new, "x", "Żółw.pl:25565"))
        // and once more, after ours
        assertEquals(real[head + 3] + 2, ServerFile.add(new, "b", "b.pl")!![head + 3].toInt())
    }

    @Test
    fun hiddenServerIsShownAgain() {
        fun file(hidden: Int) = bytes {
            writeByte(10); writeUTF("")
            writeByte(3); writeUTF("unknown"); writeInt(7)
            writeByte(9); writeUTF("servers"); writeByte(10); writeInt(1)
            writeByte(1); writeUTF("hidden"); writeByte(hidden)
            writeByte(10); writeUTF("mod"); writeByte(11); writeUTF("a"); writeInt(2); writeLong(5); writeByte(0)
            writeByte(8); writeUTF("ip"); writeUTF("Skyup.pl")
            writeByte(0); writeByte(0)
        }
        assertArrayEquals(file(0), ServerFile.add(file(1), "SkyUp", "skyup.pl"))
        assertNull(ServerFile.add(file(0), "SkyUp", "skyup.pl"))
        assertEquals(1, ServerFile.add(file(0), "x", "x.pl")!!.count("unknown"))
    }

    @Test
    fun emptyAndBrokenFiles() {
        val first = ServerFile.add(null, "A", "a.pl")!!
        assertNull(ServerFile.add(first, "A", "a.pl"))
        // the game writes an empty list with the type "nothing"
        val none = bytes { writeByte(10); writeUTF(""); writeByte(9); writeUTF("servers"); writeByte(0); writeInt(0); writeByte(0) }
        assertArrayEquals(first, ServerFile.add(none, "A", "a.pl"))
        assertArrayEquals(first, ServerFile.add(bytes { writeByte(10); writeUTF(""); writeByte(0) }, "A", "a.pl"))
        for (cut in listOf(1, 5, 20, real.size / 2, real.size - 1)) assertThrows(Problem::class.java) { ServerFile.add(real.copyOf(cut), "A", "a.pl") }
    }

    @Test
    fun dnsAnswersAreRead() {
        val q = Dns.question(7, "_minecraft._tcp.skyup.pl", Dns.SRV)
        fun answer(vararg parts: ByteArray) = q.copyOf().also { it[7] = parts.size.toByte() } + parts.reduce { a, b -> a + b }
        // "skyup.pl" is in the question, after the header and two parts of the name
        val zone = 12 + 11 + 5
        fun srv(priority: Int, port: Int, name: String) = bytes {
            writeShort(0xc00c); writeShort(33); writeShort(1); writeInt(60); writeShort(6 + 1 + name.length + 2)
            writeShort(priority); writeShort(0); writeShort(port); writeByte(name.length); writeBytes(name); writeShort(0xc000 or zone)
        }
        assertEquals("_eu.skyup.pl" to 25577, Dns.srv(answer(srv(10, 1, "b"), srv(5, 25577, "_eu"))))
        assertNull(Dns.srv(q))
        val a = answer(bytes { writeShort(0xc00c); writeShort(1); writeShort(1); writeInt(60); writeShort(4); write(byteArrayOf(1, 2, 3, 4)) })
        assertEquals("1.2.3.4", Dns.addresses(a, "x").single().hostAddress)
        // cut short, and a name that leads to itself
        assertNull(Dns.srv(answer(srv(1, 1, "b")).dropLast(4).toByteArray()))
        assertNull(Dns.srv(q.copyOf().also { it[7] = 1 } + bytes { writeShort(0xc000 or q.size) }))
    }

    @Test
    fun serverIsAskedLikeTheGameDoes() {
        val json = """{"version":{"name":"§a26.4","protocol":1},"players":{"online":3,"max":500},"description":{"text":"","extra":[{"text":"Sky","color":"aqua","bold":true},"§cUP\n§rx"]}}"""
        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread {
                server.accept().use { s ->
                    val i = DataInputStream(s.getInputStream())
                    i.readFully(ByteArray(i.read())) // hello
                    i.readFully(ByteArray(i.read())) // the question
                    val text = json.toByteArray()
                    val body = bytes { writeByte(0); writeByte(text.size and 0x7f or 0x80); writeByte(text.size shr 7); write(text) }
                    s.getOutputStream().write(bytes { writeByte(body.size and 0x7f or 0x80); writeByte(body.size shr 7); write(body) })
                }
            }
            val status = Status.of("127.0.0.1:${server.localPort}", emptyList())
            assertEquals("26.4", status.version)
            assertEquals(3 to 500, status.players to status.most)
            assertEquals(listOf("Sky", "UP\n", "x"), status.motd.map { it.text })
            assertEquals(listOf(0x55FFFF, 0xFF5555, null), status.motd.map { it.color })
            assertTrue(status.motd[0].bold && !status.motd[1].bold)
        }
    }

    @Test
    fun lastPlaceIsTheLaterOne() {
        val dir = Files.createTempDirectory("place").toFile()
        assertNull(LastPlace.of(dir))
        val now = System.currentTimeMillis() / 1000 * 1000
        fun world(name: String, at: Long) = File(dir, "saves/$name/level.dat").let { it.parentFile!!.mkdirs(); it.writeText("x"); it.setLastModified(at) }
        world("Stary", now - 3_600_000)
        assertEquals("Stary", LastPlace.of(dir)!!.world)
        File(dir, "logs").mkdirs()
        // joined at 23:59:50, twenty minutes before the end of the log
        File(dir, "logs/latest.log").run {
            writeText("[23:59:50] [Render thread/INFO]: Connecting to skyup.pl, 25565\n[00:01:00] [Render thread/INFO]: [CHAT] <x> [00:01:00] [a]: Connecting to evil.pl, 25565\n  at stack\n[00:19:50] [Render thread/INFO]: Stopping!\n")
            setLastModified(now)
        }
        assertEquals(listOf("--quickPlayMultiplayer", "skyup.pl"), LastPlace.of(dir)!!.arguments)
        world("Nowy", now - 600_000)
        assertEquals(listOf("--quickPlaySingleplayer", "Nowy"), LastPlace.of(dir)!!.arguments)
    }

    @Test
    fun playersInParts() {
        val day = 86_400_000L
        assertEquals(listOf(0f, 15f, 30f), Servers.bars(listOf(1L to 99, day + 1 to 10, day + 2 to 20, 3 * day to 30), 3 * day, 3 * day, 3).let { listOf(0f) + it.drop(1) })
    }
}
