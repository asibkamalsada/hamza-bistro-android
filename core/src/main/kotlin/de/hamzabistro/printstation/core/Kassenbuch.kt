package de.hamzabistro.printstation.core

import java.time.Instant
import java.time.LocalDate
import kotlin.math.roundToLong
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

// The Kassenbuch (hamza-bistro-web: 20261128130000_kassenbuch): what goes into
// and out of the drawer besides sales — the opening float, cash taken to the
// safe or the bank and back, private money in and out, and the count. Each
// entry that moves money is a Beleg of its own the TSE signs; the database is
// the till and decides everything, this app sends what staff typed.

/** What an entry is; the DSFinV-K GV_TYP in brackets. */
@Serializable
enum class CashBookKind(val wire: String) {
    /** Anfangsbestand: the cash counted when the day starts. Once a day. */
    @SerialName("opening") OPENING("opening"),

    /** DifferenzSollIst: the cash counted, against what the till expects. */
    @SerialName("count") COUNT("count"),

    /** Geldtransit out: to the safe in the shop, or to the bank. */
    @SerialName("transit_out") TRANSIT_OUT("transit_out"),

    /** Geldtransit in: change from the safe or the bank. */
    @SerialName("transit_in") TRANSIT_IN("transit_in"),

    /** Privatentnahme. */
    @SerialName("withdrawal") WITHDRAWAL("withdrawal"),

    /** Privateinlage. */
    @SerialName("deposit") DEPOSIT("deposit");

    /** The amount is what was counted, rather than what moved. */
    val counted: Boolean
        get() = this == OPENING || this == COUNT

    /** Geldtransit: where it went or came from. */
    val needsPlace: Boolean
        get() = this == TRANSIT_OUT || this == TRANSIT_IN

    /** Private money: what for. */
    val needsNote: Boolean
        get() = this == WITHDRAWAL || this == DEPOSIT

    /** Takes cash out of the drawer. */
    val out: Boolean
        get() = this == TRANSIT_OUT || this == WITHDRAWAL
}

/** Where Geldtransit went or came from. */
@Serializable
enum class CashBookPlace(val wire: String) {
    @SerialName("safe") SAFE("safe"),
    @SerialName("bank") BANK("bank"),
}

/** One entry, as cash_book_add() and cash_up().drawer.entries give it. */
@Serializable
data class CashBookEntry(
    val id: String,
    /** Its Bon number, from the orders' sequence. */
    val number: Long,
    val day: String,
    val kind: CashBookKind,
    /** What it did to the drawer: + in, − out; for a count the difference. */
    val amount: Double = 0.0,
    /** OPENING and COUNT: the cash counted. */
    val counted: Double? = null,
    /** COUNT: what the till expected. */
    val expected: Double? = null,
    val place: CashBookPlace? = null,
    val note: String? = null,
    @SerialName("created_at") @Serializable(with = InstantSerializer::class) val createdAt: Instant? = null,
    @SerialName("created_by") val createdBy: String = "",
    @SerialName("created_on") val createdOn: String? = null,
    /** This till's TSE signs it: signing on, and money moved. */
    val signing: Boolean = false,
    @SerialName("tse") val receipt: CounterReceipt? = null,
)

/** The last count of the day. */
@Serializable
data class CashCount(
    val counted: Double = 0.0,
    val expected: Double = 0.0,
    val difference: Double = 0.0,
    @Serializable(with = InstantSerializer::class) val at: Instant? = null,
    val by: String = "",
)

