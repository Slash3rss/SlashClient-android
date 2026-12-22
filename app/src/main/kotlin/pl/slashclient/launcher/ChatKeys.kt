package pl.slashclient.launcher

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

class Device(val id: String, val pub: String, val name: String, val createdAt: Long, val seenAt: Long, val handover: String, val own: Boolean) {
    val code = ChatCrypto.fingerprint(pub)
}

/** What "Chat encryption" shows. `sharing`: how many messages were handed over so far, by device. */
class KeysView(
    val supported: Boolean, val code: String, val devices: List<Device>, val backupSince: Long?, val unlocked: Boolean, val revoked: Boolean,
    val sharing: Map<String, Int>, val reading: Boolean, val pending: List<Device>,
)

/** Which part of which message: `kind` is m (a friend) or g (a group), `field` text or image. */
class Ref(val kind: String, val id: Long, val field: String) {
    fun of(device: String) = "$device|$kind$id:$field"
}

class Opened(val text: String, val verified: Boolean)

/**
 * The chat's history on more than one device, the same as on a PC (src/main/chatKeys.ts): the player says yes to each
 * new device, and the one that can read the history wraps its keys for the new one; or a backup with a password.
 */
class ChatKeys(private val social: Social) {
    private class Backup(val device: String, val pub: String, val blob: String, val since: Long)
    private class Server(val devices: List<Device>, val backup: Backup?, val past: Set<String>, val perWrap: Int, val perPage: Int, val days: Int)

    private val wraps = ConcurrentHashMap<String, ExtraWrap>()
    private val loaded = HashMap<String, Long>()
    @Volatile private var server: Server? = null
    @Volatile private var backupKey: DeviceKey? = null
    private val progress = ConcurrentHashMap<String, Int>()
    private val sharer = Executors.newSingleThreadExecutor { Thread(it, "history").apply { isDaemon = true } }
    @Volatile var revoked = false
    private var failures = 0
    private var until = 0L

    fun reset() {
        wraps.clear()
        synchronized(loaded) { loaded.clear() }
        server = null
        backupKey = null
        revoked = false
    }

    /** The keys that may open a message here: this phone's, its older ones, and the backup's once opened. */
    private fun ring() = listOf(social.key()) + social.retired() + listOfNotNull(backupKey)

    private fun key(text: String, aad: String, ref: Ref) = ring().firstNotNullOfOrNull { ChatCrypto.messageKey(text, it, aad, wraps[ref.of(it.device)]) }

    fun open(text: String, aad: String, ref: Ref) = key(text, aad, ref)?.let { ChatCrypto.openWithKey(text, it, aad) }

    /** The same, and whether it surely comes from `from`: sealed with a key of one of their devices, and handed over, if it was, by one of ours. */
    fun openVerified(text: String, aad: String, from: String, senders: Set<String>, ref: Ref): Opened? {
        val ring = ring()
        val s = server
        val own = ring.map { it.publicKey }.toSet() + s?.devices.orEmpty().map { it.pub } + listOfNotNull(s?.backup?.pub) + s?.past.orEmpty()
        for (k in ring) {
            val extra = wraps[ref.of(k.device)]
            val direct = ChatCrypto.messageKey(text, k, aad)
            val key = direct ?: extra?.let { ChatCrypto.messageKey(text, k, aad, it) } ?: continue
            val plain = ChatCrypto.openWithKey(text, key, aad) ?: return null
            val sender = ChatCrypto.senderKey(text)
            return Opened(plain, (sender in senders || from == social.me() && sender in own) && (direct != null || extra!!.pub in own))
        }
        return null
    }

    private fun pending(): List<Device> {
        val s = server ?: return emptyList()
        val mine = shares().map { it.getString("device") }
        return s.devices.filter { !it.own && it.handover == "pending" && it.id !in mine && it.createdAt > System.currentTimeMillis() - s.days * 86_400_000L }
    }

    fun view(): KeysView {
        val shares = shares()
        return KeysView(
            server != null, ChatCrypto.fingerprint(social.key().publicKey), server?.devices.orEmpty(), server?.backup?.since, backupKey != null, revoked,
            shares.associate { it.getString("device") to (progress[it.getString("device")] ?: it.getInt("done")) }, shares.any { it.optBoolean("own") }, pending(),
        )
    }

