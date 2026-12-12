package de.hamzabistro.printstation.core

import java.util.UUID
import kotlin.math.abs

// "Kasse schließen" as a guided dialog (docs/proposals/kasse-schliessen):
// four steps, and "Weiter" only once a step is done. The database still
// decides the close itself (cash_book_close, as before); what this adds is
// what the app asks first. Nothing here is kept: after a reopen the dialog
// starts over.
//
// 1. Open counter sales are finished or aborted; each driver's cash is
//    ticked off as handed in, or as still out (said in the count's note).
// 2. S-POS-Abgleich: every phone with card money today has a report
//    (card_report_add), or is skipped with a reason; every difference is
//    ticked off, one of 20 € or more with a comment.
// 3. The cash is counted: the expected amount is shown, the field is not
//    filled in. 5 € off asks to count again; 20 € off needs a comment.
// 4. The safe: all but the float, then the close.

/** The steps, in order. */
enum class TillCloseStep {
    /** Open sales and the drivers' cash. */
    BEFORE,

    /** The S-POS-Abgleich. */
    CARDS,

    /** Counting the cash. */
    COUNT,

    /** What goes to the safe, and the close. */
    SAFE,
}

/** What became of a driver's cash. */
enum class DriverCash {
    /** Handed in: it is in the drawer. */
    HANDED_IN,

    /** The driver is still out with it: the count will be short by it. */
    ON_THE_WAY,
}

/** A driver holding cash, and the key the tick is kept under. */
data class TillCloseDriver(val key: String, val driver: CashUpDriver)

/** The words the count's note is made of; from the app's resources. */
data class TillCloseWords(
    val driverOut: String = "{name} noch unterwegs mit {cash}",
    val nobody: String = "ohne Zuordnung",
    val phoneSkipped: String = "{phone} nicht abgeglichen: {reason}",
    val phoneOff: String = "{phone}: Differenz {difference}",
    val phoneOffComment: String = "{phone}: Differenz {difference} ({comment})",
    val count: String = "Zählung: {comment}",
)

