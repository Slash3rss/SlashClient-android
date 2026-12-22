package pl.slashclient.launcher

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.security.KeyStore
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Every text in the app: Polish for phones in Polish, English for the rest. */
fun t(pl: String, en: String) = if (Locale.getDefault().language == "pl") pl else en

/** A problem the player should read about, in words for them. */
open class Problem(message: String) : IOException(message)

data class Account(val name: String, val uuid: String, val xuid: String, val token: String, val refresh: String, val expiresAt: Long)

class DeviceCode(val device: String, val user: String, val page: String, val interval: Int, val until: Long)

/** Microsoft sign-in, the same way and with the same app id as the PC launcher (src/main/auth.ts). */
object Accounts {
    // public, approved by Mojang for Minecraft sign-in
    const val CLIENT_ID = "956312be-af3a-4279-bdbd-1e91128b7e73"
    private const val MS = "https://login.microsoftonline.com/consumers/oauth2/v2.0"
    private const val SCOPE = "XboxLive.signin offline_access"
    private const val KEY = "account"

    fun startCode(): DeviceCode {
        val (_, body) = post("$MS/devicecode", mapOf("client_id" to CLIENT_ID, "scope" to SCOPE))
        if (!body.has("device_code")) throw Problem(t("Microsoft nie odpowiada, spróbuj za chwilę.", "Microsoft does not answer, try again in a moment."))
        return DeviceCode(
            body.getString("device_code"), body.getString("user_code"), body.getString("verification_uri"),
            body.optInt("interval", 5), System.currentTimeMillis() + body.getLong("expires_in") * 1000,
        )
    }

    /** The account once the player confirmed the code in the browser, or null while they have not. */
    fun poll(context: Context, code: DeviceCode): Account? {
        val (status, body) = post(
            "$MS/token",
            mapOf("grant_type" to "urn:ietf:params:oauth:grant-type:device_code", "client_id" to CLIENT_ID, "device_code" to code.device),
        )
        if (status == 200) return minecraft(body).also { save(context, it) }
        when (body.optString("error")) {
            "authorization_pending", "slow_down" -> return null
            "expired_token" -> throw Problem(t("Kod wygasł. Spróbuj ponownie.", "The code expired. Try again."))
            else -> throw Problem(t("Logowanie przerwane.", "Sign-in was cancelled."))
        }
    }

    /** The account with a session good for some hours of play; without a connection, the old one: own worlds still work. */
    fun fresh(context: Context): Account? {
        val old = load(context) ?: return null
        if (old.refresh.isEmpty() || old.expiresAt - System.currentTimeMillis() > 12 * 3600_000L) return old
        val (status, body) = try {
            post("$MS/token", mapOf("grant_type" to "refresh_token", "client_id" to CLIENT_ID, "refresh_token" to old.refresh, "scope" to SCOPE))
        } catch (e: IOException) {
            return old
        }
        if (status in 400..499) throw Problem(t("Sesja Microsoft wygasła. Wyloguj się i zaloguj ponownie.", "Your Microsoft session expired. Sign out and sign in again."))
        if (status != 200) return old
        return try {
            minecraft(body).also { save(context, it) }
        } catch (e: Problem) {
            throw e
        } catch (e: IOException) {
            old
        }
    }

    /** Microsoft's answer -> Xbox Live -> XSTS -> Minecraft. */
    private fun minecraft(ms: JSONObject): Account {
        val (xblStatus, xbl) = postJson(
            "https://user.auth.xboxlive.com/user/authenticate",
            JSONObject().put("RelyingParty", "http://auth.xboxlive.com").put("TokenType", "JWT").put(
                "Properties",
                JSONObject().put("AuthMethod", "RPS").put("SiteName", "user.auth.xboxlive.com").put("RpsTicket", "d=" + ms.getString("access_token")),
            ),
        )
        if (xblStatus != 200) throw IOException("Xbox $xblStatus")
        val (xstsStatus, xsts) = postJson(
            "https://xsts.auth.xboxlive.com/xsts/authorize",
            JSONObject().put("RelyingParty", "rp://api.minecraftservices.com/").put("TokenType", "JWT").put(
                "Properties", JSONObject().put("SandboxId", "RETAIL").put("UserTokens", JSONArray().put(xbl.getString("Token"))),
            ),
        )
        if (xstsStatus != 200) throw xstsProblem(xsts.optLong("XErr"), xstsStatus)
        val hash = xsts.getJSONObject("DisplayClaims").getJSONArray("xui").getJSONObject(0).getString("uhs")
        val (mcStatus, mc) = postJson(
            "https://api.minecraftservices.com/authentication/login_with_xbox",
            JSONObject().put("identityToken", "XBL3.0 x=$hash;${xsts.getString("Token")}"),
        )
        if (mcStatus != 200) throw IOException("Minecraft $mcStatus")
        val token = mc.getString("access_token")
        val (status, profile) = request("https://api.minecraftservices.com/minecraft/profile", null, null, token)
        if (status == 404) throw Problem(t("To konto nie ma Minecraft: Java Edition.", "This account does not own Minecraft: Java Edition."))
        if (status != 200) throw IOException("profile $status")
        return Account(
            profile.getString("name"), dashed(profile.getString("id")), xuid(token), token, ms.getString("refresh_token"),
            // a few minutes early, so it never ends while the game starts
            System.currentTimeMillis() + (mc.getLong("expires_in") - 300) * 1000,
        )
    }

