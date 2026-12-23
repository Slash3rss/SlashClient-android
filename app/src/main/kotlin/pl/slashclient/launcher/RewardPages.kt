package pl.slashclient.launcher

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Date
import org.json.JSONObject

private enum class RewardTab { CHALLENGES, LIST, PROFILE, INVITES }

private fun day(at: Long) = DateFormat.getDateInstance(DateFormat.LONG).format(Date(at))

/** What is earned by playing, and how others see the player; also a friend's achievements and profile. */
@Composable
internal fun MainActivity.RewardsPage() = Page(player?.name ?: t("Osiągnięcia", "Achievements")) {
    val s = social ?: return@Page
    val state by s.state.collectAsState()
    if (!state.signedIn) return@Page SignInCard(s)
    val who = player
    // two things only some servers have: without them their tabs do not show
    val challenges = answerTo(state.rewards, who) { if (who == null) s.call("GET", "/v1/challenges") else JSONObject() }
    val invites = answerTo(state.rewards, who) { if (who == null) s.call("GET", "/v1/referrals") else JSONObject() }
    var part by remember { mutableStateOf(if (straightIn) RewardTab.INVITES else RewardTab.LIST).also { straightIn = false } }
    if (who == null) Unseen(s, state.rewards)
    if (who == null && "shop" !in state.off) Item(Icon.SHOP, t("Sklep", "Shop"), t("Kosmetyki za zebrane Iskry", "Cosmetics for the Sparks you collected")) { straight(MainActivity.Screen.COSMETICS) }
    Chips(
        listOfNotNull(
            RewardTab.LIST to t("Osiągnięcia", "Achievements"), (RewardTab.CHALLENGES to t("Wyzwania", "Challenges")).takeIf { challenges.value?.optBoolean("enabled") == true },
            (RewardTab.INVITES to t("Poleć", "Recommend")).takeIf { invites.value?.optBoolean("enabled") == true }, (RewardTab.PROFILE to t("Profil gracza", "Player's profile")).takeIf { "profiles" !in state.off },
        ), part,
    ) { part = it }
    when (part) {
        RewardTab.CHALLENGES -> challenges.value?.let { Challenges(it) }
        RewardTab.LIST -> Achievements(s, who, state.rewards)
        RewardTab.PROFILE -> (who?.handle ?: state.me?.handle)?.let { PlayerProfile(s, it, who == null, state.rewards) }
        RewardTab.INVITES -> invites.value?.let { Invites(it, invites.read) }
    }
}

/** Sparks that came while the player was away: the server pays by itself, so there is nothing to claim. */
@Composable
private fun MainActivity.Unseen(s: Social, round: Int) {
    val got = answerTo(round) { s.call("GET", "/v1/wallet?limit=1").optJSONObject("unseen") }
    val sum = got.value?.optInt("amount") ?: 0
    if (sum > 0) Card {
        Heading(Icon.GIFT, change(sum))
        Note(t("Tyle doszło od ostatniego razu. Iskry są już na Twoim koncie.", "This came in since last time. The Sparks are already on your account."))
        TextButton({ talk(after = got.read) { it.call("POST", "/v1/wallet/seen") } }) { Text("OK") }
    }
}

/** One thing to earn: its sign, name and how far the player is. */
@Composable
private fun MainActivity.Goal(sign: String, name: String, text: String, sparks: Int, done: Boolean, progress: Float?) = Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
    Column(Modifier.width(26.dp), horizontalAlignment = Alignment.CenterHorizontally) { Icon(sign, if (done) Gold else Faint, 18.sp) }
    Column(Modifier.weight(1f), Arrangement.spacedBy(4.dp)) {
        Text(name, fontWeight = FontWeight.Bold, color = if (done) Ink else Muted)
        if (text.isNotEmpty()) Note(text)
        if (progress != null && !done) LinearProgressIndicator({ progress.coerceIn(0f, 1f) }, Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)), color = look.accent, trackColor = Well, drawStopIndicator = {})
    }
    if (sparks > 0) Text(sparkAmount(sparks), color = if (done) Gold else Faint, fontWeight = FontWeight.Bold)
}

/** How far, in the words of the goal: "3 / 10". */
private fun far(value: Double, goal: Double) = java.text.NumberFormat.getInstance().apply { maximumFractionDigits = 1 }.let { "${it.format(minOf(value, goal))} / ${it.format(goal)}" }

