package pl.slashclient.launcher

import java.util.Base64
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Against what the PC's own code sealed (node tools/znajomi.mjs vectors). */
class ChatCryptoTest {
    private val v = JSONObject(javaClass.getResource("/chat-vectors.json")!!.readText())
    private fun key(name: String) = v.getJSONObject(name).let { DeviceKey(it.getString("device"), it.getString("publicKey"), it.getString("privateKey")) }
    private fun b(text: String) = Base64.getDecoder().decode(text)
    private val ala = key("ala")
    private val ola = key("ola")
    private val other = key("other")
    private val text = v.getString("text")
    private val aad = v.getString("aad")
    private val sealed = v.getString("sealed")

    @Test
    fun opensWhatAPcSealed() {
        for (own in listOf(ala, ola)) assertEquals(text, ChatCrypto.openWithKey(sealed, ChatCrypto.messageKey(sealed, own, aad)!!, aad))
        assertNull(ChatCrypto.messageKey(sealed, other, aad))
        assertNull("another conversation", ChatCrypto.messageKey(sealed, ola, "u1|u3"))
        assertEquals(ala.publicKey, ChatCrypto.senderKey(sealed))
        assertEquals(setOf(ala.device, ola.device), ChatCrypto.envelopeDevices(sealed))
        assertEquals(v.getString("fingerprint"), ChatCrypto.fingerprint(ala.publicKey))
        val x = v.getJSONObject("extra").let { ExtraWrap(it.getString("by"), it.getString("pub"), it.getString("iv"), it.getString("ct")) }
        assertArrayEquals(b(v.getString("key")), ChatCrypto.messageKey(sealed, other, aad, x))
        assertNull(ChatCrypto.messageKey("e2e1:AAAA", ola, aad))
    }

    /** With the same key and iv, the phone writes the very bytes a PC wrote. */
    @Test
    fun sealsTheSameBytes() {
        val e = JSONObject(String(b(sealed.removePrefix(ChatCrypto.PREFIX))))
        val key = b(v.getString("key"))
        assertEquals(e.getString("ct"), ChatCrypto.seal(key, text.toByteArray(), aad, b(e.getString("iv"))).getString("ct"))
        val w = e.getJSONObject("keys").getJSONObject(ola.device)
        val wrap = ChatCrypto.wrapKey(ala, ola.publicKey, "slashclient-chat-v1|${ala.device}|${ola.device}")
        assertEquals(w.getString("ct"), ChatCrypto.seal(wrap, key, aad, b(w.getString("iv"))).getString("ct"))
        fun fields(text: String) = JSONObject(text).let { j -> j.keys().asSequence().associateWith { j.get(it) } }
        assertEquals(fields(v.getString("imageText")), fields(ChatCrypto.keyText(ChatCrypto.parseKey(v.getString("imageText"))!!)))
    }

    /** Phones before Android 12 have no X25519 of their own. */
    @Test
    fun ownX25519IsThePlatforms() {
        fun h(s: String) = ByteArray(32) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        // RFC 7748, 5.2
        assertArrayEquals(h("c3da55379de9c6908e94ea4df28d084f32eccf03491c71f754b4075577a28552"), ChatCrypto.ladder(h("a546e36bf0527c9d3b16154b82465edd62144c0ac1fc5a18506a2244ba449ac4"), h("e6db6867583030db3594c1a424b15f7c726624ec26b3353b10a903a6d0ab1c4c")))
        repeat(20) {
            val a = bytes(32)
            val p = ChatCrypto.ladder(bytes(32), ByteArray(32).also { it[0] = 9 })
            assertArrayEquals(ChatCrypto.x25519(a, p), ChatCrypto.ladder(a, p))
        }
        assertThrows(java.security.InvalidKeyException::class.java) { ChatCrypto.ladder(bytes(32), ByteArray(32)) }
    }

    @Test
    fun opensThePictureAndTheBackupOfAPc() {
        assertArrayEquals(b(v.getString("picture")), ChatCrypto.openImage(b(v.getString("blob")), ChatCrypto.parseKey(v.getString("imageText"))!!))
        assertNull(ChatCrypto.parseKey("{\"v\":1}"))
        val blob = v.getString("backup")
        assertEquals(ala.privateKey, ChatCrypto.openBackup(blob, v.getString("password"), v.getString("account")).privateKey)
        for ((password, account) in listOf("Zazolc 2026" to v.getString("account"), v.getString("password") to "u2"))
            assertEquals("wrong_password", assertThrows(ChatCrypto.Refused::class.java) { ChatCrypto.openBackup(blob, password, account) }.why)
        assertEquals("bad_backup", assertThrows(ChatCrypto.Refused::class.java) { ChatCrypto.openBackup(JSONObject(blob).put("N", 1 shl 24).toString(), "x", "u1") }.why)
        assertEquals(ola.privateKey, ChatCrypto.openBackup(ChatCrypto.sealBackup(ola, "Haslo 12345", "u1", 1 shl 14), "Haslo 12345", "u1").privateKey)
        val rules = v.getJSONObject("passwords")
        for (p in rules.keys()) assertEquals(p, rules.getString(p), ChatCrypto.passwordProblem(p).orEmpty())
    }

    @Test
    fun gifsOnlyFromTheTwoProviders() {
        fun message(url: String) = "[GIF] kot\nslashgif:" + JSONObject().put("v", 1).put("w", 200).put("h", 100).put("a", url)
        assertEquals("https://media2.giphy.com/x.gif" to 2f, gif(message("https://media2.giphy.com/x.gif")))
        assertNull(gif(message("https://media.giphy.com.example.com/x.gif")))
        assertNull(gif("[GIF] kot\nslashgif:nic"))
        assertNull(gif("kot"))
    }

    @Test
    fun comesBackSoonerAtFirst() {
        repeat(50) {
            assertTrue(Social.retryDelay(0) in 1000..5000)
            assertTrue(Social.retryDelay(40) in 42_000..78_000)
        }
        assertFalse(ChatCrypto.isEncrypted("cześć"))
    }
}