    fun xstsProblem(code: Long, status: Int): Problem = Problem(
        when (code) {
            2148916233L -> t("To konto Microsoft nie ma profilu Xbox. Zaloguj się raz na minecraft.net, żeby go utworzyć.", "This Microsoft account has no Xbox profile. Sign in once at minecraft.net to create it.")
            2148916235L -> t("Xbox Live jest niedostępny w Twoim kraju.", "Xbox Live is not available in your country.")
            2148916236L, 2148916237L -> t("Konto wymaga potwierdzenia wieku na xbox.com.", "The account needs its age confirmed at xbox.com.")
            2148916238L -> t("Konto dziecka musi dodać do rodziny osoba dorosła.", "An adult has to add this child's account to a family.")
            else -> t("Xbox odmówił logowania ($code, $status).", "Xbox refused the sign-in ($code, $status).")
        },
    )

    fun dashed(id: String) = id.replace(Regex("^(.{8})(.{4})(.{4})(.{4})(.{12})$"), "$1-$2-$3-$4-$5")

    private fun xuid(jwt: String) = try {
        JSONObject(String(Base64.decode(jwt.split('.')[1], Base64.URL_SAFE))).optString("xuid", "0")
    } catch (e: Exception) {
        "0"
    }

    // ---- storage: one file, encrypted with a key that never leaves the phone's key store

    private fun file(context: Context) = File(context.filesDir, "account")

    @Synchronized
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY, null) as SecretKey?)?.let { return it }
        return KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(KEY, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
            generateKey()
        }
    }

    private fun save(context: Context, a: Account) {
        val json = JSONObject().put("name", a.name).put("uuid", a.uuid).put("xuid", a.xuid).put("token", a.token).put("refresh", a.refresh).put("expiresAt", a.expiresAt)
        seal(file(context), json.toString())
    }

    /** Writes a text only this phone can read. */
    internal fun seal(file: File, text: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val part = File(file.path + ".part")
        part.writeBytes(cipher.iv + cipher.doFinal(text.toByteArray()))
        part.replace(file)
    }

    /** Null when there is none, or it was saved with a key the phone no longer has. */
    internal fun unseal(file: File): String? = try {
        val bytes = file.readBytes()
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12)) }
        String(cipher.doFinal(bytes, 12, bytes.size - 12))
    } catch (e: Exception) {
        null
    }

    fun load(context: Context): Account? {
        // the emulator has nobody to sign in: a debug build plays offline when tests leave this file
        if (BuildConfig.DEBUG && File(context.filesDir, "test-offline").exists()) return Account("Proba", "00000000-0000-4000-8000-000000000001", "0", "0", "", 0)
        return try {
            val j = JSONObject(unseal(file(context)) ?: return null)
            Account(j.getString("name"), j.getString("uuid"), j.getString("xuid"), j.getString("token"), j.getString("refresh"), j.getLong("expiresAt"))
        } catch (e: Exception) {
            null // not whole: sign in again
        }
    }

    fun signOut(context: Context) {
        file(context).delete()
    }

    // ---- requests

    private fun post(url: String, form: Map<String, String>) = request(
        url, form.entries.joinToString("&") { "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}" }, "application/x-www-form-urlencoded", null,
    )

    private fun postJson(url: String, body: JSONObject) = request(url, body.toString(), "application/json", null)

    private fun request(url: String, body: String?, type: String?, token: String?): Pair<Int, JSONObject> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("Accept", "application/json")
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", type)
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            val status = c.responseCode
            val text = (if (status < 400) c.inputStream else c.errorStream)?.use { String(it.readBytes()) } ?: ""
            return status to try {
                JSONObject(text)
            } catch (e: JSONException) {
                JSONObject()
            }
        } finally {
            c.disconnect()
        }
    }
}
