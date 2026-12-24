package pl.slashclient.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Base64
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import org.json.JSONObject

/** A skin picture as the game wants it, and whether its arms are the thin ones. */
class Skin(val png: ByteArray, val slim: Boolean) {
    /** Always 64x64: an old 64x32 skin gets its left arm and leg mirrored from the right ones, as in the game. */
    val picture: Bitmap = read(png) ?: throw Problem(t("Skin musi być obrazkiem PNG 64×64 albo 64×32.", "A skin must be a PNG picture of 64×64 or 64×32."))
    val hash = Install.hex(MessageDigest.getInstance("SHA-1").digest(png))

    companion object {
        /** Mojang takes no bigger file. */
        const val MAX = 24 * 1024

        private fun read(png: ByteArray): Bitmap? {
            if (png.size < 4 || png[0] != 0x89.toByte() || png[1] != 'P'.code.toByte()) return null
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(png, 0, png.size, size)
            if (size.outWidth != 64 || size.outHeight != 64 && size.outHeight != 32) return null
            val b = BitmapFactory.decodeByteArray(png, 0, png.size, BitmapFactory.Options().apply { inScaled = false; inPreferredConfig = Bitmap.Config.ARGB_8888 }) ?: return null
            if (b.height == 64) return b
            val out = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
            // the oldest skins have no transparency: the game then shows no hat, not a black box
            val hat = (0 until 32).any { y -> (32 until 64).any { x -> b.getPixel(x, y) ushr 24 < 128 } }
            for (y in 0 until 32) for (x in 0 until 64) if (hat || x < 32 || y >= 16) out.setPixel(x, y, b.getPixel(x, y))
            for ((from, to) in listOf(0 to 16, 40 to 32)) for (y in 0 until 16) for (x in 0 until 16) {
                val mirrored = when {
                    y < 4 -> if (x in 4..7) 11 - x else if (x in 8..11) 19 - x else continue
                    x < 12 -> 11 - x
                    else -> 27 - x
                }
                out.setPixel(to + x, 48 + y, b.getPixel(from + mirrored, 16 + y))
            }
            return out
        }

        /** Thin arms leave the last column of the arm empty. */
        fun looksSlim(png: ByteArray) = read(png)?.let { (it.getPixel(54, 20) ushr 24) == 0 } ?: false
    }
}

/** A cape the account owns. Without a picture it can still be put on. */
class Cape(val id: String, val name: String, val worn: Boolean, val picture: Bitmap?)

/** A skin kept on the phone under the player's own name for it. */
class Kept(val file: File, val skin: Skin, val name: String)

object Skins {
    private const val API = "https://api.minecraftservices.com/minecraft/profile"

    /** The skin others see now, or null when the account has only a default one. */
    fun current(context: Context, account: Account): Skin? {
        if (account.offline) OfflineSkins.skin(context, account.name)?.let { return it }
        // without its own skin an offline one looks like the bought account of the same nick, as on a PC
        val id = if (!account.offline) account.uuid.replace("-", "") else String(fetch("https://api.mojang.com/users/profiles/minecraft/${account.name}")).let { if (it.isEmpty()) "" else JSONObject(it).optString("id") }
        if (id.isEmpty()) return null
        val body = fetch("https://sessionserver.mojang.com/session/minecraft/profile/$id")
        if (body.isEmpty()) return null
        val props = JSONObject(String(body)).getJSONArray("properties")
        val value = (0 until props.length()).map { props.getJSONObject(it) }.first { it.getString("name") == "textures" }.getString("value")
        val skin = JSONObject(String(Base64.decode(value, Base64.DEFAULT))).getJSONObject("textures").optJSONObject("SKIN") ?: return null
        val url = texture(skin) ?: return null
        return Skin(fetch(url), skin.optJSONObject("metadata")?.optString("model") == "slim")
    }