// ---- challenges

@Composable
private fun MainActivity.Challenges(all: JSONObject) {
    // the phone's clock may be off, the server's is what counts
    val skew = remember(all) { all.optLong("now", System.currentTimeMillis()) - System.currentTimeMillis() }
    for ((key, title) in listOf("daily" to t("Dzisiaj", "Today"), "weekly" to t("Ten tydzień", "This week"))) all.optJSONObject(key)?.let { p ->
        Card {
            Heading(Icon.GIFT, title)
            Note(t("Nowe za ", "New ones in ") + timeLeft(p.optLong("endsAt") - System.currentTimeMillis() - skew))
            for (c in p.list("challenges")) Goal(
                Signs.of(c.optString("icon")), c.both("name"), far(c.optDouble("value", 0.0), c.optDouble("target", 0.0)), c.optInt("sparks"), !c.isNull("completedAt"), c.optDouble("progress", 0.0).toFloat(),
            )
            val bonus = p.optInt("bonus")
            if (bonus > 0) Text(
                if (!p.isNull("bonusAt")) t("Premia za wszystkie: ${change(bonus)}, już na Twoim koncie.", "Bonus for all of them: ${change(bonus)}, already on your account.")
                else t("Premia za ukończenie wszystkich: ${change(bonus)}.", "Bonus for completing all of them: ${change(bonus)}."), color = Gold, fontSize = 13.sp,
            )
        }
    }
    Note(t("Nagrody dochodzą same, gdy tylko ukończysz wyzwanie.", "Rewards come by themselves as soon as you complete a challenge."))
}

// ---- achievements

private fun category(id: String) = when (id) {
    "play" -> t("Gra", "Play")
    "streak" -> t("Serie", "Streaks")
    "social" -> t("Znajomi", "Friends")
    "community" -> t("Grupy i klany", "Groups and clans")
    "explore" -> t("Serwery", "Servers")
    "skyup" -> "SkyUp.pl"
    "sharing" -> t("Udostępnianie", "Sharing")
    "style" -> t("Styl", "Style")
    "invites" -> t("Zaproszenia", "Invites")
    "secret" -> t("Ukryte", "Hidden")
    else -> t("Inne", "Other")
}

@Composable
private fun MainActivity.Achievements(s: Social, who: Person?, round: Int) {
    val got = answerTo(who?.id, round) { s.call("GET", "/v1/achievements" + if (who == null) "" else "/${who.id}") }
    val all = got.value ?: return Waiting(got)
    val list = all.list("achievements")
    if (list.isEmpty()) return Card { Note(t("Nie ma tu jeszcze osiągnięć.", "There are no achievements here yet.")) }
    fun JSONObject.done() = !isNull("unlockedAt")
    Card {
        Heading(Icon.TROPHY, t("Zdobyte: ${list.count { it.done() }} z ${list.size}", "Unlocked: ${list.count { it.done() }} of ${list.size}"))
        all.optJSONObject("sparks")?.let { Text(t("Zdobyte Iskry: ${it.optInt("earned")} z ${it.optInt("total")}", "Sparks earned: ${it.optInt("earned")} of ${it.optInt("total")}"), color = Muted) }
        all.optJSONObject("stats")?.let { st ->
            val hours = java.text.NumberFormat.getInstance().apply { maximumFractionDigits = 1 }.format(st.optDouble("hours", 0.0))
            Note(t("Czas gry liczony przez serwer: $hours h · dni z rzędu: ${st.optInt("streak")} (najwięcej ${st.optInt("bestStreak")})", "Play time counted by the server: $hours h · days in a row: ${st.optInt("streak")} (best ${st.optInt("bestStreak")})"))
        }
        all.optJSONObject("rules")?.let { r -> Note(t("Dzień się liczy, gdy grasz co najmniej ${r.optInt("minMinutesPerDay")} min. Nagrody dochodzą same.", "A day counts when you play at least ${r.optInt("minMinutesPerDay")} min. Rewards come by themselves.")) }
    }
    val known = (all.optJSONArray("categories")?.strings().orEmpty() + list.map { it.optString("category") }).distinct().filter { c -> list.any { it.optString("category") == c } }
    var chosen by remember { mutableStateOf("") }
    val shown = chosen.takeIf { it in known } ?: known.first()
    Chips(known.map { c -> c to list.filter { it.optString("category") == c }.let { "${category(c)} ${it.count { a -> a.done() }}/${it.size}" } }, shown) { chosen = it }
    // the nearest ones first, those already earned last
    Card {
        for (a in list.filter { it.optString("category") == shown }.sortedBy { if (it.done()) 2.0 else -it.optDouble("progress", 0.0) }) Goal(
            Signs.of(a.optString("icon")), a.both("name"),
            listOfNotNull(
                a.both("description"), far(a.optDouble("value"), a.optDouble("goal")).takeIf { !a.done() && a.has("value") }, a.optJSONObject("reward")?.let { t("Nagroda: ", "Reward: ") + it.optString("name") },
                if (a.done()) t("Zdobyte: ", "Unlocked: ") + day(a.optLong("unlockedAt")) else null,
            ).joinToString("\n"),
            a.optInt("sparks"), a.done(), a.optDouble("progress", 0.0).toFloat().takeIf { a.has("progress") },
        )
    }
}