/** cash_up(day).drawer: what the till expects in the drawer. In euros. */
@Serializable
data class CashDrawer(
    val day: String,
    /** The float booked; null while none is. */
    val opening: Double? = null,
    /** The day's cash takings, card tips paid out already taken off. */
    val cash: Double = 0.0,
    @SerialName("transit_in") val transitIn: Double = 0.0,
    /** Negative. */
    @SerialName("transit_out") val transitOut: Double = 0.0,
    val deposits: Double = 0.0,
    /** Negative. */
    val withdrawals: Double = 0.0,
    val differences: Double = 0.0,
    /** What should be in the drawer now. */
    val expected: Double = 0.0,
    @SerialName("last_count") val lastCount: CashCount? = null,
    /** What moved since the last count, sales included; null without one. */
    @SerialName("since_count") val sinceCount: Double? = null,
    val entries: List<CashBookEntry> = emptyList(),
    // Opening and closing the till (20261204100000_kasse_open_close); null or
    // the defaults on a database before it.
    /** The day's float is booked: the till is open (unless [closed]). Null before the update. */
    val opened: Boolean? = null,
    /** A real counter sale needs the float, and none goes after the close. */
    @SerialName("require_open") val requireOpen: Boolean = false,
    /** The evening close that holds, or null. */
    val closed: TillClosing? = null,
    /** What the last close before the day left in the drawer: the float to offer. */
    val carry: Double? = null,
    /** The last day before this one that was opened and never closed (YYYY-MM-DD). */
    val unclosed: String? = null,
) {
    val date: LocalDate
        get() = LocalDate.parse(day)
}

/** An evening close (20261204100000): the count and the takings to the safe. */
@Serializable
data class TillClosing(
    val id: String = "",
    @Serializable(with = InstantSerializer::class) val at: Instant? = null,
    val by: String = "",
    /** The device's name. */
    val on: String? = null,
    val counted: Double = 0.0,
    val expected: Double = 0.0,
    /** counted − expected: booked as DifferenzSollIst. */
    val difference: Double = 0.0,
    /** Booked as Geldtransit to the safe. */
    @SerialName("to_safe") val toSafe: Double = 0.0,
    /** What stays in the drawer for tomorrow. */
    val left: Double = 0.0,
)

/** Why the till refused an entry, by its error code. */
enum class CashBookError(val code: String) {
    /** 42501: the account is not staff (any more). */
    NOT_STAFF("42501"),

    /** HB508 (and HB497, a device without an id): not an entry the till takes. */
    BAD_VALUE("HB508"),

    /** HB509: this id is another entry. */
    KEY_REUSED("HB509"),

    /** HB510: today's float is booked already. */
    OPENING_TWICE("HB510"),

    /** HB511: more out than the drawer should hold. */
    TOO_MUCH("HB511"),

    /** HB512: private money without a note. */
    NO_NOTE("HB512"),

    /** HB518: a count while paper Notbelege of today are still to be entered (20261128140000). */
    COUNT_WAITS("HB518"),

    /** HB546: the till is not opened today: the float first (20261204100000). */
    NOT_OPEN("HB546"),

    /** HB547: the till is closed for today already. */
    CLOSED("HB547"),

    /** HB548: a counter sale is still open: finish or abort it before closing. */
    SALES_OPEN("HB548"),

    /** HB550: nothing to reopen. */
    NOT_CLOSED("HB550");

    companion object {
        fun of(code: String?): CashBookError? =
            when (code) {
                "HB497" -> BAD_VALUE
                // HB549: the close's id is another close: as an entry's.
                "HB549" -> KEY_REUSED
                else -> entries.firstOrNull { it.code == code }
            }
    }
}

/** The till refused the entry, for [reason]. */
class CashBookException(val reason: CashBookError, message: String) : Exception(message)

/** The rules the database keeps, mirrored so the app offers only what it will take. */
object Kassenbuch {
    /** The server update that brought the Kassenbuch. */
    const val MIGRATION = "20261128130000_kassenbuch"

    /** The server update that brought opening and closing the till. */
    const val OPEN_CLOSE_MIGRATION = "20261204100000_kasse_open_close"

    /** The server update that gave cash_book_close a note (p_note) and the reminders to close. */
    const val CLOSE_NOTE_MIGRATION = "20261212120000_kasse_close_reminder"

