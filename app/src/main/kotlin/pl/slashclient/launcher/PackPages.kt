package pl.slashclient.launcher

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.io.File
import org.json.JSONObject

/** "12 of 340 MB", for a download. */
internal fun megabytes(done: Long, all: Long) = t(" ${done shr 20} z ${all shr 20} MB", " ${done shr 20} of ${all shr 20} MB")

/** The modpack a profile is from: what version it has, and newer ones. */
@Composable
internal fun MainActivity.PackOf(p: Profile, versions: List<String>, change: (Profile) -> Unit) {
    var round by remember(p.dir) { mutableIntStateOf(0) }
    val origin = remember(p, round) { Modpacks.origin(p) }
    val games = remember(versions) { Install.releases(this).filterNot(Mojang::modless) }
    var newer by remember(p, round) { mutableStateOf<List<JSONObject>?>(null) }
    var guess by remember(p, round) { mutableStateOf<List<Found>?>(null) }
    var choosing by remember(p) { mutableStateOf(false) }
    var ask by remember(p) { mutableStateOf<JSONObject?>(null) }
    var progress by remember { mutableStateOf("") }
    if (origin == null) {
        // one made before the launcher wrote down the pack; a profile without many mods hardly comes from one
        if (p.plain || remember(p) { File(p.dir, "mods").list().orEmpty().size } < 10) return
        val name = p.name.replace(Regex(" \\(\\d+\\)$"), "")
        val list = guess
        if (list == null) Item(Icon.MODPACK, t("To paczka modów? Połącz profil z nią", "Is it a modpack? Link the profile to it"), t("Launcher poszuka jej po nazwie „$name” i będzie ją aktualizować", "The launcher looks for it by the name “$name” and will update it")) {
            work(null) { guess = listOf(false, true).flatMap { curse -> try { Mods.search(name, Kind.MODPACKS, games, loaders = Kind.MODPACKS.loaders(p), curse = curse) } catch (e: java.io.IOException) { emptyList() } }.let { all -> all.filter { it.title.equals(name, true) }.ifEmpty { all.take(3) } } }
        } else Card {
            Heading(Icon.MODPACK, t("Która to paczka?", "Which pack is it?"))
            if (list.isEmpty()) Text(t("Nie ma paczki o takiej nazwie. Zmień nazwę profilu na nazwę paczki i spróbuj ponownie.", "There is no pack of that name. Give the profile the pack's name and try again."), color = Muted)
            for (f in list) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(f.title, fontWeight = FontWeight.Bold)
                    Text((if (Curse.has(f.project)) "CurseForge" else "Modrinth") + if (f.author.isEmpty()) "" else " · ${f.author}", color = Muted, fontSize = 13.sp)
                }
                TextButton({ work(null, after = { round++ }) { Modpacks.remember(p, Modpacks.Origin(f.project, f.title, "", "", "")) } }) { Text(t("To ta", "This one")) }
            }
        }
        return
    }
    Card {
        Heading(Icon.MODPACK, origin.title.ifEmpty { t("Paczka modów", "Modpack") })
        Text(if (origin.number.isEmpty()) t("Launcher nie wie, którą wersję masz.", "The launcher does not know which version you have.") else t("Masz wersję ${origin.number}.", "You have version ${origin.number}."), color = Muted, fontSize = 14.sp)
        val list = newer
        if (list != null && list.isEmpty()) Text(t("To najnowsza wersja.", "This is the newest version."), color = look.light)
        for (v in list.orEmpty()) {
            val number = v.optString("version_number")
            // many packs have the game in the version's name already
            val game = game(v, games).let { if (it in number) "" else " (Minecraft $it)" }
            Primary(t("Aktualizuj do ", "Update to ") + number + game, Modifier.fillMaxWidth()) { ask = v }
        }
        if (working) Text(t("Chwila…", "One moment…") + progress, color = look.light)
        Row {
            if (list == null) TextButton({ work(null) { newer = Modpacks.newer(origin, Modpacks.versions(origin.project, games), p.version, games) } }) { Text(t("Sprawdź aktualizacje", "Check for updates")) }
            TextButton({ choosing = true }) { Text(t("Wybierz wersję", "Choose a version")) }
        }
    }
    if (choosing) Versions(Found(origin.project, origin.title, "", "", "", 0), Kind.MODPACKS, games, { choosing = false }) { choosing = false; ask = it }
    Awake()
    ask?.let { v ->
        val number = v.optString("version_number")
        val to = game(v, games)
        Dialog(
            t("Zmienić paczkę na $number?", "Change the pack to $number?"),
            (if (to == p.version) "" else t("Profil przejdzie na Minecraft $to. ", "The profile moves to Minecraft $to. ")) +
                (if (Install.versionOrder.compare(to, p.version) < 0) t("To starsza wersja niż teraz, a światów z nowszej gry może nie otworzyć albo je uszkodzić. ", "This version is older than the one now, and may not open worlds of a newer game, or may damage them. ") else "") +
                t("Światy, ustawienia gry i mody, które masz spoza paczki, zostają. Ustawienia modów będą takie jak w nowej paczce. Obecny zestaw zapisze się w kopiach modów.", "Worlds, the game's settings and mods you added yourself stay. The mods' own settings will be as in the new pack. The present set is kept under copies of mods."),
            t("Zmień", "Change"),
            {
                ask = null
                progress = ""
                var now: Profile? = null
                work(null, after = { now?.let(change); round++ }) {
                    val pack = File(cacheDir, "pack.mrpack")
                    try {
                        if (Curse.byHand(v)) throw Problem(t("Autor pozwala pobrać tę paczkę tylko ze strony CurseForge.", "The author lets you download this pack only from CurseForge's page."))
                        Mods.download(v, pack, if (Curse.has(origin.project)) ".zip" else Kind.MODPACKS.end)
                        now = Modpacks.update(filesDir, p, pack, versions, Modpacks.Origin.of(v, origin.title)) { done, all -> progress = megabytes(done, all) }
                        message = t("Paczka ma teraz wersję $number. Gdyby coś nie działało, poprzednie mody są w kopiach modów.", "The pack is now in version $number. If something does not work, the mods from before are under copies of mods.") + if (Hands.of(p).isEmpty()) "" else waiting
                    } finally {
                        pack.delete()
                    }
                }
            },
            t("Anuluj", "Cancel"), { ask = null },
        )
    }
}

