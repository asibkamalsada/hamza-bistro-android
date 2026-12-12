package de.hamzabistro.printstation.core

import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

// The Tagesabgleich (#111, hamza-bistro-web 20261205110000_card_reconcile):
// at Kasse schließen, each S-POS phone's day total (S-POS → Transaktionen,
// the day's sum, Trinkgeld included) is typed in and held against what the
// till booked on that phone (cash_up().card_terminals, tips in, Stornos
// out). It is shown in red, with the sales that most likely explain it.
// The database never blocks the close on it; the app's close dialog
// (TillCloseWizard) has every phone reported or skipped with a reason, and
// every difference ticked off.

/** One phone's day total as S-POS showed it, as card_report_add() and card_reports_of() give it. */
@Serializable
data class CardReport(
    val id: String,
    val day: String,
    @SerialName("card_terminal_id") val terminal: Int,
    /** What S-POS showed for the day. */
    val reported: Double,
    /** What the till had booked on the phone when it was said. */
    val booked: Double = 0.0,
    @Serializable(with = InstantSerializer::class) val at: Instant? = null,
    val by: String = "",
    /** The device's name. */
    val on: String? = null,
)

/** One phone in the Tagesabgleich. */
data class CardLine(
    val terminal: CashUpTerminal,
    /** What the till booked on it, in cents: card money, tips in, Stornos out. */
    val booked: Long,
    /** The phone's last report of the day, or null while none was given. */
    val report: CardReport?,
) {
    val reported: Long?
        get() = report?.let { CounterSales.cents(it.reported) }

    /** S-POS minus the till, in cents: + S-POS took more, − less. Null while not reported. */
    val difference: Long?
        get() = reported?.let { it - booked }

    val ok: Boolean
        get() = difference == 0L
}

/** Why a phone is off, and the sales that most likely did it. */
data class CardHint(
    val kind: CardHintKind,
    /** The phone that is off: S-POS took more ([cents] > 0) or less (< 0). */
    val terminal: Int?,
    val cents: Long,
    /** [CardHintKind.WRONG_PHONE]: the phone the till booked it on. */
    val other: Int? = null,
    val orders: List<CashUpOrder> = emptyList(),
)

enum class CardHintKind {
    /** One phone over by x, another short by x: booked on the wrong phone. */
    WRONG_PHONE,

    /** Card money with no phone named could be this phone's. */
    NO_PHONE,

    /** S-POS less by exactly a card sale: a declined card booked as paid, or a sale booked twice. */
    NOT_CHARGED,

    /** S-POS more by exactly a card sale on it: charged twice. */
    CHARGED_TWICE,

    /** S-POS more by exactly a cash sale: a card payment booked as cash. */
    BOOKED_AS_CASH,

    /** S-POS more by exactly a card Storno on it: the money was not given back on S-POS. */
    REFUND_MISSING,

    /** S-POS more, nothing matches: a payment without a sale in the till, or too much typed. */
    OVER,

    /** S-POS less, nothing matches: too little typed, or a refund on S-POS the till does not know. */
    SHORT,
}

/**
 * What to look up in S-POS → Transaktionen for a phone that is off: the
 * till's sales on it, so the two lists can be read side by side. A payment
 * S-POS has and this list does not was never typed into the till; a sale
 * here S-POS does not have was not charged.
 */
data class CardCheckList(
    val line: CardLine,
    /** The sales the hints name for this phone, cash ones included: to check first. */
    val likely: List<CashUpOrder>,
    /** Every card sale the till booked on the phone, Stornos too, in the order they were taken. */
    val onPhone: List<CashUpOrder>,
    /** Card sales with no phone named: any of them may be this phone's. */
    val noPhone: List<CashUpOrder>,
) {
    /** Whether [order] is one the hints name. */
    fun isLikely(order: CashUpOrder): Boolean = likely.any { it.id == order.id }
}

/** The whole Tagesabgleich of a day. */
data class CardReconciliation(
    val day: String,
    val lines: List<CardLine>,
    /** Card money the till booked with no phone named, in cents. */
    val noPhone: Long,
    val hints: List<CardHint>,
) {
    /** Every phone asked has a report. */
    val complete: Boolean
        get() = lines.all { it.report != null }

    /** Every phone reported, and none is off (money with no phone named left aside). */
    val ok: Boolean
        get() = complete && lines.all { it.ok }

    /** The phones off, in cents, over all reported phones. */
    val difference: Long
        get() = lines.sumOf { it.difference ?: 0L }

    val reportedAny: Boolean
        get() = lines.any { it.report != null }
}