    /** The server update that made "Kasse öffnen" one tap, a day nobody closed included. */
    const val ONE_TAP_OPEN_MIGRATION = "20261206220000_kasse_open_one_tap"

    /** What the drawer usually starts with (the owner, 28 November 2026). */
    const val USUAL_FLOAT = 85.0

    /** Mirrors cash_book_add(): the most one entry may say. */
    const val MAX = 10_000.0

    /** Mirrors the column: the most a note may say. */
    const val NOTE_MAX = 300

    /** The order the screen offers them in: the daily ones first. */
    val KINDS: List<CashBookKind> =
        listOf(
            CashBookKind.OPENING,
            CashBookKind.COUNT,
            CashBookKind.TRANSIT_OUT,
            CashBookKind.TRANSIT_IN,
            CashBookKind.WITHDRAWAL,
            CashBookKind.DEPOSIT,
        )

    /** The kinds that can be booked now: the float only while none is. */
    fun kinds(drawer: CashDrawer?): List<CashBookKind> =
        KINDS.filter { it != CashBookKind.OPENING || drawer?.opening == null }

    private val EURO = Regex("""^\d+(\.\d{1,2})?$""")

    /** A euro amount as staff type it: "85", "85,5", "1.234,50", "85.00 €". Null otherwise, or finer than a cent. */
    fun parseEuro(text: String): Double? {
        var s = text.trim().replace(Regex("""[\s€]"""), "")
        if (s.isEmpty()) return null
        if (s.contains(',')) s = s.replace(".", "").replace(',', '.')
        if (!EURO.matches(s)) return null
        return s.toDouble()
    }

    /** Mirrors HB508: 0,00 to 10 000,00 €, cents; 0,00 only for what was counted. */
    fun amountAllowed(kind: CashBookKind, amount: Double?): Boolean {
        if (amount == null || amount.isNaN() || amount < 0 || amount > MAX) return false
        if (cents(amount) != amount) return false
        return amount > 0 || kind.counted
    }

    /** Whether the entry can be booked, as far as the app knows. */
    fun canBook(drawer: CashDrawer?, kind: CashBookKind, amount: Double?, note: String): Boolean {
        if (drawer == null || !amountAllowed(kind, amount)) return false
        if (kind == CashBookKind.OPENING && drawer.opening != null) return false
        if (kind.needsNote && note.isBlank()) return false
        if (kind.out && amount!! > drawer.expected) return false
        return true
    }

    /** The float to offer: what the last close left, else the usual. */
    fun floatSuggestion(drawer: CashDrawer?): Double = drawer?.carry ?: USUAL_FLOAT

    /** The same for the Kasse, from counter_status().till (#112). */
    fun openingFloat(till: TillDay?): Double = till?.carry ?: USUAL_FLOAT

    /**
     * What "Kasse öffnen" books in one tap (#112), or null while it is not
     * known yet.
     *
     * After an evening close: the float it left, nothing to the safe.
     *
     * After a day nobody closed: the shop's evening is that all but the
     * usual float goes from the drawer to the safe, and nobody counts. So the
     * day is carried over as the till reckons it — [carried], what it ended
     * with (cash_up of that day), as today's Anfangsbestand, and all of it
     * above the usual float as Geldtransit to the safe — and the drawer
     * starts with the usual float, as it does. The cash book has no gap
     * between the two days, and nothing is booked as counted that nobody
     * counted; what the safe really got is found when the owner counts it.
     * [carriedRead] false: [carried] is still being read (null) or could not
     * be (any value): the usual float alone, so the counter is never stopped.
     */
    fun morningOpen(till: TillDay?, carried: Double?, carriedRead: Boolean): MorningOpen? {
        if (till?.unclosed == null) return MorningOpen(openingFloat(till), 0.0)
        if (!carriedRead) return null
        val amount = carried?.takeIf { amountAllowed(CashBookKind.OPENING, it) } ?: return MorningOpen(USUAL_FLOAT, 0.0)
        return MorningOpen(amount, maxOf(0.0, cents(amount - USUAL_FLOAT)))
    }

