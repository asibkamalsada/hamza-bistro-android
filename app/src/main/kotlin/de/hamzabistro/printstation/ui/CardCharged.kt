package de.hamzabistro.printstation.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.CardCharge
import de.hamzabistro.printstation.core.CardCheck
import de.hamzabistro.printstation.core.CardTerminal
import de.hamzabistro.printstation.core.CashUpText
import de.hamzabistro.printstation.core.CounterSale
import de.hamzabistro.printstation.core.CounterSales
import de.hamzabistro.printstation.core.TipPicker
import de.hamzabistro.printstation.core.Tips

// "In S-POS abgebucht" (#111): before a card payment is booked, at the
// counter and at the door, what S-POS actually charged is said, filled
// with the bill so the usual case is one tap. More than the bill is booked
// as the card tip (hamza-bistro-web 20261128110000), so a tip can no longer
// hide a missing amount in the evening's Tagesabgleich. Less is refused: a
// second payment in S-POS over the rest, then the sum of both.

/**
 * Asks what S-POS charged for [total]. [onBook] gets the tip (null for just
 * the bill) once the amount covers the bill.
 */
@Composable
internal fun CardChargedDialog(total: Double, onBook: (tip: Double?) -> Unit, onDismiss: () -> Unit) {
    var charged by rememberSaveable(total) { mutableStateOf(CardCheck.start(total, null)) }
    val check = CardCheck.of(charged, total)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.card_charged_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.card_charged_bill, CashUpText.euro(total)))
                Text(stringResource(R.string.card_charged_only_success), style = MaterialTheme.typography.bodySmall)
                CardTipPicker(total, charged, check) { charged = it }
            }
        },
        confirmButton = {
            Button(onClick = { if (CardCheck.bookable(check)) onBook(CardCheck.tip(check)) }, enabled = CardCheck.bookable(check)) {
                Text(stringResource(R.string.card_charged_book))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_back)) } },
    )
}

/**
 * The "In S-POS abgebucht" field: [charged] as typed, [check] what it means
 * against the bill. In the dialog at the door, and right on the Kasse's card
 * page, where "Karte bezahlt" books with it in one tap.
 */
@Composable
internal fun CardChargedField(charged: String, check: CardCharge, modifier: Modifier = Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = charged,
        onValueChange = { onChange(it.take(9)) },
        label = { Text(stringResource(R.string.card_charged_field)) },
        singleLine = true,
        isError = !CardCheck.bookable(check),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        supportingText = { Text(chargeText(check)) },
        modifier = modifier.fillMaxWidth(),
    )
}

@Composable
private fun chargeText(check: CardCharge): String =
    when (check) {
        CardCharge.NoAmount -> stringResource(R.string.card_charged_none)
        CardCharge.Exact -> stringResource(R.string.card_charged_exact)
        is CardCharge.WithTip -> stringResource(R.string.card_charged_tip, CashUpText.euro(check.tip))
        is CardCharge.Short -> stringResource(R.string.card_charged_short, CashUpText.euro(check.missing))
        is CardCharge.TooMuch -> stringResource(R.string.card_charged_too_much, CashUpText.euro(Tips.MAX))
    }

/**
 * Trinkgeld at a tap (#141): what S-POS must show and the tip in it, the
 * round totals for [total] ("10 €"), "+1 €" and "+2 €" on top, "Zurücksetzen",
 * and "Anderer Betrag" for the field. [charged] stays the one amount held,
 * so [check] reads it as before. On the Kasse's card page and at the door.
 */
@Composable
internal fun CardTipPicker(
    total: Double,
    charged: String,
    check: CardCharge,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onChange: (String) -> Unit,
) {
    var other by rememberSaveable(total) { mutableStateOf(false) }
    val tip = TipPicker.tip(charged, total)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (CardCheck.bookable(check)) {
            Text(
                stringResource(R.string.tip_spos_shows, CashUpText.euro(CounterSales.euros(CounterSales.cents(total) + CounterSales.cents(tip)))) +
                    " · " +
                    stringResource(R.string.tip_is, CashUpText.euro(tip)),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.Center,
            )
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (euros in TipPicker.suggestions(total)) {
                OutlinedButton(onClick = { onChange(TipPicker.charged(euros)) }, enabled = enabled, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.tip_round, euros.toInt()), maxLines = 1)
                }
            }
            for (step in TipPicker.STEPS) {
                val next = TipPicker.plus(charged, total, step)
                OutlinedButton(onClick = { next?.let(onChange) }, enabled = enabled && next != null, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.tip_plus, step), maxLines = 1)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton(onClick = { onChange(Tips.start(total)) }, enabled = enabled && TipPicker.hasTip(charged, total)) {
                Text(stringResource(R.string.tip_reset))
            }
            TextButton(onClick = { other = !other }, enabled = enabled) { Text(stringResource(R.string.tip_other)) }
        }
        // A typed amount that is no payment says why, even with the field put away.
        if (other || !CardCheck.bookable(check)) CardChargedField(charged, check, Modifier.widthIn(max = 360.dp), onChange)
    }
}

/**
 * "Trinkgeld nachtragen" (hamza-bistro-web 20261212130000, ADR 0013): the
 * customer gives a tip after "Karte bezahlt". It is charged on S-POS as a
 * second payment and booked here as its own Beleg; the sale stays as it was.
 * [terminals] are the S-POS phones to pick from, the sale's picked already.
 */
@Composable
internal fun TipLaterDialog(sale: CounterSale, terminals: List<CardTerminal>, onBook: (Double, CardTerminal?) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable(sale.id) { mutableStateOf("") }
    var picked by remember(sale.id, terminals) { mutableStateOf(terminals.firstOrNull { it.id == sale.cardTerminalId }) }
    val amount = TipPicker.addition(text, sale)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.tip_later_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.tip_later_text))
                Text(
                    if (amount != null) stringResource(R.string.tip_later_amount, CashUpText.euro(amount))
                    else stringResource(R.string.tip_later_max, CashUpText.euro(TipPicker.room(sale))),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (step in TipPicker.STEPS) {
                        val next = TipPicker.addMore(text, sale, step)
                        OutlinedButton(onClick = { next?.let { text = it } }, enabled = next != null, modifier = Modifier.weight(1f)) {
                            Text(stringResource(R.string.tip_plus, step), maxLines = 1)
                        }
                    }
                    TextButton(onClick = { text = "" }, enabled = text.isNotEmpty(), modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.tip_reset), maxLines = 1)
                    }
                }
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(6) },
                    label = { Text(stringResource(R.string.tip_later_field)) },
                    singleLine = true,
                    isError = text.isNotBlank() && amount == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (terminals.isNotEmpty()) {
                    Text(stringResource(R.string.card_terminal_pick), style = MaterialTheme.typography.bodySmall)
                    for (row in terminals.chunked(3)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (terminal in row) {
                                if (terminal == picked) {
                                    Button(onClick = { picked = terminal }, modifier = Modifier.weight(1f)) { Text(terminal.name, maxLines = 1) }
                                } else {
                                    OutlinedButton(onClick = { picked = terminal }, modifier = Modifier.weight(1f)) { Text(terminal.name, maxLines = 1) }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { amount?.let { onBook(it, picked) } }, enabled = amount != null && (terminals.isEmpty() || picked != null)) {
                Text(stringResource(R.string.tip_later_book))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_back)) } },
    )
}
