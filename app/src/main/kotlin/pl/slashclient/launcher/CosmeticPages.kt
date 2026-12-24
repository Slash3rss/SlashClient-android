package pl.slashclient.launcher

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

/** What the server said to a question, or why it did not; `read` asks once more. */
internal class Answer<T>(val value: T?, val trouble: String?, val status: Int, val read: () -> Unit)

/** Asks away from the screen's thread, and again when a key changes; what was there stays until the new answer comes. */
@Composable
internal fun <T> answerTo(vararg keys: Any?, ask: () -> T): Answer<T> {
    var round by remember { mutableIntStateOf(0) }
    var got by remember { mutableStateOf(Answer<T>(null, null, 0) { round++ }) }
    LaunchedEffect(round, *keys) {
        got = try {
            Answer(withContext(Dispatchers.IO) { ask() }, null, 200) { round++ }
        } catch (e: SocialError) {
            Answer(got.value, e.message, e.status) { round++ }
        } catch (e: JSONException) {
            Answer(got.value, t("Serwer odpowiedział czymś, czego launcher nie rozumie.", "The server's answer makes no sense to the launcher."), 200) { round++ }
        }
    }
    return got
}

/** In place of an answer that is not here. */
@Composable
internal fun MainActivity.Waiting(a: Answer<*>) = Card {
    Text(a.trouble ?: t("Wczytuję…", "Loading…"), color = Muted)
    if (a.trouble != null) TextButton(a.read) { Text(t("Spróbuj ponownie", "Try again")) }
}

private enum class Shelf { ITEMS, SETS, SHOP, HISTORY }