    /** What to offer for the safe: all but the float, the usual one unless said. */
    fun toSafeSuggestion(counted: Double?, float: Double = USUAL_FLOAT): Double? = counted?.let { maxOf(0.0, cents(it - float)) }

    /** Mirrors cash_book_close()'s HB508: counted 0,00 to 10 000,00 €, to the safe 0,00 to counted, cents. */
    fun closeAllowed(counted: Double?, toSafe: Double?): Boolean {
        if (counted == null || toSafe == null || !amountAllowed(CashBookKind.COUNT, counted)) return false
        if (toSafe.isNaN() || toSafe < 0 || toSafe > counted) return false
        return cents(toSafe) == toSafe
    }

    /** Whether the till can be closed now, as the app knows it. */
    fun canClose(drawer: CashDrawer?): Boolean = drawer?.opened != null && drawer.opening != null && drawer.closed == null

    /**
     * The close's arguments. [note] (the count's note, CLOSE_NOTE_MIGRATION)
     * only when there is one: without it, the four a close always had, so a
     * database before it still closes.
     */
    fun closeBody(id: String, counted: Double, toSafe: Double, device: CounterDevice, note: String? = null): JsonObject =
        buildJsonObject {
            put("p_id", id)
            put("p_counted", counted)
            put("p_to_safe", toSafe)
            put("p_device", device.toJson())
            note?.trim()?.take(NOTE_MAX)?.takeIf { it.isNotEmpty() }?.let { put("p_note", it) }
        }

    /** The difference a count of [counted] would book. */
    fun countDifference(drawer: CashDrawer, counted: Double): Double = cents(counted - drawer.expected)

    /** What the drawer would hold after the entry. */
    fun drawerAfter(drawer: CashDrawer, kind: CashBookKind, amount: Double): Double =
        when (kind) {
            CashBookKind.COUNT -> amount
            CashBookKind.TRANSIT_OUT, CashBookKind.WITHDRAWAL -> cents(drawer.expected - amount)
            CashBookKind.OPENING, CashBookKind.TRANSIT_IN, CashBookKind.DEPOSIT -> cents(drawer.expected + amount)
        }

    fun body(
        id: String,
        kind: CashBookKind,
        amount: Double,
        note: String?,
        place: CashBookPlace?,
        device: CounterDevice,
    ): JsonObject =
        buildJsonObject {
            put("p_id", id)
            put("p_kind", kind.wire)
            put("p_amount", amount)
            val n = note?.trim()?.take(NOTE_MAX)?.takeIf { it.isNotEmpty() }
            if (n == null) put("p_note", JsonNull) else put("p_note", n)
            val p = place?.takeIf { kind.needsPlace }
            if (p == null) put("p_place", JsonNull) else put("p_place", p.wire)
            put("p_device", device.toJson())
        }

    /** The till's refusal as a [CashBookException]; null for anything else. */
    fun error(e: Exception): CashBookException? {
        if (e is NotAllowedException) return CashBookException(CashBookError.NOT_STAFF, e.message ?: "staff only")
        if (e !is BackendException) return null
        val reason = CashBookError.of(e.code) ?: return null
        return CashBookException(reason, e.message ?: reason.code)
    }

    private fun cents(amount: Double): Double = (amount * 100).roundToLong() / 100.0
}

/** The one tap's bookings (#112): [opening] as the Anfangsbestand, then [toSafe] of it as Geldtransit to the safe. */
data class MorningOpen(val opening: Double, val toSafe: Double) {
    /** What stays in the drawer. */
    val left: Double
        get() = Math.round((opening - toSafe) * 100) / 100.0
}

/** The Kassenbuch: [SupabaseKassenbuchBackend] over the database's functions. */
interface KassenbuchBackend {
    /** The drawer of [day] (today when null), from cash_up(); null on a database without it. */
    suspend fun drawer(day: LocalDate?): CashDrawer?

