package de.hamzabistro.printstation.ui

import android.app.Application
import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import de.hamzabistro.printstation.PrintStationApp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.Invoice
import de.hamzabistro.printstation.core.InvoiceError
import de.hamzabistro.printstation.core.InvoiceException
import de.hamzabistro.printstation.core.Invoices
import de.hamzabistro.printstation.core.NeedsServerUpdateException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// The Bewirtungsbeleg and "Rechnung an …" for a paid sale (#113), from the
// Kasse's done pane and from the Verlauf: the same two buttons in both, and
// one dialog for the invoice. Its own ViewModel, so neither screen carries
// its state.

/** Which paid sale: its order, its number, and what it came to. */
data class SaleRef(val orderId: String, val orderNumber: Long, val total: Double)

/** "Rechnung an …", open: the form, or the invoice once it is there. */
data class InvoiceForm(
    val sale: SaleRef,
    /** Reading whether the sale has one already. */
    val loading: Boolean = true,
    val name: String = "",
    val address: String = "",
    val sending: Boolean = false,
    val error: String? = null,
    /** Written: shown, and offered for printing. */
    val invoice: Invoice? = null,
    /** Written in this dialog: its first print is no copy. */
    val fresh: Boolean = false,
    val printing: Boolean = false,
    val printed: Boolean = false,
    val printError: String? = null,
)

data class SaleExtrasState(
    /** The Bewirtungsbeleg being printed, if any. */
    val printing: SaleRef? = null,
    /** How the last Bewirtungsbeleg went, for that sale: null error when it printed. */
    val printed: Pair<SaleRef, String?>? = null,
    val form: InvoiceForm? = null,
)

class SaleExtrasViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application
    private val graph = (application as PrintStationApp).graph

    private val _state = MutableStateFlow(SaleExtrasState())
    val state: StateFlow<SaleExtrasState> = _state.asStateFlow()

    /** Whether this device prints. */
    val canPrint: Boolean
        get() = graph.settings.printer != null

    /** "Bewirtungsbeleg": the receipt with the form; "KOPIE" on top for a [copy] (from the Verlauf). */
    fun printBewirtung(sale: SaleRef, copy: Boolean) {
        if (_state.value.printing != null) return
        _state.update { it.copy(printing = sale, printed = null) }
        viewModelScope.launch {
            val failure = printOutcome(app) { graph.printBewirtung(sale.orderId, copy) }
            _state.update { it.copy(printing = null, printed = sale to failure) }
        }
    }

    /** "Rechnung an …": the dialog, with the sale's invoice if it has one. */
    fun openInvoice(sale: SaleRef) {
        _state.update { it.copy(form = InvoiceForm(sale)) }
        viewModelScope.launch {
            var error: String? = null
            val past = attempt(app, { error = it }) { graph.receipts.past(sale.orderNumber) }
            updateForm(sale) { it.copy(loading = false, invoice = past?.invoice, error = error) }
        }
    }

    fun editName(name: String) = _state.update { s -> s.copy(form = s.form?.copy(name = name, error = null)) }

    fun editAddress(address: String) = _state.update { s -> s.copy(form = s.form?.copy(address = address, error = null)) }

    /** "Rechnung erstellen". */
    fun issue() {
        val form = _state.value.form ?: return
        if (form.sending || form.invoice != null || Invoices.check(form.name, form.address, form.sale.total) != null) return
        _state.update { it.copy(form = form.copy(sending = true, error = null)) }
        viewModelScope.launch {
            val outcome =
                try {
                    Result.success(graph.invoices.issue(form.sale.orderId, form.name, form.address))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                }
            updateForm(form.sale) { f ->
                outcome.fold(
                    { f.copy(sending = false, invoice = it, fresh = true) },
                    { f.copy(sending = false, error = invoiceFailure(app, it)) },
                )
            }
        }
    }

    /** "Rechnung drucken": the receipt, now with the invoice on it. A copy unless it was written just now. */
    fun printInvoice() {
        val form = _state.value.form ?: return
        if (form.invoice == null || form.printing) return
        _state.update { it.copy(form = form.copy(printing = true, printed = false, printError = null)) }
        viewModelScope.launch {
            val failure = printOutcome(app) { graph.printReceipt(form.sale.orderId, copy = !form.fresh || form.printed) }
            updateForm(form.sale) { it.copy(printing = false, printed = failure == null || it.printed, printError = failure) }
        }
    }

    fun closeInvoice() = _state.update { it.copy(form = null) }

    /** Only while the dialog is still that sale's: closed meanwhile, or another opened, that one stands. */
    private fun updateForm(sale: SaleRef, change: (InvoiceForm) -> InvoiceForm) =
        _state.update { s ->
            val form = s.form
            if (form == null || form.sale != sale) s else s.copy(form = change(form))
        }
}

