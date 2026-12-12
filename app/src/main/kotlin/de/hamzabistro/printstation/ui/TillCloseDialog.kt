package de.hamzabistro.printstation.ui

import android.app.Application
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import de.hamzabistro.printstation.PrintStationApp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.AlarmPolicy
import de.hamzabistro.printstation.core.CardLine
import de.hamzabistro.printstation.core.CardReconcile
import de.hamzabistro.printstation.core.CardTerminal
import de.hamzabistro.printstation.core.CashBookKind
import de.hamzabistro.printstation.core.CashDrawer
import de.hamzabistro.printstation.core.CashUpText
import de.hamzabistro.printstation.core.CounterSale
import de.hamzabistro.printstation.core.CounterSales
import de.hamzabistro.printstation.core.DriverCash
import de.hamzabistro.printstation.core.Kassenbuch
import de.hamzabistro.printstation.core.TillCloseStep
import de.hamzabistro.printstation.core.TillCloseWizard
import de.hamzabistro.printstation.core.TillCloseWords
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// "Kasse schließen" as a guided dialog over the whole screen
// (docs/proposals/kasse-schliessen): open sales and the drivers' cash, the
// S-POS-Abgleich, the count, the safe. The steps' rules are
// core's TillCloseWizard; this reads, sends and draws. Tapping beside it
// does nothing; ✕ and Back ask first, as the till then stays open. Nothing
// is kept between two opens: after a reopen it starts over.

/** What the close dialog shows. */
data class TillCloseUi(
    val wizard: TillCloseWizard = TillCloseWizard(),
    /** The close's id, from the Kassenbuch screen: made when the dialog opened. */
    val closeId: String = "",
    val loading: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null,
    /** Per phone, as typed; absent: the field shows the phone's last report. */
    val typed: Map<Int, String> = emptyMap(),
    /** The phone whose report is being sent. */
    val sending: Int? = null,
    /** The sale being aborted. */
    val aborting: String? = null,
    /** After the close: what went to the safe and what stayed. */
    val done: Pair<Double, Double>? = null,
    /** The drawer the close answered with. */
    val drawer: CashDrawer? = null,
)

class TillCloseViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val graph = (application as PrintStationApp).graph

    private val _state = MutableStateFlow(TillCloseUi())
    val state: StateFlow<TillCloseUi> = _state.asStateFlow()

    /** The S-POS phones, for their names. */
    val terminals: StateFlow<List<CardTerminal>> = graph.cardTerminals

    /** One id per phone and amount, so a retry after no answer is the same report. */
    private val reportIds = mutableMapOf<Int, Pair<String, Double>>()

    /** A new close starts over; the same one (the screen turned) keeps where it was. */
    fun start(closeId: String) {
        if (_state.value.closeId == closeId) return
        reportIds.clear()
        _state.value = TillCloseUi(closeId = closeId)
        load()
    }

    /** Everything again: the drawer, the day's sums, the open sales, the S-POS reports. */
    fun load() {
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            launch { graph.refreshCardTerminals() }
            var error: String? = null
            val fail: (String) -> Unit = { error = error ?: it }
            val drawerCall = async { attempt(app, fail) { graph.kassenbuch.drawer(null) } }
            val cashUpCall = async { attempt(app, fail) { graph.history.cashUp(null) } }
            val salesCall = async { attempt(app, fail) { graph.counter.openSales() } }
            var reportsRead = true
            val reportsCall = async { attempt(app, { e -> reportsRead = false; fail(e) }) { graph.cardReports.reports(null) } }
            val drawer = drawerCall.await()
            val cashUp = cashUpCall.await()
            val sales = salesCall.await()
            val reports = reportsCall.await()
            _state.update {
                var w = it.wizard
                if (drawer != null) w = w.withDrawer(drawer)
                if (cashUp != null) w = w.withCashUp(cashUp)
                if (sales != null) w = w.withSales(sales)
                // Null from a database without the reports; a failed read keeps what was there.
                if (reportsRead) w = w.withReports(reports)
                it.copy(loading = false, wizard = w, error = error)
            }
        }
    }

    private fun edit(change: (TillCloseWizard) -> TillCloseWizard) = _state.update { it.copy(wizard = change(it.wizard), error = null) }

    fun abortSale(sale: CounterSale) {
        if (_state.value.aborting != null) return
        _state.update { it.copy(aborting = sale.id, error = null) }
        viewModelScope.launch {
            attempt(app, { e -> _state.update { it.copy(error = e) } }) { graph.counter.abort(sale.id) }
            val sales = attempt(app, { e -> _state.update { it.copy(error = e) } }) { graph.counter.openSales() }
            _state.update { s -> s.copy(aborting = null, wizard = if (sales != null) s.wizard.withSales(sales) else s.wizard) }
        }
    }

    fun driver(key: String, cash: DriverCash?) = edit { it.driver(key, cash) }

    fun phoneText(phone: Int, text: String) = _state.update { it.copy(typed = it.typed + (phone to text.take(12))) }

    fun savePhone(phone: Int) {
        val s = _state.value
        if (s.sending != null) return
        val amount = Kassenbuch.parseEuro(s.typed[phone] ?: return) ?: return
        if (!CardReconcile.amountAllowed(amount)) return
        val day = s.wizard.cashUp?.date ?: return
        val id = reportIds[phone]?.takeIf { it.second == amount }?.first ?: UUID.randomUUID().toString()
        reportIds[phone] = id to amount
        _state.update { it.copy(sending = phone, error = null) }
        viewModelScope.launch {
            var failed = false
            try {
                graph.cardReports.add(id, day, phone, amount)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                failed = true
                _state.update { it.copy(error = reportFailure(app, e)) }
            }
            if (!failed) {
                reportIds.remove(phone)
                val reports = attempt(app, { e -> _state.update { it.copy(error = e) } }) { graph.cardReports.reports(day) }
                _state.update { it.copy(typed = it.typed - phone, wizard = if (reports != null) it.wizard.withReports(reports) else it.wizard) }
            }
            _state.update { it.copy(sending = null) }
        }
    }

    fun see(report: String) = edit { it.see(report) }

    fun cardComment(phone: Int, text: String) = edit { it.cardComment(phone, text) }

    fun skip(phone: Int, reason: String?) = edit { it.skip(phone, reason) }

    fun counted(text: String) = edit { it.counted(text) }

    fun recount() = edit { it.recount() }

    fun accept() = edit { it.accept() }

    fun countComment(text: String) = edit { it.countComment(text) }

    fun toSafe(text: String) = edit { it.toSafe(text) }

    fun next() = edit { it.next() }

    fun back() = edit { it.back() }

    fun goTo(step: TillCloseStep) = edit { it.goTo(step) }

    /**
     * The count with the note first, when there is one to say (the close's
     * own count has none), then the close as ever: cash_book_close.
     */
    fun close() {
        val s = _state.value
        val w = s.wizard
        if (s.busy || !w.canClose) return
        val counted = w.countedValue ?: return
        val toSafe = w.toSafeValue ?: return
        val left = w.left ?: return
        val names = graph.cardTerminals.value
        val note = w.note(TillCloseWords()) { line -> phoneName(app, names, line) }
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            var failed = false
            val fail: (String) -> Unit = { e -> failed = true; _state.update { it.copy(busy = false, error = e) } }
            if (note != null) {
                attempt(app, fail) { graph.kassenbuch.add(w.countId(s.closeId, note), CashBookKind.COUNT, counted, note, null) }
                if (failed) return@launch
            }
            val drawer = attempt(app, fail) { graph.kassenbuch.close(s.closeId, counted, toSafe) }
            if (failed || drawer == null) return@launch
            _state.update { it.copy(busy = false, drawer = drawer, done = toSafe to left) }
        }
    }
}