// ---- the player's profile

@Composable
private fun MainActivity.PlayerProfile(s: Social, handle: String, own: Boolean, round: Int) {
    val got = answerTo(handle, round) { s.call("GET", "/v1/profiles/${android.net.Uri.encode(handle)}").getJSONObject("profile") }
    val p = got.value ?: return Waiting(got)
    Card {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Face(Person(JSONObject(p.toString()).put("id", "")))
            Column {
                Text(p.optString("name"), fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Note("@${p.optString("handle")}" + if (p.optLong("memberSince") > 0) t(" · w SlashClient od ", " · on SlashClient since ") + day(p.optLong("memberSince")) else "")
            }
        }
        if (own) when (p.optString("visibility")) {
            "private" -> Text(t("Profil prywatny: inni go nie widzą.", "Private profile: nobody else sees it."), color = Gold)
            "friends" -> Text(t("Profil widzą tylko znajomi.", "Only friends see this profile."), color = Gold)
        }
        Line(t("Rangi", "Ranks"), p.list("ranks").joinToString { it.both("name") })
        p.optJSONObject("stats")?.let { st ->
            Line(t("Czas gry", "Play time"), "${st.optInt("hours")} h")
            Line(t("Dni z rzędu", "Days in a row"), t("${st.optInt("streak")}, najwięcej ${st.optInt("bestStreak")}", "${st.optInt("streak")}, best ${st.optInt("bestStreak")}"))
            if (st.has("sparks")) Line(t("Iskry", "Sparks"), sparkAmount(st.optInt("sparks")))
        }
        p.optJSONObject("achievements")?.let { Line(t("Osiągnięcia", "Achievements"), t("${it.optInt("unlocked")} z ${it.optInt("total")}", "${it.optInt("unlocked")} of ${it.optInt("total")}")) }
        Line(t("Klan", "Clan"), p.optJSONObject("clan")?.optString("name"))
        Line(t("Społeczności", "Communities"), p.list("communities").joinToString { it.optString("name") })
        Line("Minecraft", p.list("minecraft").joinToString { it.optString("name") })
        p.optJSONObject("cosmeticNames")?.let { n -> Line(t("Nosi", "Wears"), n.keys().asSequence().joinToString { n.optString(it) }) }
    }
    val url = s.server + p.optString("url").ifEmpty { "/u/${android.net.Uri.encode(handle)}" }
    Item(Icon.WEB, t("Otwórz profil na stronie", "Open the profile on the website"), url.removePrefix("https://")) { open(url) }
    Item(Icon.SHARE, t("Wyślij link do profilu", "Send a link to the profile"), t("Do dowolnej aplikacji", "To any app")) { send(url) }
    if (own) Item(Icon.SETTINGS, t("Co widzą inni", "What others see"), t("Prywatność profilu", "The profile's privacy")) { screen = MainActivity.Screen.ACCOUNT }
}

@Composable
private fun Line(name: String, value: String?) {
    // what a player hides, and what they do not have, takes no space
    if (!value.isNullOrEmpty()) Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        Text(name, Modifier.width(120.dp), color = Muted)
        Text(value, Modifier.weight(1f))
    }
}

/** Hands a text to another app the player picks. */
internal fun MainActivity.send(text: String) = startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))

// ---- inviting friends

