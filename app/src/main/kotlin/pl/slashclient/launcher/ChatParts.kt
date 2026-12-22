package pl.slashclient.launcher

import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONException

// What chats with friends, clans and communities are built of.

/** Something to do with a message or a player, in a menu. */
internal class Option(val name: String, val bad: Boolean = false, val run: () -> Unit)

@Composable
internal fun Options(open: Boolean, close: () -> Unit, list: List<Option>) = DropdownMenu(open, close, containerColor = Panel) {
    for (o in list) DropdownMenuItem({ Text(o.name, color = if (o.bad) Bad else Ink) }, { close(); o.run() })
}

/** Three dots with a menu behind them; nothing when there is nothing to do. */
@Composable
internal fun More(name: String, list: List<Option>) {
    if (list.isEmpty()) return
    Box {
        var open by remember { mutableStateOf(false) }
        Tool(Icon.MORE, t("Więcej: $name", "More: $name")) { open = true }
        Options(open, { open = false }, list)
    }
}

/** A question before something that cannot be taken back. */
internal class Sure(val title: String, val text: String, val yes: String, val run: () -> Unit)

@Composable
internal fun MainActivity.Ask(sure: Sure?, close: () -> Unit) {
    if (sure != null) Dialog(sure.title, sure.text, sure.yes, { close(); sure.run() }, t("Anuluj", "Cancel"), close)
}

/** What a page asked the server for. `again` asks once more and keeps the old answer on screen meanwhile. */
internal class Asked<T> {
    var value by mutableStateOf<T?>(null)
    var trouble by mutableStateOf<String?>(null)
    var round by mutableIntStateOf(0)
    fun again() { round++ }
}

@Composable
internal fun <T> MainActivity.asked(vararg keys: Any?, load: (Social) -> T): Asked<T> {
    val a = remember(*keys) { Asked<T>() }
    LaunchedEffect(a, a.round) {
        val s = social ?: return@LaunchedEffect
        try {
            a.value = withContext(Dispatchers.IO) { load(s) }
            a.trouble = null
        } catch (e: Problem) {
            a.trouble = e.message
        } catch (e: JSONException) {
            a.trouble = t("Serwer odpowiedział w nieznany sposób.", "The server gave an unknown answer.")
        }
    }
    return a
}

/** Says that it loads, or what went wrong; `none` when there is nothing. */
@Composable
internal fun <T> Waiting(a: Asked<T>, empty: Boolean = false, none: String = "") {
    val trouble = a.trouble
    if (trouble != null) {
        Text(trouble, color = Bad)
        TextButton({ a.again() }) { Text(t("Spróbuj ponownie", "Try again")) }
    } else if (a.value == null) Note(t("Wczytuję…", "Loading…"))
    else if (empty) Note(none)
}

/** Where a message is written: a picture, a GIF, the words. `note` stands above it: an answer to someone, or an edit; `drop` ends that. */
@Composable
internal fun MainActivity.Composer(text: String, change: (String) -> Unit, note: String?, drop: () -> Unit, gifs: Gifs?, picture: ((Uri) -> Unit)?, gif: (Gif) -> Unit, send: () -> Unit) {
    // the picture is only read here: Android's picker shows one, and gives nothing else away
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) picture?.invoke(uri) }
    var searching by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (note != null) Row(Modifier.fillMaxWidth().glass(10.dp, Well).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(note, Modifier.weight(1f), Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Tool(Icon.CLOSE, t("Anuluj", "Cancel"), onClick = drop)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (picture != null) Tool(Icon.PICTURE, t("Wyślij zdjęcie", "Send a picture")) { if (!working) pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
            if (gifs != null) Tool(Icon.GIF, t("Wyślij GIF-a albo naklejkę", "Send a GIF or a sticker")) { searching = true }
            Field(text, t("Napisz wiadomość", "Write a message"), Modifier.weight(1f), lines = 5, change = change)
            Tool(Icon.SEND, t("Wyślij", "Send"), if (text.isBlank() || working) Faint else look.light) { if (text.isNotBlank()) send() }
        }
    }
    if (searching && gifs != null) GifPicker(gifs, { searching = false }) { searching = false; gif(it) }
}