/** The close dialog's state: what was read, what staff said, and the step. */
data class TillCloseWizard(
    val drawer: CashDrawer? = null,
    val cashUp: CashUp? = null,
    /** Every open counter sale; null until read. */
    val openSales: List<CounterSale>? = null,
    /** Today's S-POS reports; null on a database without them. */
    val reports: List<CardReport>? = emptyList(),
    val step: TillCloseStep = TillCloseStep.BEFORE,
    /** Per [TillCloseDriver.key]. */
    val drivers: Map<String, DriverCash> = emptyMap(),
    /** Per phone: why it is not reconciled. */
    val skipped: Map<Int, String> = emptyMap(),
    /** The reports whose difference was ticked off. */
    val seen: Set<String> = emptySet(),
    /** Per phone: what its difference is about. */
    val cardComments: Map<Int, String> = emptyMap(),
    /** As typed; never filled in. */
    val counted: String = "",
    /** The count staff said is right ("Stimmt so"). */
    val accepted: Double? = null,
    val countComment: String = "",
    /** As typed; null while it follows the count. */
    val toSafe: String? = null,
) {
    fun withDrawer(drawer: CashDrawer?) = copy(drawer = drawer)

    fun withCashUp(cashUp: CashUp?) = copy(cashUp = cashUp)

    fun withSales(sales: List<CounterSale>?) = copy(openSales = sales)

    fun withReports(reports: List<CardReport>?) = copy(reports = reports)

    // Step 1.

    /** The open sales that hold up the close: a training sale does not (HB548 counts real ones). */
    val sales: List<CounterSale>
        get() = openSales.orEmpty().filter { !it.training }

    /**
     * The drivers holding cash. The counter's row (every sale a pickup) is
     * left out: its cash is in the drawer already.
     */
    val people: List<TillCloseDriver>
        get() =
            cashUp?.drivers.orEmpty().mapIndexedNotNull { index, d ->
                if (CounterSales.cents(d.cash) <= 0 || (d.orders.isNotEmpty() && d.orders.all { it.pickup })) return@mapIndexedNotNull null
                TillCloseDriver(d.label?.takeIf { it.isNotBlank() } ?: "#$index", d)
            }

    fun driver(key: String, cash: DriverCash?) = copy(drivers = if (cash == null) drivers - key else drivers + (key to cash))

    // Step 2.

    /** The S-POS-Abgleich of today, or null while not read or on a database without reports. */
    val reconciliation: CardReconciliation?
        get() {
            val sums = cashUp ?: return null
            return CardReconcile.of(sums, reports ?: return null)
        }

    /** The phones to reconcile: card money today, or a report that is off. */
    val phones: List<CardLine>
        get() = reconciliation?.lines.orEmpty().filter { it.terminal.id != null && (it.booked != 0L || (it.reported ?: 0L) != 0L) }

    /** What a phone's field starts with: its last report today; never the till's amount. */
    fun prefill(phone: Int): Double? = reconciliation?.lines?.firstOrNull { it.terminal.id == phone }?.report?.reported

    /** A difference of [COMMENT_CENTS] or more is commented. */
    fun needsComment(line: CardLine): Boolean = abs(line.difference ?: 0L) >= COMMENT_CENTS

    fun phoneSkipped(line: CardLine): Boolean = !skipped[line.terminal.id].isNullOrBlank()

    fun phoneDone(line: CardLine): Boolean {
        if (phoneSkipped(line)) return true
        val report = line.report ?: return false
        if (line.ok) return true
        if (report.id !in seen) return false
        return !needsComment(line) || !cardComments[line.terminal.id].isNullOrBlank()
    }

    /** [reason] null or blank: asked again. */
    fun skip(phone: Int, reason: String?) =
        copy(skipped = if (reason == null) skipped - phone else skipped + (phone to reason.take(Kassenbuch.NOTE_MAX)))

    fun see(report: String) = copy(seen = seen + report)

    fun cardComment(phone: Int, text: String) = copy(cardComments = cardComments + (phone to text.take(Kassenbuch.NOTE_MAX)))

    // Step 3.

    val expected: Double?
        get() = drawer?.expected

    val countedValue: Double?
        get() = Kassenbuch.parseEuro(counted)

    /** Counted − expected, in cents; null without both. */
    val differenceCents: Long?
        get() {
            val c = countedValue ?: return null
            val e = expected ?: return null
            return CounterSales.cents(c) - CounterSales.cents(e)
        }

    private val off: Long
        get() = abs(differenceCents ?: 0L)

    /** "Nochmal zählen" or "Stimmt so" is asked. */
    val recountAsked: Boolean
        get() = off >= RECOUNT_CENTS && accepted != countedValue

    val commentNeeded: Boolean
        get() = off >= COMMENT_CENTS

    fun counted(text: String) = copy(counted = text.take(12))

    /** "Nochmal zählen": the field is emptied. */
    fun recount() = copy(counted = "", accepted = null)

    /** "Stimmt so", for the amount as it is now. */
    fun accept() = copy(accepted = countedValue)

    fun countComment(text: String) = copy(countComment = text.take(Kassenbuch.NOTE_MAX))

    // Step 4.

    /** What stays in the drawer unless staff say otherwise: what the last close left, else the usual. */
    val float: Double
        get() = Kassenbuch.floatSuggestion(drawer)

    val toSafeValue: Double?
        get() = if (toSafe != null) Kassenbuch.parseEuro(toSafe) else Kassenbuch.toSafeSuggestion(countedValue, float)

    val left: Double?
        get() {
            val c = countedValue ?: return null
            val s = toSafeValue ?: return null
            return CounterSales.euros(CounterSales.cents(c) - CounterSales.cents(s))
        }

    fun toSafe(text: String) = copy(toSafe = text.take(12))

    // Moving.

    fun done(step: TillCloseStep): Boolean =
        when (step) {
            TillCloseStep.BEFORE ->
                drawer != null && cashUp != null && openSales != null && sales.isEmpty() && people.all { it.key in drivers }
            TillCloseStep.CARDS -> cashUp != null && phones.all { phoneDone(it) }
            TillCloseStep.COUNT ->
                expected != null &&
                    Kassenbuch.amountAllowed(CashBookKind.COUNT, countedValue) &&
                    !recountAsked &&
                    (!commentNeeded || countComment.isNotBlank())
            TillCloseStep.SAFE -> Kassenbuch.canClose(drawer) && Kassenbuch.closeAllowed(countedValue, toSafeValue)
        }

    /** The first step not done; null when all are. */
    val firstOpen: TillCloseStep?
        get() = TillCloseStep.entries.firstOrNull { !done(it) }

    /** Every step done: "Lege … in den Tresor" can be tapped. */
    val canClose: Boolean
        get() = firstOpen == null

    /** The next step, once this one is done; the last stays. */
    fun next(): TillCloseWizard {
        val i = step.ordinal
        return if (!done(step) || i == TillCloseStep.entries.lastIndex) this else copy(step = TillCloseStep.entries[i + 1])
    }

    fun back() = copy(step = TillCloseStep.entries[maxOf(0, step.ordinal - 1)])

    fun goTo(step: TillCloseStep) = copy(step = step)

    // The note.

    /**
     * What the count says about the close, or null for nothing: who is
     * still out with cash, which phones were skipped and why, the phones'
     * differences and their comments, then the count's comment.
     */
    fun note(words: TillCloseWords, phoneName: (CardLine) -> String): String? {
        val parts = mutableListOf<String>()
        for (p in people) {
            if (drivers[p.key] != DriverCash.ON_THE_WAY) continue
            val name = p.driver.label?.takeIf { it.isNotBlank() } ?: words.nobody
            parts += words.driverOut.replace("{name}", name).replace("{cash}", CashUpText.euro(p.driver.cash))
        }
        for (line in phones) {
            val id = line.terminal.id ?: continue
            val reason = skipped[id]?.trim()
            if (!reason.isNullOrEmpty()) {
                parts += words.phoneSkipped.replace("{phone}", phoneName(line)).replace("{reason}", reason)
                continue
            }
            val d = line.difference ?: continue
            if (d == 0L) continue
            val comment = cardComments[id]?.trim().orEmpty()
            val template = if (comment.isEmpty()) words.phoneOff else words.phoneOffComment
            parts +=
                template.replace("{phone}", phoneName(line)).replace("{difference}", signed(d)).replace("{comment}", comment)
        }
        countComment.trim().takeIf { it.isNotEmpty() }?.let { parts += words.count.replace("{comment}", it) }
        return parts.joinToString("; ").take(Kassenbuch.NOTE_MAX).takeIf { it.isNotEmpty() }
    }

    /**
     * The id of the count booked with the note before the close: made from
     * the close's id, the amount and the note, so a tap again books it once,
     * and another count after going back is an entry of its own.
     */
    fun countId(closeId: String, note: String): String =
        UUID.nameUUIDFromBytes("$closeId:count:${countedValue}:$note".toByteArray()).toString()

    companion object {
        /** From 5,00 € off, the count is asked again. */
        const val RECOUNT_CENTS = 500L

        /** From 20,00 € off, a comment is needed: the count's, or a phone's. */
        const val COMMENT_CENTS = 2000L

        private fun signed(cents: Long): String {
            val euro = CashUpText.euro(CounterSales.euros(cents))
            return if (cents > 0) "+$euro" else euro
        }
    }
}
