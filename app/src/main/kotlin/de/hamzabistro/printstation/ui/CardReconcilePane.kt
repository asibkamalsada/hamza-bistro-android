package de.hamzabistro.printstation.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.hamzabistro.printstation.PrintStationApp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.AlarmPolicy
import de.hamzabistro.printstation.core.CardCheckList
import de.hamzabistro.printstation.core.CardHint
import de.hamzabistro.printstation.core.CardHintKind
import de.hamzabistro.printstation.core.CardLine
import de.hamzabistro.printstation.core.CardReconcile
import de.hamzabistro.printstation.core.CardReconciliation
import de.hamzabistro.printstation.core.CardReport
import de.hamzabistro.printstation.core.CardReportError
import de.hamzabistro.printstation.core.CardReportException
import de.hamzabistro.printstation.core.CardTerminal
import de.hamzabistro.printstation.core.CardTerminals
import de.hamzabistro.printstation.core.CashUp
import de.hamzabistro.printstation.core.CashUpOrder
import de.hamzabistro.printstation.core.CashUpText
import de.hamzabistro.printstation.core.CounterSales
import de.hamzabistro.printstation.core.Kassenbuch
import de.hamzabistro.printstation.core.PaymentMethod
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// The Tagesabgleich of the S-POS phones (#111): each phone's day total as
// S-POS shows it, held against what the till booked on it. Shown at Kasse
// schließen (TillCloseDialog) and in the Kassensturz. A difference is red,
// with the likely cause; the close dialog has each one ticked off.

/**
 * The Tagesabgleich of [day] (today as the database counts it when null).
 * Reads the day's sums and reports itself, so it is one line in a screen.
 */