/** The server's search, popular ones first. */
@Composable
private fun MainActivity.GifPicker(gifs: Gifs, close: () -> Unit, pick: (Gif) -> Unit) {
    val s = social ?: return
    var query by remember { mutableStateOf("") }
    var sticker by remember { mutableStateOf(false) }
    var found by remember { mutableStateOf<List<Gif>?>(null) }
    var next by remember { mutableStateOf("") }
    var trouble by remember { mutableStateOf<String?>(null) }
    suspend fun load(more: Boolean) = try {
        val (list, after) = withContext(Dispatchers.IO) { s.findGifs(sticker, query, if (more) next else "") }
        found = ((if (more) found else null).orEmpty() + list).distinctBy { it.id }
        next = after
        trouble = null
    } catch (e: Problem) {
        trouble = e.message
        next = ""
    }
    LaunchedEffect(query, sticker) {
        if (query.isNotBlank()) delay(400)
        found = null
        load(false)
    }
    androidx.compose.ui.window.Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxSize().background(Panel).padding(16.dp), Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Field(query, t("Szukaj", "Search"), Modifier.weight(1f)) { query = it.take(50) }
                Tool(Icon.CLOSE, t("Zamknij", "Close"), onClick = close)
            }
            Chips(listOf(false to "GIF", true to t("Naklejki", "Stickers")), sticker) { sticker = it }
            trouble?.let { Text(it, color = Bad) }
            if (found?.isEmpty() == true) Note(t("Nic nie pasuje.", "Nothing fits."))
            LazyVerticalGrid(GridCells.Adaptive(110.dp), Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(found.orEmpty(), { it.id }) { g ->
                    val name = g.title.ifEmpty { "GIF" }
                    Shot(s.media(g.still), Modifier.fillMaxWidth().aspectRatio(1f).glass(10.dp, Well).clickable(role = Role.Button) { pick(g) }.semantics { contentDescription = name })
                }
                if (found != null && next.isNotEmpty()) item("more", { GridItemSpan(maxLineSpan) }) {
                    LaunchedEffect(next) { load(true) }
                    Note(t("Wczytuję…", "Loading…"))
                }
            }
            // the provider asks for its name to be here
            Note(gifs.sign)
        }
    }
}

/** A picked picture as a JPEG to send, not bigger than `most` bytes, with its size. */
internal fun MainActivity.jpeg(s: Social, uri: Uri, most: Int): Triple<ByteArray, Int, Int> {
    val (side, quality) = s.pictureLook()
    val picture = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = minOf(1f, side.toFloat() / maxOf(info.size.width, info.size.height))
            d.setTargetSize(maxOf(1, (info.size.width * scale).toInt()), maxOf(1, (info.size.height * scale).toInt()))
        }
    } catch (e: java.io.IOException) {
        throw Problem(t("Nie udało się odczytać tego zdjęcia.", "This picture could not be read."))
    }
    // made anew, so where and when it was taken stays on the phone
    val jpeg = (listOf(quality) + listOf(80, 70, 55).filter { it < quality }).firstNotNullOfOrNull { q ->
        ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray().takeIf { it.size <= most }
    } ?: throw SocialError("too_large", 0)
    return Triple(jpeg, picture.width, picture.height)
}

/** The middle of a picked picture as a logo: 64 by 64, as the server takes it. */
internal fun MainActivity.logo(uri: Uri): ByteArray {
    val b = try {
        ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            val scale = 64f / minOf(info.size.width, info.size.height)
            d.setTargetSize(maxOf(64, (info.size.width * scale).toInt()), maxOf(64, (info.size.height * scale).toInt()))
        }
    } catch (e: java.io.IOException) {
        throw Problem(t("Nie udało się odczytać obrazka.", "The picture could not be read."))
    }
    return ByteArrayOutputStream().also { Bitmap.createBitmap(b, (b.width - 64) / 2, (b.height - 64) / 2, 64, 64).compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}

