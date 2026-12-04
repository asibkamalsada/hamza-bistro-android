package de.hamzabistro.printstation.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.CardChoice
import de.hamzabistro.printstation.core.CardTerminal
import de.hamzabistro.printstation.core.CardTerminals
import de.hamzabistro.printstation.core.PaymentMethod

// "Karte" names the S-POS phone it went through (hamza-bistro-web
// 20261128100000_card_terminals): every phone is its own Sparkasse contract
// and payout, and the Kassensturz adds the card money up per phone.

/** Every phone [choice] offers, the usual one first. */
internal fun offeredTerminals(choice: CardChoice): List<CardTerminal> =
    when (choice) {
        is CardChoice.Usual -> listOf(choice.terminal) + choice.others
        is CardChoice.Ask -> choice.terminals
        CardChoice.NoList -> emptyList()
    }

/**
 * "Karte" at the door: one tap on this device's usual phone ("Karte · S-POS 2",
 * and "anderes S-POS" beside it), a pick with none, and as before with no
 * list. Then "In S-POS abgebucht" (#111), filled with the bill [total]: more
 * is the tip, less is refused. [onPaid] gets the phone (null for none) and
 * the tip (null for none).
 */
@Composable
internal fun CardButton(
    choice: CardChoice,
    total: Double,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onPaid: (CardTerminal?, Double?) -> Unit,
) {
    val context = LocalContext.current
    var picking by rememberSaveable { mutableStateOf(false) }
    // The phone it went through, kept while S-POS's amount is asked; asking while true.
    var asking by rememberSaveable { mutableStateOf(false) }
    var terminalId by rememberSaveable { mutableStateOf<Int?>(null) }
    val terminals = offeredTerminals(choice)
    Button(
        onClick = {
            when (choice) {
                is CardChoice.Usual -> {
                    terminalId = choice.terminal.id
                    asking = true
                }
                is CardChoice.Ask -> picking = true
                CardChoice.NoList -> {
                    terminalId = null
                    asking = true
                }
            }
        },
        modifier = modifier,
        enabled = enabled,
    ) {
        Text(CardTerminals.cardLabel(paymentLabel(context, PaymentMethod.CARD), choice))
    }
    if (choice is CardChoice.Usual && choice.others.isNotEmpty()) {
        TextButton(onClick = { picking = true }, enabled = enabled) { Text(stringResource(R.string.card_terminal_other)) }
    }
    if (picking) {
        CardTerminalDialog(
            terminals,
            onPick = { terminal ->
                picking = false
                terminalId = terminal.id
                asking = true
            },
            onDismiss = { picking = false },
        )
    }
    if (asking) {
        CardChargedDialog(
            total,
            onBook = { tip ->
                asking = false
                onPaid(terminals.firstOrNull { it.id == terminalId }, tip)
            },
            onDismiss = { asking = false },
        )
    }
}

/** "Welches S-POS?": the phones in use, one button each. */
@Composable
internal fun CardTerminalDialog(terminals: List<CardTerminal>, onPick: (CardTerminal) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.card_terminal_pick)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (terminal in terminals) {
                    OutlinedButton(onClick = { onPick(terminal) }, modifier = Modifier.fillMaxWidth()) { Text(terminal.name) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_back)) } },
    )
}