object CardReconcile {
    /** The server update that brought the reports. */
    const val MIGRATION = "20261205110000_card_reconcile"

    /** Mirrors card_report_add(): 0,00 to 100 000,00 €, cents. */
    const val MAX = 100_000.0

    /** Mirrors card_report_add(): how many days back a report may be for. */
    const val DAYS_BACK = 7L

    /** What a charge on S-POS was for an order: the bill and the tip. Negative for a Storno. */
    fun charge(order: CashUpOrder): Long = CounterSales.cents(order.total) + CounterSales.cents(order.tip)

    /** Every order behind the day's sums, the drivers' and the counter's. */
    fun orders(cashUp: CashUp): List<CashUpOrder> = cashUp.drivers.flatMap { it.orders }

    /** The phones to ask: every one cash_up lists (in use, or took money that day), not the unknown. */
    fun phones(cashUp: CashUp): List<CashUpTerminal> = cashUp.cardTerminals.filter { it.id != null }

    /** Whether a report can be sent: an amount, 0,00 to [MAX], cents. */
    fun amountAllowed(amount: Double?): Boolean =
        amount != null && !amount.isNaN() && amount >= 0 && amount <= MAX && CounterSales.cents(amount) / 100.0 == amount

    /**
     * The day's lines, the last report of each phone, and the hints. A
     * report for a phone the Kassensturz does not list is still shown.
     */
    fun of(cashUp: CashUp, reports: List<CardReport>): CardReconciliation {
        val last = reports.filter { it.day == cashUp.day }.groupBy { it.terminal }.mapValues { (_, r) -> r.maxBy { it.at ?: Instant.MIN } }
        val listed = phones(cashUp)
        val extra = last.keys.filter { id -> listed.none { it.id == id } }.map { CashUpTerminal(id = it) }
        val lines = (listed + extra).map { t -> CardLine(t, CounterSales.cents(t.card), last[t.id]) }
        val noPhone = cashUp.cardTerminals.filter { it.id == null }.sumOf { CounterSales.cents(it.card) }
        return CardReconciliation(cashUp.day, lines, noPhone, hints(lines, noPhone, orders(cashUp)))
    }

    /**
     * Why phones are off, the likeliest first: a pair of phones off by the
     * same amount both ways, card money with no phone, then each phone by
     * the sales of exactly the amount it is off by.
     */
    fun hints(lines: List<CardLine>, noPhone: Long, orders: List<CashUpOrder>): List<CardHint> {
        val off = lines.filter { (it.difference ?: 0L) != 0L }.toMutableList()
        val hints = mutableListOf<CardHint>()

        // Booked on one phone, charged on another.
        for (over in off.filter { it.difference!! > 0 }) {
            val x = over.difference!!
            val short = off.firstOrNull { it.difference == -x } ?: continue
            val sales = orders.filter { it.paymentMethod == PaymentMethod.CARD && it.cardTerminalId == short.terminal.id && charge(it) == x }
            hints += CardHint(CardHintKind.WRONG_PHONE, over.terminal.id, x, other = short.terminal.id, orders = sales)
            off.remove(over)
            off.remove(short)
        }

        // Card money with nobody's phone: it may be what a phone is over by.
        if (noPhone > 0) {
            val over = off.filter { it.difference!! > 0 }
            val match = over.firstOrNull { it.difference == noPhone }
            when {
                match != null -> {
                    hints += CardHint(CardHintKind.NO_PHONE, match.terminal.id, noPhone)
                    off.remove(match)
                }
                over.isNotEmpty() && over.sumOf { it.difference!! } == noPhone -> {
                    over.forEach { hints += CardHint(CardHintKind.NO_PHONE, it.terminal.id, it.difference!!) }
                    off.removeAll(over)
                }
            }
        }

        for (line in off) {
            val d = line.difference!!
            val id = line.terminal.id
            val onPhone = orders.filter { it.paymentMethod == PaymentMethod.CARD && it.cardTerminalId == id }
            if (d < 0) {
                val sales = onPhone.filter { charge(it) == -d }
                hints += CardHint(if (sales.isEmpty()) CardHintKind.SHORT else CardHintKind.NOT_CHARGED, id, d, orders = sales)
                continue
            }
            val twice = onPhone.filter { charge(it) == d }
            val refunds = onPhone.filter { charge(it) == -d }
            val cash = orders.filter { it.paymentMethod == PaymentMethod.CASH && CounterSales.cents(it.total) == d }
            if (twice.isNotEmpty()) hints += CardHint(CardHintKind.CHARGED_TWICE, id, d, orders = twice)
            if (refunds.isNotEmpty()) hints += CardHint(CardHintKind.REFUND_MISSING, id, d, orders = refunds)
            if (cash.isNotEmpty()) hints += CardHint(CardHintKind.BOOKED_AS_CASH, id, d, orders = cash)
            if (twice.isEmpty() && refunds.isEmpty() && cash.isEmpty()) hints += CardHint(CardHintKind.OVER, id, d)
        }
        return hints
    }

