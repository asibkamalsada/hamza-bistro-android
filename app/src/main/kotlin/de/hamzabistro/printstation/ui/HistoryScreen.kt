package de.hamzabistro.printstation.ui

import android.app.Application
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import de.hamzabistro.printstation.PrintStationApp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.CounterReceipt
import de.hamzabistro.printstation.core.OrderRating
import de.hamzabistro.printstation.core.PastReceipt
import de.hamzabistro.printstation.core.PartStorno
import de.hamzabistro.printstation.core.PartStornoMark
import de.hamzabistro.printstation.core.PartStornos
import de.hamzabistro.printstation.core.Reprints
import de.hamzabistro.printstation.core.StaffOrder
import de.hamzabistro.printstation.core.Storno
import de.hamzabistro.printstation.core.StornoMark
import de.hamzabistro.printstation.core.Stornos
import de.hamzabistro.printstation.core.Takings
import java.time.Instant
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** What the history shows. */
data class HistoryState(
    val loading: Boolean = false,
    val orders: List<StaffOrder> = emptyList(),
    /** Null until read, and when reading it failed: the list is what matters. */
    val takings: Takings? = null,
    val error: String? = null,
    /** The orders a customer reported a problem with; empty when not known. */
    val reported: Set<String> = emptySet(),
    /** The customers' ratings, by order; empty when not known. */
    val ratings: Map<String, OrderRating> = emptyMap(),
    /** The orders taken back (Storno), by order; empty when not known. */
    val stornos: Map<String, StornoMark> = emptyMap(),
    /** Their Teilstornos, by order, oldest first; empty when not known. */
    val partStornos: Map<String, List<PartStornoMark>> = emptyMap(),
    /** The orders with a TSE transaction of their own, whose receipts can be had again; empty when not known. */
    val signed: Set<String> = emptySet(),
    /** The receipt being printed, if any: one at a time, the printer is one. */
    val printing: ReceiptAsk? = null,
    /** How the last print went, under the receipt it was for. */
    val printed: ReceiptPrint? = null,
    /** The receipt shown as a QR code, if any. */
    val showing: ReceiptShown? = null,
)

/** One receipt of one past order: which order, and whose receipt (the sale's, its Storno's, a Teilstorno's). */
data class ReceiptAsk(val orderId: String, val orderNumber: Long, val which: PastReceipt)

/** How printing [ask] went: [error] null when it printed. */
data class ReceiptPrint(val ask: ReceiptAsk, val error: String?)

/** The "QR zeigen" dialog: the receipt once read, or why there is none. */
data class ReceiptShown(val ask: ReceiptAsk, val receipt: CounterReceipt? = null, val loading: Boolean = true, val error: String? = null)

/**
 * "Letzte Bestellungen": the recent orders whatever became of them, and what
 * today came to. Read when asked for, not polled — it is for answering a
 * call and cashing up, not for watching.
 */
class HistoryViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val graph = (application as PrintStationApp).graph

    private val _state = MutableStateFlow(HistoryState())
    val state: StateFlow<HistoryState> = _state.asStateFlow()

    fun load() {
        if (_state.value.loading) return
        _state.update { it.copy(loading = true, error = null) }
        viewModelScope.launch {
            val read =
                attempt(app, { error -> _state.update { it.copy(error = error) } }) {
                    coroutineScope {
                        val takings = async { attempt(app, {}) { graph.history.takings(Instant.now()) } }
                        graph.history.recent() to takings.await()
                    }
                }
            // The "Reklamation" badges, the stars and the Stornos are footnotes: without them, the list still stands.
            val (reported, ratings, stornos) =
                read?.let { (orders, _) ->
                    val ids = orders.map { it.id }
                    coroutineScope {
                        val ratings = async { attempt(app, {}) { graph.ratings.forOrders(ids) } }
                        val stornos = async { attempt(app, {}) { graph.stornos.marks(ids) } }
                        Triple(attempt(app, {}) { graph.issues.reported(ids) }, ratings.await(), stornos.await())
                    }
                } ?: Triple(null, null, null)
            val parts = read?.let { (orders, _) -> attempt(app, {}) { graph.partStornos.marks(orders.map { it.id }) } }
            // Without it, no receipt buttons: the list still stands.
            val signed = read?.let { (orders, _) -> attempt(app, {}) { graph.receipts.signed(orders.map { it.id }) } }
            _state.update { state ->
                if (read == null) state.copy(loading = false)
                else
                    state.copy(
                        loading = false,
                        orders = read.first,
                        takings = read.second,
                        reported = reported.orEmpty(),
                        ratings = ratings.orEmpty(),
                        stornos = stornos.orEmpty(),
                        partStornos = parts.orEmpty(),
                        signed = signed.orEmpty(),
                    )
            }
        }
    }

    /** A Teilstorno booked: the order lists it at once, without reading the list again. */
    fun partStornoed(orderId: String, part: PartStorno) =
        _state.update {
            val mark = PartStornoMark(part.id, orderId, part.number, part.createdAt, part.refundMethod, part.amount)
            it.copy(partStornos = it.partStornos + (orderId to (it.partStornos[orderId].orEmpty() + mark)))
        }

    /** Whether this device prints: without a printer, "Beleg drucken" stays away. */
    val canPrint: Boolean
        get() = graph.settings.printer != null

    /** "Beleg drucken" from the Verlauf: a copy, and it says "KOPIE" on top. */
    fun print(ask: ReceiptAsk) {
        if (_state.value.printing != null) return
        _state.update { it.copy(printing = ask, printed = null) }
        viewModelScope.launch {
            val failure =
                printOutcome(app) {
                    when (val which = ask.which) {
                        PastReceipt.Sale -> graph.printReceipt(ask.orderId, copy = true)
                        PastReceipt.Storno -> graph.printStornoReceipt(ask.orderId, copy = true)
                        is PastReceipt.PartStorno -> graph.printPartStornoReceipt(ask.orderId, which.id, copy = true)
                    }
                }
            _state.update { it.copy(printing = null, printed = ReceiptPrint(ask, failure)) }
        }
    }

    /** "QR zeigen": the receipt's link, read when asked for — the list does not carry it. */
    fun show(ask: ReceiptAsk) {
        _state.update { it.copy(showing = ReceiptShown(ask)) }
        viewModelScope.launch {
            var error: String? = null
            val past = attempt(app, { error = it }) { graph.receipts.past(ask.orderNumber) }
            val receipt = past?.let { ask.which.of(it) }
            _state.update { state ->
                // Closed meanwhile, or another one asked for: that one stands.
                if (state.showing?.ask != ask) state
                else state.copy(showing = ReceiptShown(ask, receipt, loading = false, error = error))
            }
        }
    }

    fun hideReceipt() = _state.update { it.copy(showing = null) }

    /** Booked: the order says so at once, without reading the list again. */
    fun stornoed(orderId: String, storno: Storno) =
        _state.update { it.copy(stornos = it.stornos + (orderId to StornoMark(orderId, storno.number, storno.createdAt, storno.refundMethod))) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(staff: StaffViewModel, navigation: @Composable () -> Unit) {
    val history: HistoryViewModel = viewModel()
    val storno: StornoViewModel = viewModel()
    val partStorno: PartStornoViewModel = viewModel()
    // Bewirtungsbeleg and "Rechnung an …" (#113), from each card's ⋮.
    val extras: SaleExtrasViewModel = viewModel()
    val state by history.state.collectAsStateWithLifecycle()
    // For the cards' clocks, the dishes' prep times and the map app this device uses.
    val staffState by staff.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val actions = remember(staff) { Actions(context, staff) }
    LaunchedEffect(Unit) { history.load() }
    val canPrint = remember { history.canPrint }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.history_title)) },
                navigationIcon = navigation,
                actions = { TextButton(onClick = history::load, enabled = !state.loading) { Text(stringResource(R.string.reload)) } },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 12.dp),
            contentPadding = PaddingValues(vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.takings?.let { takings ->
                item(key = "takings") {
                    Text(
                        pluralStringResource(R.plurals.history_takings, takings.count, takings.count, Format.euro(takings.total)),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(4.dp),
                    )
                }
            }
            state.error?.let { error ->
                item(key = "error") { Text(error, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(4.dp)) }
            }
            if (state.loading && state.orders.isEmpty()) {
                item(key = "loading") {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            } else if (state.orders.isEmpty() && state.error == null) {
                item(key = "empty") {
                    Text(stringResource(R.string.history_empty), color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp))
                }
            }
            items(state.orders, key = { it.id }) { order ->
                val receipts = Reprints.can(order, state.signed)
                val mark = state.stornos[order.id]
                val parts = state.partStornos[order.id].orEmpty()
                val sale = SaleRef(order.id, order.orderNumber, order.total)
                Column {
                    OrderCard(
                        order = order,
                        now = staffState.now,
                        prep = staffState.queue.prep,
                        prefs = staffState.prefs,
                        pending = null,
                        busy = false,
                        canPrint = false,
                        actions = actions,
                        readOnly = true,
                        reported = order.id in state.reported,
                        rating = state.ratings[order.id],
                        menu = {
                            OrderMenu(
                                order,
                                receipts,
                                mark,
                                parts,
                                canPrint,
                                printBusy = state.printing != null,
                                extras = extras,
                                onPrint = history::print,
                                onShow = history::show,
                                onStorno = { storno.open(it) },
                                onPartStorno = { partStorno.open(it) },
                            )
                        },
                    )
                    // What happened to it since, and how a print from the ⋮ went.
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 2.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        mark?.let {
                            Text(stringResource(R.string.storno_done, it.number), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                        }
                        for (part in parts) {
                            Text(stringResource(R.string.part_storno_done, part.number, Format.euro(part.amount)), color = MaterialTheme.colorScheme.error)
                        }
                        PrintOutcome(order.id, state)
                        if (receipts) SaleExtrasOutcome(sale, extras, showPrinting = true)
                    }
                }
            }
        }
    }
    StornoDialog(storno, onDone = { target, booked -> history.stornoed(target.orderId, booked) })
    PartStornoDialog(partStorno, onDone = { target, booked -> history.partStornoed(target.orderId, booked) })
    state.showing?.let { shown ->
        ReceiptDialog(
            stringResource(R.string.reprint_title, receiptName(shown.ask)),
            shown.receipt,
            shown.loading,
            shown.error,
            onDismiss = history::hideReceipt,
        )
    }
}

