package de.hamzabistro.printstation.ui

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import de.hamzabistro.printstation.PrintStationApp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.AlarmPolicy
import de.hamzabistro.printstation.core.CardTerminal
import de.hamzabistro.printstation.core.CashBookEntry
import de.hamzabistro.printstation.core.CashBookKind
import de.hamzabistro.printstation.core.CashBookPlace
import de.hamzabistro.printstation.core.CashDrawer
import de.hamzabistro.printstation.core.CashUp
import de.hamzabistro.printstation.core.CashUpSums
import de.hamzabistro.printstation.core.CashUpText
import de.hamzabistro.printstation.core.Kassenausfall
import de.hamzabistro.printstation.core.Kassenbuch
import de.hamzabistro.printstation.core.TillClosing
import de.hamzabistro.printstation.core.TillOutage
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// The Kassenbuch (hamza-bistro-web 20261128130000_kassenbuch): what the till
// expects in the drawer, and the next entry — the float, cash to the safe or
// the bank and back, private money, the count. The site's /orders has the
// same under the Kassensturz. Booked for today only, as the database books
// "now"; each entry's id is made when its kind is picked, so a tap again
// after a lost answer is the same entry, never a second one.
//
// The float opens the till in the morning; in the evening it is closed by
// hand — counted, the takings to the safe — and the counter takes no real
// sale before the float or after the close (20261204100000_kasse_open_close).
//
// Since #114 the Kassensturz is a section of it, with its day picker: the
// evening's close reads top to bottom — what blocks it, the till, what the
// drivers hand over, the S-POS phones, the drawer. A past day is read only.

/** What the Kassenbuch screen shows. */
data class KassenbuchState(
    val loading: Boolean = false,
    /** The day shown; null until the first answer says which day it is. */
    val day: LocalDate? = null,
    /** Today in Leipzig when [day] was read: only today is booked, opened or closed. */
    val today: LocalDate? = null,
    val drawer: CashDrawer? = null,
    /** The Kassensturz of [day]: per driver and per S-POS phone; null on a database without it. */
    val cashUp: CashUp? = null,
    /** The day's outage notes, for a Notbeleg still to be entered; null on a database without them. */
    val outages: List<TillOutage>? = null,
    val error: String? = null,
    /** The kind being booked, or none. */
    val kind: CashBookKind? = null,
    /** Made when [kind] was picked. */
    val id: String = "",
    val amount: String = "",
    val note: String = "",
    val place: CashBookPlace = CashBookPlace.SAFE,
    val busy: Boolean = false,
    /** The last entry went through. */
    val booked: Boolean = false,
    /** The close form is open. */
    val closing: Boolean = false,
    /** Made when the close form opened. */
    val closeId: String = "",
    val closeCounted: String = "",
    val toSafe: String = "",
    /** Staff typed the safe's amount: it no longer follows the count. */
    val toSafeTyped: Boolean = false,
    /** The close just went through. */
    val closedNow: Boolean = false,
    /** "Kasse öffnen" just went through. */
    val openedNow: Boolean = false,
) {
    val parsed: Double?
        get() = Kassenbuch.parseEuro(amount)

    val closeCountedParsed: Double?
        get() = Kassenbuch.parseEuro(closeCounted)

    /** What goes to the safe: as typed, else all but the usual float. */
    val toSafeParsed: Double?
        get() = if (toSafeTyped) Kassenbuch.parseEuro(toSafe) else Kassenbuch.toSafeSuggestion(closeCountedParsed)

    val closeReady: Boolean
        get() = closing && !busy && Kassenbuch.canClose(drawer) && Kassenbuch.closeAllowed(closeCountedParsed, toSafeParsed)

    val ready: Boolean
        get() = kind != null && !busy && Kassenbuch.canBook(drawer, kind, parsed, note)

    /** Today is shown: the forms are there. A past day is read only. */
    val isToday: Boolean
        get() = day == null || day == today

    /** The Notbelege still to be entered before the count. */
    val missing: List<Int>
        get() = Kassenausfall.missing(outages)
}

class KassenbuchViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val graph = (application as PrintStationApp).graph
    private val backend = graph.kassenbuch

    private val _state = MutableStateFlow(KassenbuchState())
    val state: StateFlow<KassenbuchState> = _state.asStateFlow()

    /** The S-POS phones, for the names behind the card sums (hamza-bistro-web 20261128100000). */
    val terminals: StateFlow<List<CardTerminal>> = graph.cardTerminals

    private var reading: Job? = null

    /** Today in Leipzig, by this device's clock: the day picker goes no further. */
    fun today(): LocalDate = CashUp.today(Instant.now())

    /** The day shown again; the first time, today as the database counts it. */
    fun load() = read(_state.value.day)

    /** Another day: its drawer, its Kassensturz, read only unless it is today. */
    fun showDay(day: LocalDate) {
        val today = today()
        val picked = minOf(day, today)
        // A form half filled is today's; it does not follow to another day.
        if (picked != today) _state.update { it.copy(kind = null, closing = false, booked = false, closedNow = false) }
        read(picked)
    }

    private fun read(day: LocalDate?) {
        // The day tapped last wins over one still on its way.
        reading?.cancel()
        _state.update { it.copy(loading = true, error = null, day = day ?: it.day, today = today()) }
        reading =
            viewModelScope.launch {
                // The phones' names as they are now, beside the sums.
                launch { graph.refreshCardTerminals() }
                var error: String? = null
                val drawerCall = async { attempt(app, { error = error ?: it }) { backend.drawer(day) } }
                val cashUpCall = async { attempt(app, { error = error ?: it }) { graph.history.cashUp(day) } }
                // A note about it, never in the way of the rest.
                val outagesCall = async { attempt(app, {}) { graph.kassenausfall.outages(day) } }
                val drawer = drawerCall.await()
                val cashUp = cashUpCall.await()
                val outages = outagesCall.await()
                _state.update {
                    it.copy(
                        loading = false,
                        drawer = drawer,
                        cashUp = cashUp,
                        outages = outages,
                        day = drawer?.date ?: cashUp?.date ?: day ?: it.day,
                        error =
                            error
                                ?: if (drawer == null) app.getString(R.string.special_needs_update, Kassenbuch.MIGRATION) else null,
                    )
                }
            }
    }

    fun pick(kind: CashBookKind) {
        if (_state.value.kind == kind) return
        _state.update {
            it.copy(
                kind = kind,
                id = UUID.randomUUID().toString(),
                amount = if (kind == CashBookKind.OPENING) euroInput(Kassenbuch.floatSuggestion(it.drawer)) else "",
                note = "",
                place = CashBookPlace.SAFE,
                booked = false,
                error = null,
            )
        }
    }

    fun amount(text: String) = _state.update { it.copy(amount = text.take(12)) }

    fun note(text: String) = _state.update { it.copy(note = text.take(Kassenbuch.NOTE_MAX)) }

    fun place(place: CashBookPlace) = _state.update { it.copy(place = place) }

    fun cancel() = _state.update { it.copy(kind = null, amount = "", note = "") }

    fun startClose() =
        _state.update {
            it.copy(
                closing = true,
                closeId = UUID.randomUUID().toString(),
                closeCounted = "",
                toSafe = "",
                toSafeTyped = false,
                closedNow = false,
                booked = false,
                kind = null,
                error = null,
            )
        }

    fun closeCounted(text: String) = _state.update { it.copy(closeCounted = text.take(12)) }

    fun toSafe(text: String) = _state.update { it.copy(toSafe = text.take(12), toSafeTyped = true) }

    fun cancelClose() = _state.update { it.copy(closing = false) }

    fun close() {
        val s = _state.value
        val counted = s.closeCountedParsed ?: return
        val toSafe = s.toSafeParsed ?: return
        if (!s.closeReady) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            var failed = false
            val drawer =
                attempt(app, { error -> failed = true; _state.update { it.copy(busy = false, error = error) } }) {
                    backend.close(s.closeId, counted, toSafe)
                }
            if (failed || drawer == null) return@launch
            _state.update { it.copy(busy = false, drawer = drawer, closing = false, closedNow = true) }
        }
    }

    /** Made per tap on "Kasse öffnen": a tap again after a lost answer is the same open. */
    private var openId: String? = null

    /** "Kasse öffnen" in one tap: the database books the float, and a day nobody closed. */
    fun open() {
        if (_state.value.busy) return
        val id = openId ?: UUID.randomUUID().toString().also { openId = it }
        _state.update { it.copy(busy = true, error = null, closedNow = false, booked = false) }
        viewModelScope.launch {
            var failed = false
            val drawer =
                attempt(app, { error -> failed = true; _state.update { it.copy(busy = false, error = error) } }) {
                    backend.open(id)
                }
            if (failed || drawer == null) return@launch
            openId = null
            _state.update { it.copy(busy = false, drawer = drawer, kind = null, openedNow = true) }
        }
    }

    fun reopen() {
        if (_state.value.busy) return
        _state.update { it.copy(busy = true, error = null, closedNow = false) }
        viewModelScope.launch {
            var failed = false
            val drawer =
                attempt(app, { error -> failed = true; _state.update { it.copy(busy = false, error = error) } }) {
                    backend.reopen()
                }
            if (failed || drawer == null) return@launch
            _state.update { it.copy(busy = false, drawer = drawer) }
        }
    }

    fun book() {
        val s = _state.value
        val kind = s.kind ?: return
        val amount = s.parsed ?: return
        if (!s.ready) return
        _state.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            var failed = false
            attempt(app, { error -> failed = true; _state.update { it.copy(busy = false, error = error) } }) {
                backend.add(s.id, kind, amount, s.note, s.place.takeIf { kind.needsPlace })
            }
            if (failed) return@launch
            _state.update { it.copy(busy = false, kind = null, amount = "", note = "", booked = true) }
            load()
        }
    }
}