    /** Books an entry, today. The same [id] again is the same entry. */
    suspend fun add(id: String, kind: CashBookKind, amount: Double, note: String?, place: CashBookPlace?): CashBookEntry

    /**
     * Closes the till for the evening: the count, with [note] when there is
     * one, and [toSafe] to the safe. The same [id] again is the same close.
     */
    suspend fun close(id: String, counted: Double, toSafe: Double, note: String? = null): CashDrawer

    /** Reopens today's closed till. */
    suspend fun reopen(): CashDrawer

    /**
     * "Kasse öffnen" in one tap (cash_book_open): the database books the float
     * the last close left, or carries a day nobody closed over with all above
     * the usual float to the safe. Opened already: nothing more. The same [id]
     * again is the same open.
     */
    suspend fun open(id: String): CashDrawer
}

/**
 * [KassenbuchBackend] over PostgREST, as the signed-in account. Throws
 * [CashBookException] for the till's refusals and
 * [NeedsServerUpdateException] on a database without the Kassenbuch.
 */
class SupabaseKassenbuchBackend internal constructor(private val rest: SupabaseRest, private val device: () -> CounterDevice) :
    KassenbuchBackend {
    constructor(config: SupabaseConfig, http: OkHttpClient, sessions: SessionManager, device: () -> CounterDevice) :
        this(SupabaseRest(config, http, sessions), device)

    override suspend fun drawer(day: LocalDate?): CashDrawer? {
        val body =
            try {
                rest.rpc("cash_up", buildJsonObject {
                    if (day == null) put("p_day", JsonNull) else put("p_day", day.toString())
                })
            } catch (e: BackendException) {
                if (e.missingFunction) return null
                throw e
            }
        return json.decodeFromString(DrawerOnly.serializer(), body).drawer
            ?: throw NeedsServerUpdateException(Kassenbuch.MIGRATION)
    }

    override suspend fun add(
        id: String,
        kind: CashBookKind,
        amount: Double,
        note: String?,
        place: CashBookPlace?,
    ): CashBookEntry {
        val text =
            try {
                rest.rpc("cash_book_add", Kassenbuch.body(id, kind, amount, note, place, device()))
            } catch (e: Exception) {
                if (e is BackendException && e.missingFunction) throw NeedsServerUpdateException(Kassenbuch.MIGRATION)
                throw Kassenbuch.error(e) ?: e
            }
        return json.decodeFromString(CashBookEntry.serializer(), text)
    }

    override suspend fun close(id: String, counted: Double, toSafe: Double, note: String?): CashDrawer {
        val body = Kassenbuch.closeBody(id, counted, toSafe, device(), note)
        // With a note, a database without p_note is missing the newer update.
        val migration = if ("p_note" in body) Kassenbuch.CLOSE_NOTE_MIGRATION else Kassenbuch.OPEN_CLOSE_MIGRATION
        return drawerOf(migration) { rest.rpc("cash_book_close", body) }
    }

    override suspend fun reopen(): CashDrawer =
        drawerOf { rest.rpc("cash_book_reopen", buildJsonObject { put("p_device", device().toJson()) }) }

    override suspend fun open(id: String): CashDrawer =
        drawerOf(Kassenbuch.ONE_TAP_OPEN_MIGRATION) {
            rest.rpc("cash_book_open", buildJsonObject {
                put("p_id", id)
                put("p_device", device().toJson())
            })
        }

    private suspend fun drawerOf(migration: String = Kassenbuch.OPEN_CLOSE_MIGRATION, call: suspend () -> String): CashDrawer {
        val text =
            try {
                call()
            } catch (e: Exception) {
                if (e is BackendException && e.missingFunction) throw NeedsServerUpdateException(migration)
                throw Kassenbuch.error(e) ?: e
            }
        return json.decodeFromString(CashDrawer.serializer(), text)
    }

    @Serializable private class DrawerOnly(val drawer: CashDrawer? = null)
}
