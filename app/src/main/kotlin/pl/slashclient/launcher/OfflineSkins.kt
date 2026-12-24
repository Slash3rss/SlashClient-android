package pl.slashclient.launcher

import android.content.Context
import android.util.Base64
import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/**
 * Skins of offline accounts, as on a PC: the SlashClient account keeps them by nick, and players with our mod see them on the same
 * server. The list is also kept in a file, because the game runs in a process of its own and asks nobody.
 */
object OfflineSkins {
    class One(val name: String, val hash: String, val slim: Boolean)

    private fun file(files: File) = File(files, "offline-skins.json")

    /** From the server's answer or the kept file; what is not a skin's name and hash is left out. */
    fun read(list: JSONArray?) = list?.objects().orEmpty().map { One(it.optString("name"), it.optString("hash"), it.optBoolean("slim")) }.filter { it.name.isNotEmpty() && Regex("[0-9a-f]{8,64}").matches(it.hash) }

    fun known(files: File) = try { read(JSONArray(file(files).readText())) } catch (e: IOException) { emptyList() } catch (e: JSONException) { emptyList() }
    fun of(list: List<One>, nick: String) = list.firstOrNull { it.name.equals(nick, ignoreCase = true) }

    /** What tells our mod the player's own skin. */
    fun java(files: File, account: Account): List<String> = (if (account.offline) of(known(files), account.name) else null)?.let { listOfNotNull("-Dslashclient.offlineSkin=${it.hash}", "-Dslashclient.offlineSkinSlim=true".takeIf { _ -> it.slim }) }.orEmpty()

    /** Asks the server; null when it does not have them. Signed out there are none. */
    fun refresh(context: Context): List<One>? {
        val s = Social.of(context)
        val list = try {
            if (s.state.value.signedIn) s.call("GET", "/v1/me/offline-skins").optJSONArray("skins") else JSONArray()
        } catch (e: SocialError) {
            if (e.status == 404) return null else throw e
        }
        val part = File(file(context.filesDir).path + ".part")
        part.writeText((list ?: JSONArray()).toString())
        part.replace(file(context.filesDir))
        return read(list)
    }

    /** The skin set for this nick, or null. Without a connection the one known before. */
    fun skin(context: Context, nick: String): Skin? {
        val one = of(try { refresh(context) } catch (e: SocialError) { null } ?: known(context.filesDir), nick) ?: return null
        val kept = File(context.cacheDir, "offline-skins/${one.hash}.png")
        if (!kept.exists()) {
            kept.parentFile!!.mkdirs()
            val part = File.createTempFile("skin", ".part", kept.parentFile)
            try { Social.of(context).save("/v1/skin/${one.hash}.png", part, false); part.replace(kept) } finally { part.delete() }
        }
        return Skin(kept.readBytes(), one.slim)
    }

    fun set(context: Context, nick: String, skin: Skin, name: String?) {
        change { Social.of(context).call("PUT", "/v1/me/offline-skins/$nick", JSONObject().put("png", Base64.encodeToString(skin.png, Base64.NO_WRAP)).put("slim", skin.slim)) }
        Skins.keep(context, skin, name)
        after(context)
    }

    fun remove(context: Context, nick: String) {
        change { Social.of(context).call("DELETE", "/v1/me/offline-skins/$nick") }
        after(context)
    }

    private fun after(context: Context) {
        // the change itself is done, so a failure here only waits for the next look
        try { refresh(context) } catch (e: SocialError) { android.util.Log.i("SlashClient", "offline skins: $e") }
        Skins.changed.value++
    }

    private fun change(call: () -> Unit) = try {
        call()
    } catch (e: SocialError) {
        throw when (e.code) {
            "bad_name" -> Problem(t("Skin można ustawić tylko dla nicku z liter, cyfr i _ (najwyżej 16 znaków).", "A skin can be set only for a nick of letters, digits and _ (16 at most)."))
            "bad_skin", "too_large" -> Problem(t("Serwer nie przyjął tego skina.", "The server did not accept this skin."))
            "too_many" -> Problem(t("Masz już najwięcej skinów dla kont offline. Usuń skin z innego konta offline.", "You already have the most skins for offline accounts. Remove the skin of another offline account."))
            "not_found" -> Problem(t("Ten serwer nie przechowuje skinów kont offline.", "This server does not keep skins of offline accounts."))
            else -> e
        }
    }
}
