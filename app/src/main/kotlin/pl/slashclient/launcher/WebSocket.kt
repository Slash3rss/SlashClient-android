package pl.slashclient.launcher

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.util.Base64
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** A live connection to a server (RFC 6455). Android has no WebSocket of its own, and a library for one connection is a lot. */
class WebSocket(private val url: String, private val onBytes: (ByteArray) -> Unit = {}, private val onText: (String) -> Unit) {
    @Volatile private var socket: Socket? = null
    @Volatile private var closed = false
    /** Why the server closed the connection, when it said. */
    var reason = ""
        private set

    /** Connects, sends `hello` and reads until the end; returns the server's close code, 1006 when there was none. */
    fun run(hello: String): Int {
        val at = URI(url)
        val tls = at.scheme == "https"
        val port = if (at.port > 0) at.port else if (tls) 443 else 80
        val plain = Socket()
        socket = plain
        try {
            if (closed) return 1006
            plain.connect(InetSocketAddress(at.host, port), 15_000)
            // the server pings every 30 s: a phone that changed networks notices by the silence
            plain.soTimeout = 75_000
            // a player's steps in a friend's world must not wait for more to send
            plain.tcpNoDelay = true
            val s = if (!tls) plain else (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, at.host, port, true).apply {
                this as SSLSocket
                // a bare TLS socket checks the certificate but not whose it is
                sslParameters = sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                startHandshake()
            }
            socket = s
            if (closed) return 1006
            val input = DataInputStream(s.getInputStream().buffered())
            val key = Base64.getEncoder().encodeToString(bytes(16))
            val host = if (at.port > 0) "${at.host}:$port" else at.host
            s.getOutputStream().write("GET ${at.path} HTTP/1.1\r\nHost: $host\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n".toByteArray())
            val head = generateSequence { line(input).ifEmpty { null } }.take(100).toList()
            val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest("${key}258EAFA5-E914-47DA-95CA-C5AB0DC85B11".toByteArray()))
            if (head.firstOrNull()?.split(' ')?.getOrNull(1) != "101" || head.none { it.substringBefore(':').equals("Sec-WebSocket-Accept", true) && it.substringAfter(':').trim() == accept }) throw IOException("no WebSocket: ${head.firstOrNull()}")
            send(hello)
            return read(input)
        } finally {
            socket?.close()
            plain.close()
        }
    }

    private fun line(input: DataInputStream): String {
        val out = StringBuilder()
        while (out.length < 8192) {
            val c = input.readUnsignedByte()
            if (c == '\n'.code) return out.toString().trimEnd('\r')
            out.append(c.toChar())
        }
        throw IOException("long header")
    }

    private fun read(input: DataInputStream): Int {
        val message = ByteArrayOutputStream()
        var text = true
        while (true) {
            val first = input.readUnsignedByte()
            val second = input.readUnsignedByte()
            val size = when (val n = second and 127) { 126 -> input.readUnsignedShort().toLong(); 127 -> input.readLong(); else -> n.toLong() }
            if (second and 128 != 0 || size < 0 || size + message.size() > MAX) throw IOException("bad frame")
            val data = ByteArray(size.toInt()).also(input::readFully)
            when (first and 15) {
                0, 1, 2 -> {
                    if (first and 15 != 0) text = first and 15 == 1
                    message.write(data)
                    if (first and 128 != 0) {
                        if (text) onText(String(message.toByteArray())) else onBytes(message.toByteArray())
                        message.reset()
                    }
                }
                8 -> {
                    if (data.size < 2) return 1005
                    reason = String(data, 2, data.size - 2)
                    return (data[0].toInt() and 255 shl 8) or (data[1].toInt() and 255)
                }
                9 -> frame(10, data)
            }
        }
    }

    /** Not from the screen's thread. */
    fun send(text: String) = frame(1, text.toByteArray())
    fun send(data: ByteArray) = frame(2, data)

    @Synchronized
    private fun frame(kind: Int, data: ByteArray) {
        val head = when {
            data.size < 126 -> byteArrayOf((128 or kind).toByte(), (128 or data.size).toByte())
            data.size < 65536 -> byteArrayOf((128 or kind).toByte(), (128 or 126).toByte(), (data.size shr 8).toByte(), data.size.toByte())
            else -> throw IOException("too long")
        }
        val mask = bytes(4)
        socket?.getOutputStream()?.run {
            write(head + mask + ByteArray(data.size) { (data[it].toInt() xor mask[it % 4].toInt()).toByte() })
            flush()
        }
    }

    fun close() {
        closed = true
        try { socket?.close() } catch (e: IOException) { /* gone already */ }
    }

    private companion object { const val MAX = 16 shl 20 }
}