/** What the player can wear in the game, and the shop where Sparks are spent. */
@Composable
internal fun MainActivity.CosmeticsPage() = Page(t("Kosmetyki", "Cosmetics")) {
    val s = social ?: return@Page
    val state by s.state.collectAsState()
    if (!state.signedIn) return@Page SignInCard(s)
    // the shop closes when an administrator turns it off
    val shopOpen = "shop" !in state.off
    val got = answerTo(state.me?.id, state.rewards, shopOpen) { Catalog(s.call("GET", "/v1/cosmetics")) to s.call("GET", "/v1/me") }
    val (all, me) = got.value ?: return@Page Waiting(got)
    var shelf by remember { mutableStateOf(if (straightIn && shopOpen) Shelf.SHOP else Shelf.ITEMS).also { straightIn = false } }
    var slot by remember { mutableStateOf("cape") }
    var mine by remember { mutableStateOf(false) }
    var character by remember { mutableStateOf("") }
    var open by remember { mutableStateOf<Cosmetic?>(null) }
    val characters = me.list("minecraft")
    val worn = Cosmetics.worn(me, character)
    val balance = all.balance.takeIf { shopOpen }
    fun wear(parts: Map<String, String>, done: String) = talk(done, after = got.read) { it.wear(Cosmetics.request(parts, character)) }

    if (all.balance != null) Card {
        Heading(Icon.STAR, sparks(all.balance))
        Note(t("Iskry zbierasz za osiągnięcia i wyzwania. Nie da się ich kupić.", "You collect Sparks for achievements and challenges. They cannot be bought."))
    }
    Chips(
        listOfNotNull(
            Shelf.ITEMS to t("Przedmioty", "Items"), (Shelf.SETS to t("Zestawy", "Sets")).takeIf { all.sets.isNotEmpty() },
            (Shelf.SHOP to t("Sklep", "Shop")).takeIf { balance != null }, (Shelf.HISTORY to t("Historia Iskier", "Sparks history")).takeIf { all.balance != null },
        ), shelf,
    ) { shelf = it }
    if (characters.isNotEmpty() && (shelf == Shelf.ITEMS || shelf == Shelf.SETS)) Card {
        Note(t("Dla kogo zakładasz", "Who you are dressing"))
        Chips(listOf("" to t("Całe konto", "Whole account")) + characters.map { it.getString("uuid") to it.optString("name") + if (it.isNull("loadout")) "" else t(" (własny zestaw)", " (own set)") }, character) { character = it }
        if (character.isNotEmpty() && characters.any { it.getString("uuid") == character && !it.isNull("loadout") })
            TextButton({ talk(t("Ta postać nosi teraz to, co całe konto.", "This character now wears what the whole account does."), after = got.read) { it.wear(JSONObject().put("character", character).put("own", false)) } }) { Text(t("Noś to, co całe konto", "Wear what the whole account does")) }
    }
    when (shelf) {
        Shelf.ITEMS -> {
            Chips(Cosmetics.slots.filter { (id, _) -> all.items.any { it.slot == id } }.map { (id, name) -> id to if (id in worn) "$name ✓" else name }, slot) { slot = it }
            Toggle(t("Tylko to, co mam", "Only what I have"), mine) { mine = it }
            worn[slot]?.let { id ->
                val name = all.items.find { it.slot == slot && it.id == id }?.name ?: id
                Item(Icon.CLOSE, t("Zdejmij: $name", "Take off: $name"), t("Teraz to nosisz", "You are wearing it now")) { wear(mapOf(slot to ""), t("Zdjęte.", "Taken off.")) }
            }
            Shelves(s, all.items.filter { it.slot == slot && (it.available || !mine) }.sortedBy { !it.available }, worn, slot + mine) { open = it }
        }
        Shelf.SETS -> for (set in all.sets) Card {
            val have = set.parts.filter { it.available }
            Heading(Icon.SKIN, "${set.name} · ${have.size}/${set.parts.size}")
            Shelves(s, set.parts, worn, set.name) { open = it }
            if (have.isNotEmpty() && have.any { worn[it.slot] != it.id }) Primary(t("Załóż zestaw", "Wear the set"), Modifier.fillMaxWidth()) {
                wear(have.associate { it.slot to it.id }, t("Założono części: ${have.size} z ${set.parts.size}.", "Parts put on: ${have.size} of ${set.parts.size}."))
            }
        }
        Shelf.SHOP -> {
            val sold = all.items.filter { it.forSale }.sortedBy { it.price }
            Note(if (sold.isEmpty()) t("Masz już wszystko, co jest w sklepie.", "You have everything the shop sells.") else t("Kupione rzeczy zostają na Twoim koncie na zawsze.", "What you buy stays on your account for good."))
            Shelves(s, sold, worn, "shop") { open = it }
        }
        Shelf.HISTORY -> History(s, state.rewards)
    }
    if ("support" !in state.off) Item(Icon.HEART, t("Wesprzyj projekt", "Support the project"), t("Otwiera stronę SlashClient w przeglądarce", "Opens the SlashClient website in the browser")) { open(s.server + t("/wsparcie", "/support")) }
    var paid by remember { mutableStateOf(false) }
    if ("support" !in state.off) Item(Icon.RECEIPT, t("Historia płatności", "Payment history"), t("Twoje wpłaty na projekt, potwierdzenia i zwroty", "What you paid for the project, receipts and refunds")) { paid = true }
    if (paid) Payments(s) { paid = false }
    open?.let { c -> Closeup(s, c, worn[c.slot] == c.id, balance, { open = null }) { on ->
        open = null
        if (on != null) wear(mapOf(c.slot to if (on) c.id else ""), if (on) t("${c.name}: założone.", "${c.name}: put on.") else t("Zdjęte.", "Taken off."))
        else {
            var left = 0
            work(null, always = true, after = { got.read(); if (left >= 0) message = t("Kupiono: ${c.name}. Zostało Ci ${sparks(left)}.", "Bought: ${c.name}. You have ${sparks(left)} left.") }) {
                left = -1
                // the player said yes to this price, and an administrator could have changed it since the page was read
                val now = Catalog(s.call("GET", "/v1/cosmetics")).items.find { it.id == c.id && it.slot == c.slot }
                if (now?.price != c.price) throw Problem(t("Cena się zmieniła. Sprawdź ją i spróbuj ponownie.", "The price has changed. Check it and try again."))
                left = s.call("POST", "/v1/shop/${c.id}/buy", JSONObject()).getInt("balance")
            }
        }
    } }
}

