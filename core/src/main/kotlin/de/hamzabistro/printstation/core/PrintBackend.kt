package de.hamzabistro.printstation.core

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * An order no station has printed: one just in, or one accepted that was not
 * printed then. The ticket itself comes from [PrintBackend.ticket].
 */
data class QueuedOrder(
    val id: String,
    val number: Long,
    /** Not accepted yet: it prints as it comes in (20261013150000_print_on_arrival.sql in hamza-bistro-web). */
    val isNew: Boolean = false,
)

/**
 * What claim_print() answers — 20260930150000_order_printing.sql in
 * hamza-bistro-web.
 */
enum class Claim {
    /** This station prints it, then says how it went. */
    CLAIMED,

    /** A ticket came out already, here or elsewhere. */
    PRINTED,

    /** Another station took it less than a minute ago. */
    BUSY,

    /** No longer accepted, or gone: nothing to print. */
    MOVED,
}

/** The print protocol shared by every printing device, and the ticket to print. */
interface PrintBackend {
    /** Whether the signed-in account is staff or a print account. */
    suspend fun canPrint(): Boolean

    /** New and accepted orders not printed yet, in the order the kitchen cooks them. */
    suspend fun openOrders(): List<QueuedOrder>

    suspend fun claim(order: String): Claim

    /** Printed: the ticket came out. Not printed: the claim is given back. */
    suspend fun finish(order: String, printed: Boolean)

    /** Registers this station, or says it is still there. */
    suspend fun seen(station: String, label: String)

    /** Takes this station off the list: printing was switched off here. */
    suspend fun off(station: String)

    /**
     * The order's ticket as ESC/POS bytes, or null when it is no longer there
     * to print. With [bagSlip], the "Tütenzettel" follows the ticket in the
     * same bytes: one job, so still one claim and one finish per order.
     */
    suspend fun ticket(order: String, lang: String, bagSlip: Boolean = false): ByteArray?

    /** The test ticket, for choosing a printer. */
    suspend fun testTicket(lang: String): ByteArray

    /**
     * The customer's receipt of a delivered order, with its TSE part, or null
     * when there is none to print. Throws [NeedsServerUpdateException] when
     * print-ticket only knows kitchen tickets.
     */
    suspend fun receipt(order: String, lang: String): ByteArray?

    /**
     * The receipt of the order's Storno (hamza-bistro-web
     * 20261127100000_storno), or null when there is no signed one. Throws
     * [NeedsServerUpdateException] when print-ticket does not know it.
     */
    suspend fun stornoReceipt(order: String, lang: String): ByteArray?

    /**
     * The receipt of one of the order's Teilstornos (hamza-bistro-web
     * 20261128200000_teilstorno), by its id, or null when it is not signed.
     * Throws [NeedsServerUpdateException] when print-ticket does not know it.
     */
    suspend fun partStornoReceipt(order: String, partStorno: String, lang: String): ByteArray? =
        throw NeedsServerUpdateException(PartStornos.MIGRATION)

    /**
     * The sale's receipt as a Bewirtungsbeleg (#113): marked as one, with the
     * form for the host under it; null when there is none to print. Throws
     * [NeedsServerUpdateException] when print-ticket does not know it.
     */
    suspend fun bewirtungReceipt(order: String, lang: String): ByteArray? = throw NeedsServerUpdateException(Invoices.MIGRATION)
}

/**
 * [PrintBackend] over Supabase: PostgREST for the queue and the protocol,
 * the print-ticket edge function for the bytes. Every call carries the
 * signed-in account's own token, so the database's policies decide.
 */