/**
 * The close, over the whole screen. [closeId] is made when "Kasse schließen"
 * is tapped: a tap again after a lost answer is the same close. [onCancel]:
 * left with the till open; [onClosed]: closed, with the drawer it answered.
 */
@Composable
fun TillCloseDialog(closeId: String, onCancel: () -> Unit, onClosed: (CashDrawer?) -> Unit) {
    val model: TillCloseViewModel = viewModel()
    val ui by model.state.collectAsStateWithLifecycle()
    val names by model.terminals.collectAsStateWithLifecycle()
    LaunchedEffect(closeId) { model.start(closeId) }
    var asking by remember { mutableStateOf(false) }
    val done = ui.done

    Dialog(
        // Tapping beside it does nothing; Back asks, as ✕ does.
        onDismissRequest = { if (done != null) onClosed(ui.drawer) else asking = true },
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false, dismissOnBackPress = true),
    ) {
        BackHandler { if (done != null) onClosed(ui.drawer) else asking = true }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            if (done != null) {
                Done(done.first, done.second) { onClosed(ui.drawer) }
                return@Surface
            }
            Column(Modifier.fillMaxSize()) {
                Header(ui.wizard.step, onCancel = { asking = true })
                HorizontalDivider()
                Column(
                    Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (ui.loading) CircularProgressIndicator()
                    ui.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    when (ui.wizard.step) {
                        TillCloseStep.BEFORE -> BeforeStep(ui, model)
                        TillCloseStep.CARDS -> CardsStep(ui, names, model)
                        TillCloseStep.COUNT -> CountStep(ui.wizard, model)
                        TillCloseStep.SAFE -> SafeStep(ui.wizard, names, model)
                    }
                }
                HorizontalDivider()
                Footer(ui, model)
            }
        }
        // Asked inside the dialog's window, so it shows above it.
        if (asking) {
            AlertDialog(
                onDismissRequest = { asking = false },
                title = { Text(stringResource(R.string.tc_cancel_title)) },
                text = { Text(stringResource(R.string.tc_cancel_text)) },
                confirmButton = { TextButton(onClick = { asking = false; onCancel() }) { Text(stringResource(R.string.tc_cancel_yes)) } },
                dismissButton = { TextButton(onClick = { asking = false }) { Text(stringResource(R.string.tc_cancel_no)) } },
            )
        }
    }
}

@Composable
private fun stepName(step: TillCloseStep): String =
    stringResource(
        when (step) {
            TillCloseStep.BEFORE -> R.string.tc_step_before
            TillCloseStep.CARDS -> R.string.tc_step_cards
            TillCloseStep.COUNT -> R.string.tc_step_count
            TillCloseStep.SAFE -> R.string.tc_step_safe
        }
    )

@Composable
private fun Header(step: TillCloseStep, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.kb_close_till), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(stringResource(R.string.tc_step, step.ordinal + 1, stepName(step)), style = MaterialTheme.typography.bodyMedium)
        }
        TextButton(onClick = onCancel) { Text("✕  " + stringResource(R.string.tc_cancel)) }
    }
}

