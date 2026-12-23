package pl.slashclient.launcher

import java.io.File
import java.io.IOException
import java.util.UUID
import org.json.JSONException
import org.json.JSONObject

/**
 * Which profile on the SlashClient account is this one's copy, and the version of it the phone knows. It lies in the profile's
 * folder, so a new profile never takes over the copy of an erased one. Only profiles sent from here have it: one downloaded from
 * the account came without what only a PC needs, and sending that back over the PC's copy would lose those things.
 */
class CloudLink(val id: String, val revision: Int) {
    fun save(p: Profile) {
        val part = File(p.dir, "$FILE.part")
        part.writeText(JSONObject().put("id", id).put("revision", revision).toString())
        part.replace(File(p.dir, FILE))
    }

    companion object {
        const val FILE = "cloud.json"

        fun of(p: Profile): CloudLink? = try {
            JSONObject(File(p.dir, FILE).readText()).let { CloudLink(it.getString("id"), it.getInt("revision")) }
        } catch (e: IOException) {
            null
        } catch (e: JSONException) {
            null
        }
    }
}

/** Profiles kept on the account, and profiles given to someone by a short code; the same as in the launcher on a PC. */
object Cloud {
    /** Without 0 and O, 1, I and L, like the server's. */
    private const val LETTERS = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"

    /** A profile's code as typed or pasted, also with words around it; null when there is none. */
    fun code(typed: String): String? {
        if (typed.length > 200) return null
        fun good(c: String) = c.takeIf { it.length == 8 && it.all { l -> l in LETTERS } }
        val text = typed.uppercase()
        return good(text.filter { !it.isWhitespace() && it != '-' }) ?: Regex("(?:^|[^A-Z0-9])([A-Z0-9]{4})-?([A-Z0-9]{4})(?![A-Z0-9])").find(text)?.let { good(it.groupValues[1] + it.groupValues[2]) }
    }

    /** ABCD-EFGH is easier to read out. */
    fun shown(code: String) = "${code.take(4)}-${code.drop(4)}"

    private fun about(p: Profile) = "?name=${enc(p.name)}&game=${enc(p.version)}&loader=${if (Mojang.modless(p.version)) "vanilla" else "fabric"}"
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    /** Packs a profile, checks it against the server's limit and hands it over; the file is gone afterwards. */
    private fun <T> packed(cache: File, max: Long, write: (File) -> Unit, use: (File) -> T): T {
        val file = File(cache, "sent.mrpack")
        try {
            write(file)
            if (max > 0 && file.length() > max) throw Problem(t("Ten profil po spakowaniu ma ${file.length() shr 20} MB, a serwer przyjmuje najwyżej ${max shr 20} MB.", "This profile takes ${file.length() shr 20} MB when packed, and the server takes ${max shr 20} MB at most."))
            return use(file)
        } finally {
            file.delete()
        }
    }

    /** Puts a profile on the account, or a newer version of it over the one sent before. `there` are the ids of the profiles on it now. */
    fun keep(s: Social, p: Profile, there: Set<String>, max: Long, cache: File, device: String, force: Boolean = false, write: (File) -> Unit) = packed(cache, max, write) { file ->
        // a copy deleted from the account, or one on another account, is no longer this profile's
        val link = CloudLink.of(p)?.takeIf { it.id in there } ?: CloudLink(UUID.randomUUID().toString(), 0).also { it.save(p) }
        val now = s.send("PUT", "/v1/cloud-profiles/${link.id}${about(p)}&device=${enc(device)}&base=${link.revision}" + if (force) "&force=1" else "", file).getJSONObject("profile")
        CloudLink(link.id, now.getInt("revision")).save(p)
    }

    /** Gives a profile a code; whoever types it gets a copy. */
    fun share(s: Social, p: Profile, max: Long, cache: File, write: (File) -> Unit): String =
        packed(cache, max, write) { s.send("POST", "/v1/profile-shares${about(p)}", it).getJSONObject("share").getString("code") }

    /** Downloads what is under a code, or a profile from the account. */
    fun get(s: Social, path: String, to: File, auth: Boolean) = try {
        s.save(path, to, auth)
    } catch (e: SocialError) {
        to.delete()
        throw if (e.status != 404) e else if (auth) Problem(t("Tego profilu nie ma już na koncie.", "This profile is no longer on the account.")) else Problem(t("Nie ma takiego kodu albo już wygasł.", "There is no such code, or it has expired."))
    }
}
