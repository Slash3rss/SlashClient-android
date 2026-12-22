package pl.slashclient.launcher

import java.math.BigInteger
import java.security.InvalidKeyException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.text.Normalizer
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.json.JSONObject

/** A device's key for the chat; both halves as base64 DER, as the launcher on a PC writes them. */
class DeviceKey(val device: String, val publicKey: String, val privateKey: String)

class PublicDevice(val device: String, val pub: String)

/** A message key wrapped later for one more device of the account, by device `by` that could open it. */
class ExtraWrap(val by: String, val pub: String, val iv: String, val ct: String)

/** How to open a picture's bytes, and how big it is: what its message carries. */
class ImageKey(val key: ByteArray, val iv: ByteArray, val type: String, val w: Int, val h: Int)

private val random = SecureRandom()
private fun ByteArray.b64() = Base64.getEncoder().encodeToString(this)
private fun String.unb64() = Base64.getDecoder().decode(this)
private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }
internal fun bytes(n: Int) = ByteArray(n).also(random::nextBytes)

/**
 * End-to-end encryption of the chat, byte for byte the same as on a PC (src/main/chatCrypto.ts has the whole picture):
 * a message is encrypted once with a fresh key, and that key is wrapped for every device that may read it.
 */
object ChatCrypto {
    const val PREFIX = "e2e1:"
    private val SPKI = "MCowBQYDK2VuAyEA".unb64()
    private val PKCS8 = "MC4CAQAwBQYDK2VuBCIEIA==".unb64()

    fun newKey(): DeviceKey {
        val priv = bytes(32)
        val base = ByteArray(32).also { it[0] = 9 }
        return DeviceKey(hex(bytes(12)), (SPKI + x25519(priv, base)).b64(), (PKCS8 + priv).b64())
    }

    private fun raw(der: String, head: ByteArray): ByteArray {
        val b = der.unb64()
        if (b.size != head.size + 32 || !b.copyOf(head.size).contentEquals(head)) throw InvalidKeyException("not X25519")
        return b.copyOfRange(head.size, b.size)
    }

    /** The phone's own X25519 (Android 12 and later), or else ours. */
    internal fun x25519(priv: ByteArray, pub: ByteArray): ByteArray = try {
        val keys = KeyFactory.getInstance("XDH")
        KeyAgreement.getInstance("XDH").run {
            init(keys.generatePrivate(PKCS8EncodedKeySpec(PKCS8 + priv)))
            doPhase(keys.generatePublic(X509EncodedKeySpec(SPKI + pub)), true)
            generateSecret()
        }
    } catch (e: Exception) {
        ladder(priv, pub)
    }

    private val P = BigInteger.ONE.shiftLeft(255) - BigInteger.valueOf(19)
    private val A24 = BigInteger.valueOf(121665)

    /** RFC 7748's Montgomery ladder. */
    internal fun ladder(priv: ByteArray, pub: ByteArray): ByteArray {
        val k = priv.clone()
        k[0] = (k[0].toInt() and 248).toByte()
        k[31] = (k[31].toInt() and 127 or 64).toByte()
        val x1 = BigInteger(1, pub.reversedArray()).clearBit(255).mod(P)
        var x2 = BigInteger.ONE; var z2 = BigInteger.ZERO
        var x3 = x1; var z3 = BigInteger.ONE
        var swapped = false
        for (t in 254 downTo 0) {
            val bit = k[t / 8].toInt() shr (t % 8) and 1 == 1
            if (bit != swapped) { val x = x2; x2 = x3; x3 = x; val z = z2; z2 = z3; z3 = z }
            swapped = bit
            val a = x2 + z2; val b = x2 - z2
            val aa = a * a % P; val bb = b * b % P
            val e = aa - bb
            val da = (x3 - z3) * a % P; val cb = (x3 + z3) * b % P
            x3 = (da + cb).pow(2).mod(P)
            z3 = x1 * (da - cb).pow(2).mod(P) % P
            x2 = aa * bb % P
            z2 = (e * (aa + A24 * e)).mod(P)
        }
        if (swapped) { x2 = x3; z2 = z3 }
        val out = (x2 * z2.modPow(P - BigInteger.TWO, P)).mod(P)
        // a public key made to give everybody the same secret
        if (out.signum() == 0) throw InvalidKeyException("weak key")
        val big = out.toByteArray()
        return ByteArray(32) { i -> if (i < big.size) big[big.size - 1 - i] else 0 }
    }