    /**
     * The Prüfliste of [line] in [r]: the sales its hints name, then all the
     * till booked on the phone by card, then the card sales with no phone.
     */
    fun checkList(cashUp: CashUp, r: CardReconciliation, line: CardLine): CardCheckList {
        val id = line.terminal.id
        val all = orders(cashUp)
        val likely = r.hints.filter { it.terminal == id || it.other == id }.flatMap { it.orders }.distinctBy { it.id }
        fun taken(list: List<CashUpOrder>) = list.sortedBy { it.deliveredAt ?: Instant.MIN }
        val card = all.filter { it.paymentMethod == PaymentMethod.CARD }
        return CardCheckList(
            line = line,
            likely = taken(likely),
            onPhone = taken(card.filter { id != null && it.cardTerminalId == id }),
            noPhone = taken(card.filter { it.cardTerminalId == null }),
        )
    }

    /** What S-POS shows for [order]: a card charge with its tip, a cash sale as its bill. In cents. */
    fun shown(order: CashUpOrder): Long = if (order.paymentMethod == PaymentMethod.CARD) charge(order) else CounterSales.cents(order.total)

    fun body(id: String, day: LocalDate?, terminal: Int, reported: Double, device: CounterDevice): JsonObject =
        buildJsonObject {
            put("p_id", id)
            if (day == null) put("p_day", JsonNull) else put("p_day", day.toString())
            put("p_card_terminal", terminal)
            put("p_reported", reported)
            put("p_device", device.toJson())
        }
}

/** Why a report was refused. */
enum class CardReportError(val code: String) {
    NOT_STAFF("42501"),

    /** HB551: no such phone, an amount the till does not take, or a day too far back or ahead. */
    BAD_VALUE("HB551"),

    /** HB552: this id is another report. */
    KEY_REUSED("HB552");

    companion object {
        fun of(code: String?): CardReportError? = entries.firstOrNull { it.code == code }
    }
}

class CardReportException(val reason: CardReportError, message: String) : Exception(message)

/** The S-POS day reports: [SupabaseCardReportBackend] over the database's functions. */
interface CardReportBackend {
    /** The last report of each phone for [day] (today when null); null on a database without them. */
    suspend fun reports(day: LocalDate?): List<CardReport>?

    /** Saves what S-POS showed for [terminal] on [day] (today when null). The same [id] again is the same report. */
    suspend fun add(id: String, day: LocalDate?, terminal: Int, reported: Double): CardReport
}

class SupabaseCardReportBackend internal constructor(private val rest: SupabaseRest, private val device: () -> CounterDevice) :
    CardReportBackend {
    constructor(config: SupabaseConfig, http: OkHttpClient, sessions: SessionManager, device: () -> CounterDevice) :
        this(SupabaseRest(config, http, sessions), device)

    override suspend fun reports(day: LocalDate?): List<CardReport>? {
        val body =
            try {
                rest.rpc("card_reports_of", buildJsonObject {
                    if (day == null) put("p_day", JsonNull) else put("p_day", day.toString())
                })
            } catch (e: BackendException) {
                if (e.missingFunction) return null
                throw e
            }
        return json.decodeFromString(ListSerializer(CardReport.serializer()), body)
    }

    override suspend fun add(id: String, day: LocalDate?, terminal: Int, reported: Double): CardReport {
        val text =
            try {
                rest.rpc("card_report_add", CardReconcile.body(id, day, terminal, reported, device()))
            } catch (e: Exception) {
                if (e is BackendException && e.missingFunction) throw NeedsServerUpdateException(CardReconcile.MIGRATION)
                if (e is NotAllowedException) throw CardReportException(CardReportError.NOT_STAFF, e.message ?: "staff only")
                val reason = (e as? BackendException)?.let { CardReportError.of(it.code) } ?: throw e
                throw CardReportException(reason, e.message ?: reason.code)
            }
        return json.decodeFromString(CardReport.serializer(), text)
    }
}
