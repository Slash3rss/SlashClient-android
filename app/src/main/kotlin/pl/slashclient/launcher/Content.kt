package pl.slashclient.launcher

import android.graphics.Bitmap
import android.os.SystemClock
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private fun MainActivity.day(at: Long) = DateUtils.formatDateTime(this, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_SHOW_YEAR)

// ---- worlds

@Composable
internal fun MainActivity.WorldsPage() = Page(t("Światy", "Worlds")) {
    var round by remember { mutableIntStateOf(0) }
    val backups by produceState(emptyList<Backup>(), round, chosen) { value = withContext(Dispatchers.IO) { Worlds.backups(profile) } }
    var saved by remember { mutableStateOf<File?>(null) }
    var opened by remember { mutableStateOf<Backup?>(null) }
    var remove by remember { mutableStateOf<Backup?>(null) }
    val again: () -> Unit = { readWorlds(); round++ }
    LaunchedEffect(chosen) { readWorlds() }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val w = saved
        if (uri != null && w != null) work(t("Świat zapisany.", "World saved."), after = again) { contentResolver.openOutputStream(uri, "wt")!!.use { Worlds.export(w, it) } }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work(t("Świat dodany.", "World added."), after = again) { Worlds.import(Worlds.dir(this@WorldsPage)) { contentResolver.openInputStream(uri)!! } }
    }
    fun restore(b: Backup, instead: Boolean) {
        opened = null
        var name = ""
        work(null, after = { again(); if (name.isNotEmpty()) message = t("Świat „$name” jest przywrócony.", "The world “$name” is back.") }) { name = Worlds.restore(profile, b, instead) }
    }
    Text(t("Światy z profilu „${profile.name}”. Każdy profil ma osobne.", "Worlds of the profile “${profile.name}”. Every profile has its own."), color = Muted, fontSize = 13.sp)
    Item(Icon.IMPORT, t("Wczytaj świat z pliku ZIP", "Add a world from a ZIP file"), t("Nie nadpisze światów, które już masz", "Never writes over the worlds you have")) { load.launch(arrayOf("application/zip", "application/octet-stream", "application/x-zip-compressed")) }
    if (worlds.isNotEmpty()) Card {
        for (w in worlds) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(w.name, Modifier.weight(1f), fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Tool(Icon.BENCHMARK, t("Benchmark w tym świecie: ${w.name}", "Benchmark in this world: ${w.name}"), look.light) { benchmark(true, w.name) }
            Tool(Icon.BACKUP, t("Zrób kopię w telefonie: ${w.name}", "Make a copy on the phone: ${w.name}"), look.light) { work(t("Kopia świata „${w.name}” jest gotowa.", "The copy of “${w.name}” is ready."), after = again) { Worlds.backup(profile, w) } }
            Tool(Icon.EXPORT, t("Zapisz do pliku: ${w.name}", "Save to a file: ${w.name}")) { saved = w; save.launch("${w.name}.zip") }
        }
        if (working) Text(t("Chwila…", "One moment…"), color = look.light)
    } else Text(t("Nie masz jeszcze żadnego świata.", "You have no worlds yet."), color = Muted)
    if (backups.isNotEmpty()) Card {
        Heading(Icon.BACKUP, t("Kopie w telefonie", "Copies on the phone"))
        Text(t("Znikną razem z aplikacją. Ważny świat zapisz też do pliku.", "They go away with the app. Save an important world to a file too."), color = Muted, fontSize = 13.sp)
        for (b in backups) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(b.world, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${day(b.at)} · ${Formatter.formatShortFileSize(this@WorldsPage, b.file.length())}", color = Muted, fontSize = 13.sp)
                }
                Tool(Icon.UNDO, t("Przywróć: ${b.world}, ${day(b.at)}", "Bring back: ${b.world}, ${day(b.at)}"), look.light) { opened = if (opened == b) null else b }
                Tool(Icon.DELETE, t("Usuń kopię: ${b.world}, ${day(b.at)}", "Delete the copy: ${b.world}, ${day(b.at)}")) { remove = b }
            }
            if (opened == b) {
                Item(Icon.ADD, t("Jako osobny świat", "As one more world"), t("Obecny zostaje bez zmian", "The present one stays as it is")) { restore(b, false) }
                if (worlds.any { it.name == b.world }) Item(Icon.UNDO, t("W miejsce obecnego", "In place of the present one"), t("Obecny zostanie na liście z dopiskiem „sprzed przywrócenia”", "The present one stays in the list, marked “before restoring”")) { restore(b, true) }
            }
        }
    }
    remove?.let { b ->
        Dialog(t("Usunąć kopię?", "Delete the copy?"), t("${b.world}, ${day(b.at)}. Tego nie da się cofnąć.", "${b.world}, ${day(b.at)}. This cannot be undone."), t("Usuń", "Delete"), { remove = null; work(null, after = again) { b.file.delete() } }, t("Anuluj", "Cancel"), { remove = null })
    }
}

// ---- gallery

