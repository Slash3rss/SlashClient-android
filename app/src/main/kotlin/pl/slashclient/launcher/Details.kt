package pl.slashclient.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** A picture its author put on the project's page. */
class Pic(val small: String, val full: String, val title: String, val text: String)

/** The page of a project and the pictures on it. */
class About(val page: String, val pictures: List<Pic>) {
    companion object {
        private fun https(j: JSONObject, vararg names: String) = names.map { j.text(it) }.firstOrNull { it.startsWith("https://") }

        /** What Modrinth says about a project: the chosen picture first, then in the author's order. */
        fun modrinth(j: JSONObject) = About(
            "https://modrinth.com/${j.optString("project_type", "mod")}/${j.optString("slug")}",
            j.optJSONArray("gallery")?.objects().orEmpty().sortedWith(compareBy({ !it.optBoolean("featured") }, { it.optInt("ordering") })).mapNotNull { g ->
                val small = https(g, "url", "raw_url") ?: return@mapNotNull null
                Pic(small, https(g, "raw_url", "url")!!, g.text("title"), g.text("description"))
            },
        )

        /** The same from CurseForge's words for it. */
        fun curse(j: JSONObject) = About(
            j.optJSONObject("links")?.text("websiteUrl").orEmpty().takeIf { it.startsWith("https://www.curseforge.com/") }.orEmpty(),
            j.optJSONArray("screenshots")?.objects().orEmpty().mapNotNull { g ->
                val full = https(g, "url", "thumbnailUrl") ?: return@mapNotNull null
                Pic(https(g, "thumbnailUrl", "url")!!, full, g.text("title"), g.text("description"))
            },
        )
    }
}

/** How a resource pack changes the game, seen before it is added: its pictures of blocks and items next to the game's own. */
object Textures {
    class Pair(val name: String, val pack: ByteArray, val game: ByteArray)
    /** `blocks` and `items`: how many of the game's the pack changes. `other`: what it has when it has none of these. */
    class Look(val pairs: List<Pair>, val blocks: Int, val items: Int, val other: List<String>)

    private const val MOST = 24
    /** A 4K pack's picture takes several MB. */
    private const val BIGGEST = 1_500_000
    private const val PACK = 300L shl 20
    private val blocks = listOf(
        "grass_block_side", "grass_block_top", "dirt", "stone", "cobblestone", "oak_planks", "oak_log", "oak_leaves", "sand", "gravel", "glass", "bricks", "stone_bricks", "crafting_table_front",
        "furnace_front", "bookshelf", "tnt_side", "coal_ore", "iron_ore", "gold_ore", "diamond_ore", "obsidian", "netherrack", "glowstone",
    )
    private val items = listOf(
        "diamond_sword", "iron_sword", "diamond_pickaxe", "iron_pickaxe", "bow", "arrow", "diamond", "iron_ingot", "gold_ingot", "emerald", "apple", "golden_apple", "bread", "cooked_beef",
        "ender_pearl", "stick", "totem_of_undying", "diamond_helmet", "experience_bottle", "potion",
    )
    /** What packs for 1.12 and older call them. */
    private val old = mapOf(
        "grass_side" to "grass_block_side", "grass_top" to "grass_block_top", "planks_oak" to "oak_planks", "log_oak" to "oak_log", "leaves_oak" to "oak_leaves", "stonebrick" to "stone_bricks",
        "brick" to "bricks", "furnace_front_off" to "furnace_front", "apple_golden" to "golden_apple", "beef_cooked" to "cooked_beef", "bow_standby" to "bow", "potion_bottle_drinkable" to "potion",
    )

