package de.hamzabistro.printstation.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.CardCharge
import de.hamzabistro.printstation.core.CardCheck
import de.hamzabistro.printstation.core.CashUpText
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
                CardChargedField(charged, check) { charged = it }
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
