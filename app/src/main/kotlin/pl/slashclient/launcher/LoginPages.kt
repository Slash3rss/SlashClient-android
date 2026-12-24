package pl.slashclient.launcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.json.JSONObject

// Signing in with Discord, Google, GitHub and Microsoft, and which of them open the account.

/** On the sign-in card: the ways that need no Minecraft account. */
@Composable
internal fun LoginButtons(s: Social, health: JSONObject?) {
    val offered = Logins.offered(health)
    if (offered.isEmpty()) return
    Note(
        if (health?.optJSONArray("signup").words().isNotEmpty()) t("Albo zaloguj się innym sposobem. Bez konta SlashClient założysz nowe i wybierzesz nick, a konto Minecraft nie jest potrzebne:", "Or sign in another way. Without a SlashClient account you will make one and pick a nick, and no Minecraft account is needed:")
        else t("Masz już konto SlashClient? Zaloguj się sposobem, który wcześniej do niego podpiąłeś:", "Have a SlashClient account already? Sign in with what you linked to it before:"),
    )
    for (p in offered) TextButton({ s.logins.start(p, false) }) { Text(t("Zaloguj przez ${Logins.NAMES[p]}", "Sign in with ${Logins.NAMES[p]}")) }
}

/** On the account's page: what signs in to it, to add and take off. */
@Composable
internal fun MainActivity.LoginCard(me: Me, s: Social) {
    val offered = asked(s) { Logins.offered(it.health()) }.value
    if (offered.isNullOrEmpty()) return
    var sure by remember { mutableStateOf<Sure?>(null) }
    Card {
        Heading(Icon.KEY, t("Logowanie", "Signing in"))
        Note(t("Połącz inne konta, żeby zalogować się do SlashClient każdym z nich.", "Link other accounts to sign in to SlashClient with any of them."))
        for ((p, name) in Logins.NAMES) {
            val has = p in me.providers
            if (has || p in offered) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, Modifier.weight(1f), if (has) Ink else Muted, fontWeight = FontWeight.Bold)
                if (!has) TextButton({ s.logins.start(p, true) }) { Text(t("Połącz", "Link")) }
                else TextButton({
                    sure = Sure(t("Odłączyć $name?", "Unlink $name?"), t("Nie zalogujesz się już przez $name do tego konta SlashClient.", "You will no longer sign in to this SlashClient account with $name."), t("Odłącz", "Unlink")) { talk { it.logins.unlink(p) } }
                }) { Text(t("Odłącz", "Unlink"), color = Bad) }
            }
        }
    }
    Ask(sure) { sure = null }
}

/** The way through the browser and what comes after it, over whatever page is open. */
@Composable
internal fun MainActivity.LoginDialogs() {
    val logins = social?.logins ?: return
    val state by logins.state.collectAsState()
    val l = state ?: return
    val cancel = t("Anuluj", "Cancel")
    val title = if (l.link) t("Połącz ${l.name}", "Link ${l.name}") else t("Zaloguj przez ${l.name}", "Sign in with ${l.name}")
    when {
        l.said != null -> Dialog("SlashClient", l.said, "OK", { logins.close(); if (l.done && !l.link) askNotes() })
        l.signup != null -> {
            var nick by remember(l.signup) { mutableStateOf(l.nick) }
            Form(t("Wybierz nick", "Pick a nick"), t("Załóż konto", "Make the account"), { if (nick.isNotBlank()) talk { it.logins.signUp(l, nick) } }, logins::close) {
                Note(t("Tak zobaczą Cię znajomi. Litery bez polskich znaków, cyfry, _ i kropka, do 24 znaków. Później możesz go zmienić w ustawieniach konta.", "This is how friends will see you. Plain letters, digits, _ and a dot, up to 24 characters. You can change it later in the account's settings."))
                Field(nick, t("Nick", "Nick")) { nick = it.trim().take(24) }
            }
        }
        l.move != null -> {
            val m = l.move
            val about = listOfNotNull(
                t("Konto @${m.handle}, znajomych: ${m.friends}", "Account @${m.handle}, friends: ${m.friends}"),
                if (m.minecraft.isEmpty()) null else t("konta Minecraft: ", "Minecraft accounts: ") + m.minecraft.joinToString(),
            ).joinToString(", ")
            val what = if (m.removes) t("To jedyny sposób logowania tamtego konta, więc zostanie ono usunięte razem ze znajomymi, Iskrami i kosmetykami. Nic z niego nie przejdzie na to konto. Admin może je przywrócić przez jakiś czas.", "This is that account's only way to sign in, so the account will be deleted with its friends, Sparks and cosmetics. Nothing of it moves to this account. An admin can bring it back for some time.")
                else t("Tamto konto zostaje i dalej loguje się innymi sposobami. Przenosi się tylko ${l.name}.", "That account stays and still signs in other ways. Only ${l.name} moves.")
            Dialog(
                t("${l.name} ma już inne konto SlashClient. Przenieść logowanie tutaj?", "Another SlashClient account uses this ${l.name} login. Move it here?"), "$about.\n\n$what",
                if (m.removes) t("Przenieś i usuń tamto konto", "Move and delete that account") else t("Przenieś", "Move"),
                {
                    logins.close()
                    talk(if (m.removes) t("Przeniesiono ${l.name}, konto @${m.handle} usunięte.", "Moved ${l.name}, the account @${m.handle} is deleted.") else t("Przeniesiono ${l.name} z konta @${m.handle}.", "Moved ${l.name} from the account @${m.handle}.")) { it.logins.move(m) }
                },
                cancel, logins::close,
            )
        }
        l.url.isEmpty() -> Dialog(title, t("Chwila…", "One moment…"), cancel, logins::close)
        l.code.isNotEmpty() -> Dialog(title, t("Skopiujemy kod i otworzymy stronę ${l.name}. Wklej kod, zaloguj się i wróć tutaj.", "We will copy the code and open the page of ${l.name}. Paste the code, sign in and come back here."), t("Skopiuj i otwórz", "Copy and open"), { copy(l.code); open(l.url) }, cancel, logins::close, big = l.code)
        else -> Dialog(title, t("Zaloguj się w przeglądarce i wróć tutaj. Na końcu strona zapyta „Czy to Ty?”: potwierdź tylko, jeśli pokazuje ten sam kod.", "Sign in in the browser and come back here. At the end the page asks “Was it you?”: confirm only if it shows the same code."), t("Otwórz przeglądarkę", "Open the browser"), { open(l.url) }, cancel, logins::close, big = l.confirm.ifEmpty { null })
    }
}