    private fun hmac(key: ByteArray) = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }

    /** HKDF-SHA256 with no salt, 32 bytes. */
    internal fun wrapKey(own: DeviceKey, pub: String, info: String): ByteArray {
        val shared = x25519(raw(own.privateKey, PKCS8), raw(pub, SPKI))
        return hmac(hmac(ByteArray(32)).doFinal(shared)).doFinal(info.toByteArray() + 1)
    }

    private fun gcm(mode: Int, key: ByteArray, iv: ByteArray, data: ByteArray, aad: ByteArray?): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        if (aad != null) updateAAD(aad)
        doFinal(data)
    }

    internal fun seal(key: ByteArray, data: ByteArray, aad: String, iv: ByteArray = bytes(12)): JSONObject =
        JSONObject().put("iv", iv.b64()).put("ct", gcm(Cipher.ENCRYPT_MODE, key, iv, data, aad.toByteArray()).b64())

    internal fun open(key: ByteArray, iv: String, ct: String, aad: String) = gcm(Cipher.DECRYPT_MODE, key, iv.unb64(), ct.unb64(), aad.toByteArray())

    fun isEncrypted(text: String) = text.startsWith(PREFIX)

    private fun parse(text: String) = JSONObject(String(text.substring(PREFIX.length).unb64()))

    /** What `f` gives, or null when the envelope (from the server, so anything) is not a good one. */
    private inline fun <T> orNull(f: () -> T): T? = try { f() } catch (e: Exception) { null }

    /** The public key the envelope says its sender's device has; it opens the message only together with that device's private key. */
    fun senderKey(text: String) = orNull { parse(text).getString("pub") }

    fun envelopeDevices(text: String): Set<String> = orNull { parse(text).getJSONObject("keys").keys().asSequence().toSet() } ?: emptySet()

    /** The message key for this device: from its own wrap in the envelope, or else from one handed over to it later. */
    fun messageKey(text: String, own: DeviceKey, aad: String, extra: ExtraWrap? = null): ByteArray? =
        orNull {
            val e = parse(text)
            val from = e.getString("from")
            val w = e.getJSONObject("keys").getJSONObject(own.device)
            open(wrapKey(own, e.getString("pub"), "slashclient-chat-v1|$from|${own.device}"), w.getString("iv"), w.getString("ct"), aad).takeIf { it.size == 32 }
        } ?: extra?.let { x -> orNull { open(wrapKey(own, x.pub, "slashclient-chat-rewrap-v1|${x.by}|${own.device}"), x.iv, x.ct, aad).takeIf { it.size == 32 } } }

    fun openWithKey(text: String, key: ByteArray, aad: String): String? = orNull { parse(text).let { String(open(key, it.getString("iv"), it.getString("ct"), aad)) } }

    fun rewrap(key: ByteArray, own: DeviceKey, to: PublicDevice, aad: String): ExtraWrap {
        val s = seal(wrapKey(own, to.pub, "slashclient-chat-rewrap-v1|${own.device}|${to.device}"), key, aad)
        return ExtraWrap(own.device, own.publicKey, s.getString("iv"), s.getString("ct"))
    }

    /** A short code of a device's key ("3FA2 91C0 77DE 0B14"), to compare on two devices. */
    fun fingerprint(publicKey: String) =
        hex(MessageDigest.getInstance("SHA-256").digest("slashclient-device|$publicKey".toByteArray())).take(16).uppercase().chunked(4).joinToString(" ")

    /** `aad` names the conversation, so the server cannot move the message to another one unnoticed. */
    fun encrypt(text: String, own: DeviceKey, devices: List<PublicDevice>, aad: String): String {
        val key = bytes(32)
        val keys = JSONObject()
        for (d in devices) keys.put(d.device, seal(wrapKey(own, d.pub, "slashclient-chat-v1|${own.device}|${d.device}"), key, aad))
        return PREFIX + seal(key, text.toByteArray(), aad).put("from", own.device).put("pub", own.publicKey).put("keys", keys).toString().toByteArray().b64()
    }

    // ---- pictures: the bytes with their own key, and that key in the message (chatImages.ts)

    fun sealImage(jpeg: ByteArray, w: Int, h: Int): Pair<ByteArray, ImageKey> {
        val k = ImageKey(bytes(32), bytes(12), "image/jpeg", w, h)
        return gcm(Cipher.ENCRYPT_MODE, k.key, k.iv, jpeg, null) to k
    }

    fun openImage(blob: ByteArray, k: ImageKey) = gcm(Cipher.DECRYPT_MODE, k.key, k.iv, blob, null)

    fun keyText(k: ImageKey) = JSONObject().put("v", 1).put("key", k.key.b64()).put("iv", k.iv.b64()).put("type", k.type).put("w", k.w).put("h", k.h).toString()

    fun parseKey(text: String): ImageKey? = orNull {
        val j = JSONObject(text)
        fun side(name: String) = j.optInt(name).takeIf { it in 1..16384 } ?: 0
        ImageKey(j.getString("key").unb64(), j.getString("iv").unb64(), j.getString("type"), side("w"), side("h"))
            .takeIf { j.getInt("v") == 1 && it.key.size == 32 && it.iv.size == 12 && it.type in setOf("image/jpeg", "image/png") }
    }

    // ---- the key's backup, sealed with the chat password (chatBackup.ts)

    /** Why something about the chat's keys did not work, in one word; ChatKeys.refused() says it to the player. */
    class Refused(val why: String) : Exception(why)

    private val COMMON = setOf("1234567890", "0123456789", "qwertyuiop", "password123", "haslo12345", "minecraft1", "minecraft123", "slashclient", "zaq12wsxcde", "1qaz2wsx3edc", "qwerty1234", "asdfghjkl1")

    /** The same letters typed on another device give the same bytes. */
    private fun nfkc(password: String) = Normalizer.normalize(password, Normalizer.Form.NFKC)

    fun passwordProblem(password: String): String? {
        val pw = nfkc(password)
        val lower = pw.lowercase()
        val long = pw.codePointCount(0, pw.length)
        val letters = "a-ząćęłńóśźż"
        return when {
            long < 10 -> "too_short"
            pw.length > 256 -> "too_long"
            lower.replace(Regex("[\\s!._-]+"), "") in COMMON -> "too_common"
            lower.codePoints().distinct().count() < 5 -> "too_simple"
            long < 14 && listOf("[$letters]", "[0-9]", "[^0-9$letters]").count { Regex(it).containsMatchIn(lower) } < 2 -> "too_simple"
            else -> null
        }
    }

    private fun backupAad(account: String, device: String) = "slashclient-chat-backup-v1|$account|$device"

    fun sealBackup(key: DeviceKey, password: String, account: String, n: Int = 1 shl 17): String {
        val salt = bytes(16)
        val plain = JSONObject().put("publicKey", key.publicKey).put("privateKey", key.privateKey).toString()
        return seal(scrypt(nfkc(password).toByteArray(), salt, n, 8, 1), plain.toByteArray(), backupAad(account, key.device))
            .put("v", 1).put("kdf", "scrypt").put("N", n).put("r", 8).put("p", 1).put("salt", salt.b64()).put("device", key.device).toString()
    }

    fun openBackup(blob: String, password: String, account: String): DeviceKey {
        val b = orNull { JSONObject(blob) } ?: throw Refused("bad_backup")
        val n = b.optInt("N"); val r = b.optInt("r"); val p = b.optInt("p")
        // the server's numbers are not trusted: a huge one would hang the phone
        if (b.optInt("v") != 1 || b.optString("kdf") != "scrypt" || n !in (1 shl 14)..(1 shl 20) || n and (n - 1) != 0 || r !in 1..32 || p !in 1..16 || n.toLong() * r * p > 1 shl 22) throw Refused("bad_backup")
        if (password.isEmpty()) throw Refused("wrong_password")
        val salt = orNull { b.getString("salt").unb64() } ?: throw Refused("bad_backup")
        val kek = scrypt(nfkc(password).toByteArray(), salt, n, r, p)
        val plain = orNull { open(kek, b.getString("iv"), b.getString("ct"), backupAad(account, b.getString("device"))) } ?: throw Refused("wrong_password")
        return JSONObject(String(plain)).let { DeviceKey(b.getString("device"), it.getString("publicKey"), it.getString("privateKey")) }
    }

    /** RFC 7914; Android has none. 32 bytes. */
    internal fun scrypt(password: ByteArray, salt: ByteArray, n: Int, r: Int, p: Int): ByteArray {
        val mac = hmac(password)
        fun pbkdf2(salt: ByteArray, size: Int): ByteArray {
            var out = ByteArray(0)
            var i = 0
            while (out.size < size) out += mac.doFinal(salt + byteArrayOf(0, 0, (++i shr 8).toByte(), i.toByte()))
            return out.copyOf(size)
        }
        val words = 32 * r
        val v = try { IntArray(n * words) } catch (e: OutOfMemoryError) { throw Refused("no_memory") }
        val b = pbkdf2(salt, p * words * 4)
        val x = IntArray(words)
        val y = IntArray(words)
        val s = IntArray(16)
        val z = IntArray(16)
        fun turn(a: Int, b: Int, c: Int, d: Int) {
            z[b] = z[b] xor Integer.rotateLeft(z[a] + z[d], 7)
            z[c] = z[c] xor Integer.rotateLeft(z[b] + z[a], 9)
            z[d] = z[d] xor Integer.rotateLeft(z[c] + z[b], 13)
            z[a] = z[a] xor Integer.rotateLeft(z[d] + z[c], 18)
        }
        fun mix() {
            System.arraycopy(x, words - 16, s, 0, 16)
            for (i in 0 until 2 * r) {
                for (j in 0 until 16) { s[j] = s[j] xor x[i * 16 + j]; z[j] = s[j] }
                repeat(4) {
                    turn(0, 4, 8, 12); turn(5, 9, 13, 1); turn(10, 14, 2, 6); turn(15, 3, 7, 11)
                    turn(0, 1, 2, 3); turn(5, 6, 7, 4); turn(10, 11, 8, 9); turn(15, 12, 13, 14)
                }
                for (j in 0 until 16) s[j] += z[j]
                System.arraycopy(s, 0, y, (i / 2 + if (i % 2 == 0) 0 else r) * 16, 16)
            }
            System.arraycopy(y, 0, x, 0, words)
        }
        val ints = java.nio.ByteBuffer.wrap(b).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        for (part in 0 until p) {
            ints.position(part * words)
            ints.get(x)
            for (i in 0 until n) { System.arraycopy(x, 0, v, i * words, words); mix() }
            for (i in 0 until n) {
                val at = (x[words - 16] and (n - 1)) * words
                for (j in 0 until words) x[j] = x[j] xor v[at + j]
                mix()
            }
            ints.position(part * words)
            ints.put(x)
        }
        return pbkdf2(b, 32)
    }
}
