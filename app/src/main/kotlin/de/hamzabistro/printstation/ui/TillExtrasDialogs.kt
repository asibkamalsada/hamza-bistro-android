package de.hamzabistro.printstation.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.BasketLine
import de.hamzabistro.printstation.core.CounterSales
import de.hamzabistro.printstation.core.TillExtras

// Lines at the Kasse that are not on the board (hamza-bistro-web
// 20261128210000_counter_free_lines): "Freier Betrag" and "Pfand zurück",
// beside where it is eaten, over the basket. And what comes off the goods
// (20261205100000_counter_discounts): "Rabatt", and "Personalessen", which is
// built but not offered (TillExtras.STAFF_MEAL_OFFERED).

/** One button where the bin was: a free amount, Pfand back, a Rabatt, and everything out again (asked first). */
@Composable
internal fun TillBasketMenu(enabled: Boolean, canClear: Boolean, onAdd: (BasketLine) -> Unit, onClear: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    var free by rememberSaveable { mutableStateOf(false) }
    var pfand by rememberSaveable { mutableStateOf(false) }
    var discount by rememberSaveable { mutableStateOf(false) }
    var staffMeal by rememberSaveable { mutableStateOf(false) }
    var clearing by remember { mutableStateOf(false) }
    val words = stringResource(R.string.till_extra)
    Box {
        IconButton(onClick = { open = true }, enabled = enabled, modifier = Modifier.size(52.dp)) {
            Icon(painterResource(R.drawable.ic_menu), contentDescription = words)
        }
        DropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.till_free), fontSize = 18.sp) },
                onClick = {
                    open = false
                    free = true
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.till_pfand_back), fontSize = 18.sp) },
                onClick = {
                    open = false
                    pfand = true
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.till_discount), fontSize = 18.sp) },
                onClick = {
                    open = false
                    discount = true
                },
            )
            // Not offered (the owner, 04.12.2026): staff do not eat here, and the
            // owner's own meals go by the Pauschbeträge, never through the till.
            // The dialog and the database's rules stay, unused, for the day that
            // changes: TillExtras.STAFF_MEAL_OFFERED.
            if (TillExtras.STAFF_MEAL_OFFERED) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.till_staff_meal), fontSize = 18.sp) },
                    onClick = {
                        open = false
                        staffMeal = true
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.till_clear), fontSize = 18.sp) },
                enabled = canClear,
                onClick = {
                    open = false
                    clearing = true
                },
            )
        }
    }
    if (clearing && canClear) {
        AskFirst(stringResource(R.string.till_clear_title), null, stringResource(R.string.till_clear), onDismiss = { clearing = false }) {
            clearing = false
            onClear()
        }
    }
    if (free) {
        FreeAmountDialog(
            onAdd = {
                free = false
                onAdd(it)
            },
            onDismiss = { free = false },
        )
    }
    if (pfand) {
        val name = stringResource(R.string.till_pfand_back)
        PfandBackDialog(
            name,
            onAdd = {
                pfand = false
                onAdd(it)
            },
            onDismiss = { pfand = false },
        )
    }
    if (discount) {
        DiscountDialog(
            onAdd = {
                discount = false
                onAdd(it)
            },
            onDismiss = { discount = false },
        )
    }
    if (staffMeal) {
        StaffMealDialog(
            onAdd = {
                staffMeal = false
                onAdd(it)
            },
            onDismiss = { staffMeal = false },
        )
    }
}

/**
 * "Rabatt": a reason, and a percentage (a few to tap, or typed) or an
 * amount, off the goods. One per sale: a new one replaces the one before.
 */
@Composable
internal fun DiscountDialog(onAdd: (BasketLine) -> Unit, onDismiss: () -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    var byAmount by rememberSaveable { mutableStateOf(false) }
    var value by rememberSaveable { mutableStateOf("") }
    val percent = if (byAmount) null else value.trim().removeSuffix("%").trim().toIntOrNull()
    val cents = if (byAmount) CounterSales.parse(value) else null
    val extra = TillExtras.discount(reason, percent, cents)
    val name =
        when {
            extra == null -> ""
            extra.percent != null -> stringResource(R.string.till_discount_line_percent, extra.percent!!, extra.text)
            else -> stringResource(R.string.till_discount_line, extra.text)
        }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.till_discount)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = reason,
                    onValueChange = { reason = it.take(TillExtras.CUT_TEXT_MAX) },
                    label = { Text(stringResource(R.string.till_discount_reason)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Choice(
                    listOf(stringResource(R.string.till_discount_by_percent), stringResource(R.string.till_discount_by_amount)),
                    selected = if (byAmount) 1 else 0,
                    Modifier.fillMaxWidth(),
                ) {
                    if ((it == 1) != byAmount) value = ""
                    byAmount = it == 1
                }
                if (!byAmount) {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (p in TillExtras.PERCENTS) {
                            TextButton(onClick = { value = p.toString() }) { Text("$p %", fontSize = 18.sp) }
                        }
                    }
                }
                OutlinedTextField(
                    value = value,
                    onValueChange = { value = it.take(8) },
                    label = { Text(stringResource(if (byAmount) R.string.till_free_amount else R.string.till_discount_percent)) },
                    singleLine = true,
                    isError = value.isNotBlank() && (if (byAmount) cents == null || cents <= 0 else percent !in TillExtras.PERCENT_RANGE),
                    keyboardOptions = KeyboardOptions(keyboardType = if (byAmount) KeyboardType.Decimal else KeyboardType.Number),
                    supportingText = { Text(stringResource(R.string.till_discount_rule)) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            Button(onClick = { extra?.let { onAdd(TillExtras.line(it, name)) } }, enabled = extra != null) {
                Text(stringResource(R.string.till_extra_add))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_back)) } },
    )
}