private val CLOCK: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.")

/** An amount as the field takes it: "85", "92,50". */
private fun euroInput(amount: Double): String =
    if (amount == Math.floor(amount)) amount.toLong().toString() else String.format(java.util.Locale.GERMANY, "%.2f", amount)

/** "+20,00 €", "−50,00 €", "0,00 €". */
private fun signed(amount: Double): String = if (amount > 0) "+" + CashUpText.euro(amount) else CashUpText.euro(amount)

@Composable
private fun kindLabel(kind: CashBookKind): String =
    stringResource(
        when (kind) {
            CashBookKind.OPENING -> R.string.kb_kind_opening
            CashBookKind.COUNT -> R.string.kb_kind_count
            CashBookKind.TRANSIT_OUT -> R.string.kb_kind_transit_out
            CashBookKind.TRANSIT_IN -> R.string.kb_kind_transit_in
            CashBookKind.WITHDRAWAL -> R.string.kb_kind_withdrawal
            CashBookKind.DEPOSIT -> R.string.kb_kind_deposit
        }
    )

@Composable
private fun entryLabel(entry: CashBookEntry): String =
    when (entry.kind) {
        CashBookKind.OPENING -> stringResource(R.string.kb_opening)
        CashBookKind.COUNT -> stringResource(R.string.kb_entry_count, CashUpText.euro(entry.counted ?: 0.0))
        CashBookKind.TRANSIT_OUT ->
            stringResource(if (entry.place == CashBookPlace.BANK) R.string.kb_entry_to_bank else R.string.kb_entry_to_safe)
        CashBookKind.TRANSIT_IN ->
            stringResource(if (entry.place == CashBookPlace.BANK) R.string.kb_entry_from_bank else R.string.kb_entry_from_safe)
        CashBookKind.WITHDRAWAL -> stringResource(R.string.kb_kind_withdrawal)
        CashBookKind.DEPOSIT -> stringResource(R.string.kb_kind_deposit)
    }