    fun compare(pack: File, game: File): Look = ZipFile(pack).use { p ->
        ZipFile(game).use { g ->
            val names = p.entries().asSequence().filter { !it.isDirectory }.map { it.name }.toList()
            // packs are sometimes zipped with their folder around them
            val root = names.filter { it == "pack.mcmeta" || it.endsWith("/pack.mcmeta") }.minByOrNull { it.length }?.removeSuffix("pack.mcmeta").orEmpty()
            val path = Regex("(block|item)(s?)/([\\w-]+)\\.png")
            val start = "${root}assets/minecraft/textures/"
            // the game's name of a picture -> the file in the pack; today's names win over the old ones
            val found = mutableMapOf<String, String>()
            for (n in names) {
                val (kind, many, name) = path.matchEntire(if (n.startsWith(start)) n.removePrefix(start) else continue)?.destructured ?: continue
                val now = "$kind/" + if (many.isEmpty()) name else old[name] ?: name
                if (g.getEntry("assets/minecraft/textures/$now.png") != null && (many.isEmpty() || now !in found)) found[now] = n
            }
            fun read(zip: ZipFile, name: String) = zip.getEntry(name)?.takeIf { it.size in 1..BIGGEST }?.let { e -> zip.getInputStream(e).use { it.readBytes() } }
            // well-known ones first, blocks and items in turns
            val first = (0 until maxOf(blocks.size, items.size)).flatMap { listOfNotNull(blocks.getOrNull(it)?.let { b -> "block/$b" }, items.getOrNull(it)?.let { i -> "item/$i" }) }
            val pairs = (first.filter { it in found } + found.keys.sorted()).distinct().asSequence().mapNotNull { name ->
                val a = read(p, found.getValue(name))
                val b = read(g, "assets/minecraft/textures/$name.png")
                if (a == null || b == null || a.contentEquals(b)) null else Pair(name.substringAfter('/').replace('_', ' '), a, b)
            }.take(MOST).toList()
            val folder = Regex("assets/[\\w.-]+/(sounds|textures/gui|textures/entity|textures/particle|font|models|shaders|lang|textures/environment)/.*")
            Look(pairs, found.keys.count { it.startsWith("block/") }, found.keys.count { it.startsWith("item/") }, names.mapNotNull { folder.matchEntire(it.removePrefix(root))?.groupValues?.get(1)?.removePrefix("textures/") }.distinct().sorted())
        }
    }

    /** The game's own file for this version, or the newest there is whose pictures have today's names (1.13 and up). */
    private fun game(files: File, version: String): File {
        val all = File(files, "versions").listFiles().orEmpty().sortedByDescending { it.lastModified() }.map { it.name }
        return (listOf(version, "26.3") + all).distinct().map { File(Install.versionDir(files, it), "client.jar") }.firstOrNull { f ->
            f.exists() && try { ZipFile(f).use { it.getEntry("assets/minecraft/textures/block/stone.png") != null } } catch (e: ZipException) { false }
        } ?: throw Problem(t("Do podglądu potrzebna jest pobrana gra. Uruchom raz dowolny profil.", "The preview needs the game downloaded. Start any profile once."))
    }

    /** Downloads the pack to look at it; nothing of it stays. */
    fun preview(files: File, cache: File, p: Profile, project: String): Look {
        val game = game(files, p.version)
        val v = Mods.versions(project, Kind.PACKS, listOf(p.version)).firstOrNull() ?: throw Problem(t("Ta paczka nie ma wersji dla Minecrafta ${p.version}.", "This pack has no version for Minecraft ${p.version}."))
        if (Curse.byHand(v)) throw Problem(t("Autor pozwala pobrać tę paczkę tylko ze strony CurseForge, więc podglądu nie ma.", "The author lets you download this pack only from CurseForge's page, so there is no preview."))
        if (v.getJSONArray("files").objects().any { it.optBoolean("primary") && it.optLong("size") > PACK }) throw Problem(t("Paczka jest za duża na podgląd.", "The pack is too big for a preview."))
        val file = File.createTempFile("look", ".zip", cache)
        try {
            Mods.download(v, file, ".zip")
            return compare(file, game)
        } catch (e: ZipException) {
            throw Problem(t("Tej paczki nie da się otworzyć.", "This pack cannot be opened."))
        } finally {
            file.delete()
        }
    }
}