class SupabasePrintBackend internal constructor(
    private val rest: SupabaseRest,
    private val logger: Logger = Logger.NONE,
) : PrintBackend {
    constructor(config: SupabaseConfig, http: OkHttpClient, sessions: SessionManager, logger: Logger = Logger.NONE) :
        this(SupabaseRest(config, http, sessions), logger)

    override suspend fun canPrint(): Boolean = rpc("can_print", buildJsonObject {}) == "true"

    override suspend fun openOrders(): List<QueuedOrder> {
        val url =
            rest.endpoint("rest/v1/orders")
                .addQueryParameter("select", "id,order_number,status")
                // As it comes in; accepted, for one that did not print then.
                .addQueryParameter("status", "in.(new,confirmed)")
                .addQueryParameter("printed_at", "is.null")
                // As /orders lists them: right away first, then by when they came in.
                .addQueryParameter("order", "scheduled_for.asc.nullsfirst,created_at.asc")
                .addQueryParameter("limit", QUEUE_LIMIT.toString())
                .build()
        return rest.call({ it.url(url).get() }) { response ->
            val body = response.body.string()
            if (!response.isSuccessful) throw rest.rejected(response.code, body, "orders")
            json.decodeFromString(ListSerializer(OrderRow.serializer()), body).map {
                QueuedOrder(it.id, it.orderNumber, isNew = it.status == "new")
            }
        }
    }

    override suspend fun claim(order: String): Claim {
        val answer = rpc("claim_print", buildJsonObject { put("p_order_id", order) })
        return when (answer.trim('"')) {
            "claimed" -> Claim.CLAIMED
            "printed" -> Claim.PRINTED
            "busy" -> Claim.BUSY
            "moved" -> Claim.MOVED
            else -> throw BackendException(200, "claim_print answered something unknown")
        }
    }

    override suspend fun finish(order: String, printed: Boolean) {
        rpc("finish_print", buildJsonObject {
            put("p_order_id", order)
            put("p_printed", printed)
        })
    }

    override suspend fun seen(station: String, label: String) {
        rpc("print_station_seen", buildJsonObject {
            put("p_station", station)
            put("p_label", label)
        })
    }

    override suspend fun off(station: String) {
        rpc("print_station_off", buildJsonObject { put("p_station", station) })
    }

    /**
     * A print-ticket from before the bag slip (hamza-bistro-web#91) ignores
     * the flag and sends the ticket alone. One that refuses the request (a
     * 400) has printed nothing yet, so the plain ticket is asked for instead:
     * the switch never costs a ticket.
     */
    override suspend fun ticket(order: String, lang: String, bagSlip: Boolean): ByteArray? {
        val plain = buildJsonObject {
            put("order", order)
            put("lang", lang)
        }
        if (!bagSlip) return printTicket(plain)
        return try {
            printTicket(JsonObject(plain + ("bagSlip" to JsonPrimitive(true))))
        } catch (e: BackendException) {
            if (e.status != 400) throw e
            logger.warn("print-ticket refused the bag slip; printing the ticket without it", e)
            printTicket(plain)
        }
    }

    override suspend fun testTicket(lang: String): ByteArray =
        printTicket(buildJsonObject {
            put("test", true)
            put("lang", lang)
        }) ?: throw BackendException(404, "print-ticket has no test ticket")

    /**
     * A print-ticket from before the receipt ignores the flag and sends the
     * kitchen's ticket, so the answer has to say what it is.
     */
    override suspend fun receipt(order: String, lang: String): ByteArray? =
        printTicket(
            buildJsonObject {
                put("order", order)
                put("lang", lang)
                put("receipt", true)
            }
        ) { response ->
            if (response.header("X-Ticket") != "receipt") throw NeedsServerUpdateException(CounterSales.MIGRATION)
        }

    /** As [receipt]: a print-ticket from before the Storno would send the order's own receipt. */
    override suspend fun stornoReceipt(order: String, lang: String): ByteArray? =
        printTicket(
            buildJsonObject {
                put("order", order)
                put("lang", lang)
                put("receipt", true)
                put("storno", true)
            }
        ) { response ->
            if (response.header("X-Ticket") != "storno-receipt") throw NeedsServerUpdateException(Stornos.MIGRATION)
        }

    /** As [stornoReceipt], for one Teilstorno of the order. */
    override suspend fun partStornoReceipt(order: String, partStorno: String, lang: String): ByteArray? =
        printTicket(
            buildJsonObject {
                put("order", order)
                put("lang", lang)
                put("receipt", true)
                put("part_storno", partStorno)
            }
        ) { response ->
            if (response.header("X-Ticket") != "part-storno-receipt") throw NeedsServerUpdateException(PartStornos.MIGRATION)
        }

    /** As [receipt]: a print-ticket from before it would send the plain receipt. */
    override suspend fun bewirtungReceipt(order: String, lang: String): ByteArray? =
        printTicket(
            buildJsonObject {
                put("order", order)
                put("lang", lang)
                put("receipt", true)
                put("bewirtung", true)
            }
        ) { response ->
            if (response.header("X-Ticket") != "bewirtung-receipt") throw NeedsServerUpdateException(Invoices.MIGRATION)
        }

    private suspend fun printTicket(body: JsonObject, check: (Response) -> Unit = {}): ByteArray? {
        val url = rest.endpoint("functions/v1/print-ticket").build()
        return rest.call({ it.url(url).post(body.toRequestBody()) }) { response ->
            when {
                response.code == 404 -> null
                response.code == 403 -> throw NotAllowedException()
                !response.isSuccessful ->
                    throw rest.rejected(response.code, response.body.string(), "print-ticket")
                response.header("Content-Type")?.startsWith("application/octet-stream") != true ->
                    throw BackendException(response.code, "print-ticket did not answer with a ticket")
                else -> {
                    check(response)
                    readTicket(response)
                }
            }
        }
    }

    /**
     * A ticket is a kilobyte or two. Anything much larger is not a ticket,
     * and is not sent to the printer to find out.
     */
    private fun readTicket(response: Response): ByteArray {
        val length = response.body.contentLength()
        if (length > MAX_TICKET_BYTES) throw BackendException(response.code, "ticket too large")
        val bytes = response.body.source().use { source ->
            source.request(MAX_TICKET_BYTES + 1L)
            source.buffer.readByteArray(minOf(source.buffer.size, MAX_TICKET_BYTES + 1L))
        }
        if (bytes.size > MAX_TICKET_BYTES) throw BackendException(response.code, "ticket too large")
        if (bytes.isEmpty()) throw BackendException(response.code, "empty ticket")
        return bytes
    }

    private suspend fun rpc(name: String, args: JsonObject): String = rest.rpc(name, args)

    @Serializable
    private class OrderRow(
        val id: String,
        @SerialName("order_number") val orderNumber: Long,
        val status: String = "confirmed",
    )

    private companion object {
        /** More accepted and unprinted than this at once is not an evening that exists. */
        const val QUEUE_LIMIT = 50
        const val MAX_TICKET_BYTES = 64 * 1024
    }
}
