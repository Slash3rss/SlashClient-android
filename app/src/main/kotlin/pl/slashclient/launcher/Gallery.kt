package pl.slashclient.launcher

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** A screenshot or a clip the player made in the game. */
class Shot(val file: File, val at: Long) {
    val clip get() = file.name.endsWith(".avi", true)
}

object Gallery {
    /** Screenshots (F2) and the mod's clips of a profile, the newest first. */
    fun list(profile: Profile) = list(profile.dir)
    fun list(dir: File): List<Shot> = listOf("screenshots", "clips").flatMap { File(dir, it).listFiles().orEmpty().toList() }
        .filter { it.isFile && it.extension.lowercase() in setOf("png", "jpg", "jpeg", "avi") }.map { Shot(it, it.lastModified()) }.sortedByDescending { it.at }

    /** The picture, or a clip's first frame, not much bigger than `width`; null when it cannot be read. */
    fun picture(s: Shot, width: Int): Bitmap? = try {
        if (s.clip) Clip(s.file).use { if (it.frames.isEmpty()) null else small(it.frame(0), width) } else small(s.file.readBytes(), width)
    } catch (e: IOException) {
        null
    }

    fun small(picture: ByteArray, width: Int): Bitmap? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(picture, 0, picture.size, o)
        o.inJustDecodeBounds = false
        o.inSampleSize = 1
        while (o.outWidth / (o.inSampleSize * 2) >= width) o.inSampleSize *= 2
        return BitmapFactory.decodeByteArray(picture, 0, picture.size, o)
    }

    // shortcut: a clip goes out as the .avi the mod wrote, which some phone apps cannot play; turn it into .mp4 when players ask
    fun share(context: Context, s: Shot) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", s.file)
        val send = Intent(Intent.ACTION_SEND).setType(if (s.clip) "video/x-msvideo" else if (s.file.extension.equals("png", true)) "image/png" else "image/jpeg")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // the system's own sheet shows the picture only when it is here too
        send.clipData = ClipData.newRawUri(null, uri)
        context.startActivity(Intent.createChooser(send, null))
    }
}

/**
 * A clip of the mod's: an AVI whose every frame is a whole JPEG (AviWriter.java in the mod). Android's player does not open
 * such files, so the launcher shows the frames itself.
 */
class Clip(file: File) : AutoCloseable {
    private val input = RandomAccessFile(file, "r")
    /** Where each frame is in the file and how long it is. */
    val frames = mutableListOf<Pair<Long, Int>>()
    /** How long one frame stays on the screen. */
    var frameMs = 33L
        private set
    /** The same to the letter, and the size of the picture; 0 when the file does not say. */
    var frameUs = 33_333
        private set
    var width = 0
        private set
    var height = 0
        private set

    init {
        try {
            if (input.length() >= 12 && tag(0) == "RIFF" && tag(8) == "AVI ") walk(12, input.length())
        } catch (e: IOException) {
            input.close()
            throw e
        }
    }

    private fun tag(at: Long) = ByteArray(4).let { input.seek(at); input.readFully(it); String(it, Charsets.ISO_8859_1) }
    private fun number(at: Long): Long { input.seek(at); return Integer.reverseBytes(input.readInt()).toLong() and 0xFFFFFFFFL }

    private fun walk(start: Long, end: Long) {
        var at = start
        while (at + 8 <= end) {
            val id = tag(at)
            val size = number(at + 4)
            val data = at + 8
            if (id == "LIST" && data + 4 <= end) {
                if (tag(data) in setOf("hdrl", "movi")) walk(data + 4, minOf(data + size, end))
            } else if (data + size > end) {
                return // the game closed while saving: what is whole still plays
            } else if (id == "avih" && size >= 4) {
                frameUs = number(data).coerceIn(5_000, 1_000_000).toInt()
                frameMs = frameUs / 1000L
                if (size >= 40) { width = number(data + 32).toInt(); height = number(data + 36).toInt() }
            } else if (id == "00dc" && size in 1..MAX_FRAME) {
                frames.add(data to size.toInt())
            }
            at = data + size + (size and 1)
        }
    }

    fun frame(i: Int): ByteArray = frames[i].let { (at, size) -> ByteArray(size).also { input.seek(at); input.readFully(it) } }

    override fun close() = input.close()

    private companion object {
        const val MAX_FRAME = 32L shl 20
    }
}