@Composable
private fun Footer(ui: TillCloseUi, model: TillCloseViewModel) {
    val w = ui.wizard
    Row(
        Modifier.fillMaxWidth().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (w.step != TillCloseStep.BEFORE) {
            OutlinedButton(onClick = model::back, enabled = !ui.busy) { Text(stringResource(R.string.cancel_back)) }
        }
        Box(Modifier.weight(1f))
        if (ui.busy) CircularProgressIndicator()
        if (w.step == TillCloseStep.SAFE) {
            val toSafe = w.toSafeValue
            Button(onClick = model::close, enabled = !ui.busy && w.canClose) {
                Text(
                    if (toSafe != null && toSafe > 0) stringResource(R.string.tc_put_in_safe, CashUpText.euro(toSafe))
                    else stringResource(R.string.kb_close_till)
                )
            }
        } else {
            Button(onClick = model::next, enabled = !ui.loading && w.done(w.step)) { Text(stringResource(R.string.tc_next)) }
        }
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

private val SALE_CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** Step 1: open sales, then each driver's cash. */
@Composable
private fun BeforeStep(ui: TillCloseUi, model: TillCloseViewModel) {
    val w = ui.wizard
    var abort by remember { mutableStateOf<CounterSale?>(null) }
    Section(stringResource(R.string.tc_sales_title)) {
        when {
            w.openSales == null -> Unit
            w.sales.isEmpty() -> Text(stringResource(R.string.tc_sales_none), color = MaterialTheme.colorScheme.primary)
            else -> {
                Text(stringResource(R.string.tc_sale_hint), style = MaterialTheme.typography.bodyMedium)
                for (sale in w.sales) {
                    val opened = sale.openedAt?.let { SALE_CLOCK.format(it.atZone(AlarmPolicy.LEIPZIG)) } ?: "–"
                    val where = listOfNotNull(sale.openedOn?.takeIf { it.isNotBlank() }, opened).joinToString(", ")
                    Text(stringResource(R.string.tc_sale_line, sale.number, CashUpText.euro(sale.total), where), fontWeight = FontWeight.SemiBold)
                    OutlinedButton(onClick = { abort = sale }, enabled = ui.aborting == null) { Text(stringResource(R.string.tc_sale_abort)) }
                }
                TextButton(onClick = model::load, enabled = !ui.loading) { Text(stringResource(R.string.reload)) }
            }
        }
    }
    Section(stringResource(R.string.tc_drivers_title)) {
        if (w.cashUp != null && w.people.isEmpty()) Text(stringResource(R.string.tc_drivers_none))
        for (person in w.people) {
            val name = person.driver.label?.takeIf { it.isNotBlank() } ?: stringResource(R.string.cash_up_nobody)
            Text(stringResource(R.string.tc_driver_cash, name, CashUpText.euro(person.driver.cash)), fontWeight = FontWeight.SemiBold)
            val said = w.drivers[person.key]
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = said == DriverCash.HANDED_IN,
                    onClick = { model.driver(person.key, if (said == DriverCash.HANDED_IN) null else DriverCash.HANDED_IN) },
                    label = { Text(stringResource(R.string.tc_driver_in)) },
                )
                FilterChip(
                    selected = said == DriverCash.ON_THE_WAY,
                    onClick = { model.driver(person.key, if (said == DriverCash.ON_THE_WAY) null else DriverCash.ON_THE_WAY) },
                    label = { Text(stringResource(R.string.tc_driver_out)) },
                )
            }
            if (said == DriverCash.ON_THE_WAY) {
                Text(stringResource(R.string.tc_driver_out_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    abort?.let { sale ->
        AlertDialog(
            onDismissRequest = { abort = null },
            text = { Text(stringResource(R.string.tc_sale_abort_ask, sale.number, CashUpText.euro(sale.total))) },
            confirmButton = { TextButton(onClick = { abort = null; model.abortSale(sale) }) { Text(stringResource(R.string.tc_sale_abort)) } },
            dismissButton = { TextButton(onClick = { abort = null }) { Text(stringResource(R.string.cancel_back)) } },
        )
    }
}

/** Step 2: the S-POS-Abgleich, one card per phone. */
@Composable
private fun CardsStep(ui: TillCloseUi, names: List<CardTerminal>, model: TillCloseViewModel) {
    val w = ui.wizard
    val context = LocalContext.current
    val r = w.reconciliation
    if (w.reports == null) {
        Text(stringResource(R.string.card_reconcile_needs_update, CardReconcile.MIGRATION))
        return
    }
    Text(stringResource(R.string.card_reconcile_intro), style = MaterialTheme.typography.bodyMedium)
    if (r != null && w.phones.isEmpty()) Text(stringResource(R.string.tc_cards_none))
    var checking by remember { mutableStateOf<Int?>(null) }
    for (line in w.phones) {
        val id = line.terminal.id ?: continue
        val name = phoneName(context, names, line)
        Section(name) {
            Text(stringResource(R.string.card_reconcile_booked, CashUpText.euro(CounterSales.euros(line.booked))))
            val reason = w.skipped[id]
            if (reason != null) {
                OutlinedTextField(
                    value = reason,
                    onValueChange = { model.skip(id, it) },
                    label = { Text(stringResource(R.string.tc_phone_skip_reason)) },
                    isError = reason.isBlank(),
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { model.skip(id, null) }) { Text(stringResource(R.string.tc_phone_unskip)) }
                return@Section
            }
            PhoneReport(ui, line, model)
            if (r != null) {
                for (hint in r.hints.filter { it.terminal == id || it.other == id }) {
                    Text(hintText(context, names, r, hint), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { checking = id }) { Text(stringResource(R.string.card_check_open)) }
                TextButton(onClick = { model.skip(id, "") }) { Text(stringResource(R.string.tc_phone_skip)) }
            }
        }
    }
    val sums = w.cashUp
    if (r != null && sums != null) {
        r.lines.firstOrNull { it.terminal.id == checking }?.let { line ->
            CheckListDialog(CardReconcile.checkList(sums, r, line), phoneName(context, names, line), onDismiss = { checking = null })
        }
    }
}

/** A phone's total: typed, or its last report of today; never the till's amount. */
@Composable
private fun PhoneReport(ui: TillCloseUi, line: CardLine, model: TillCloseViewModel) {
    val w = ui.wizard
    val id = line.terminal.id ?: return
    val typed = ui.typed[id]
    val text = typed ?: w.prefill(id)?.let { euroInput(it) } ?: ""
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val amount = Kassenbuch.parseEuro(text)
        OutlinedTextField(
            value = text,
            onValueChange = { model.phoneText(id, it) },
            label = { Text(stringResource(if (line.report == null) R.string.card_reconcile_field else R.string.card_reconcile_field_again)) },
            singleLine = true,
            isError = text.isNotBlank() && !CardReconcile.amountAllowed(amount),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.weight(1f),
        )
        Button(onClick = { model.savePhone(id) }, enabled = ui.sending == null && typed != null && CardReconcile.amountAllowed(amount)) {
            Text(stringResource(R.string.card_reconcile_save))
        }
        if (ui.sending == id) CircularProgressIndicator()
    }
    val report = line.report ?: return
    val reported = line.reported ?: return
    val difference = line.difference ?: return
    if (difference == 0L) {
        Text(stringResource(R.string.tc_phone_ok), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
        return
    }
    Text(
        stringResource(R.string.card_reconcile_reported, CashUpText.euro(CounterSales.euros(reported)), signedEuro(difference)),
        color = MaterialTheme.colorScheme.error,
        fontWeight = FontWeight.SemiBold,
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        val seen = report.id in w.seen
        Checkbox(checked = seen, onCheckedChange = { if (it) model.see(report.id) })
        Text(stringResource(R.string.tc_phone_seen))
    }
    if (w.needsComment(line)) {
        val comment = w.cardComments[id].orEmpty()
        OutlinedTextField(
            value = comment,
            onValueChange = { model.cardComment(id, it) },
            label = { Text(stringResource(R.string.tc_phone_comment)) },
            isError = comment.isBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Step 3: the count. The expected amount is there; the field starts empty. */
@Composable
private fun CountStep(w: TillCloseWizard, model: TillCloseViewModel) {
    val expected = w.expected ?: return
    Text(stringResource(R.string.tc_count_expected, CashUpText.euro(expected)), style = MaterialTheme.typography.titleMedium)
    val counted = w.countedValue
    OutlinedTextField(
        value = w.counted,
        onValueChange = model::counted,
        label = { Text(stringResource(R.string.kb_counted)) },
        singleLine = true,
        isError = w.counted.isNotBlank() && !Kassenbuch.amountAllowed(CashBookKind.COUNT, counted),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth(),
    )
    val difference = w.differenceCents ?: return
    if (!Kassenbuch.amountAllowed(CashBookKind.COUNT, counted)) return
    val off = abs(difference) >= TillCloseWizard.RECOUNT_CENTS
    Text(
        stringResource(R.string.kb_difference_is, signedEuro(difference)),
        color = if (off) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        fontWeight = FontWeight.SemiBold,
    )
    if (w.recountAsked) {
        Text(stringResource(R.string.tc_count_off, signedEuro(difference)))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = model::recount) { Text(stringResource(R.string.tc_recount)) }
            Button(onClick = model::accept) { Text(stringResource(R.string.tc_accept)) }
        }
    }
    if (w.commentNeeded) {
        OutlinedTextField(
            value = w.countComment,
            onValueChange = model::countComment,
            label = { Text(stringResource(R.string.tc_count_comment)) },
            isError = w.countComment.isBlank(),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** Step 4: what goes to the safe, the summary; the close is the footer's button. */
@Composable
private fun SafeStep(w: TillCloseWizard, names: List<CardTerminal>, model: TillCloseViewModel) {
    val context = LocalContext.current
    val counted = w.countedValue
    val toSafe = w.toSafeValue
    OutlinedTextField(
        value = w.toSafe ?: toSafe?.let { euroInput(it) } ?: "",
        onValueChange = model::toSafe,
        label = { Text(stringResource(R.string.kb_to_safe)) },
        singleLine = true,
        isError = !Kassenbuch.closeAllowed(counted, toSafe),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        supportingText = { w.left?.takeIf { Kassenbuch.closeAllowed(counted, toSafe) }?.let { Text(stringResource(R.string.kb_left, CashUpText.euro(it))) } },
        modifier = Modifier.fillMaxWidth(),
    )
    Section(stringResource(R.string.tc_summary)) {
        for (line in w.phones) {
            val name = phoneName(context, names, line)
            val d = line.difference
            Text(
                when {
                    w.phoneSkipped(line) -> stringResource(R.string.tc_sum_phone_skipped, name)
                    d == null || d == 0L -> stringResource(R.string.tc_sum_phone_ok, name)
                    else -> stringResource(R.string.tc_sum_phone_off, name, signedEuro(d))
                }
            )
        }
        if (counted != null && w.expected != null) {
            Text(stringResource(R.string.tc_sum_counted, CashUpText.euro(counted), CashUpText.euro(w.expected!!)))
            w.differenceCents?.let { Text(stringResource(R.string.kb_difference_is, signedEuro(it))) }
        }
        toSafe?.let { Text(stringResource(R.string.kb_to_safe) + ": " + CashUpText.euro(it)) }
        w.left?.let { Text(stringResource(R.string.kb_left, CashUpText.euro(it))) }
        w.note(TillCloseWords()) { phoneName(context, names, it) }?.let {
            Text(stringResource(R.string.tc_sum_note, it), style = MaterialTheme.typography.bodySmall)
        }
    }
    // A sale opened since, or the till closed elsewhere: back to where it is.
    val open = w.firstOpen
    if (open != null && open != TillCloseStep.SAFE) {
        Text(stringResource(R.string.tc_step_undone, stepName(open)), color = MaterialTheme.colorScheme.error)
        OutlinedButton(onClick = { model.goTo(open) }) { Text(stringResource(R.string.tc_go_to)) }
    }
}

@Composable
private fun Done(toSafe: Double, left: Double, onDone: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp, Alignment.CenterVertically),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.tc_done_title), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        Text(stringResource(R.string.tc_done_text, CashUpText.euro(toSafe), CashUpText.euro(left)), style = MaterialTheme.typography.titleMedium)
        Button(onClick = onDone) { Text(stringResource(R.string.tc_done)) }
    }
}