/**
 * "Personalessen": a reason; the goods for 0,00 €, the Pfand paid as ever.
 * NOT USED: not in the menu while [TillExtras.STAFF_MEAL_OFFERED] is false.
 */
@Composable
internal fun StaffMealDialog(onAdd: (BasketLine) -> Unit, onDismiss: () -> Unit) {
    var reason by rememberSaveable { mutableStateOf("") }
    val extra = TillExtras.staffMeal(reason)
    val name = extra?.let { stringResource(R.string.till_staff_meal_line, it.text) }.orEmpty()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.till_staff_meal)) },
        text = {
            OutlinedTextField(
                value = reason,
                onValueChange = { reason = it.take(TillExtras.CUT_TEXT_MAX) },
                label = { Text(stringResource(R.string.till_staff_meal_reason)) },
                singleLine = true,
                supportingText = { Text(stringResource(R.string.till_staff_meal_rule)) },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(onClick = { extra?.let { onAdd(TillExtras.line(it, name)) } }, enabled = extra != null) {
                Text(stringResource(R.string.till_extra_add))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_back)) } },
    )
}

/** A text, an amount up to 20 €, and the rate: 19 % unless it is food. */
@Composable
internal fun FreeAmountDialog(onAdd: (BasketLine) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    var rate by rememberSaveable { mutableIntStateOf(TillExtras.RATES.first()) }
    val extra = TillExtras.free(text, CounterSales.parse(amount), rate)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.till_free)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(TillExtras.FREE_TEXT_MAX) },
                    label = { Text(stringResource(R.string.till_free_text)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = amount,
                    onValueChange = { amount = it.take(8) },
                    label = { Text(stringResource(R.string.till_free_amount)) },
                    singleLine = true,
                    isError = amount.isNotBlank() && extra == null,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    supportingText = { Text(stringResource(R.string.till_free_rule)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Choice(
                    TillExtras.RATES.map { stringResource(if (it == 7) R.string.till_free_7 else R.string.till_free_19) },
                    selected = TillExtras.RATES.indexOf(rate),
                    Modifier.fillMaxWidth(),
                ) {
                    rate = TillExtras.RATES[it]
                }
            }
        },
        confirmButton = {
            Button(onClick = { extra?.let { onAdd(TillExtras.line(it, it.text)) } }, enabled = extra != null) {
                Text(stringResource(R.string.till_extra_add))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_back)) } },
    )
}

/** How many bottles, and their Pfand: 0,25 € unless they are Mehrweg. */
@Composable
internal fun PfandBackDialog(name: String, onAdd: (BasketLine) -> Unit, onDismiss: () -> Unit) {
    var bottles by rememberSaveable { mutableIntStateOf(1) }
    var cents by rememberSaveable { mutableLongStateOf(TillExtras.PFAND_CENTS.first()) }
    val extra = TillExtras.pfandBack(cents)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(name) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.till_pfand_bottles), fontSize = 18.sp, modifier = Modifier.weight(1f))
                    QtyStepper(bottles, name) { bottles = it.coerceIn(1, TillExtras.BOTTLES_MAX) }
                    TextButton(onClick = { bottles = (bottles + 10).coerceAtMost(TillExtras.BOTTLES_MAX) }) { Text("+10", fontSize = 18.sp) }
                }
                Choice(
                    TillExtras.PFAND_CENTS.map { Format.euro(CounterSales.euros(it)) },
                    selected = TillExtras.PFAND_CENTS.indexOf(cents),
                    Modifier.fillMaxWidth(),
                ) {
                    cents = TillExtras.PFAND_CENTS[it]
                }
                Text(stringResource(R.string.till_pfand_sum, Format.euro(CounterSales.euros(cents * bottles))), fontSize = 18.sp)
            }
        },
        confirmButton = {
            Button(onClick = { extra?.let { onAdd(TillExtras.line(it, name, bottles)) } }, enabled = extra != null) {
                Text(stringResource(R.string.till_extra_add))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel_back)) } },
    )
}
