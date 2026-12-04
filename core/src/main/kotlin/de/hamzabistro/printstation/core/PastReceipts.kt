package de.hamzabistro.printstation.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient

/**
 * A past sale's receipts, for "Beleg drucken" and "QR zeigen" in the
 * Verlauf (#110): what order_receipt() in hamza-bistro-web answers staff for
 * a delivered order, less the lines. The sale's own receipt, its Storno's,
 * and its Teilstornos'.
 */
@Serializable
data class PastReceipts(
    /** The sale's own receipt; null for an order nothing was signed for. */
    @SerialName("tse") val sale: CounterReceipt? = null,
    /** The order's Storno (order_storno_info()); null when it was not taken back. */
    val storno: StornoLink? = null,
    /** Its Teilstornos (order_part_storno_list()), oldest first; empty on a database without them. */
    @SerialName("part_stornos") val partStornos: List<PartStornoLink> = emptyList(),
    /** "Rechnung an …" (#113): the sale's invoice; null when it has none, or on a database without them. */
    val invoice: Invoice? = null,
) {
    /** The Storno's receipt; null when its till did not sign it. */
    val stornoReceipt: CounterReceipt?
        get() = storno?.token?.let { CounterReceipt(it) }

    /** The receipt of the Teilstorno with this id, or null. */
    fun partStornoReceipt(id: String): CounterReceipt? = partStornos.firstOrNull { it.id == id }?.token?.let { CounterReceipt(it) }
}

/** What a receipt says about its order's Storno. */
@Serializable
data class StornoLink(val number: Long = 0, val token: String? = null)

/** What a receipt says about one of its order's Teilstornos. */
@Serializable
data class PartStornoLink(val id: String, val number: Long = 0, val token: String? = null)

/** Which receipt of a past sale. */
sealed interface PastReceipt {
    /** The sale's own. */
    data object Sale : PastReceipt

    /** Its Storno's. */
    data object Storno : PastReceipt

    /** One of its Teilstornos', by id. */
    data class PartStorno(val id: String) : PastReceipt

    /** Its link in [receipts], or null when it has none (not signed, or not there). */
    fun of(receipts: PastReceipts): CounterReceipt? =
        when (this) {
            Sale -> receipts.sale
            Storno -> receipts.stornoReceipt
            is PartStorno -> receipts.partStornoReceipt(id)
        }
}

/** Reprints from the Verlauf. */
object Reprints {
    /**
     * Whether the Verlauf offers a past order's receipts: delivered (only
     * then does order_receipt() answer, HB483), and with a TSE transaction of
     * its own — a counter sale, or a pickup the till signed. [signed] is the
     * orders that have one, as [ReceiptBackend.signed] read it.
     */
    fun can(order: StaffOrder, signed: Set<String>): Boolean = order.status == OrderStatus.DELIVERED && order.id in signed

    /**
     * A reprint's bytes: "KOPIE", big and centred, above the receipt
     * print-ticket built, so a second paper is never taken for the first.
     * The line ends before the receipt's own ESC @, which would otherwise
     * throw it away unprinted.
     */
    fun markCopy(receipt: ByteArray): ByteArray = COPY_HEADER + receipt

    /** ESC @, centred, double width and height, bold, "KOPIE", back to normal, and a blank line. */
    internal val COPY_HEADER: ByteArray =
        byteArrayOf(0x1B, 0x40, 0x1B, 0x61, 0x01, 0x1D, 0x21, 0x11, 0x1B, 0x45, 0x01) +
            "*** KOPIE ***\n".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(0x1B, 0x45, 0x00, 0x1D, 0x21, 0x00, 0x1B, 0x61, 0x00, 0x0A)
}

/** Where a past sale's receipts are read. */
interface ReceiptBackend {
    /** Of [orderIds], the ones with a TSE transaction of their own; empty when none or not known. */
    suspend fun signed(orderIds: Collection<String>): Set<String>

    /** The receipts of the delivered order with this number, or null when it is not (or no longer) delivered. */
    suspend fun past(orderNumber: Long): PastReceipts?
}

/**
 * [ReceiptBackend] over PostgREST, as the signed-in account: staff read
 * tse_transactions (20261012070000_tse_signing.sql) and may call
 * order_receipt() for any delivered order.
 */
class SupabaseReceiptBackend internal constructor(private val rest: SupabaseRest) : ReceiptBackend {
    constructor(config: SupabaseConfig, http: OkHttpClient, sessions: SessionManager) : this(SupabaseRest(config, http, sessions))

    override suspend fun signed(orderIds: Collection<String>): Set<String> {
        if (orderIds.isEmpty()) return emptySet()
        val url =
            rest.endpoint("rest/v1/tse_transactions")
                .addQueryParameter("select", "order_id")
                .addQueryParameter("order_id", orderIds.joinToString(",", "in.(", ")"))
                .build()
        return rest.call({ it.url(url).get() }) { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                val e = rest.rejected(response.code, body, "tse_transactions")
                // A database without the TSE has no receipts to offer.
                if (e is BackendException && e.missingTable) return@call emptySet()
                throw e
            }
            json.decodeFromString(ListSerializer(SignedRow.serializer()), body).mapNotNull { it.orderId }.toSet()
        }
    }

    override suspend fun past(orderNumber: Long): PastReceipts? {
        val text =
            try {
                rest.rpc("order_receipt", buildJsonObject { put("p_order_number", orderNumber) })
            } catch (e: BackendException) {
                if (e.code == NOT_DELIVERED) return null
                throw e
            }
        return json.decodeFromString(PastReceipts.serializer(), text)
    }

    @Serializable
    private data class SignedRow(@SerialName("order_id") val orderId: String? = null)

    private companion object {
        /** order_receipt(): no delivered order of that number for this account. */
        const val NOT_DELIVERED = "HB483"
    }
}
