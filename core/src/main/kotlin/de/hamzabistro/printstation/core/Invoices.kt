package de.hamzabistro.printstation.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

// "Rechnung an …" and the Bewirtungsbeleg (#113): the customer's name and
// address on a paid sale's receipt, with a running invoice number, and the
// receipt printed with the form a host fills in for a business meal.
// hamza-bistro-web 20261205120000_receipt_invoice.sql keeps the rules; they
// are mirrored here so the app offers only what it will take.

/** A sale's invoice, as receipt_invoice_info() answers it. */
@Serializable
data class Invoice(
    /** "2026-0007"; see [InvoiceNumber]. */
    val number: String,
    /** When it was written: the Rechnungsdatum. */
    @SerialName("issued_at") val issuedAt: String = "",
    val name: String = "",
    /** Lines split by "\n"; empty up to 250 €, where it is not needed. */
    val address: String = "",
) {
    /** The name, then each line of the address: whom it is to, as printed. */
    val recipient: List<String>
        get() = (listOf(name) + address.split('\n')).map { it.trim() }.filter { it.isNotEmpty() }
}

/**
 * An invoice's number: one series a year, given once (§ 14 Abs. 4 Nr. 4
 * UStG), "2026-0001", "2026-0002", …; a test order's in a series of its own,
 * "TEST-2026-0001", so deleting test orders leaves no gap in the real one.
 */
data class InvoiceNumber(val year: Int, val seq: Int, val test: Boolean = false) : Comparable<InvoiceNumber> {
    init {
        require(seq > 0) { "an invoice number counts from 1" }
    }

    override fun toString(): String = (if (test) "TEST-" else "") + "$year-" + seq.toString().padStart(4, '0')

    override fun compareTo(other: InvoiceNumber): Int = compareValuesBy(this, other, { it.test }, { it.year }, { it.seq })

    companion object {
        private val FORMAT = Regex("""(TEST-)?(\d{4})-(\d{4,})""")

        /** The number in [text], or null when it is none. */
        fun parse(text: String): InvoiceNumber? {
            val match = FORMAT.matchEntire(text.trim()) ?: return null
            val (test, year, seq) = match.destructured
            val n = seq.toIntOrNull()?.takeIf { it > 0 } ?: return null
            return InvoiceNumber(year.toInt(), n, test.isNotEmpty())
        }

        /**
         * The number order_invoice() gives next in [year], after the [written]
         * ones: the last of the year's series plus one, 1 in a new year.
         */
        fun next(written: Collection<InvoiceNumber>, year: Int, test: Boolean = false): InvoiceNumber =
            InvoiceNumber(year, (written.filter { it.year == year && it.test == test }.maxOfOrNull { it.seq } ?: 0) + 1, test)
    }
}

/** Why order_invoice() refused. */
enum class InvoiceError(val code: String) {
    /** 42501: staff only. */
    NOT_STAFF("42501"),

    /** HB556: no name, a name over 80 characters, an address over 200 or 4 lines, control characters. */
    TEXT("HB556"),

    /** HB557: above 250 € the address is needed. */
    ADDRESS("HB557"),

    /** HB558: the order is not handed over, or was taken back. */
    NOT_DELIVERED("HB558"),

    /** HB559: the order has an invoice already, to someone else. */
    ALREADY("HB559");

    companion object {
        fun of(code: String?): InvoiceError? = entries.firstOrNull { it.code == code }
    }
}

/** order_invoice() refused, for [reason]. */
class InvoiceException(val reason: InvoiceError, message: String) : Exception(message)

/** The rules order_invoice() keeps, mirrored. */
object Invoices {
    const val MIGRATION = "20261205120000_receipt_invoice"

    /** Up to this, gross, a receipt is a Kleinbetragsrechnung (§ 33 UStDV): no address needed. */
    const val SMALL_INVOICE_CENTS = 25_000L

    const val NAME_MAX = 80
    const val ADDRESS_MAX = 200
    const val ADDRESS_LINES = 4

    /** Whether a sale of [total] euros needs the customer's address on its invoice (§ 14 Abs. 4 Nr. 1 UStG). */
    fun needsAddress(total: Double): Boolean = Math.round(total * 100) > SMALL_INVOICE_CENTS

    /** The name as it is kept: trimmed. */
    fun cleanName(name: String): String = name.trim()

    /** The address as it is kept: each line trimmed, empty lines dropped. */
    fun cleanAddress(address: String): String =
        address.replace("\r", "").split('\n').map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    /** Why order_invoice() would refuse this for a sale of [total] euros, or null when it would not. */
    fun check(name: String, address: String, total: Double): InvoiceError? {
        val n = cleanName(name)
        val a = cleanAddress(address)
        return when {
            n.isEmpty() || n.length > NAME_MAX || n.any { it.isISOControl() } -> InvoiceError.TEXT
            a.length > ADDRESS_MAX || a.any { it.isISOControl() && it != '\n' } -> InvoiceError.TEXT
            a.isNotEmpty() && a.split('\n').size > ADDRESS_LINES -> InvoiceError.TEXT
            a.isEmpty() && needsAddress(total) -> InvoiceError.ADDRESS
            else -> null
        }
    }

    fun body(orderId: String, name: String, address: String): JsonObject =
        buildJsonObject {
            put("p_order_id", orderId)
            put("p_name", cleanName(name))
            put("p_address", cleanAddress(address))
        }

    /** The till's refusal as an [InvoiceException]; null for anything else. */
    fun error(e: Exception): InvoiceException? {
        if (e is NotAllowedException) return InvoiceException(InvoiceError.NOT_STAFF, e.message ?: "staff only")
        if (e !is BackendException) return null
        val reason = InvoiceError.of(e.code) ?: return null
        return InvoiceException(reason, e.message ?: reason.code)
    }
}

/** Writing invoices: [SupabaseInvoiceBackend] over order_invoice(). */
interface InvoiceBackend {
    /**
     * "Rechnung erstellen": the invoice of the delivered order [orderId], to
     * [name] at [address]. The same again (a retry) answers the same invoice.
     */
    suspend fun issue(orderId: String, name: String, address: String): Invoice
}

/**
 * [InvoiceBackend] over PostgREST, as the signed-in account. Throws
 * [InvoiceException] for the till's refusals and [NeedsServerUpdateException]
 * on a database without it.
 */
class SupabaseInvoiceBackend internal constructor(private val rest: SupabaseRest) : InvoiceBackend {
    constructor(config: SupabaseConfig, http: OkHttpClient, sessions: SessionManager) : this(SupabaseRest(config, http, sessions))

    override suspend fun issue(orderId: String, name: String, address: String): Invoice {
        val text =
            try {
                rest.rpc("order_invoice", Invoices.body(orderId, name, address))
            } catch (e: Exception) {
                if (e is BackendException && e.missingFunction) throw NeedsServerUpdateException(Invoices.MIGRATION)
                throw Invoices.error(e) ?: e
            }
        return json.decodeFromString(Invoice.serializer(), text)
    }
}
