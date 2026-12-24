package pl.slashclient.launcher

import android.content.Context
import java.io.File
import java.io.IOException
import java.util.UUID
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Which profile on the SlashClient account is this one's copy, and the version of it the phone knows. It lies in the profile's
 * folder, so a new profile never takes over the copy of an erased one. Only profiles sent from here have it: one downloaded from
 * the account came without what only a PC needs, and sending that back over the PC's copy would lose those things.
 * Before the first time it is sent, `id` is empty and only the player's choices are here.
 */
data class CloudLink(
    val id: String, val revision: Int,
    /** Sent by itself when something in it changed (Cloud.auto). */ val auto: Boolean = false,
    /** Files and folders the copy leaves out, like "mods/a.jar" or "config". */ val skip: Set<String> = emptySet(),
    /** When it was last sent; files changed later are news. */ val sent: Long = 0,
    /** Another device changed the copy, so the player has to say which one stays. */ val clash: Boolean = false,
) {
    fun save(p: Profile) {
        val part = File(p.dir, "$FILE.part")
        part.writeText(JSONObject().put("id", id).put("revision", revision).put("auto", auto).put("skip", JSONArray(skip.sorted())).put("sent", sent).put("clash", clash).toString())
        part.replace(File(p.dir, FILE))
    }

    companion object {
        const val FILE = "cloud.json"

        fun of(p: Profile): CloudLink? = try {
            JSONObject(File(p.dir, FILE).readText()).let { j ->
                CloudLink(j.getString("id"), j.getInt("revision"), j.optBoolean("auto"), j.optJSONArray("skip")?.let { a -> (0 until a.length()).map(a::getString).toSet() }.orEmpty(), j.optLong("sent"), j.optBoolean("clash"))
            }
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

    private fun about(p: Profile) = "?name=${enc(p.name)}&game=${enc(p.version)}&loader=${if (p.plain) "vanilla" else p.loader.word}"
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")

    /** Packs a profile, checks it against the server's limit and hands it over; the file is gone afterwards. */
    private fun <T> packed(cache: File, max: Long, write: (File) -> Unit, use: (File) -> T): T {
        val file = File.createTempFile("sent", ".mrpack", cache)
        try {
            write(file)
            if (max > 0 && file.length() > max) throw Problem(t("Ten profil po spakowaniu ma ${file.length() shr 20} MB, a serwer przyjmuje najwyżej ${max shr 20} MB.", "This profile takes ${file.length() shr 20} MB when packed, and the server takes ${max shr 20} MB at most."))
            return use(file)
        } finally {
            file.delete()
        }
    }

    /** Puts a profile on the account, or a newer version of it over the one sent before. `there` are the ids of the profiles on it now. */
    fun keep(s: Social, p: Profile, there: Set<String>, max: Long, cache: File, device: String, force: Boolean = false, write: (File) -> Unit) = System.currentTimeMillis().let { began -> packed(cache, max, write) { file ->
        // a copy deleted from the account, or one on another account, is no longer this profile's
        val old = CloudLink.of(p) ?: CloudLink("", 0)
        val link = if (old.id in there) old else old.copy(id = UUID.randomUUID().toString(), revision = 0).also { it.save(p) }
        val now = s.send("PUT", "/v1/cloud-profiles/${link.id}${about(p)}&device=${enc(device)}&base=${link.revision}" + if (force) "&force=1" else "", file).getJSONObject("profile")
        // what the player chose while it was going out stays chosen
        (CloudLink.of(p) ?: link).copy(id = link.id, revision = now.getInt("revision"), sent = began, clash = false).save(p)
    } }

    /** Whether something the copy carries is newer than the copy. A deleted file changes its folder's time. */
    fun news(p: Profile, link: CloudLink): Boolean = (ProfilePack.parts(p) + File(p.dir, "profile.json")).any { f ->
        f.walkTopDown().onEnter { !it.name.startsWith(".") }.any { it.lastModified() > link.sent + 1000 && !ProfilePack.left(it.relativeTo(p.dir).invariantSeparatorsPath, link.skip) }
    }

    /** Those that did not fit or were refused; asked again only after the launcher starts anew. */
    private val refused = mutableSetOf<String>()

    /**
     * Sends the profiles that keep their copy up to date by themselves. Without a connection it waits for the next time; returns
     * what the player should know, or null.
     */
    @Synchronized
    fun auto(context: Context, s: Social): String? {
        val due = Profiles.visible(context).filter { p -> p.dir.path !in refused && CloudLink.of(p)?.let { it.auto && it.id.isNotEmpty() && !it.clash && news(p, it) } == true }
        if (due.isEmpty() || !s.state.value.signedIn || "cloud" in s.state.value.off || Updates.metered(context)) return null
        var told: String? = null
        try {
            val all = s.call("GET", "/v1/cloud-profiles")
            val there = all.optJSONArray("profiles")?.objects().orEmpty().map { it.getString("id") }.toSet()
            for (p in due) {
                val link = CloudLink.of(p)!!
                // deleted from the account, here or elsewhere: it does not come back by itself
                if (link.id !in there) { link.copy(auto = false).save(p); continue }
                try {
                    keep(s, p, there, all.optJSONObject("limits")?.optLong("maxBytes") ?: 0, context.cacheDir, android.os.Build.MODEL) { f -> pack(context, p, f) }
                } catch (e: SocialError) {
                    if (e.code == "offline" || e.status == 429 || e.status >= 500) return told
                    if (e.code == "cloud_conflict") {
                        link.copy(clash = true).save(p)
                        told = t("Kopia profilu „${p.name}” na koncie zmieniła się na innym urządzeniu, więc nie została zastąpiona. Zdecydujesz w „Profile na koncie i kody”.", "The copy of “${p.name}” on your account was changed on another device, so it was not replaced. Decide under “Profiles on your account and codes”.")
                    } else { refused += p.dir.path; told = t("Nie udało się zapisać profilu „${p.name}” na koncie. ", "The profile “${p.name}” could not be kept on the account. ") + e.message }
                } catch (e: Problem) {
                    refused += p.dir.path
                    told = t("Nie udało się zapisać profilu „${p.name}” na koncie. ", "The profile “${p.name}” could not be kept on the account. ") + e.message
                }
            }
        } catch (e: IOException) {
            android.util.Log.i("SlashClient", "cloud: $e") // the next time
        }
        return told
    }

    /** A profile as it goes to the account: without worlds and what the player leaves out. */
    fun pack(context: Context, p: Profile, to: File) = ProfilePack.write(p, Loaders.version(context, p), false, to.outputStream(), skip = CloudLink.of(p)?.skip.orEmpty(), cloud = true, links = ProfilePack::modrinth)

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
