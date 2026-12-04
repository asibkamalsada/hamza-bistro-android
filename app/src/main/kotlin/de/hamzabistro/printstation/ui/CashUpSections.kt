package de.hamzabistro.printstation.ui

import android.app.DatePickerDialog
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.AlarmPolicy
import de.hamzabistro.printstation.core.CardTerminal
import de.hamzabistro.printstation.core.CashUp
import de.hamzabistro.printstation.core.CashUpDriver
import de.hamzabistro.printstation.core.CashUpTerminal
import de.hamzabistro.printstation.core.CashUpText
import de.hamzabistro.printstation.core.CashUpWords
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// The Kassensturz (#114: a section of the Kassenbuch, no screen of its own):
// for one Leipzig day, what each driver should hand over in cash and what
// went through the card terminal, with the order numbers behind each sum.

/** "Fr., 02.10.2026", in the device's language. */
internal fun dayText(context: Context, day: LocalDate): String =
    DateTimeFormatter.ofPattern("EEE, dd.MM.yyyy", context.resources.configuration.locales[0]).format(day)

/** The Kassensturz's words, from the resources, for [day]. */
internal fun cashUpWords(context: Context, day: LocalDate): CashUpWords =
    CashUpWords(
        title = context.getString(R.string.cash_up_share_title, dayText(context, day)),
        delivered = context.getString(R.string.cash_up_delivered),
        cash = context.getString(R.string.pay_cash),
        card = context.getString(R.string.pay_card),
        online = context.getString(R.string.pay_online),
        unknown = context.getString(R.string.pay_unknown),
        nobody = context.getString(R.string.cash_up_nobody),
        pickup = context.getString(R.string.cash_up_pickup),
        empty = context.getString(R.string.cash_up_empty),
        perTerminal = context.getString(R.string.cash_up_per_terminal),
        terminalOff = context.getString(R.string.card_terminal_off),
        tipsIn = context.getString(R.string.cash_up_tips_in),
        tipsOut = context.getString(R.string.cash_up_tips_out),
        tip = context.getString(R.string.cash_up_tip),
    )

/**
 * The Android share sheet with the Kassensturz as plain text: to WhatsApp, to
 * email, to the owner; with the evening's close below it when there is one.
 */
internal fun shareCashUp(context: Context, cashUp: CashUp, terminals: List<CardTerminal>, closing: String? = null) {
    val words = cashUpWords(context, cashUp.date)
    val text = CashUpText.share(cashUp, words, terminals = terminals)
    val send =
        Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, words.title)
            .putExtra(Intent.EXTRA_TEXT, if (closing == null) text else text.trimEnd() + "\n\n" + closing)
    try {
        context.startActivity(Intent.createChooser(send, context.getString(R.string.cash_up_share)))
    } catch (e: ActivityNotFoundException) {
        // Nothing on the device takes text: nothing to share to.
    }
}

/** A day on a calendar, up to today. */
private fun pickDay(context: Context, day: LocalDate, today: LocalDate, onPicked: (LocalDate) -> Unit) {
    val dialog =
        DatePickerDialog(context, { _, year, month, dayOfMonth -> onPicked(LocalDate.of(year, month + 1, dayOfMonth)) }, day.year, day.monthValue - 1, day.dayOfMonth)
    dialog.datePicker.maxDate = today.atTime(23, 59).atZone(AlarmPolicy.LEIPZIG).toInstant().toEpochMilli()
    dialog.show()
}

/** "‹ Fr., 02.10.2026 ›", the date opening a calendar, and back to today. */
@Composable
internal fun DayPicker(day: LocalDate, today: LocalDate, onPick: (LocalDate) -> Unit) {
    val context = LocalContext.current
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        val previous = stringResource(R.string.cash_up_previous)
        val next = stringResource(R.string.cash_up_next)
        OutlinedButton(onClick = { onPick(day.minusDays(1)) }, modifier = Modifier.semantics { contentDescription = previous }) { Text("‹") }
        TextButton(onClick = { pickDay(context, day, today) { onPick(minOf(it, today)) } }, modifier = Modifier.weight(1f)) {
            Text(dayText(context, day), style = MaterialTheme.typography.titleMedium)
        }
        OutlinedButton(onClick = { onPick(day.plusDays(1)) }, enabled = day < today, modifier = Modifier.semantics { contentDescription = next }) {
            Text("›")
        }
        if (day != today) TextButton(onClick = { onPick(today) }) { Text(stringResource(R.string.cash_up_today)) }
    }
}

/** "Karte je S-POS": each phone's card money for the day, Stornos taken off, the unknown last. */
@Composable
internal fun TerminalsCard(rows: List<CashUpTerminal>, words: CashUpWords) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(words.perTerminal, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            for (row in rows) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(CashUpText.terminal(row, words), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Text(CashUpText.card(row.card, row.tips, words), style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** One driver's sums; the orders behind them a tap away, so a difference in the drawer can be traced. */
@Composable
internal fun DriverCard(driver: CashUpDriver, words: CashUpWords, terminals: List<CardTerminal>, key: String) {
    var open by rememberSaveable(key) { mutableStateOf(false) }
    Card(modifier = Modifier.fillMaxWidth().clickable { open = !open }) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "${CashUpText.driver(driver, words)} · ${CashUpText.totals(driver, words)}",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(CashUpText.split(driver, words), style = MaterialTheme.typography.bodyLarge)
            // The card tips go to whoever took the payment, in cash at the end of the shift.
            CashUpText.tipsOut(driver, words)?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            }
            Text(
                "${stringResource(R.string.cash_up_orders)} ${if (open) "▴" else "▾"}",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            if (open) {
                for (order in driver.orders) {
                    Text(CashUpText.order(order, words, terminals = terminals), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