@Composable
private fun entryState(entry: CashBookEntry): String {
    // A local: the property is the core module's, so no smart cast.
    val receipt = entry.receipt
    return when {
        !entry.signing || receipt == null -> if (entry.amount == 0.0) "" else stringResource(R.string.kb_entry_unsigned)
        receipt.state == "signed" -> stringResource(R.string.kb_entry_signed)
        receipt.pending -> stringResource(R.string.kb_entry_pending)
        else -> stringResource(R.string.kb_entry_unsigned)
    }
}

@Composable
private fun SumRow(label: String, value: String, strong: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, modifier = Modifier.weight(1f), fontWeight = if (strong) FontWeight.Bold else null)
        Text(value, fontWeight = if (strong) FontWeight.Bold else null)
    }
}

@Composable
private fun DrawerCard(drawer: CashDrawer) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            SumRow(
                stringResource(R.string.kb_opening),
                drawer.opening?.let { CashUpText.euro(it) } ?: stringResource(R.string.kb_opening_missing),
            )
            SumRow(stringResource(R.string.kb_cash), CashUpText.euro(drawer.cash))
            if (drawer.transitIn != 0.0) SumRow(stringResource(R.string.kb_transit_in), signed(drawer.transitIn))
            if (drawer.transitOut != 0.0) SumRow(stringResource(R.string.kb_transit_out), signed(drawer.transitOut))
            if (drawer.deposits != 0.0) SumRow(stringResource(R.string.kb_deposits), signed(drawer.deposits))
            if (drawer.withdrawals != 0.0) SumRow(stringResource(R.string.kb_withdrawals), signed(drawer.withdrawals))
            if (drawer.differences != 0.0) SumRow(stringResource(R.string.kb_differences), signed(drawer.differences))
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
            SumRow(stringResource(R.string.kb_expected), CashUpText.euro(drawer.expected), strong = true)
            drawer.lastCount?.let { c ->
                val at = c.at?.let { CLOCK.format(it.atZone(AlarmPolicy.LEIPZIG)) } ?: "–"
                Text(
                    stringResource(R.string.kb_last_count, at, c.by, CashUpText.euro(c.counted), signed(c.difference)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                )
            }
        }
    }
}