/** Screenshots and clips of the profile. Only those on the screen are read, for there can be hundreds. */
@Composable
internal fun MainActivity.GalleryPage() {
    var round by remember { mutableIntStateOf(0) }
    val shots by produceState<List<Shot>?>(null, round, chosen) { value = withContext(Dispatchers.IO) { Gallery.list(profile) } }
    var open by remember { mutableStateOf<Shot?>(null) }
    var remove by remember { mutableStateOf<Shot?>(null) }
    var sending by remember { mutableStateOf<Shot?>(null) }
    var cut by remember { mutableStateOf<Shot?>(null) }
    val chats = social?.state?.collectAsState()?.value
    LazyVerticalGrid(
        GridCells.Adaptive(150.dp), Modifier.widthIn(max = 720.dp).fillMaxWidth(), contentPadding = PaddingValues(16.dp, 22.dp, 16.dp, 16.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) { PageTitle(t("Galeria", "Gallery")) }
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                if (shots?.isEmpty() == true) t("Profil „${profile.name}” nie ma jeszcze zrzutów ani klipów. Zrobisz je w grze przyciskami „Zrzut ekranu” i „Zapisz klip” z panelu „Więcej”.", "The profile “${profile.name}” has no screenshots or clips yet. Make them in the game with “Screenshot” and “Save a clip” in the “More” panel.")
                else t("Zrzuty ekranu i klipy z profilu „${profile.name}”.", "Screenshots and clips of the profile “${profile.name}”."),
                color = Muted, fontSize = 13.sp,
            )
        }
        if (chats?.signedIn == true) item(span = { GridItemSpan(maxLineSpan) }) { MyLinks() }
        items(shots.orEmpty(), key = { it.file.path }) { s ->
            val name = (if (s.clip) t("Klip, ", "Clip, ") else t("Zrzut ekranu, ", "Screenshot, ")) + day(s.at)
            val picture by produceState<Bitmap?>(null, s.file) { value = withContext(Dispatchers.IO) { Gallery.picture(s, 300) } }
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9).glass(10.dp, Well).clickable(role = Role.Button) { open = s }.semantics { contentDescription = name }, Alignment.Center) {
                picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
                if (s.clip) Icon(Icon.PLAY, Color.White, 22.sp)
            }
        }
    }
    open?.let { s ->
        // the page has no back button of its own here: a window closes with Android's
        androidx.compose.ui.window.Dialog({ open = null }, DialogProperties(usePlatformDefaultWidth = false)) {
            Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
                    Tool(Icon.BACK, t("Wróć", "Back"), Ink) { open = null }
                    Text(day(s.at), Modifier.weight(1f), color = Muted, fontSize = 13.sp)
                    if (!s.clip && chats?.signedIn == true && chats.pictures) Tool(Icon.SEND, t("Wyślij na czacie", "Send in a chat"), Ink) { sending = s }
                    if (s.clip) Tool(Icon.CUT, t("Przytnij", "Trim"), Ink) { cut = s }
                    Tool(Icon.SHARE, t("Udostępnij", "Share"), Ink) { Gallery.share(this@GalleryPage, s) }
                    LinkTool(s)
                    Tool(Icon.DELETE, t("Usuń", "Delete"), Ink) { remove = s }
                }
                Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { Show(s) }
            }
            // inside the window, or it would come up behind it
            cut?.let { TrimClip(it, { cut = null }) { cut = null; open = null; round++ } }
            sending?.let { SendTo(it) { sending = null; open = null } }
            remove?.let {
                Dialog(t("Usunąć na zawsze?", "Delete for good?"), it.file.name, t("Usuń", "Delete"), { remove = null; open = null; work(null, always = true, after = { round++ }) { it.file.delete() } }, t("Anuluj", "Cancel"), { remove = null })
            }
        }
    }
}

/** One picture as big as the screen, or a clip going round and round. */
@Composable
private fun Show(s: Shot) {
    var picture by remember(s) { mutableStateOf<Bitmap?>(null) }
    var broken by remember(s) { mutableStateOf(false) }
    LaunchedEffect(s) {
        withContext(Dispatchers.IO) {
            picture = Gallery.picture(s, 1600)
            broken = picture == null
            if (s.clip && !broken) try {
                Clip(s.file).use { clip ->
                    while (clip.frames.size > 1) {
                        val start = SystemClock.uptimeMillis()
                        var i = 0
                        while (i < clip.frames.size) {
                            Gallery.small(clip.frame(i), 1280)?.let { picture = it }
                            // a phone too slow for every frame leaves some out, so the clip keeps its speed
                            i = maxOf(i + 1, ((SystemClock.uptimeMillis() - start) / clip.frameMs).toInt())
                            delay(maxOf(1, start + i * clip.frameMs - SystemClock.uptimeMillis()))
                        }
                    }
                }
            } catch (e: IOException) {
                broken = true
            }
        }
    }
    picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
    if (broken) Text(t("Nie da się pokazać tego pliku.", "This file cannot be shown."), color = Muted)
}