/** The newest game a version of a pack is for. */
private fun game(v: JSONObject, games: List<String>) = v.getJSONArray("game_versions").let { a -> (0 until a.length()).map(a::getString) }.filter { it in games }.minByOrNull(games::indexOf).orEmpty()

/** What to tell the player when some files are only on CurseForge's page. */
internal val waiting get() = t(" Kilka plików trzeba jeszcze pobrać samemu: są w zakładce Mody, na górze.", " Some files still have to be downloaded by you: they are at the top of the Mods tab.")

/** Files that the player gets from CurseForge's page and then shows to the launcher. */
@Composable
internal fun MainActivity.HandsCard(place: Profile, round: Int, refresh: () -> Unit) {
    val hands = remember(place, round) { Hands.of(place) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { list ->
        if (list.isNotEmpty()) work(null, after = refresh) {
            val n = Mods.byHand(cacheDir, place, list.map { uri -> { contentResolver.openInputStream(uri)!! } })
            message = if (n == 0) t("To nie są pliki z tej listy albo mają inną wersję.", "These are not the files on the list, or they are of another version.") else t("Dodane pliki: $n.", "Files added: $n.")
        }
    }
    if (hands.isEmpty()) return
    Card {
        Heading(Icon.IMPORT, t("Do pobrania ręcznie (${hands.size})", "To download by hand (${hands.size})"))
        Text(t("Autorzy tych plików pozwalają je pobrać tylko ze strony CurseForge. Pobierz je przyciskiem obok, a potem wskaż launcherowi.", "The authors of these files let you download them only from CurseForge's page. Get them with the button beside, then show them to the launcher."), color = Muted, fontSize = 13.sp)
        for (h in hands) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(h.title.ifEmpty { h.name }, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(h.name, color = Muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Tool(Icon.WEB, t("Otwórz stronę: ${h.title}", "Open the page: ${h.title}"), look.light) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(h.page))) } catch (e: ActivityNotFoundException) { message = t("Nie ma przeglądarki, która otworzy tę stronę.", "There is no browser to open this page.") }
            }
            Tool(Icon.CLOSE, t("Nie chcę: ${h.title}", "I do not want it: ${h.title}")) { Hands.save(place, hands - h); refresh() }
        }
        Primary(t("Wskaż pobrane pliki", "Show the downloaded files"), Modifier.fillMaxWidth()) { pick.launch(arrayOf("*/*")) }
    }
}

