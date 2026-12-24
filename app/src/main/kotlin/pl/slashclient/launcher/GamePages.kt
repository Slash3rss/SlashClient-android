package pl.slashclient.launcher

import android.content.ClipboardManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.DialogProperties
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// ---- in the editor of a profile

/** Which version of the loader runs the mods: the newest, or one the player needs for a mod. */
@Composable
internal fun MainActivity.LoaderVersion(p: Profile, change: (Profile) -> Unit) {
    if (p.plain) return
    val newest = t("Najnowsza", "Newest")
    val all by produceState(emptyList<String>(), p.kind, p.version) {
        value = emptyList()
        value = withContext(Dispatchers.IO) { try { Loaders.versions(p.loader, p.version).take(40) } catch (e: IOException) { emptyList() } }
    }
    Pick(
        t("Wersja ${p.loader.title}", "${p.loader.title} version"), p.loaderVersion.ifEmpty { newest }, Modifier.fillMaxWidth(),
        (listOf("") + (listOf(p.loaderVersion) + all).filter { it.isNotEmpty() }.distinct()).map { v -> v.ifEmpty { newest } to {
            var now: Profile? = null
            if (v != p.loaderVersion) work(null, after = { now?.let(change) }) { now = Profiles.toLoader(p, v) }
        } },
    )
    val needs = remember(p) { Install.needsLoader(this, p) }
    if (needs != null) Text(t("Mod SlashClient wymaga ${p.loader.title} $needs lub nowszej, więc z tą wersją gra ruszy bez niego.", "The SlashClient mod needs ${p.loader.title} $needs or newer, so with this version the game starts without it."), color = Muted, fontSize = 13.sp)
    else if (p.loaderVersion.isNotEmpty()) Text(t("Ze starszą wersją nowsze mody, także mod SlashClient, mogą nie ruszyć. Pliki gry dla tej wersji pobiorą się przy następnym GRAJ.", "With an older version newer mods, the SlashClient mod too, may not start. The game's files for this version are downloaded at the next PLAY."), color = Muted, fontSize = 13.sp)
}

/** More options for Java, for players who were told to use some. */
@Composable
internal fun MainActivity.JavaOptions(p: Profile, change: (Profile) -> Unit) {
    var text by remember(p.java) { mutableStateOf(p.java) }
    Field(text, t("Dodatkowe argumenty Javy", "More Java arguments"), lines = 3) { text = it.take(2000).replace('\n', ' ') }
    if (text.trim() == p.java) return
    val wrong = remember(text, p) { JavaArgs.wrong(JavaArgs.split(text), Weak.memory(p.weak, p.memory.takeIf { it > 0 } ?: Settings(this).memory), p.oldJava) }
    if (wrong.isNotEmpty()) Text(t("Z tym gra się nie uruchomi: ", "The game does not start with this: ") + wrong.joinToString(" "), color = Bad, fontSize = 13.sp)
    else Primary(t("Zapisz argumenty", "Save the arguments"), Modifier.fillMaxWidth()) { change(p.copy(java = text.trim())) }
}

/** Pictures that profiles had as their icons, to take one again. */
@Composable
internal fun MainActivity.IconShelf(p: Profile, change: (Profile) -> Unit) {
    var round by remember { mutableIntStateOf(0) }
    var removing by remember { mutableStateOf(false) }
    val all by produceState(emptyList<Pair<File, Boolean>>(), round, p) {
        value = withContext(Dispatchers.IO) { try { IconLibrary.list(filesDir, Profiles.all(filesDir, Install.versions(this@IconShelf))) } catch (e: IOException) { emptyList() } }
    }
    if (all.isEmpty()) return
    Text(if (removing) t("Dotknij obrazka, żeby go usunąć. Tych, które ma jakiś profil, usunąć się nie da.", "Tap a picture to delete it. One that a profile has cannot be deleted.") else t("Twoje obrazki", "Your pictures"), color = Muted, fontSize = 13.sp)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        for ((icon, used) in all) if (!removing || !used) key(icon) {
            val picture = remember { BitmapFactory.decodeFile(icon.path)?.asImageBitmap() }
            val name = if (removing) t("Usuń obrazek", "Delete the picture") else t("Użyj obrazka", "Use the picture")
            Box(
                Modifier.glass(10.dp, Well).clickable(role = Role.Button, onClickLabel = name) {
                    if (removing) work(null, always = true, after = { round++ }) { icon.delete() }
                    else work(null, always = true, after = { round++ }) { IconLibrary.use(p, icon); runOnUiThread { change(p.copy(icon = "custom")) } }
                }.padding(8.dp).semantics { contentDescription = name },
            ) { picture?.let { Image(it, null, Modifier.size(32.dp).clip(RoundedCornerShape(6.dp))) } }
        }
        if (removing) Tool(Icon.DONE, t("Gotowe", "Done"), look.light) { removing = false }
        else if (all.any { !it.second }) Tool(Icon.DELETE, t("Usuwanie obrazków", "Delete pictures")) { removing = true }
    }
}