    /** The devices, the backup and what was handed over to this phone, asked again; an older server has none of it. */
    @Synchronized
    fun refresh() {
        if (social.me() == null) return
        val j = try {
            social.call("GET", "/v1/chat-keys")
        } catch (e: SocialError) {
            if (e.status != 404) throw e
            server = null
            return social.keysChanged(false)
        }
        val own = social.key().device
        val limits = j.optJSONObject("limits") ?: JSONObject()
        server = Server(
            j.getJSONArray("devices").objects().map { Device(it.getString("device"), it.getString("pub"), it.optString("name"), it.optLong("createdAt"), it.optLong("lastSeen"), it.optString("handover"), it.getString("device") == own) },
            j.optJSONObject("backup")?.let { Backup(it.getString("device"), it.getString("pub"), it.getString("blob"), it.optLong("createdAt")) },
            j.optJSONArray("past")?.strings().orEmpty().toSet(), limits.optInt("wrapsPerRequest", 200), limits.optInt("historyPerRequest", 200), limits.optInt("handoverDays", 30),
        )
        if (backupKey != null && server?.backup?.device != backupKey?.device) backupKey = null
        val before = wraps.size
        loadWraps(own)
        backupKey?.let { loadWraps(it.device) }
        social.keysChanged(wraps.size != before)
        resume()
    }

    private fun loadWraps(device: String) = synchronized(loaded) {
        var after = loaded[device] ?: 0L
        while (true) {
            val res = try {
                social.call("GET", "/v1/chat-keys/wraps?device=$device&after=$after")
            } catch (e: SocialError) {
                if (e.status == 404) return@synchronized else throw e
            }
            for (w in res.getJSONArray("wraps").objects()) {
                wraps[Ref(w.getString("kind"), w.getLong("id"), w.getString("field")).of(device)] = ExtraWrap(w.getString("by"), w.getString("pub"), w.getString("iv"), w.getString("ct"))
                after = maxOf(after, w.getLong("seq"))
            }
            loaded[device] = after
            if (res.isNull("next")) return@synchronized
        }
    }

    // ---- handing the history over; to whom is kept on the phone, with the key the player saw the code of

    private fun shares() = social.me().let { me -> social.shares().filter { it.getString("account") == me } }

    private fun saveShare(t: JSONObject, remove: Boolean = false) = social.saveShares { list ->
        list.filter { it.getString("account") != t.getString("account") || it.getString("device") != t.getString("device") } + if (remove) emptyList() else listOf(t)
    }

    private fun share(device: String, pub: String, extra: String? = null) {
        val t = JSONObject().put("account", social.me()).put("device", device).put("pub", pub).put("cursor", "m0").put("done", 0)
        if (extra != null) t.put(extra, true)
        saveShare(t)
        resume()
    }

    /** One after another, in the background; what did not finish goes on after the next refresh. */
    private fun resume() {
        sharer.execute {
            while (server != null) {
                val next = shares().firstOrNull() ?: break
                try {
                    shareTo(next)
                } catch (e: SocialError) {
                    if (e.status != 404) break
                    saveShare(next, true)
                } catch (e: Exception) {
                    System.err.println("SlashClient history: $e")
                    break
                }
            }
            social.keysChanged(false)
        }
    }

    private fun shareTo(target: JSONObject) {
        val s = server ?: return
        val own = social.key()
        val device = target.getString("device")
        val to = PublicDevice(device, target.getString("pub"))
        var cursor: String? = target.getString("cursor")
        var done = target.getInt("done")
        while (cursor != null) {
            val page = social.call("GET", "/v1/chat-keys/history?after=$cursor&limit=${s.perPage}&for=$device")
            val out = ArrayList<Pair<Ref, ExtraWrap>>()
            for (item in page.getJSONArray("items").objects()) for (field in listOf("text", "image")) {
                val text = item.optString(field)
                if (text.isEmpty() || device in ChatCrypto.envelopeDevices(text)) continue
                val from = item.getString("from")
                val aad = if (item.getString("kind") == "g") "group:${item.getString("group")}|$from" else "$from|${item.getString("to")}"
                val ref = Ref(item.getString("kind"), item.getLong("id"), field)
                // a message that is not surely its sender's is not passed on as theirs
                if (ref.kind == "m" && openVerified(text, aad, from, social.sendersOrNone(from), ref)?.verified != true) continue
                key(text, aad, ref)?.let { out += ref to ChatCrypto.rewrap(it, own, to, aad) }
            }
            for (part in out.chunked(s.perWrap)) {
                val list = JSONArray()
                for ((ref, w) in part) list.put(JSONObject().put("kind", ref.kind).put("id", ref.id).put("field", ref.field).put("by", w.by).put("pub", w.pub).put("iv", w.iv).put("ct", w.ct))
                social.call("POST", "/v1/chat-keys/wraps", JSONObject().put("device", device).put("wraps", list))
                if (device == own.device) for ((ref, w) in part) wraps[ref.of(device)] = w
            }
            done += out.size
            progress[device] = done
            cursor = if (page.isNull("next")) null else page.getString("next")
            if (cursor != null) saveShare(JSONObject(target.toString()).put("cursor", cursor).put("done", done))
            social.keysChanged(device == own.device && out.isNotEmpty())
        }
        saveShare(target, true)
        progress.remove(device)
        if (!target.optBoolean("backup")) social.call("POST", "/v1/chat-keys/devices/$device", JSONObject().put("handover", "done"))
    }