/** Three in a row; a long list grows when asked, so a page with a hundred pictures opens fast. */
@Composable
private fun MainActivity.Shelves(s: Social, items: List<Cosmetic>, worn: Map<String, String>, key: String, pick: (Cosmetic) -> Unit) {
    var shown by remember(key) { mutableIntStateOf(24) }
    if (items.isEmpty()) return Note(t("Nic tu jeszcze nie masz.", "You have nothing here yet."))
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in items.take(shown).chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (c in row) {
                val on = worn[c.slot] == c.id
                Column(
                    Modifier.weight(1f).glass(10.dp, if (on) look.accent.copy(alpha = .25f) else Well, if (on) look.accent.copy(alpha = .6f) else GlassEdge).clickable(role = Role.Button) { pick(c) }.padding(10.dp),
                    Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally,
                ) {
                    CosmeticPicture(s, c, Modifier.fillMaxWidth().height(64.dp))
                    Text(c.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (on) t("Nosisz", "Worn") else if (c.available) t("Masz", "Yours") else if (c.forSale) sparkAmount(c.price) else t("Zablokowane", "Locked"), fontSize = 12.sp, color = if (on) look.light else if (c.forSale) Gold else if (c.available) Muted else Faint, maxLines = 1)
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
        if (items.size > shown) TextButton({ shown += 24 }) { Text(t("Pokaż więcej", "Show more")) }
    }
}

@Composable
private fun MainActivity.CosmeticPicture(s: Social, c: Cosmetic, modifier: Modifier) {
    val cut = Cosmetics.picture(c.slot, c.id)
    val picture by produceState<Bitmap?>(null, c.id, c.slot) { value = null; value = cut?.let { withContext(Dispatchers.IO) { Cosmetics.load(s.server, it) } } }
    Box(modifier, Alignment.Center) {
        val b = picture
        if (cut == null) Icon(Signs.item(c.slot, c.id), look.light, 28.sp)
        // small pictures are made of big dots, and stay sharp that way
        else if (b != null) Image(b.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Fit, filterQuality = if (b.height < 100) FilterQuality.None else FilterQuality.Medium)
    }
}

/** One item up close. `act`: true puts it on, false takes it off, null buys it. */
@Composable
private fun MainActivity.Closeup(s: Social, c: Cosmetic, on: Boolean, balance: Int?, close: () -> Unit, act: (Boolean?) -> Unit) {
    // a cape shows on the player; the other shapes would need a renderer of their own
    val dressed by produceState<Pair<Skin, Bitmap>?>(null, c.id) {
        val who = account
        if (c.slot == "cape" && who != null) value = withContext(Dispatchers.IO) {
            try { Skins.current(this@Closeup, who)?.let { skin -> Cosmetics.whole(s.server, "capes/${c.id}")?.let { skin to it } } } catch (e: java.io.IOException) { null }
        }
    }
    val sale = c.forSale && balance != null
    val short = if (sale) c.price - balance!! else 0
    AlertDialog(
        close, containerColor = Panel,
        title = { Text(if (sale) t("Kupić „${c.name}”?", "Buy “${c.name}”?") else c.name, fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp), Alignment.CenterHorizontally) {
                val d = dressed
                if (d != null) SkinView(d.first, Modifier.fillMaxWidth().height(240.dp), cape = d.second, back = true) else CosmeticPicture(s, c, Modifier.size(140.dp))
                Text(
                    when {
                        c.available -> t("Widzą to gracze z SlashClient, na każdym serwerze.", "Players with SlashClient see it, on every server.")
                        !sale -> if (c.forSale) t("Sklep jest teraz zamknięty.", "The shop is closed now.") else c.how()
                        short > 0 -> t("Cena: ${sparks(c.price)}. Brakuje Ci: ${sparks(short)}.", "Price: ${sparks(c.price)}. You are short of ${sparks(short)}.")
                        else -> t("Cena: ${sparks(c.price)}. Po zakupie zostanie Ci ${sparks(-short)}. Przedmiot zostaje na Twoim koncie na zawsze, a Iskier nie da się odzyskać.", "Price: ${sparks(c.price)}. You will have ${sparks(-short)} left. The item stays on your account for good, and the Sparks cannot be given back.")
                    },
                    color = Muted, textAlign = TextAlign.Center,
                )
            }
        },
        confirmButton = {
            if (c.available) TextButton({ act(!on) }) { Text(if (on) t("Zdejmij", "Take off") else t("Załóż", "Put on")) }
            else if (sale && short <= 0) TextButton({ act(null) }) { Text(t("Kup za ${sparkAmount(c.price)}", "Buy for ${sparkAmount(c.price)}")) }
        },
        dismissButton = { TextButton(close) { Text(t("Zamknij", "Close"), color = Muted) } },
    )
}

/** What came in and what was spent. */
@Composable
private fun MainActivity.History(s: Social, round: Int) {
    val got = answerTo(round) { s.call("GET", "/v1/wallet?limit=100").list("ledger") }
    val list = got.value ?: return Waiting(got)
    val time = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
    Card {
        if (list.isEmpty()) Note(t("Tu pojawi się każda zdobyta i wydana Iskra.", "Every Spark earned and spent will show here."))
        for (e in list) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val why = when (e.optString("reason")) {
                    "achievement" -> t("Osiągnięcie", "Achievement")
                    "challenge" -> t("Wyzwanie", "Challenge")
                    "purchase" -> t("Zakup", "Purchase")
                    "referral" -> t("Zaproszenie", "Invite")
                    else -> t("Od administratora", "From an administrator")
                }
                Text(listOf(why, e.both("label").ifEmpty { e.optString("note") }).filter { it.isNotEmpty() }.joinToString(": "))
                Note(time.format(Date(e.optLong("at"))))
            }
            e.optInt("amount").let { Text(change(it), color = if (it < 0) Muted else Gold, fontWeight = FontWeight.Bold) }
        }
    }
}