@Composable
private fun MainActivity.Invites(r: JSONObject, read: () -> Unit) {
    val hours = java.text.NumberFormat.getInstance().format(r.optDouble("hoursGoal", 0.0))
    val days = r.optInt("daysGoal").let { t("$it " + if (it == 1) "dniu" else "dniach", "$it " + if (it == 1) "day" else "days") }
    Card {
        Heading(Icon.INVITE, t("Poleć SlashClient znajomym", "Recommend SlashClient to friends"))
        Note(
            t("Znajomy wpisuje Twój kod w ciągu kilku dni od założenia konta. Gdy połączy konto Minecraft i pogra $hours h w co najmniej $days, dostaniesz: ${sparks(r.optInt("inviterSparks"))}, a on: ${sparks(r.optInt("inviteeSparks"))}.",
                "A friend enters your code within a few days of making an account. Once they link a Minecraft account and play $hours h on at least $days, you get ${sparks(r.optInt("inviterSparks"))} and they get ${sparks(r.optInt("inviteeSparks"))}."),
        )
        SelectionContainer { Text(r.optString("code"), fontSize = 28.sp, fontWeight = FontWeight.Bold, color = Gold) }
        Primary(t("Wyślij zaproszenie", "Send an invite"), Modifier.fillMaxWidth()) {
            send(t("Zagraj ze mną w SlashClient! Mój kod: ${r.optString("code")}\n${r.optString("link")}", "Play with me in SlashClient! My code: ${r.optString("code")}\n${r.optString("link")}"))
        }
    }
    val by = r.optJSONObject("redeemed")
    if (by != null) Card { Text(t("Zaprosił Cię: ${by.optString("name")}", "You were invited by ${by.optString("name")}")) }
    else if (r.optBoolean("canRedeem")) Card {
        val offered = r.optJSONObject("suggested")
        var typed by remember { mutableStateOf(offered?.optString("code").orEmpty()) }
        Heading(Icon.GIFT, t("Masz kod od znajomego?", "Got a code from a friend?"))
        if (offered != null) Note(t("Zaprasza Cię ${offered.optString("name")}.", "${offered.optString("name")} invites you."))
        Note(t("Możesz wpisać jeden kod", "You can enter one code") + (if (r.isNull("redeemUntil")) "." else t(", do ", ", until ") + day(r.optLong("redeemUntil")) + "."))
        Field(typed, t("Kod znajomego", "Friend's code")) { typed = it.take(200) }
        if (inviteCode(typed).isNotEmpty()) Primary(t("Zatwierdź", "Confirm"), Modifier.fillMaxWidth()) {
            talk(after = read) {
                val name = it.call("POST", "/v1/referrals/redeem", JSONObject().put("code", inviteCode(typed))).getJSONObject("inviter").optString("name")
                message = t("Połączono z: $name. Nagrody dostaniecie oboje, gdy trochę pograsz.", "Connected with $name. You both get rewards once you have played a bit.")
            }
        }
    }
    val rewards = r.list("rewards")
    if (rewards.isNotEmpty()) Card {
        Heading(Icon.CAPE, t("Nagrody za zaproszenia", "Rewards for invites"))
        for (w in rewards) Goal(
            Icon.CAPE, t("Zaproszeni: ${w.optInt("count")}", "Invited: ${w.optInt("count")}"), if (w.isNull("itemName")) "" else w.optString("itemName"), w.optInt("sparks"), w.optBoolean("reached"),
            r.optInt("counted") / w.optInt("count").coerceAtLeast(1).toFloat(),
        )
    }
    val invited = r.list("invited")
    Card {
        Heading(Icon.FRIENDS, t("Zaproszeni znajomi", "Invited friends"))
        if (invited.isEmpty()) Note(t("Nikt jeszcze nie wpisał Twojego kodu.", "Nobody has entered your code yet."))
        for (f in invited) {
            val played = java.text.NumberFormat.getInstance().apply { maximumFractionDigits = 1 }.format(f.optDouble("hours", 0.0))
            Line(
                f.optString("name"),
                when (f.optString("status")) {
                    "counted" -> t("Zaliczone", "Counted")
                    "rejected" -> t("Odrzucone", "Rejected")
                    else -> t("Czeka: $played z $hours h, dni: ${f.optInt("days")} z ${r.optInt("daysGoal")}", "Waiting: $played of $hours h, days: ${f.optInt("days")} of ${r.optInt("daysGoal")}") +
                        if (f.optBoolean("minecraft")) "" else t("; brak konta Minecraft", "; no Minecraft account")
                },
            )
        }
    }
}