    private fun texture(j: JSONObject) = j.getString("url").replace("http://", "https://").takeIf { it.startsWith("https://textures.minecraft.net/") }

    /** Every cape the account owns. */
    fun capes(account: Account): List<Cape> {
        val (status, body) = request(API, account.token)
        check(status, "")
        val list = JSONObject(String(body)).optJSONArray("capes") ?: return emptyList()
        return (0 until list.length()).map { list.getJSONObject(it) }.map { c ->
            val picture = try {
                texture(c)?.let { url -> fetch(url).let { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inScaled = false }) } }?.takeIf { it.width == 64 && it.height == 32 }
            } catch (e: IOException) {
                null
            }
            Cape(c.getString("id"), c.optString("alias"), c.optString("state") == "ACTIVE", picture)
        }
    }

    /** Puts a cape on, or with null takes it off. The cape stays the account's either way. */
    fun wear(account: Account, cape: String?) {
        val url = "$API/capes/active"
        val (status, _) = if (cape == null) request(url, account.token, method = "DELETE")
        else request(url, account.token, "application/json", JSONObject().put("capeId", cape).toString().toByteArray(), "PUT")
        check(status, t("Minecraft nie przyjął tej peleryny.", "Minecraft did not accept this cape."))
    }

    private fun check(status: Int, refused: String) {
        when (status) {
            200, 204 -> {}
            400 -> throw Problem(refused)
            401, 403 -> throw Problem(t("Sesja wygasła. Wejdź w „Konta” i zaloguj się jeszcze raz.", "The session expired. Open “Accounts” and sign in again."))
            429 -> throw Problem(t("Za dużo zmian naraz. Spróbuj za minutę.", "Too many changes at once. Try again in a minute."))
            else -> throw IOException("Minecraft $status")
        }
    }

    /** Grows when a skin changes, so the heads on screen are cut again. */
    val changed = kotlinx.coroutines.flow.MutableStateFlow(0)
    private fun headFile(context: Context, account: Account) = File(context.cacheDir, "heads/${account.uuid.replace("-", "")}.png")

    /** The face with what is worn over it, 8x8, as last seen; null before the first time. */
    fun savedHead(context: Context, account: Account): Bitmap? = headFile(context, account).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path, BitmapFactory.Options().apply { inScaled = false }) }

    /** The same from the skin the account wears now; null when it has a default one. */
    fun head(context: Context, account: Account): Bitmap? {
        val skin = current(context, account)?.picture ?: return null
        val head = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        for (y in 0 until 8) for (x in 0 until 8) {
            val over = skin.getPixel(40 + x, 8 + y)
            head.setPixel(x, y, if (over ushr 24 > 127) over else skin.getPixel(8 + x, 8 + y))
        }
        val file = headFile(context, account)
        file.parentFile!!.mkdirs()
        file.outputStream().use { head.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return head
    }

    fun upload(context: Context, account: Account, skin: Skin, name: String?) {
        if (skin.png.size > Skin.MAX) throw Problem(t("Plik skina jest za duży (najwyżej 24 KB).", "The skin file is too big (24 KB at most)."))
        // the skin worn so far stays on the phone, to go back to
        try {
            current(context, account)?.let { keep(context, it) }
        } catch (e: IOException) {
            throw Problem(t("Nie udało się zapisać obecnego skina, więc nic nie zmieniamy. Spróbuj za minutę.", "Your present skin could not be saved, so nothing was changed. Try again in a minute."))
        }
        val line = "slash${System.nanoTime()}"
        val head = "--$line\r\nContent-Disposition: form-data; name=\"variant\"\r\n\r\n${if (skin.slim) "slim" else "classic"}\r\n" +
            "--$line\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n"
        val (status, _) = request("$API/skins", account.token, "multipart/form-data; boundary=$line", head.toByteArray() + skin.png + "\r\n--$line--\r\n".toByteArray())
        check(status, t("Minecraft nie przyjął tego skina.", "Minecraft did not accept this skin."))
        keep(context, skin, name)
        changed.value++
    }

    private fun dir(context: Context) = File(context.filesDir, "skins")

    private fun names(context: Context) = try {
        JSONObject(File(dir(context), "names.json").readText())
    } catch (e: IOException) {
        JSONObject()
    } catch (e: org.json.JSONException) {
        JSONObject()
    }

    fun rename(context: Context, file: File, name: String) {
        val part = File(dir(context), "names.json.part")
        part.writeText(names(context).put(file.name, name.trim()).toString())
        part.replace(File(dir(context), "names.json"))
    }

    /** From the phone only: an account that wears it still does. */
    fun forget(context: Context, k: Kept) {
        k.file.delete()
        rename(context, k.file, "")
    }

    fun keep(context: Context, s: Skin, name: String? = null) {
        val to = File(dir(context).apply { mkdirs() }, s.hash + if (s.slim) "-slim.png" else ".png")
        val part = File(to.path + ".part")
        part.writeBytes(s.png)
        part.replace(to)
        // a name the player gave it stays when the same skin is worn again
        if (name != null && names(context).optString(to.name).isEmpty()) rename(context, to, name)
    }

    /** Skins worn before, the newest first. */
    fun kept(context: Context): List<Kept> = names(context).let { names -> dir(context).listFiles { f -> f.name.endsWith(".png") }.orEmpty().sortedByDescending { it.lastModified() }
        .mapNotNull { f -> try { Kept(f, Skin(f.readBytes(), f.name.endsWith("-slim.png")), names.optString(f.name).ifEmpty { "Skin" }) } catch (e: Problem) { null } } }

    /** Empty when there is nothing under the address. */
    private fun fetch(url: String): ByteArray {
        val (status, body) = request(url)
        if (status != 200 && status != 204 && status != 404) throw IOException("skin $status")
        return body
    }

    private fun request(url: String, token: String? = null, type: String? = null, body: ByteArray? = null, method: String = if (body == null) "GET" else "POST"): Pair<Int, ByteArray> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.requestMethod = method
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", type)
                c.outputStream.use { it.write(body) }
            }
            return c.responseCode to if (c.responseCode == 200) c.inputStream.use { it.readBytes() } else ByteArray(0)
        } finally {
            c.disconnect()
        }
    }
}