/** Whether the profile's mods fit each other, with a tap that adds those missing. */
@Composable
internal fun MainActivity.CheckMods(p: Profile, round: Int, refresh: () -> Unit) {
    var found by remember(p, round) { mutableStateOf<List<ModCheck.Trouble>?>(null) }
    val list = found
    if (list == null) {
        Item(Icon.SEARCH, t("Sprawdź, czy mody do siebie pasują", "Check whether the mods fit each other"), t("Brakujące, podwójne i dla innej wersji gry", "Missing ones, doubles and those for another version")) { work(null) { found = ModCheck.of(p) } }
        return
    }
    Card {
        if (list.isEmpty()) Text(t("Mody do siebie pasują.", "The mods fit each other."), color = look.light)
        else Heading(Icon.BUG, t("Z tym gra może nie ruszyć", "The game may not start with these"))
        for (x in list) Text("• " + x.text, color = if (x.stops) Bad else Gold, fontSize = 14.sp)
        val missing = list.map { it.missing }.filter { it.isNotEmpty() }
        if (missing.isNotEmpty()) Primary(if (working) t("Szukam…", "Searching…") else t("Dodaj i włącz brakujące (${missing.size})", "Add and switch on what is missing (${missing.size})"), Modifier.fillMaxWidth()) {
            work(null, after = refresh) {
                val left = ModCheck.add(cacheDir, p, missing)
                message = if (left.isEmpty()) t("Brakujące mody są już w profilu i włączone.", "The missing mods are in the profile now, switched on.") else t("Tych nie udało się znaleźć: ", "These could not be found: ") + left.joinToString()
            }
        }
    }
}

/** Mods about to be switched off or deleted that others do not start without: the player says what to do with those. */
class Leaving(val mods: List<Mod>, val delete: Boolean, val broken: List<Mod>)

@Composable
internal fun MainActivity.LeavingDialog(l: Leaving, close: () -> Unit, go: (withOthers: Boolean) -> Unit) = AlertDialog(
    close, containerColor = Panel,
    title = { Text(if (l.delete) t("Usunąć mimo to?", "Delete anyway?") else t("Wyłączyć mimo to?", "Switch off anyway?"), fontWeight = FontWeight.Bold) },
    text = { Text(t("Bez tego gra się nie uruchomi, bo potrzebują tego: ", "The game will not start without it, because these need it: ") + l.broken.take(12).joinToString { it.name } + (if (l.broken.size > 12) "…" else "") + "." + if (l.delete) t(" Skasowanego pliku nie da się przywrócić.", " A deleted file cannot be brought back.") else "", color = Muted) },
    confirmButton = {
        Column(horizontalAlignment = Alignment.End) {
            TextButton({ close(); go(true) }) { Text(if (l.delete) t("Usuń, a zależne wyłącz (${l.broken.size})", "Delete, and switch those off (${l.broken.size})") else t("Wyłącz razem z zależnymi (${l.broken.size})", "Switch those off too (${l.broken.size})")) }
            TextButton({ close(); go(false) }) { Text(if (l.delete) t("Usuń mimo to", "Delete anyway") else t("Wyłącz mimo to", "Switch off anyway"), color = Bad) }
            TextButton(close) { Text(t("Anuluj", "Cancel"), color = Muted) }
        }
    },
)