/** Why the invoice was not written, in words. */
private fun invoiceFailure(context: Context, e: Throwable): String =
    when {
        e is NeedsServerUpdateException -> context.getString(R.string.invoice_needs_update, e.migration)
        e is InvoiceException ->
            context.getString(
                when (e.reason) {
                    InvoiceError.NOT_STAFF -> R.string.invoice_not_staff
                    InvoiceError.TEXT -> R.string.invoice_bad_text
                    InvoiceError.ADDRESS -> R.string.invoice_needs_address
                    InvoiceError.NOT_DELIVERED -> R.string.invoice_not_delivered
                    InvoiceError.ALREADY -> R.string.invoice_already
                }
            )
        e is Exception -> failureText(context, e)
        else -> e.toString()
    }

/**
 * "Bewirtungsbeleg" and "Rechnung an …" for a paid, signed sale. [copy]: from
 * the Verlauf, where any second paper of a receipt says "KOPIE".
 */
@Composable
internal fun SaleExtras(sale: SaleRef, copy: Boolean, modifier: Modifier = Modifier) {
    val extras: SaleExtrasViewModel = viewModel()
    val state by extras.state.collectAsStateWithLifecycle()
    val canPrint = extras.canPrint
    val what = stringResource(R.string.reprint_order, sale.orderNumber)
    val bewirtungDescription = stringResource(R.string.bewirtung_print_for, what)
    val invoiceDescription = stringResource(R.string.invoice_open_for, what)
    val shape = RoundedCornerShape(32.dp)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            if (canPrint) {
                OutlinedButton(
                    onClick = { extras.printBewirtung(sale, copy) },
                    enabled = state.printing == null,
                    shape = shape,
                    modifier = Modifier.weight(1f).heightIn(min = EXTRA_BUTTON_HEIGHT).semantics { contentDescription = bewirtungDescription },
                ) {
                    Text(
                        stringResource(if (state.printing == sale) R.string.till_printing else R.string.bewirtung_print),
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center,
                    )
                }
            }
            OutlinedButton(
                onClick = { extras.openInvoice(sale) },
                shape = shape,
                modifier = Modifier.weight(1f).heightIn(min = EXTRA_BUTTON_HEIGHT).semantics { contentDescription = invoiceDescription },
            ) {
                Text(stringResource(R.string.invoice_open), fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
        }
        SaleExtrasOutcome(sale, extras)
    }
}

/**
 * How [sale]'s Bewirtungsbeleg printed, and its "Rechnung an …" dialog while
 * open: under [SaleExtras]' buttons, or under a Verlauf card whose ⋮ holds them.
 */
@Composable
internal fun SaleExtrasOutcome(sale: SaleRef, extras: SaleExtrasViewModel = viewModel(), showPrinting: Boolean = false) {
    val state by extras.state.collectAsStateWithLifecycle()
    if (showPrinting) state.printing?.takeIf { it == sale }?.let { ReceiptNote(stringResource(R.string.till_printing)) }
    state.printed?.takeIf { it.first == sale }?.let { (_, error) ->
        Box(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }, contentAlignment = Alignment.Center) {
            if (error == null) ReceiptNote(stringResource(R.string.bewirtung_printed), good = true) else ReceiptNote(error, bad = true)
        }
    }
    state.form?.takeIf { it.sale == sale }?.let { InvoiceDialog(it, extras.canPrint, extras) }
}

