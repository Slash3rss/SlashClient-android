package pl.slashclient.launcher

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Currency
import java.util.Date
import java.util.Locale
import org.json.JSONObject

/** One payment for the project in words, the same as in the launcher on a PC (its paymentHistory.ts). */
class Payment(j: JSONObject) {
    val id = j.optString("id")
    private val currency = j.optString("currency")
    val at = j.optLong("at")
    val amount = money(j.optLong("amount"), currency)
    val test = j.optBoolean("test")
    val receipt = j.text("receipt").isNotEmpty()
    val refundable = j.optBoolean("refundable")
    val transaction = j.text("transaction")
    val what = t(j.text("tierName"), j.text("tierNameEn")) + " · " + when {
        j.optString("kind") == "monthly" -> if (j.optBoolean("renewal")) t("odnowienie subskrypcji", "subscription renewal") else t("co miesiąc", "monthly")
        j.optInt("days") > 0 -> t("jednorazowo, ${j.optInt("days")} dni", "once, ${j.optInt("days")} days")
        else -> t("jednorazowo", "once")
    }
    val how = listOf(
        mapOf("stripe" to "Stripe", "paypal" to "PayPal").let { it[j.text("provider")] ?: j.text("provider") },
        j.text("method").takeIf { it != j.text("provider") }.orEmpty().let { m -> mapOf("card" to t("karta", "card"), "blik" to "BLIK", "p24" to "Przelewy24", "paypal" to "PayPal", "link" to "Link", "klarna" to "Klarna", "revolut_pay" to "Revolut Pay", "sepa_debit" to "SEPA")[m] ?: m },
    ).filter { it.isNotEmpty() }.joinToString(" · ")
    val status = when (val s = j.text("status")) {
        "paid" -> t("opłacona", "paid")
        "pending" -> t("oczekuje", "pending")
        "failed" -> t("nieudana", "failed")
        "refunded" -> t("zwrócona", "refunded")
        "partially_refunded" -> t("częściowo zwrócona", "partly refunded") + " (${money(j.optLong("refundedAmount"), currency)})"
        "disputed" -> t("spór", "disputed")
        "mismatch" -> t("do wyjaśnienia", "being looked into")
        else -> s
    }
    val period = j.optJSONObject("period")?.let { p ->
        "${day(p.optLong("from"))} – ${if (p.isNull("to")) t("bez terminu", "no end") else day(p.optLong("to"))}" + if (p.isNull("endedAt")) "" else t(" (zakończone ${day(p.optLong("endedAt"))})", " (ended ${day(p.optLong("endedAt"))})")
    }.orEmpty()
    val refund = j.optJSONObject("refund")?.let { r ->
        when (r.optString("status")) {
            "pending" -> t("Prośba o zwrot: oczekuje na decyzję", "Refund request: waiting for a decision")
            "approved" -> t("Zwrot zaakceptowany, pieniądze są w drodze", "Refund accepted, the money is on its way")
            "rejected" -> t("Prośba o zwrot odrzucona", "Refund request rejected") + r.text("answer").let { if (it.isEmpty()) "" else ": $it" }
            "refunded" -> if ("refunded" in j.text("status")) "" else t("Zwrócono", "Refunded")
            else -> ""
        }
    }.orEmpty()

    companion object {
        private fun day(at: Long) = DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(at))

        /** Amounts come in the currency's smallest part. */
        fun money(minor: Long, currency: String): String = try {
            NumberFormat.getCurrencyInstance(if (t("pl", "en") == "pl") Locale("pl", "PL") else Locale.UK).apply { this.currency = Currency.getInstance(currency.uppercase()) }.format(minor / 100.0)
        } catch (e: IllegalArgumentException) {
            "%.2f %s".format(minor / 100.0, currency)
        }
    }
}

private const val PAGE = 10

/** The account's own payments for the project. Paying and asking for a refund happen on the website, as on a PC. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun MainActivity.Payments(s: Social, close: () -> Unit) {
    var from by remember { mutableIntStateOf(0) }
    val got = answerTo(from) { s.call("GET", "/v1/me/support/payments?limit=$PAGE&offset=$from").let { j -> Triple(from, j.getJSONArray("payments").objects().map(::Payment), j.optInt("total")) } }
    AlertDialog(
        close, containerColor = Panel, shape = RoundedCornerShape(16.dp),
        title = { Text(t("Historia płatności", "Payment history"), fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
                val (at, list, total) = got.value ?: return@Column Text(if (got.status == 404) t("Ten serwer nie pokazuje płatności.", "This server does not show payments.") else got.trouble ?: t("Wczytuję…", "Loading…"), color = if (got.trouble == null) Muted else Bad)
                if (got.trouble != null) Text(got.trouble, color = Bad)
                if (list.isEmpty()) Text(t("Nie ma jeszcze żadnych płatności.", "There are no payments yet."), color = Muted)
                for (p in list) Column(Modifier.fillMaxWidth().glass(12.dp, Well).padding(12.dp), Arrangement.spacedBy(3.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(p.what, Modifier.weight(1f), color = Ink, fontWeight = FontWeight.Bold)
                        Text(p.amount, color = Ink, fontWeight = FontWeight.Bold)
                    }
                    Note(listOf(moment(p.at), p.how, p.status, if (p.test) "TEST" else "").filter { it.isNotEmpty() }.joinToString(" · "))
                    if (p.period.isNotEmpty()) Note(t("Korzyści: ", "Benefits: ") + p.period)
                    if (p.refund.isNotEmpty()) Text(p.refund, color = Gold)
                    if (p.transaction.isNotEmpty()) Note(t("Transakcja: ", "Transaction: ") + p.transaction)
                    if (p.receipt || p.refundable) FlowRow {
                        if (p.receipt) TextButton({
                            work(null, always = true) {
                                val url = s.call("GET", "/v1/me/support/payments/${p.id}/receipt").text("url")
                                if (url.startsWith("https://")) runOnUiThread { open(url) } else throw Problem(t("Potwierdzenie nie jest jeszcze dostępne.", "The receipt is not available yet."))
                            }
                        }) { Text(t("Potwierdzenie", "Receipt")) }
                        if (p.refundable) TextButton({ open(s.server + t("/konto#wsparcie", "/account#wsparcie")) }) { Text(t("Poproś o zwrot", "Ask for a refund")) }
                    }
                }
                if (total > PAGE) Row {
                    if (at > 0) TextButton({ from = maxOf(0, at - PAGE) }) { Text(t("Nowsze", "Newer")) }
                    if (at + PAGE < total) TextButton({ from = at + PAGE }) { Text(t("Starsze", "Older")) }
                }
            }
        },
        confirmButton = { TextButton(close) { Text(t("Zamknij", "Close"), color = Muted) } },
    )
}