/** What a mod or a pack is, before it is added: its description, its pictures and, for a resource pack, its textures. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MainActivity.Details(f: Found, kind: Kind, added: Boolean, add: (() -> Unit)?, versions: (() -> Unit)?, close: () -> Unit) = Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
    var big by remember { mutableStateOf<Int?>(null) }
    val about by produceState<About?>(null) { value = withContext(Dispatchers.IO) { try { Mods.about(f.project) } catch (e: IOException) { null } catch (e: JSONException) { null } } }
    var looking by remember { mutableStateOf(false) }
    Column(
        Modifier.safeDrawingPadding().padding(12.dp).widthIn(max = 640.dp).fillMaxWidth().glass(16.dp, Panel, GlassEdge).verticalScroll(rememberScrollState()).padding(18.dp), Arrangement.spacedBy(14.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Remote(f.icon, Modifier.size(56.dp))
            Column(Modifier.weight(1f)) {
                Text(f.title, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ink)
                Note(listOfNotNull(f.author.takeIf { it.isNotEmpty() }?.let { t("od $it", "by $it") }, t("pobrania: ", "downloads: ") + "%,d".format(f.downloads)).joinToString(" · "))
            }
            Tool(Icon.CLOSE, t("Zamknij", "Close"), Muted, close)
        }
        Text(f.text, color = Ink)
        val pictures = about?.pictures.orEmpty()
        if (pictures.isNotEmpty()) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            pictures.forEachIndexed { i, p -> Remote(p.small, Modifier.height(120.dp).aspectRatio(16f / 9).clickable(role = Role.Button) { big = i }.semantics { contentDescription = p.title.ifEmpty { t("Zdjęcie ${i + 1}", "Picture ${i + 1}") } }) }
        }
        if (kind == Kind.PACKS) if (looking) TextureCard(f) else Item(Icon.IMAGE, t("Pokaż tekstury", "Show the textures"), t("Pobierze paczkę na chwilę i porówna ją z grą", "Downloads the pack for a moment and compares it with the game")) { looking = true }
        if (add != null) Primary(if (added) t("Zainstalowane", "Installed") else t("Zainstaluj", "Install"), Modifier.fillMaxWidth()) { close(); if (!added) add() }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (versions != null) androidx.compose.material3.TextButton({ close(); versions() }) { Text(t("Wybierz wersję", "Choose a version")) }
            about?.page?.takeIf { it.isNotEmpty() }?.let { page -> androidx.compose.material3.TextButton({ open(page) }) { Text(if (Curse.has(f.project)) t("Strona na CurseForge", "Page on CurseForge") else t("Strona na Modrinth", "Page on Modrinth")) } }
        }
    }
    big?.let { from -> Pictures(about!!.pictures, from) { big = null } }
}

/** The author's pictures one at a time, as big as the screen; a finger moves to the next. */
@Composable
private fun MainActivity.Pictures(all: List<Pic>, from: Int, close: () -> Unit) = Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
    val at = rememberPagerState(from) { all.size }
    Column(Modifier.fillMaxSize().background(Back).safeDrawingPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Tool(Icon.BACK, t("Wróć", "Back"), Ink, close)
            Text("${at.currentPage + 1} / ${all.size}", color = Muted)
        }
        HorizontalPager(at, Modifier.weight(1f).fillMaxWidth()) { i ->
            var failed by remember { mutableStateOf(false) }
            val picture by produceState<ImageBitmap?>(null, i) {
                value = withContext(Dispatchers.IO) { try { picture(WebText.bytes(all[i].full, 20 shl 20))?.asImageBitmap() } catch (e: IOException) { null } }
                failed = value == null
            }
            Box(Modifier.fillMaxSize(), Alignment.Center) { picture?.let { Image(it, all[i].title, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } ?: Note(if (failed) t("Nie udało się otworzyć zdjęcia.", "The picture could not be opened.") else t("Wczytuję…", "Loading…")) }
        }
        val p = all[at.currentPage]
        if (p.title.isNotEmpty() || p.text.isNotEmpty()) Column(Modifier.padding(16.dp)) {
            if (p.title.isNotEmpty()) Text(p.title, fontWeight = FontWeight.Bold, color = Ink)
            if (p.text.isNotEmpty()) Text(p.text, color = Muted, fontSize = 13.sp)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MainActivity.TextureCard(f: Found) {
    var trouble by remember { mutableStateOf<String?>(null) }
    val found by produceState<Textures.Look?>(null) {
        value = withContext(Dispatchers.IO) {
            try { Textures.preview(filesDir, cacheDir, profile, f.project) } catch (e: Problem) { trouble = e.message; null } catch (e: IOException) { trouble = t("Nie udało się pobrać paczki. Sprawdź internet.", "The pack could not be downloaded. Check your internet."); null }
        }
    }
    val l = found
    if (trouble != null) return Text(trouble!!, color = Bad)
    if (l == null) return Text(t("Pobieram paczkę do podglądu…", "Downloading the pack for the preview…"), color = look.light)
    if (l.pairs.isEmpty()) return Note(t("Ta paczka nie zmienia bloków ani przedmiotów.", "This pack changes no blocks or items.") + if (l.other.isEmpty()) "" else t(" Ma za to: ", " It has: ") + l.other.joinToString() + ".")
    Note(t("Zmienia bloki: ${l.blocks}, przedmioty: ${l.items}. Po lewej gra, po prawej paczka.", "Changes blocks: ${l.blocks}, items: ${l.items}. The game on the left, the pack on the right."))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (p in l.pairs) Column(Modifier.width(112.dp).glass(10.dp, Well).padding(6.dp), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { for (png in listOf(p.game, p.pack)) Texture(png, Modifier.size(48.dp)) }
            Text(p.name, color = Muted, fontSize = 11.sp, maxLines = 1)
        }
    }
}

/** Sharp squares, not a blur; of a moving texture its first frame. */
@Composable
private fun Texture(png: ByteArray, modifier: Modifier) {
    val picture = remember(png) { BitmapFactory.decodeByteArray(png, 0, png.size, BitmapFactory.Options().apply { inScaled = false })?.let { if (it.height > it.width) Bitmap.createBitmap(it, 0, 0, it.width, it.width) else it }?.asImageBitmap() }
    Box(modifier) { picture?.let { Image(it, null, Modifier.fillMaxSize(), filterQuality = FilterQuality.None) } }
}