/** A box of the player's body: its corner and size in skin pixels, where its picture starts, and how far the outer layer stands off. */
private class Box(val x: Float, val y: Float, val z: Float, val w: Int, val h: Int, val d: Int, val u: Int, val v: Int, val outerU: Int, val outerV: Int, val off: Float)

private fun body(slim: Boolean): List<Box> {
    val arm = if (slim) 3 else 4
    return listOf(
        Box(-4f, 0f, -4f, 8, 8, 8, 0, 0, 32, 0, .5f), Box(-4f, 8f, -2f, 8, 12, 4, 16, 16, 16, 32, .25f),
        Box(-4f - arm, 8f, -2f, arm, 12, 4, 40, 16, 40, 32, .25f), Box(4f, 8f, -2f, arm, 12, 4, 32, 48, 48, 48, .25f),
        Box(-4f, 20f, -2f, 4, 12, 4, 0, 16, 0, 32, .25f), Box(0f, 20f, -2f, 4, 12, 4, 16, 48, 0, 48, .25f),
    )
}

/** Hangs on the back with its picture's front outwards, so it is drawn as a box turned around. */
private val CAPE = Box(-5f, 8f, 2.3f, 10, 16, 1, 0, 0, 0, 0, 0f)

/** The player in the skin, turned with a finger; `back` shows them from behind first. Seen without perspective, each side of a box is a plain slanted picture. */
@Composable
fun SkinView(skin: Skin, modifier: Modifier, turning: Boolean = true, cape: Bitmap? = null, back: Boolean = false) {
    var yaw by remember(back) { mutableFloatStateOf(if (back) 2.6f else .5f) }
    val paint = remember { Paint().apply { isFilterBitmap = false } }
    Canvas(if (turning) modifier.pointerInput(back) { detectHorizontalDragGestures { _, dx -> yaw += dx / (90 * density) } } else modifier) {
        val scale = min(size.height / 36, size.width / 20)
        val pitch = .22f
        val turn = yaw
        // to the screen: across, down, and how near
        fun spot(x: Float, y: Float, z: Float): FloatArray {
            val nx = x * cos(turn) + z * sin(turn)
            val nz = z * cos(turn) - x * sin(turn)
            val ny = (y - 16) * cos(pitch) + nz * sin(pitch)
            return floatArrayOf(size.width / 2 + nx * scale, size.height / 2 + ny * scale, nz * cos(pitch) - (y - 16) * sin(pitch))
        }
        drawIntoCanvas { c ->
            val canvas = c.nativeCanvas
            val parts = body(skin.slim)
            val limbs = parts.drop(1).sortedBy { spot(it.x + it.w / 2f, it.y + it.h / 2f, it.z + it.d / 2f)[2] }
            // the cape is behind everything, or seen from the back in front of it; the head, seen a little from above, always covers what is under it
            val worn = if (cape == null) emptyList() else listOf(CAPE)
            for (b in (if (cos(turn) >= 0) worn + limbs else limbs + worn) + parts[0]) for (outer in if (b === CAPE) listOf(false) else listOf(false, true)) {
                val picture = if (b === CAPE) cape!! else skin.picture
                // capes from SlashClient have four dots where Minecraft's have one
                val fine = picture.width / 64
                fun place(x: Float, y: Float, z: Float) = if (b === CAPE) spot(-x, y, -z) else spot(x, y, z)
                val o = if (outer) b.off else 0f
                val u = if (outer) b.outerU else b.u
                val v = if (outer) b.outerV else b.v
                val x0 = b.x - o; val y0 = b.y - o; val z0 = b.z - o
                val x1 = b.x + b.w + o; val y1 = b.y + b.h + o; val z1 = b.z + b.d + o
                // each side: its part of the picture, then where that part's top left, top right and bottom left corners go
                fun side(px: Int, py: Int, w: Int, h: Int, a: FloatArray, r: FloatArray, l: FloatArray) {
                    if ((r[0] - a[0]) * (l[1] - a[1]) - (r[1] - a[1]) * (l[0] - a[0]) <= 0) return // faces away
                    val m = Matrix().apply { setPolyToPoly(floatArrayOf(0f, 0f, w.toFloat(), 0f, 0f, h.toFloat()), 0, floatArrayOf(a[0], a[1], r[0], r[1], l[0], l[1]), 0, 3) }
                    canvas.save()
                    canvas.concat(m)
                    canvas.drawBitmap(picture, Rect(px * fine, py * fine, (px + w) * fine, (py + h) * fine), RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
                    canvas.restore()
                }
                side(u + b.d, v, b.w, b.d, place(x0, y0, z0), place(x1, y0, z0), place(x0, y0, z1))
                side(u + b.d + b.w, v, b.w, b.d, place(x0, y1, z1), place(x1, y1, z1), place(x0, y1, z0))
                side(u, v + b.d, b.d, b.h, place(x0, y0, z0), place(x0, y0, z1), place(x0, y1, z0))
                side(u + b.d, v + b.d, b.w, b.h, place(x0, y0, z1), place(x1, y0, z1), place(x0, y1, z1))
                side(u + b.d + b.w, v + b.d, b.d, b.h, place(x1, y0, z1), place(x1, y0, z0), place(x1, y1, z1))
                side(u + 2 * b.d + b.w, v + b.d, b.w, b.h, place(x1, y0, z0), place(x0, y0, z0), place(x1, y1, z0))
            }
        }
    }
}