/** "Rechnung an …": name and address, or the invoice written. */
@Composable
private fun InvoiceDialog(form: InvoiceForm, canPrint: Boolean, extras: SaleExtrasViewModel) {
    val invoice = form.invoice
    val needsAddress = Invoices.needsAddress(form.sale.total)
    val problem = Invoices.check(form.name, form.address, form.sale.total)
    AlertDialog(
        onDismissRequest = { if (!form.sending) extras.closeInvoice() },
        title = { Text(stringResource(R.string.invoice_title, form.sale.orderNumber)) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    form.loading -> {
                        val reading = stringResource(R.string.invoice_open)
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.semantics { contentDescription = reading })
                        }
                    }
                    invoice != null -> {
                        Text(stringResource(R.string.invoice_number, invoice.number), fontSize = 22.sp, fontWeight = FontWeight.Bold)
                        Text(invoice.recipient.joinToString("\n"), fontSize = 18.sp, lineHeight = 24.sp)
                        Text(stringResource(R.string.invoice_on_receipt), style = MaterialTheme.typography.bodyLarge)
                        Box(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
                            when {
                                form.printError != null -> ReceiptNote(form.printError, bad = true)
                                form.printed -> ReceiptNote(stringResource(R.string.invoice_printed), good = true)
                            }
                        }
                    }
                    else -> {
                        Text(
                            stringResource(if (needsAddress) R.string.invoice_hint_full else R.string.invoice_hint_small),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        OutlinedTextField(
                            value = form.name,
                            onValueChange = extras::editName,
                            label = { Text(stringResource(R.string.invoice_name)) },
                            singleLine = true,
                            enabled = !form.sending,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = form.address,
                            onValueChange = extras::editAddress,
                            label = {
                                Text(stringResource(if (needsAddress) R.string.invoice_address_needed else R.string.invoice_address))
                            },
                            minLines = 3,
                            maxLines = Invoices.ADDRESS_LINES + 1,
                            enabled = !form.sending,
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        // Said before it happens: a number given is never taken back.
                        Text(stringResource(R.string.invoice_final), style = MaterialTheme.typography.bodyMedium)
                        if (problem == InvoiceError.TEXT && form.name.isNotBlank()) {
                            ReceiptNote(stringResource(R.string.invoice_bad_text), bad = true)
                        }
                    }
                }
                if (form.error != null) {
                    Box(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) { ReceiptNote(form.error, bad = true) }
                }
            }
        },
        confirmButton = {
            when {
                form.loading -> {}
                invoice != null ->
                    if (canPrint) {
                        Button(onClick = extras::printInvoice, enabled = !form.printing, modifier = Modifier.heightIn(min = EXTRA_BUTTON_HEIGHT)) {
                            Text(stringResource(if (form.printing) R.string.till_printing else R.string.invoice_print), fontSize = 18.sp)
                        }
                    }
                else ->
                    Button(
                        onClick = extras::issue,
                        enabled = !form.sending && problem == null,
                        modifier = Modifier.heightIn(min = EXTRA_BUTTON_HEIGHT),
                    ) {
                        Text(stringResource(if (form.sending) R.string.invoice_sending else R.string.invoice_issue), fontSize = 18.sp)
                    }
            }
        },
        dismissButton = {
            TextButton(onClick = extras::closeInvoice, enabled = !form.sending, modifier = Modifier.heightIn(min = EXTRA_BUTTON_HEIGHT)) {
                Text(stringResource(R.string.reprint_close), fontSize = 18.sp)
            }
        },
    )
}

/** As the receipt buttons: hit at a counter, in a hurry. */
private val EXTRA_BUTTON_HEIGHT = 64.dp