/** Open, not opened, or closed for the evening; and the close form. */
@Composable
private fun TillCard(state: KassenbuchState, model: KassenbuchViewModel) {
    val drawer = state.drawer ?: return
    // A database before 20261204100000 knows neither.
    if (drawer.opened == null) return
    if (!state.isToday) {
        // A past day: how it was closed, or that it was not.
        Card(Modifier.fillMaxWidth()) {
            Text(drawer.closed?.let { closedText(it) } ?: stringResource(R.string.kb_day_not_closed), Modifier.padding(12.dp))
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val closed = drawer.closed
                when {
                    closed != null -> {
                        Text(closedText(closed))
                        OutlinedButton(onClick = model::reopen, enabled = !state.busy) { Text(stringResource(R.string.kb_reopen_till)) }
                    }
                    drawer.opening == null -> {
                        Text(stringResource(R.string.kb_till_not_open))
                        // A day nobody closed is settled by the open (20261206220000): said here, not as an error.
                        val unclosed = drawer.unclosed
                        if (unclosed != null) {
                            val name = runCatching { DAY.format(LocalDate.parse(unclosed)) }.getOrDefault(unclosed)
                            Text(stringResource(R.string.kb_unclosed, name))
                        } else {
                            Text(
                                stringResource(R.string.kb_open_hint, CashUpText.euro(Kassenbuch.floatSuggestion(drawer))),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Button(onClick = model::open, enabled = !state.busy) { Text(stringResource(R.string.kb_open_till)) }
                    }
                    else -> {
                        Text(stringResource(R.string.kb_till_open))
                        if (!state.closing) Button(onClick = model::startClose) { Text(stringResource(R.string.kb_close_till)) }
                    }
                }
                if (state.closedNow) Text(stringResource(R.string.kb_closed))
                if (state.openedNow) Text(stringResource(R.string.kb_opened))
            }
        }
        if (state.closing && Kassenbuch.canClose(drawer)) CloseForm(state, drawer, model)
    }
}

@Composable
private fun closedText(c: TillClosing): String =
    stringResource(
        R.string.kb_till_closed,
        c.at?.let { CLOCK.format(it.atZone(AlarmPolicy.LEIPZIG)) } ?: "–",
        c.on ?: c.by,
        CashUpText.euro(c.counted),
        signed(c.difference),
        CashUpText.euro(c.toSafe),
        CashUpText.euro(c.left),
    )

@Composable
private fun CloseForm(state: KassenbuchState, drawer: CashDrawer, model: KassenbuchViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.kb_close_intro), style = MaterialTheme.typography.bodyMedium)
        // What the Kassensturz below counts in cash: a driver still holding some hands it in first (#114).
        state.cashUp?.totals?.cash?.takeIf { it > 0 }?.let { cash ->
            Text(stringResource(R.string.kb_close_cash_up, CashUpText.euro(cash)), style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        }
        // The S-POS phones' day totals against the till (#111); never blocks the close.
        CardReconcileCard(day = null)
        val counted = state.closeCountedParsed
        OutlinedTextField(
            value = state.closeCounted,
            onValueChange = model::closeCounted,
            label = { Text(stringResource(R.string.kb_counted)) },
            singleLine = true,
            isError = state.closeCounted.isNotBlank() && !Kassenbuch.amountAllowed(CashBookKind.COUNT, counted),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            supportingText = {
                Text(
                    if (counted != null) stringResource(R.string.kb_difference_is, signed(Kassenbuch.countDifference(drawer, counted)))
                    else stringResource(R.string.kb_count_hint, CashUpText.euro(drawer.expected))
                )
            },
            modifier = Modifier.fillMaxWidth(),
        )
        val toSafe = state.toSafeParsed
        OutlinedTextField(
            value = if (state.toSafeTyped) state.toSafe else toSafe?.let { euroInput(it) } ?: "",
            onValueChange = model::toSafe,
            label = { Text(stringResource(R.string.kb_to_safe)) },
            singleLine = true,
            isError = counted != null && !Kassenbuch.closeAllowed(counted, toSafe),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            supportingText = {
                if (counted != null && toSafe != null && Kassenbuch.closeAllowed(counted, toSafe)) {
                    Text(stringResource(R.string.kb_left, CashUpText.euro(Math.round((counted - toSafe) * 100) / 100.0)))
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = model::close, enabled = state.closeReady) { Text(stringResource(R.string.kb_close_till)) }
            TextButton(onClick = model::cancelClose, enabled = !state.busy) { Text(stringResource(R.string.cancel_back)) }
            if (state.busy) CircularProgressIndicator(Modifier.padding(start = 4.dp))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EntryForm(state: KassenbuchState, model: KassenbuchViewModel) {
    val drawer = state.drawer ?: return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (kind in Kassenbuch.kinds(drawer)) {
                if (kind == state.kind) Button(onClick = {}) { Text(kindLabel(kind)) }
                else OutlinedButton(onClick = { model.pick(kind) }) { Text(kindLabel(kind)) }
            }
        }
        val kind = state.kind ?: return@Column
        OutlinedTextField(
            value = state.amount,
            onValueChange = model::amount,
            label = { Text(stringResource(if (kind.counted) R.string.kb_counted else R.string.kb_amount)) },
            singleLine = true,
            isError = state.amount.isNotBlank() && !Kassenbuch.amountAllowed(kind, state.parsed),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            supportingText = {
                val amount = state.parsed
                val text =
                    when {
                        kind == CashBookKind.COUNT && amount != null ->
                            stringResource(R.string.kb_difference_is, signed(Kassenbuch.countDifference(drawer, amount)))
                        kind == CashBookKind.COUNT -> stringResource(R.string.kb_count_hint, CashUpText.euro(drawer.expected))
                        amount != null && state.ready ->
                            stringResource(R.string.kb_after, CashUpText.euro(Kassenbuch.drawerAfter(drawer, kind, amount)))
                        kind.out && amount != null && amount > drawer.expected -> stringResource(R.string.kb_error_too_much)
                        else -> ""
                    }
                Text(text)
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (kind.needsPlace) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((place, label) in listOf(CashBookPlace.SAFE to R.string.kb_place_safe, CashBookPlace.BANK to R.string.kb_place_bank)) {
                    if (place == state.place) Button(onClick = {}) { Text(stringResource(label)) }
                    else OutlinedButton(onClick = { model.place(place) }) { Text(stringResource(label)) }
                }
            }
        }
        OutlinedTextField(
            value = state.note,
            onValueChange = model::note,
            label = { Text(stringResource(if (kind.needsNote) R.string.kb_note else R.string.kb_note_optional)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = model::book, enabled = state.ready) { Text(stringResource(R.string.kb_book)) }
            TextButton(onClick = model::cancel, enabled = !state.busy) { Text(stringResource(R.string.cancel_back)) }
            if (state.busy) CircularProgressIndicator(Modifier.padding(start = 4.dp))
        }
    }
}

@Composable
private fun EntryRow(entry: CashBookEntry) {
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(entry.createdAt?.let { CLOCK.format(it.atZone(AlarmPolicy.LEIPZIG)) } ?: "–", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(entryLabel(entry), modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(signed(entry.amount))
        }
        val by = listOfNotNull(entry.createdOn ?: entry.createdBy.takeIf { it.isNotBlank() }, entry.note, entryState(entry).takeIf { it.isNotEmpty() })
        if (by.isNotEmpty()) {
            Text(by.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** From this screen width on (dp), the day's takings stand at the top right instead of in a card. */
private const val TAKINGS_WIDE_DP = 600

/**
 * The day's takings at a glance: the total big, below it small what came in
 * cash, online and by card (and unknown, when any). The same sums as the
 * Kassensturz below; cash is after the card tips, card with them.
 */
@Composable
private fun Takings(sums: CashUpSums, isToday: Boolean, day: LocalDate, alignEnd: Boolean) {
    val align = if (alignEnd) Alignment.End else Alignment.Start
    Column(horizontalAlignment = align) {
        Text(
            if (isToday) stringResource(R.string.kb_takings_today) else stringResource(R.string.kb_takings_day, DAY.format(day)),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(CashUpText.euro(sums.total), style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
        val parts =
            buildList {
                add(stringResource(R.string.pay_cash) + " " + CashUpText.euro(sums.cash))
                add(stringResource(R.string.pay_online) + " " + CashUpText.euro(sums.online))
                add(stringResource(R.string.pay_card) + " " + CashUpText.euro(sums.card))
                if (sums.unknown != 0.0) add(stringResource(R.string.pay_unknown) + " " + CashUpText.euro(sums.unknown))
            }
        Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A section's heading: "Kassensturz – Fahrer", "In der Lade". */
@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
}

/** "Kassenausfall: Notbeleg Nr. 4, 5 noch nachzuerfassen", with the way there: the count is refused until then. */
@Composable
private fun OutageNote(missing: List<Int>, onOpen: (StaffScreen) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.kb_outage_missing, missing.joinToString(", ")), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
            OutlinedButton(onClick = { onOpen(StaffScreen.KASSENAUSFALL) }) { Text(stringResource(R.string.kb_outage_open)) }
        }
    }
}

/**
 * The Kassenbuch with the Kassensturz in it (#114), in the evening's order:
 * the day; what blocks the close; the till, opened, closed or to close;
 * what each driver hands over; each S-POS phone's card money; the drawer
 * and the next entry; today's entries. [onOpen] leads to the Kassenausfall.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KassenbuchScreen(navigation: @Composable () -> Unit, onOpen: (StaffScreen) -> Unit = {}) {
    val model: KassenbuchViewModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val terminals by model.terminals.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(Unit) { model.load() }
    val closing = state.drawer?.closed?.let { closedText(it) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.kb_title), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = navigation,
                actions = {
                    val shown = state.cashUp
                    TextButton(onClick = { shown?.let { shareCashUp(context, it, terminals, closing) } }, enabled = shown != null && !state.loading) {
                        Text(stringResource(R.string.cash_up_share))
                    }
                    TextButton(onClick = model::load, enabled = !state.loading) { Text(stringResource(R.string.reload)) }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // The day, and what the till took on it: on a tablet big at the top right, on a phone a card below.
            val wide = LocalConfiguration.current.screenWidthDp >= TAKINGS_WIDE_DP
            val takings = state.cashUp?.takeIf { it.totals.count > 0 }
            state.day?.let { day ->
                item(key = "day") {
                    if (wide && takings != null) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Box(Modifier.weight(1f)) { DayPicker(day, state.today ?: model.today(), model::showDay) }
                            Takings(takings.totals, isToday = state.isToday, day = day, alignEnd = true)
                        }
                    } else {
                        DayPicker(day, state.today ?: model.today(), model::showDay)
                    }
                }
            }
            if (!wide && takings != null) {
                item(key = "takings") {
                    Card(Modifier.fillMaxWidth()) {
                        Box(Modifier.padding(12.dp)) { Takings(takings.totals, isToday = state.isToday, day = takings.date, alignEnd = false) }
                    }
                }
            }
            item(key = "intro") {
                Text(stringResource(R.string.kb_intro), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            state.error?.let { error -> item(key = "error") { Text(error, color = MaterialTheme.colorScheme.error) } }
            val drawer = state.drawer
            val cashUp = state.cashUp
            if (state.loading && drawer == null && cashUp == null) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            }
            // What blocks the count: a Notbeleg not entered yet (same day only, as the Kassenausfall takes them).
            if (state.isToday && state.missing.isNotEmpty()) item(key = "outage") { OutageNote(state.missing, onOpen) }
            if (drawer != null) item(key = "till") { TillCard(state, model) }

            // The Kassensturz, for the day shown.
            item(key = "cash-up-title") { SectionTitle(stringResource(R.string.kb_section_cash_up)) }
            when {
                cashUp == null && !state.loading && state.error == null ->
                    item(key = "cash-up-missing") {
                        Text(stringResource(R.string.cash_up_needs_update), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                cashUp == null -> Unit
                cashUp.totals.count == 0 ->
                    item(key = "cash-up-empty") { Text(stringResource(R.string.cash_up_empty), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                else -> {
                    val words = cashUpWords(context, cashUp.date)
                    item(key = "totals") {
                        Column {
                            Text(CashUpText.totals(cashUp.totals, words), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Text(CashUpText.split(cashUp.totals, words), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                    itemsIndexed(cashUp.drivers, key = { index, _ -> "${cashUp.day}-$index" }) { index, driver ->
                        DriverCard(driver, words, terminals, key = "${cashUp.day}-$index")
                    }
                    // One line per S-POS phone, to hold against each Sparkasse payout.
                    val perTerminal = CashUpText.terminals(cashUp)
                    if (perTerminal.isNotEmpty()) item(key = "terminals") { TerminalsCard(perTerminal, words) }
                    // Held against what each S-POS phone says it took (#111); the close form has its own while it is open.
                    if (perTerminal.isNotEmpty() && !(state.isToday && state.closing)) {
                        item(key = "card-reconcile-${cashUp.day}") { CardReconcileCard(day = cashUp.date) }
                    }
                }
            }

            if (drawer != null) {
                item(key = "drawer-title") { SectionTitle(stringResource(R.string.kb_section_drawer)) }
                item(key = "drawer") { DrawerCard(drawer) }
                if (state.isToday) {
                    item(key = "form") { EntryForm(state, model) }
                    if (state.booked) item(key = "booked") { Text(stringResource(R.string.kb_booked)) }
                }
                if (drawer.entries.isNotEmpty()) {
                    item(key = "entries") { Text(stringResource(R.string.kb_entries), style = MaterialTheme.typography.titleMedium) }
                    items(drawer.entries, key = { it.id }) { entry -> EntryRow(entry) }
                }
            }
        }
    }
}