/** Keys, files of settings and the code of the HUD. */
@Composable
internal fun MainActivity.GameFiles(p: Profile) {
    fun go(to: MainActivity.Screen) { edited = p; screen = to }
    if (Keybinds.readable(p.version)) Item(Icon.KEYBOARD, t("Konflikty klawiszy", "Key conflicts"), t("Dwie czynności na jednym klawiszu, np. po dodaniu moda", "Two actions on one key, such as after adding a mod")) { go(MainActivity.Screen.KEYS) }
    Item(Icon.CONFIGS, t("Pliki ustawień modów", "Files of mod settings"), t("Edycja folderu config, z kopią poprzedniej wersji", "Edit the config folder, with a copy of the version before")) { go(MainActivity.Screen.CONFIGS) }
    if (p.plain || p.kind == Profile.NO_HUD) return
    Item(Icon.COPY, t("Kopiuj kod HUD-u", "Copy the HUD code"), t("Dla znajomego, do innego profilu albo na komputer", "For a friend, another profile or a PC")) {
        var code = ""
        work(null, always = true, after = { if (code.isNotEmpty()) { copy(code); message = t("Kod ustawień HUD jest w schowku.", "The code of the HUD settings is on the clipboard.") } }) { code = HudCode.copy(p) }
    }
    Item(Icon.PASTE, t("Wklej kod HUD-u", "Paste a HUD code"), t("Zastąpi HUD tego profilu, poprzedni zostanie w kopii", "Replaces the HUD of this profile and keeps a copy of the one before")) {
        val code = getSystemService(ClipboardManager::class.java).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        work(t("HUD z kodu jest gotowy. Poprzedni przywrócisz w „Pliki ustawień modów”, w pliku slashclient-hud.json.", "The HUD from the code is ready. Bring back the one before under “Files of mod settings”, in slashclient-hud.json.")) { HudCode.paste(p, code) }
    }
}

// ---- files of settings

