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
            for (y in 0 until 32) for (x in 0 until 64) out.setPixel(x, y, b.getPixel(x, y))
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

object Skins {
    private const val API = "https://api.minecraftservices.com/minecraft/profile/skins"

    /** The skin others see now, or null when the account has only a default one. */
    fun current(account: Account): Skin? {
        val body = request("https://sessionserver.mojang.com/session/minecraft/profile/${account.uuid.replace("-", "")}").second
        if (body.isEmpty()) return null
        val props = JSONObject(String(body)).getJSONArray("properties")
        val value = (0 until props.length()).map { props.getJSONObject(it) }.first { it.getString("name") == "textures" }.getString("value")
        val skin = JSONObject(String(Base64.decode(value, Base64.DEFAULT))).getJSONObject("textures").optJSONObject("SKIN") ?: return null
        val url = skin.getString("url").replace("http://", "https://")
        if (!url.startsWith("https://textures.minecraft.net/")) return null
        return Skin(request(url).second, skin.optJSONObject("metadata")?.optString("model") == "slim")
    }

    fun upload(context: Context, account: Account, skin: Skin) {
        if (skin.png.size > Skin.MAX) throw Problem(t("Plik skina jest za duży (najwyżej 24 KB).", "The skin file is too big (24 KB at most)."))
        // the skin worn so far stays on the phone, to go back to
        try {
            current(account)?.let { keep(context, it) }
        } catch (e: IOException) {
            throw Problem(t("Nie udało się zapisać obecnego skina, więc nic nie zmieniamy. Spróbuj za minutę.", "Your present skin could not be saved, so nothing was changed. Try again in a minute."))
        }
        val line = "slash${System.nanoTime()}"
        val head = "--$line\r\nContent-Disposition: form-data; name=\"variant\"\r\n\r\n${if (skin.slim) "slim" else "classic"}\r\n" +
            "--$line\r\nContent-Disposition: form-data; name=\"file\"; filename=\"skin.png\"\r\nContent-Type: image/png\r\n\r\n"
        val (status, _) = request(API, account.token, "multipart/form-data; boundary=$line", head.toByteArray() + skin.png + "\r\n--$line--\r\n".toByteArray())
        when (status) {
            200, 204 -> keep(context, skin)
            400 -> throw Problem(t("Minecraft nie przyjął tego skina.", "Minecraft did not accept this skin."))
            401, 403 -> throw Problem(t("Sesja wygasła. Wyloguj się i zaloguj ponownie.", "The session expired. Sign out and sign in again."))
            429 -> throw Problem(t("Za dużo zmian naraz. Spróbuj za minutę.", "Too many changes at once. Try again in a minute."))
            else -> throw IOException("skin $status")
        }
    }

    private fun dir(context: Context) = File(context.filesDir, "skins")

    private fun keep(context: Context, s: Skin) {
        val to = File(dir(context).apply { mkdirs() }, s.hash + if (s.slim) "-slim.png" else ".png")
        val part = File(to.path + ".part")
        part.writeBytes(s.png)
        part.replace(to)
    }

    /** Skins worn before, the newest first. */
    fun kept(context: Context): List<Skin> = dir(context).listFiles { f -> f.name.endsWith(".png") }.orEmpty().sortedByDescending { it.lastModified() }
        .mapNotNull { f -> try { Skin(f.readBytes(), f.name.endsWith("-slim.png")) } catch (e: Problem) { null } }

    private fun request(url: String, token: String? = null, type: String? = null, body: ByteArray? = null): Pair<Int, ByteArray> {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            if (token != null) c.setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                c.doOutput = true
                c.setRequestProperty("Content-Type", type)
                c.outputStream.use { it.write(body) }
                return c.responseCode to ByteArray(0)
            }
            if (c.responseCode == 204 || c.responseCode == 404) return c.responseCode to ByteArray(0)
            if (c.responseCode != 200) throw IOException("skin ${c.responseCode}")
            return 200 to c.inputStream.use { it.readBytes() }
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

/** The player in the skin, turned with a finger. Seen without perspective, each side of a box is a plain slanted picture. */
@Composable
fun SkinView(skin: Skin, modifier: Modifier, turning: Boolean = true) {
    var yaw by remember { mutableFloatStateOf(.5f) }
    val paint = remember { Paint().apply { isFilterBitmap = false } }
    Canvas(if (turning) modifier.pointerInput(Unit) { detectHorizontalDragGestures { _, dx -> yaw += dx / (90 * density) } } else modifier) {
        val scale = min(size.height / 36, size.width / 20)
        val pitch = .22f
        val turn = yaw
        // to the screen: across, down, and how near
        fun place(x: Float, y: Float, z: Float): FloatArray {
            val nx = x * cos(turn) + z * sin(turn)
            val nz = z * cos(turn) - x * sin(turn)
            val ny = (y - 16) * cos(pitch) + nz * sin(pitch)
            return floatArrayOf(size.width / 2 + nx * scale, size.height / 2 + ny * scale, nz * cos(pitch) - (y - 16) * sin(pitch))
        }
        drawIntoCanvas { c ->
            val canvas = c.nativeCanvas
            for (b in body(skin.slim).sortedBy { place(it.x + it.w / 2f, it.y + it.h / 2f, it.z + it.d / 2f)[2] }) for (outer in listOf(false, true)) {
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
                    canvas.drawBitmap(skin.picture, Rect(px, py, px + w, py + h), RectF(0f, 0f, w.toFloat(), h.toFloat()), paint)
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