/** A picture in a chat; a tap makes it as big as the screen, holding it opens the message's menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatPicture(key: String, w: Int, h: Int, menu: () -> Unit, load: () -> ByteArray) {
    var big by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val picture by produceState<ImageBitmap?>(null, key) {
        value = withContext(Dispatchers.IO) { try { picture(load())?.asImageBitmap() } catch (e: Problem) { null } }
        failed = value == null
    }
    val name = t("Zdjęcie. Dotknij, żeby powiększyć.", "Picture. Tap to enlarge.")
    val shape = if (w > 0 && h > 0) (w.toFloat() / h).coerceIn(.3f, 4f) else 1.5f
    Box(Modifier.width(260.dp).aspectRatio(shape).glass(10.dp, Well).combinedClickable(role = Role.Button, onLongClickLabel = t("Opcje wiadomości", "Message options"), onLongClick = menu) { big = picture != null }.semantics { contentDescription = name }, Alignment.Center) {
        picture?.let { Image(it, null, Modifier.fillMaxSize()) } ?: Note(if (failed) t("Nie udało się otworzyć zdjęcia.", "The picture could not be opened.") else t("Wczytuję…", "Loading…"))
    }
    if (big) androidx.compose.ui.window.Dialog({ big = false }, DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .9f)).clickable(onClickLabel = t("Zamknij", "Close")) { big = false }) { picture?.let { Image(it, name, Modifier.fillMaxSize()) } }
    }
}

/** A clan's or a community's logo, or its sign without one. */
@Composable
internal fun MainActivity.Emblem(logo: String?, sign: String) {
    val m = Modifier.width(40.dp).aspectRatio(1f)
    if (logo != null) Shot(social?.server + logo, m) else Box(m.glass(10.dp, Well), Alignment.Center) { Icon(sign, look.light) }
}

/** A window for a few fields; `yes` closes it only when the caller says so. */
@Composable
internal fun Form(title: String, yes: String, onYes: () -> Unit, close: () -> Unit, content: @Composable () -> Unit) = AlertDialog(
    close, containerColor = Panel, shape = RoundedCornerShape(16.dp),
    title = { Text(title, fontWeight = FontWeight.Bold) },
    text = { Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) { content() } },
    confirmButton = { TextButton(onYes) { Text(yes) } },
    dismissButton = { TextButton(close) { Text(t("Anuluj", "Cancel"), color = Muted) } },
)

/** From the gallery: to whom the screenshot goes. */
@Composable
internal fun MainActivity.SendTo(shot: Shot, close: () -> Unit) {
    val s = social ?: return
    val state = s.state.value
    fun send(id: String, group: Boolean, name: String) {
        close()
        sendPicture(id, group, Uri.fromFile(shot.file), t("Zrzut wysłany: $name.", "Screenshot sent: $name."))
    }
    AlertDialog(
        close, containerColor = Panel, title = { Text(t("Wyślij na czacie", "Send in a chat"), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                if (state.friends.isEmpty() && state.groups.isEmpty()) Note(t("Nie masz jeszcze znajomych.", "You have no friends yet."))
                for (f in state.friends.sortedByDescending { it.lastAt }) PersonRow(f, f.line(), onClick = { send(f.id, false, f.name) })
                for (g in state.groups) Text(g.name, Modifier.fillMaxWidth().clickable(role = Role.Button) { send(g.id, true, g.name) }.padding(vertical = 14.dp), fontWeight = FontWeight.Bold)
            }
        },
        confirmButton = { TextButton(close) { Text(t("Anuluj", "Cancel"), color = Muted) } },
    )
}