@Composable
fun CardReconcileCard(day: LocalDate?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val graph = remember { (context.applicationContext as PrintStationApp).graph }
    val names by graph.cardTerminals.collectAsState()
    val scope = rememberCoroutineScope()

    var cashUp by remember(day) { mutableStateOf<CashUp?>(null) }
    // Null: a database without the reports (before 20261205110000).
    var reports by remember(day) { mutableStateOf<List<CardReport>?>(emptyList()) }
    var loading by remember(day) { mutableStateOf(true) }
    var error by remember(day) { mutableStateOf<String?>(null) }
    var sending by remember(day) { mutableStateOf<Int?>(null) }
    val typed = remember(day) { mutableStateMapOf<Int, String>() }
    // One id per phone and amount, so a retry after no answer is the same report.
    val ids = remember(day) { mutableStateMapOf<Int, Pair<String, Double>>() }
    // The phone whose Prüfliste is open.
    var checking by remember(day) { mutableStateOf<Int?>(null) }

    suspend fun load() {
        try {
            val sums = graph.history.cashUp(day)
            cashUp = sums
            reports = graph.cardReports.reports(day ?: sums?.date)
            error = null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = failureText(context, e)
        }
        loading = false
    }

    LaunchedEffect(day) { load() }

    val sums = cashUp
    Card(modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.card_reconcile_title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            when {
                loading -> CircularProgressIndicator()
                reports == null -> Text(stringResource(R.string.card_reconcile_needs_update, CardReconcile.MIGRATION))
                sums == null -> error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                else -> {
                    val reconciliation = CardReconcile.of(sums, reports.orEmpty())
                    Text(stringResource(R.string.card_reconcile_intro), style = MaterialTheme.typography.bodyMedium)
                    if (reconciliation.lines.isEmpty()) Text(stringResource(R.string.card_reconcile_no_phones))
                    for (line in reconciliation.lines) {
                        val id = line.terminal.id ?: continue
                        PhoneLine(
                            line = line,
                            name = phoneName(context, names, line),
                            text = typed[id] ?: "",
                            busy = sending == id,
                            onText = { typed[id] = it },
                            onCheck = { checking = id },
                            onSave = save@{
                                val amount = Kassenbuch.parseEuro(typed[id] ?: "") ?: return@save
                                val reportId = ids[id]?.takeIf { it.second == amount }?.first ?: UUID.randomUUID().toString()
                                ids[id] = reportId to amount
                                sending = id
                                scope.launch {
                                    try {
                                        graph.cardReports.add(reportId, sums.date, id, amount)
                                        typed.remove(id)
                                        ids.remove(id)
                                        load()
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        error = reportFailure(context, e)
                                    } finally {
                                        sending = null
                                    }
                                }
                            },
                        )
                    }
                    reconciliation.lines.firstOrNull { it.terminal.id == checking }?.let { line ->
                        CheckListDialog(
                            list = CardReconcile.checkList(sums, reconciliation, line),
                            name = phoneName(context, names, line),
                            onDismiss = { checking = null },
                        )
                    }
                    if (reconciliation.noPhone != 0L) {
                        Text(stringResource(R.string.card_reconcile_no_phone, CashUpText.euro(CounterSales.euros(reconciliation.noPhone))))
                    }
                    Summary(reconciliation)
                    for (hint in reconciliation.hints) {
                        Text(hintText(context, names, reconciliation, hint), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                    }
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Text(
                        stringResource(R.string.card_reconcile_no_block),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun PhoneLine(
    line: CardLine,
    name: String,
    text: String,
    busy: Boolean,
    onText: (String) -> Unit,
    onCheck: () -> Unit,
    onSave: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(name, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.card_reconcile_booked, CashUpText.euro(CounterSales.euros(line.booked))))
        val reported = line.reported
        val difference = line.difference
        if (reported != null && difference != null) {
            Text(
                stringResource(R.string.card_reconcile_reported, CashUpText.euro(CounterSales.euros(reported)), signedEuro(difference)),
                color = if (difference == 0L) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
        }
        // Always there: the till's sales on this phone, to read beside S-POS → Transaktionen, with or without a total typed.
        OutlinedButton(onClick = onCheck) { Text(stringResource(R.string.card_check_open)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val amount = Kassenbuch.parseEuro(text)
            OutlinedTextField(
                value = text,
                onValueChange = onText,
                label = { Text(stringResource(if (reported == null) R.string.card_reconcile_field else R.string.card_reconcile_field_again)) },
                singleLine = true,
                isError = text.isNotBlank() && !CardReconcile.amountAllowed(amount),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = onSave, enabled = !busy && CardReconcile.amountAllowed(amount)) {
                Text(stringResource(R.string.card_reconcile_save))
            }
            if (busy) CircularProgressIndicator(Modifier.width(24.dp))
        }
    }
}

/**
 * The Prüfliste of one phone, off or not, with or without its S-POS total typed: in short, which sales to find in
 * S-POS → Transaktionen. The hints' sales first, then every card sale the
 * till booked on the phone in the order taken, then card sales with no phone.
 */
@Composable
internal fun CheckListDialog(list: CardCheckList, name: String, onDismiss: () -> Unit) {
    // Null while no S-POS total is typed: the list alone, to hold against S-POS by eye.
    val difference = list.line.difference
    val amount = CashUpText.euro(CounterSales.euros(kotlin.math.abs(difference ?: 0L)))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.card_check_title, name)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 480.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                item {
                    Text(
                        when {
                            difference == null || difference == 0L -> stringResource(R.string.card_check_compare)
                            difference > 0 -> stringResource(R.string.card_check_over, amount)
                            else -> stringResource(R.string.card_check_short, amount)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(bottom = 8.dp),
                    )
                }
                if (list.likely.isNotEmpty()) {
                    item { CheckHeading(stringResource(R.string.card_check_likely)) }
                    items(list.likely, key = { "likely-" + it.id }) { CheckRow(it, likely = true) }
                }
                item { CheckHeading(stringResource(R.string.card_check_on_phone, list.onPhone.size)) }
                if (list.onPhone.isEmpty()) item { Text(stringResource(R.string.card_check_none), style = MaterialTheme.typography.bodySmall) }
                items(list.onPhone, key = { "phone-" + it.id }) { CheckRow(it, likely = list.isLikely(it)) }
                if (list.noPhone.isNotEmpty()) {
                    item { CheckHeading(stringResource(R.string.card_check_no_phone, list.noPhone.size)) }
                    items(list.noPhone, key = { "loose-" + it.id }) { CheckRow(it, likely = list.isLikely(it)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.reprint_close)) } },
    )
}

@Composable
private fun CheckHeading(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
}

/** "18:42  #1234  25,00 €", a cash sale marked "Bar", a Storno negative. */
@Composable
private fun CheckRow(order: CashUpOrder, likely: Boolean) {
    val color = if (likely) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    val weight = if (likely) FontWeight.SemiBold else null
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(order.deliveredAt?.let { CHECK_CLOCK.format(it.atZone(AlarmPolicy.LEIPZIG)) } ?: "–", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text("#${order.orderNumber}", color = color, fontWeight = weight, modifier = Modifier.weight(1f))
        if (order.paymentMethod == PaymentMethod.CASH) Text(stringResource(R.string.pay_cash), color = color)
        Text(CashUpText.euro(CounterSales.euros(CardReconcile.shown(order))), color = color, fontWeight = weight)
    }
}

private val CHECK_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

@Composable
private fun Summary(r: CardReconciliation) {
    val text =
        when {
            !r.reportedAny -> return
            r.ok -> stringResource(R.string.card_reconcile_ok)
            !r.complete && r.lines.all { it.report == null || it.ok } -> stringResource(R.string.card_reconcile_missing)
            else -> stringResource(R.string.card_reconcile_off, signedEuro(r.difference))
        }
    Text(text, fontWeight = FontWeight.SemiBold, color = if (r.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
}

internal fun signedEuro(cents: Long): String {
    val euro = CashUpText.euro(CounterSales.euros(cents))
    return if (cents > 0) "+$euro" else euro
}

internal fun phoneName(context: Context, names: List<CardTerminal>, line: CardLine): String =
    CardTerminals.name(names, line.terminal.id) ?: line.terminal.name ?: context.getString(R.string.card_reconcile_phone, line.terminal.id ?: 0)

internal fun hintText(context: Context, names: List<CardTerminal>, r: CardReconciliation, hint: CardHint): String {
    fun name(id: Int?): String =
        r.lines.firstOrNull { it.terminal.id == id }?.let { phoneName(context, names, it) }
            ?: context.getString(R.string.card_reconcile_phone, id ?: 0)
    val amount = CashUpText.euro(CounterSales.euros(kotlin.math.abs(hint.cents)))
    val orders = hint.orders.joinToString(", ") { "#${it.orderNumber}" }
    val text =
        when (hint.kind) {
            CardHintKind.WRONG_PHONE -> context.getString(R.string.card_hint_wrong_phone, amount, name(hint.other), name(hint.terminal))
            CardHintKind.NO_PHONE -> context.getString(R.string.card_hint_no_phone, name(hint.terminal), amount)
            CardHintKind.NOT_CHARGED -> context.getString(R.string.card_hint_not_charged, name(hint.terminal), amount)
            CardHintKind.CHARGED_TWICE -> context.getString(R.string.card_hint_twice, name(hint.terminal), amount)
            CardHintKind.BOOKED_AS_CASH -> context.getString(R.string.card_hint_as_cash, name(hint.terminal), amount)
            CardHintKind.REFUND_MISSING -> context.getString(R.string.card_hint_refund, name(hint.terminal), amount)
            CardHintKind.OVER -> context.getString(R.string.card_hint_over, name(hint.terminal), amount)
            CardHintKind.SHORT -> context.getString(R.string.card_hint_short, name(hint.terminal), amount)
        }
    return if (orders.isEmpty()) text else context.getString(R.string.card_hint_orders, text, orders)
}

internal fun reportFailure(context: Context, e: Exception): String =
    when ((e as? CardReportException)?.reason) {
        CardReportError.BAD_VALUE -> context.getString(R.string.card_reconcile_bad_value)
        CardReportError.KEY_REUSED -> context.getString(R.string.card_reconcile_key_reused)
        CardReportError.NOT_STAFF -> context.getString(R.string.problem_not_staff)
        null -> failureText(context, e)
    }