    // ---- what the player decides

    /** `code` is the one the player saw: a key that changed since is asked about again, never shared with. */
    fun decide(device: Device, share: Boolean) {
        val d = server?.devices?.find { it.id == device.id && !it.own } ?: throw refused("not_found")
        if (share && d.pub != device.pub) throw refused("changed")
        social.call("POST", "/v1/chat-keys/devices/${d.id}", JSONObject().put("handover", if (share) "sharing" else "declined"))
        if (share) share(d.id, d.pub)
        refresh()
    }

    /** Nothing new is encrypted for it; what it read stays on it. */
    fun revoke(device: Device) {
        social.call("DELETE", "/v1/chat-keys/devices/${device.id}")
        shares().find { it.getString("device") == device.id }?.let { saveShare(it, true) }
        refresh()
    }

    private fun saveBackup(key: DeviceKey, password: String) = asked {
        val blob = ChatCrypto.sealBackup(key, password, social.me()!!)
        social.call("POST", "/v1/chat-keys/backup", JSONObject().put("device", key.device).put("pub", key.publicKey).put("blob", blob))
    }

    private fun forgetBackupShares() = shares().filter { it.optBoolean("backup") }.forEach { saveShare(it, true) }

    fun setBackup(password: String) {
        ChatCrypto.passwordProblem(password)?.let { throw refused(it) }
        val key = ChatCrypto.newKey()
        saveBackup(key, password)
        forgetBackupShares()
        backupKey = key
        share(key.device, key.publicKey, "backup")
        refresh()
    }

    fun changeBackup(current: String, next: String) {
        ChatCrypto.passwordProblem(next)?.let { throw refused(it) }
        saveBackup(unlockKey(current), next)
        refresh()
    }

    fun removeBackup() {
        social.call("DELETE", "/v1/chat-keys/backup")
        forgetBackupShares()
        backupKey = null
        refresh()
    }

    /** The history opens with the backup's key, and is then wrapped for this phone's own, so the password is not needed again. */
    fun unlock(password: String) {
        val key = unlockKey(password)
        backupKey = key
        loadWraps(key.device)
        social.keysChanged(true)
        social.key().let { share(it.device, it.publicKey, "own") }
    }

    /** Wrong passwords in a row make the next try wait: it only slows someone who holds this phone. */
    private fun unlockKey(password: String): DeviceKey = asked {
        val b = server?.backup ?: throw refused("not_found")
        val wait = until - System.currentTimeMillis()
        if (wait > 0) throw Problem(t("Za dużo prób. Spróbuj ponownie za ${wait / 1000 + 1} s.", "Too many tries. Try again in ${wait / 1000 + 1} s."))
        val key = try {
            ChatCrypto.openBackup(b.blob, password, social.me()!!)
        } catch (e: ChatCrypto.Refused) {
            if (e.why == "wrong_password" && ++failures >= 5) until = System.currentTimeMillis() + minOf(300_000L, 15_000L shl minOf(failures - 5, 5))
            throw e
        }
        // the sealed key must be the one new messages are wrapped for
        if (key.device != b.device || key.publicKey != b.pub) throw refused("bad_backup")
        failures = 0
        key
    }

    private inline fun <T> asked(f: () -> T): T = try { f() } catch (e: ChatCrypto.Refused) { throw refused(e.why) }

    private fun refused(why: String) = Problem(
        when (why) {
            "wrong_password" -> t("To nie jest hasło czatu. Spróbuj jeszcze raz.", "That is not the chat password. Try again.")
            "too_short" -> t("Hasło czatu musi mieć co najmniej 10 znaków.", "The chat password must have at least 10 characters.")
            "too_long" -> t("Hasło czatu jest za długie.", "The chat password is too long.")
            "too_simple" -> t("Hasło czatu jest zbyt proste – dodaj cyfry lub inne znaki albo je wydłuż.", "The chat password is too simple – add digits or other characters, or make it longer.")
            "too_common" -> t("To hasło jest zbyt popularne. Wymyśl inne.", "That password is too common. Think of another one.")
            "changed" -> t("Klucz tego urządzenia zmienił się. Sprawdź kod jeszcze raz.", "That device's key changed. Check the code again.")
            "no_memory" -> t("Telefon ma teraz za mało wolnej pamięci. Zamknij grę i spróbuj ponownie.", "The phone is short of memory now. Close the game and try again.")
            "not_found" -> t("Tego już nie ma. Otwórz stronę jeszcze raz.", "This is gone. Open the page again.")
            else -> t("Kopia klucza na serwerze nie pasuje do konta. Nie użyto jej.", "The key backup on the server does not match the account. It was not used.")
        },
    )
}

internal fun JSONArray.objects() = (0 until length()).map { getJSONObject(it) }
internal fun JSONArray.strings() = (0 until length()).map { getString(it) }
