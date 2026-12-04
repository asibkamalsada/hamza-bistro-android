package de.hamzabistro.printstation.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.CounterReceipt
import de.hamzabistro.printstation.core.NeedsServerUpdateException
import de.hamzabistro.printstation.core.PrinterException
import de.hamzabistro.printstation.core.Qr
import kotlinx.coroutines.CancellationException

// The customer's receipt on the screen and on paper: the Kasse's done pane
// right after the payment, and the Verlauf for one paid before (#110). One
// QR code, one way of saying how the signature stands, one way of printing.

/** What the customer scans: the receipt's QR code, and what it is for. */
@Composable
internal fun ReceiptCode(receipt: CounterReceipt, side: Dp) {
    QrImage(receipt.link, stringResource(R.string.till_qr), side)
    // In training it is said below, or beside: no receipt.
    if (!receipt.training) Text(stringResource(R.string.till_scan), fontSize = 18.sp, lineHeight = 24.sp, textAlign = TextAlign.Center)
}

/**
 * What the receipt says about its signature, in short — in words, never in
 * colour alone. Nothing for a receipt whose state is not known (a Storno's,
 * of which the Verlauf has only the link).
 */
@Composable
internal fun ReceiptStatus(receipt: CounterReceipt, stoppedWaiting: Boolean) {
    if (receipt.state.isEmpty()) return
    when {
        receipt.training -> ReceiptNote(stringResource(R.string.till_receipt_training))
        receipt.signed && receipt.outage -> ReceiptNote(stringResource(R.string.till_receipt_late))
        receipt.signed -> ReceiptNote(stringResource(R.string.till_receipt_signed), good = true)
        receipt.pending && !receipt.outage && !stoppedWaiting ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.size(28.dp))
                ReceiptNote(stringResource(R.string.till_receipt_pending))
            }
        // The sale stands: the receipt says the TSE did not answer, and the signature follows.
        else -> ReceiptNote(stringResource(R.string.till_receipt_outage), bad = true)
    }
    if (receipt.env == "TEST") ReceiptNote(stringResource(R.string.till_receipt_test))
}

/** A line that says how something went: its words say it, the colour only repeats it. */
@Composable
internal fun ReceiptNote(text: String, bad: Boolean = false, good: Boolean = false) {
    Text(
        text,
        fontSize = 18.sp,
        lineHeight = 24.sp,
        fontWeight = FontWeight.SemiBold,
        textAlign = TextAlign.Center,
        color =
            when {
                bad -> MaterialTheme.colorScheme.error
                good -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurface
            },
        modifier = Modifier.widthIn(max = 560.dp),
    )
}

/** A QR code, black on white whatever the theme, with the border it needs. */
@Composable
internal fun QrImage(text: String, description: String, side: Dp = 240.dp) {
    val qr = remember(text) { Qr.of(text) }
    Canvas(
        Modifier.size(side).background(Color.White).padding(16.dp).semantics { contentDescription = description }
    ) {
        val dot = size.minDimension / qr.size
        for (row in 0 until qr.size) {
            for (column in 0 until qr.size) {
                if (qr.dark(row, column)) drawRect(Color.Black, Offset(column * dot, row * dot), Size(dot, dot))
            }
        }
    }
}

/**
 * Prints a receipt with [print] (one of AppGraph's print…Receipt): null when
 * it printed, otherwise what to tell the staff.
 */
internal suspend fun printOutcome(context: Context, print: suspend () -> Unit): String? =
    try {
        print()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: NeedsServerUpdateException) {
        context.getString(R.string.till_print_old)
    } catch (e: PrinterException) {
        context.getString(R.string.till_print_failed, e.message.orEmpty())
    } catch (e: Exception) {
        failureText(context, e)
    }

/**
 * "Beleg drucken" and "QR zeigen" for a receipt, big enough to hit at a
 * glance. [what] names whose receipt it is ("Bestellung #42", "Storno #7"),
 * for a screen reader that reads the button without the card around it.
 * No print button on a device without a printer; none to press while
 * [busy] printing another (the printer is one), and [printing] this one.
 */
@Composable
internal fun ReceiptButtons(
    what: String,
    canPrint: Boolean,
    printing: Boolean,
    busy: Boolean = printing,
    onPrint: () -> Unit,
    onShow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val printLabel = stringResource(if (printing) R.string.till_printing else R.string.reprint_print)
    val showLabel = stringResource(R.string.reprint_show)
    val printDescription = stringResource(R.string.reprint_print_for, what)
    val showDescription = stringResource(R.string.reprint_show_for, what)
    val shape = RoundedCornerShape(32.dp)
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (canPrint) {
            OutlinedButton(
                onClick = onPrint,
                enabled = !busy,
                shape = shape,
                modifier = Modifier.weight(1f).heightIn(min = RECEIPT_BUTTON_HEIGHT).semantics { contentDescription = printDescription },
            ) {
                Text(printLabel, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            }
        }
        OutlinedButton(
            onClick = onShow,
            shape = shape,
            modifier = Modifier.weight(1f).heightIn(min = RECEIPT_BUTTON_HEIGHT).semantics { contentDescription = showDescription },
        ) {
            Text(showLabel, fontSize = 18.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
        }
    }
}

/**
 * A past receipt's QR code, large, for the customer to scan: the Verlauf's
 * "QR zeigen". [receipt] is null while it is read, or when there is none
 * ([error] then says why).
 */
@Composable
internal fun ReceiptDialog(title: String, receipt: CounterReceipt?, loading: Boolean, error: String?, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when {
                    receipt != null -> {
                        ReceiptCode(receipt, 280.dp)
                        // Old: no waiting for a signature any more, what it says is what it is.
                        ReceiptStatus(receipt, stoppedWaiting = true)
                    }
                    loading ->
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.semantics { contentDescription = title })
                        }
                    else -> ReceiptNote(error ?: stringResource(R.string.reprint_none), bad = true)
                }
            }
        },
        confirmButton = {
            Button(onClick = onDismiss, modifier = Modifier.heightIn(min = RECEIPT_BUTTON_HEIGHT)) {
                Text(stringResource(R.string.reprint_close), fontSize = 18.sp)
            }
        },
    )
}

/** Above the 48 dp minimum: these are hit at a counter, in a hurry. */
private val RECEIPT_BUTTON_HEIGHT = 64.dp