@Composable
internal fun MainActivity.ConfigsPage() {
    val p = edited ?: return
    var query by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<ConfigFiles.Text?>(null) }
    val file = open
    if (file != null) return ConfigEditor(p, file) { open = null }
    val all by produceState<List<ConfigFiles.Entry>?>(null) { value = withContext(Dispatchers.IO) { ConfigFiles.list(p) } }
    val found = remember(all, query) { all?.filter { it.path.contains(query.trim(), true) } }
    Column(Modifier.widthIn(max = 720.dp).fillMaxSize().padding(horizontal = 16.dp).padding(top = 22.dp), Arrangement.spacedBy(12.dp)) {
        PageTitle(t("Pliki ustawień modów", "Files of mod settings"))
        Field(query, t("Szukaj pliku", "Search for a file")) { query = it }
        Text(
            when {
                found == null -> t("Wczytuję…", "Loading…")
                all!!.isEmpty() -> t("Profil „${p.name}” nie ma jeszcze plików ustawień. Mody zapisują je przy pierwszym uruchomieniu gry.", "The profile “${p.name}” has no files of settings yet. Mods write them at the first start of the game.")
                else -> t("Profil „${p.name}”, pliki: ${found.size}", "Profile “${p.name}”, files: ${found.size}")
            },
            color = Muted, fontSize = 13.sp,
        )
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(found.orEmpty(), key = { it.path }) { f ->
                Row(
                    Modifier.fillMaxWidth().glass(10.dp).clickable(role = Role.Button) { work(null, always = true) { open = ConfigFiles.read(p, f.path) } }.padding(horizontal = 14.dp, vertical = 12.dp),
                    Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
                ) {
                    Text(f.path, Modifier.weight(1f), fontSize = 14.sp)
                    Text(if (f.size < 1024) "${f.size} B" else "${f.size shr 10} KB", color = Muted, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun MainActivity.ConfigEditor(p: Profile, first: ConfigFiles.Text, close: () -> Unit) {
    var file by remember { mutableStateOf(first) }
    var box by remember { mutableStateOf<EditText?>(null) }
    var dirty by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var trouble by remember { mutableStateOf<String?>(null) }
    var changed by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    var defaults by remember { mutableStateOf(false) }
    val before by produceState(false, file) { value = withContext(Dispatchers.IO) { ConfigFiles.previous(p, file.path).exists() } }
    fun save(anyway: Boolean, force: Boolean) {
        val text = box!!.text.toString()
        work(null, after = { dirty = box?.text?.toString() != file.text }) {
            trouble = if (anyway) null else ConfigFiles.problem(file.path, text)
            if (trouble == null) try {
                file = ConfigFiles.write(p, file, text, force)
                status = t("Zapisane. Poprzednia wersja została w kopii.", "Saved. The version before is kept as a copy.")
            } catch (e: ConfigFiles.Changed) {
                changed = true
            }
        }
    }
    BackHandler { if (dirty) leaving = true else close() }
    Column(Modifier.widthIn(max = 900.dp).fillMaxSize().padding(horizontal = 16.dp).padding(top = 22.dp, bottom = 12.dp), Arrangement.spacedBy(10.dp)) {
        PageTitle(file.path.substringAfterLast('/'))
        Text(status.ifEmpty { if (ConfigFiles.checked(file.path)) t("Przed zapisem sprawdzę składnię.", "The syntax is checked before saving.") else t("Składni tego rodzaju pliku nie sprawdzam.", "The syntax of this kind of file is not checked.") }, color = Muted, fontSize = 13.sp)
        // Android's own field: Compose's has no scrolling to the side and is slow with long files
        AndroidView(
            { c ->
                EditText(c).apply {
                    typeface = Typeface.MONOSPACE
                    textSize = 13f
                    gravity = Gravity.TOP or Gravity.START
                    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                    imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
                    setHorizontallyScrolling(true)
                    setTextColor(Ink.toArgb())
                    background = null
                    // a long text does not fit in what Android keeps of a screen, and the app would close
                    isSaveEnabled = false
                    contentDescription = first.path
                    setText(first.text)
                    addTextChangedListener(object : TextWatcher {
                        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                        override fun afterTextChanged(s: Editable?) { dirty = true; status = "" }
                    })
                    box = this
                }
            },
            Modifier.weight(1f).fillMaxWidth().glass(10.dp, Well).padding(8.dp),
        )
        Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(4.dp), Alignment.CenterVertically) {
            if (before && !dirty) Tool(Icon.UNDO, t("Przywróć poprzednią wersję", "Bring back the version before"), look.light) {
                val old = file
                work(null, after = { if (file !== old) { box?.setText(file.text); dirty = false; status = t("Wróciła poprzednia wersja. Dotknij jeszcze raz, żeby cofnąć.", "The version before is back. Tap again to undo.") } }) {
                    ConfigFiles.back(p, file.path)
                    file = ConfigFiles.read(p, file.path)
                }
            }
            Tool(Icon.DELETE, t("Przywróć domyślne", "Back to defaults")) { defaults = true }
            Primary(t("Zapisz", "Save"), Modifier.weight(1f)) { if (dirty) save(false, false) }
        }
    }
    trouble?.let { Dialog(t("Błąd w pliku", "An error in the file"), it + "\n\n" + t("Z takim plikiem mod może zacząć od ustawień domyślnych albo zatrzymać grę.", "With such a file the mod may go back to its defaults or stop the game."), t("Zapisz mimo to", "Save anyway"), { trouble = null; save(true, false) }, t("Popraw", "Correct it"), { trouble = null }) }
    if (changed) Dialog(t("Plik się zmienił", "The file has changed"), t("Gra albo mod zapisały go po otwarciu. Zapis zastąpi tamte zmiany, a one zostaną w kopii.", "The game or a mod wrote it after it was opened. Saving replaces those changes and keeps them as a copy."), t("Zapisz", "Save"), { changed = false; save(true, true) }, t("Anuluj", "Cancel"), { changed = false })
    if (leaving) Dialog(t("Wyjść bez zapisywania?", "Leave without saving?"), t("Zmiany w tym pliku przepadną.", "The changes in this file will be lost."), t("Wyjdź", "Leave"), close, t("Zostań", "Stay"), { leaving = false })
    if (defaults) Dialog(
        t("Przywrócić domyślne?", "Back to defaults?"), t("Plik dostanie końcówkę .bak, a mod przy następnym uruchomieniu gry zapisze nowy.", "The file gets the ending .bak, and the mod writes a new one at the next start of the game."),
        t("Przywróć", "Do it"), { defaults = false; work(null, after = { if (!ConfigFiles.resolve(p, file.path).exists()) close() }) { ConfigFiles.defaults(p, file.path) } }, t("Anuluj", "Cancel"), { defaults = false },
    )
}

// ---- keys

@Composable
internal fun MainActivity.KeysPage() = Page(t("Konflikty klawiszy", "Key conflicts")) {
    val p = edited ?: return@Page
    var round by remember { mutableIntStateOf(0) }
    val read by produceState<Triple<List<Bind>, List<Clash>, Map<String, String>>?>(null, round) {
        value = withContext(Dispatchers.IO) {
            val all = try { Keybinds.read(File(p.dir, "options.txt").readText()) } catch (e: IOException) { emptyList() }
            val clashes = Keybinds.clashes(all)
            Triple(all, clashes, Keybinds.modNames(p, clashes.flatMap { it.actions }))
        }
    }
    val (all, clashes, names) = read ?: return@Page
    fun fix(some: List<Clash>) {
        val to = Keybinds.fixes(all, some)
        if (to.isEmpty()) message = t("Nie ma już wolnych klawiszy.", "There are no free keys left.") else work(null, after = { round++ }) { Keybinds.move(p, to) }
    }
    Text(
        when {
            all.isEmpty() -> t("Profil „${p.name}” nie ma jeszcze zapisanych klawiszy. Pojawią się po pierwszym uruchomieniu gry.", "The profile “${p.name}” has no saved keys yet. They will be here after the first start of the game.")
            clashes.isEmpty() -> t("Żadne dwie czynności nie mają tego samego klawisza.", "No two actions have the same key.")
            else -> t("Czynności ze strzałką dostaną wolne klawisze, pozostałe zostaną na swoich. Naciśniesz je na klawiaturze podłączonej do telefonu; przyciski na ekranie działają jak dotąd.", "Actions with an arrow get free keys, the others keep theirs. Press them on a keyboard connected to the phone; the buttons on the screen work as before.") +
                if (p.shared) t(" Ten profil ma wspólne ustawienia gry, więc zmiana obejmie też inne.", " This profile has common game settings, so others change too.") else ""
        },
        color = Muted, fontSize = 13.sp,
    )
    if (clashes.size > 1) Primary(t("Napraw wszystkie (${clashes.size})", "Fix all (${clashes.size})"), Modifier.fillMaxWidth()) { fix(clashes) }
    for (c in clashes) Card {
        Heading(Icon.KEYBOARD, Keybinds.keyName(c.key, c.modifier))
        val to = remember(c) { Keybinds.fixes(all, listOf(c)) }
        for (a in c.actions) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
            Text(Keybinds.actionName(a, names), Modifier.weight(1f))
            to[a]?.let { Text("→ " + Keybinds.keyName(it), color = look.light, fontWeight = FontWeight.Bold) }
        }
        Primary(t("Napraw", "Fix"), Modifier.fillMaxWidth()) { fix(listOf(c)) }
    }
}

// ---- how games went

@Composable
internal fun MainActivity.SessionDialog(s: Session, close: () -> Unit) = Dialog(
    s.name, (listOf(day(s.start) + " · " + PlayTime.text(s.ms)) + s.places.map { (name, ms) -> name + if (ms > 0) " · " + PlayTime.text(ms) else "" } + "" + s.lines().map { (what, value) -> "$what: $value" }).joinToString("\n").trim(), "OK", close,
)

private fun day(at: Long) = DateTimeFormatter.ofPattern("d.MM.yyyy, HH:mm").format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

/** The last games, each with its summary one tap away. */
@Composable
internal fun MainActivity.LastSessions() = Card {
    val s = remember { Settings(this@LastSessions) }
    var on by remember { mutableStateOf(s.summary) }
    val all by produceState(emptyList<Session>(), summary) { value = withContext(Dispatchers.IO) { Sessions.all(filesDir) } }
    Heading(Icon.LIST, t("Ostatnie gry", "Last games"))
    Toggle(t("Pokazuj podsumowanie po grze", "Show a summary after a game"), on) { on = it; s.summary = it }
    for (one in all.take(10)) Row(Modifier.fillMaxWidth().clickable(role = Role.Button) { summary = one }.padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(one.name, fontWeight = FontWeight.Bold)
            Text(listOfNotNull(day(one.start), one.places.firstOrNull()?.first).joinToString(" · "), color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(PlayTime.text(one.ms), fontWeight = FontWeight.Bold)
    }
}

// ---- clips

/** Cuts a part out of a clip into a new one. `done` after it is saved, or could not be. */
@Composable
internal fun MainActivity.TrimClip(s: Shot, close: () -> Unit, done: () -> Unit) =
    androidx.compose.ui.window.Dialog(close, DialogProperties(usePlatformDefaultWidth = false)) {
        // how many frames there are and how long each takes; the pictures are read one by one
        val clip by produceState<Pair<Int, Long>?>(null, s) { value = withContext(Dispatchers.IO) { try { Clip(s.file).use { it.frames.size to it.frameMs } } catch (e: IOException) { 0 to 0L } } }
        val (count, ms) = clip ?: (0 to 0L)
        var part by remember(count) { mutableStateOf(0f..maxOf(0, count - 1).toFloat()) }
        var at by remember { mutableIntStateOf(0) }
        val picture by produceState<Bitmap?>(null, at, count) {
            if (count > 0) withContext(Dispatchers.IO) { try { Clip(s.file).use { c -> Gallery.small(c.frame(at.coerceAtMost(c.frames.size - 1)), 1280) } } catch (e: IOException) { null } }?.let { value = it }
        }
        fun time(frame: Float) = "%.1f s".format(frame * ms / 1000)
        Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding().padding(12.dp), Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tool(Icon.BACK, t("Wróć", "Back"), Ink, close)
                Text(t("Przytnij klip", "Trim the clip"), fontWeight = FontWeight.Bold)
            }
            Box(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) { picture?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) } }
            if (count < 2) Text(if (clip == null) t("Wczytuję…", "Loading…") else t("Tego klipu nie da się przyciąć.", "This clip cannot be trimmed."), color = Muted)
            else {
                Text(t("Od ${time(part.start)} do ${time(part.endInclusive)}, razem ${time(part.endInclusive - part.start + 1)}. Powstanie nowy klip, ten zostanie.", "From ${time(part.start)} to ${time(part.endInclusive)}, ${time(part.endInclusive - part.start + 1)} in all. This makes a new clip and keeps this one."), color = Muted, fontSize = 13.sp)
                RangeSlider(
                    part, { new -> at = (if (new.start != part.start) new.start else new.endInclusive).toInt(); part = new },
                    // at the very edge a drag is Android's own “back”
                    Modifier.padding(horizontal = 24.dp).systemGestureExclusion(), valueRange = 0f..(count - 1).toFloat(),
                    colors = SliderDefaults.colors(look.light, look.accent, inactiveTrackColor = Color.White.copy(alpha = .1f)),
                )
                Primary(if (working) t("Chwila…", "One moment…") else t("Zapisz jako nowy klip", "Save as a new clip"), Modifier.fillMaxWidth()) {
                    // only copies a finished clip, so the game may run
                    work(t("Nowy klip jest w Galerii.", "The new clip is in the Gallery."), always = true, after = done) { ClipTrim.save(s.file, part.start.toInt(), part.endInclusive.toInt()) }
                }
            }
        }
    }