/** Whose receipt [ask] is, as a person says it: "Bestellung #42", "Storno #7". */
@Composable
private fun receiptName(ask: ReceiptAsk): String =
    when (ask.which) {
        PastReceipt.Sale -> stringResource(R.string.reprint_order, ask.orderNumber)
        PastReceipt.Storno -> stringResource(R.string.reprint_storno_of, ask.orderNumber)
        is PastReceipt.PartStorno -> stringResource(R.string.reprint_part_storno_of, ask.orderNumber)
    }

/**
 * How the last receipt printed from a card's ⋮ went, under that card:
 * said in words, and read out by a screen reader as it changes.
 */
@Composable
private fun PrintOutcome(orderId: String, state: HistoryState) {
    state.printing?.takeIf { it.orderId == orderId }?.let { ReceiptNote(stringResource(R.string.till_printing)) }
    state.printed?.takeIf { it.ask.orderId == orderId }?.let { done ->
        Box(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, contentAlignment = Alignment.Center) {
            if (done.error == null) ReceiptNote(stringResource(R.string.reprint_printed), good = true)
            else ReceiptNote(done.error, bad = true)
        }
    }
}

/** One line of a past order's ⋮. */
private class MenuEntry(val text: String, val enabled: Boolean = true, val danger: Boolean = false, val onClick: () -> Unit)

/**
 * A past order's ⋮: its receipt printed or shown as QR, Bewirtungsbeleg,
 * "Rechnung an …", the receipts of its Storno and Teilstornos, and "Storno" /
 * "Teilstorno" to take it (or part of it) back. No whole Storno after a
 * Teilstorno: the rest goes back line by line. Receipts only where the
 * sale's was signed; no ⋮ where there is nothing to do.
 */
@Composable
private fun OrderMenu(
    order: StaffOrder,
    receipts: Boolean,
    mark: StornoMark?,
    parts: List<PartStornoMark>,
    canPrint: Boolean,
    printBusy: Boolean,
    extras: SaleExtrasViewModel,
    onPrint: (ReceiptAsk) -> Unit,
    onShow: (ReceiptAsk) -> Unit,
    onStorno: (StornoTarget) -> Unit,
    onPartStorno: (StornoTarget) -> Unit,
) {
    val canStorno = Stornos.can(order, mark, parts)
    val canPartStorno = PartStornos.can(order, mark)
    if (!receipts && !canStorno && !canPartStorno) return
    val extrasState by extras.state.collectAsStateWithLifecycle()
    val target = StornoTarget(order.id, order.orderNumber, order.total, order.paymentMethod)
    val sale = SaleRef(order.id, order.orderNumber, order.total)
    val print = stringResource(R.string.reprint_print)
    val show = stringResource(R.string.reprint_show)
    val bewirtung = stringResource(R.string.bewirtung_print)
    val invoice = stringResource(R.string.invoice_open)
    val stornoName = mark?.let { stringResource(R.string.reprint_storno, it.number) }
    val partNames = parts.map { stringResource(R.string.reprint_part_storno, it.number) }
    val stornoText = stringResource(R.string.storno_button)
    val partStornoText = stringResource(R.string.part_storno_button)
    val entries = buildList {
        fun receipt(which: PastReceipt, name: String?) {
            val ask = ReceiptAsk(order.id, order.orderNumber, which)
            // The sale's plain; a Storno's says whose: "Beleg drucken · Storno #7".
            fun label(verb: String) = name?.let { "$verb · $it" } ?: verb
            if (canPrint) add(MenuEntry(label(print), enabled = !printBusy) { onPrint(ask) })
            add(MenuEntry(label(show)) { onShow(ask) })
        }
        if (receipts) {
            receipt(PastReceipt.Sale, null)
            if (extras.canPrint) add(MenuEntry(bewirtung, enabled = extrasState.printing == null) { extras.printBewirtung(sale, copy = true) })
            add(MenuEntry(invoice) { extras.openInvoice(sale) })
            stornoName?.let { receipt(PastReceipt.Storno, it) }
            parts.forEachIndexed { i, part -> receipt(PastReceipt.PartStorno(part.id), partNames[i]) }
        }
        if (canStorno) add(MenuEntry(stornoText, danger = true) { onStorno(target) })
        if (canPartStorno) add(MenuEntry(partStornoText, danger = true) { onPartStorno(target) })
    }
    var open by remember(order.id) { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), contentDescription = stringResource(R.string.history_more, order.orderNumber))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (entry in entries) {
                DropdownMenuItem(
                    text = { Text(entry.text, color = if (entry.danger) MaterialTheme.colorScheme.error else Color.Unspecified) },
                    enabled = entry.enabled,
                    onClick = {
                        open = false
                        entry.onClick()
                    },
                )
            }
        }
    }
}
