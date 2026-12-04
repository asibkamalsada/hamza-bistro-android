package de.hamzabistro.printstation.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class PastReceiptsTest {
    private val test = TestServer()
    private val store = MemorySessionStore(StoredSession("refresh-0", Account("user-1", null)))
    private val sessions = SessionManager(SupabaseAuth(test.config, test.client) { 0L }, store) { 0L }
    private val backend = SupabaseReceiptBackend(test.config, test.client, sessions)

    @AfterTest fun close() = test.close()

    private val token = "0123456789abcdef0123456789abcdef"
    private val stornoToken = "fedcba9876543210fedcba9876543210"
    private val partToken = "00112233445566778899aabbccddeeff"

    // ---------------------------------------------------------------------
    // Which orders offer their receipts
    // ---------------------------------------------------------------------

    @Test
    fun `a delivered order with a TSE transaction offers its receipts`() {
        val signed = setOf("o-1")
        assertTrue(Reprints.can(order("o-1", OrderStatus.DELIVERED), signed))
    }

    @Test
    fun `an order nothing was signed for offers none`() {
        assertFalse(Reprints.can(order("o-2", OrderStatus.DELIVERED), setOf("o-1")))
        assertFalse(Reprints.can(order("o-2", OrderStatus.DELIVERED), emptySet()))
    }

    @Test
    fun `an order not delivered offers none, signed or not`() {
        val signed = setOf("o-1")
        for (status in OrderStatus.entries.filter { it != OrderStatus.DELIVERED }) {
            assertFalse(Reprints.can(order("o-1", status), signed), "$status")
        }
    }

    // ---------------------------------------------------------------------
    // Kopie on paper
    // ---------------------------------------------------------------------

    @Test
    fun `a reprint says KOPIE above the receipt, which follows unchanged`() {
        val receipt = byteArrayOf(0x1B, 0x40, 'B'.code.toByte(), 0x0A)
        val marked = Reprints.markCopy(receipt)
        assertContentEquals(receipt, marked.copyOfRange(marked.size - receipt.size, marked.size))
        val header = marked.copyOfRange(0, marked.size - receipt.size)
        assertTrue(String(header, Charsets.US_ASCII).contains("KOPIE"))
        // Printed before the receipt's own ESC @ can drop it: the header ends on a line feed, back in normal size.
        assertEquals(0x0A, header.last().toInt())
        assertContentEquals(byteArrayOf(0x1D, 0x21, 0x00), header.copyOfRange(header.size - 7, header.size - 4))
    }

    // ---------------------------------------------------------------------
    // Reading them
    // ---------------------------------------------------------------------

    @Test
    fun `reads which orders have a TSE transaction, once for all of them`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(200, """[{"order_id":"o-1"},{"order_id":null}]""")
        assertEquals(setOf("o-1"), backend.signed(listOf("o-1", "o-2")))
        test.server.takeRequest()
        val url = test.server.takeRequest().url
        assertEquals("/rest/v1/tse_transactions", url.encodedPath)
        assertEquals("order_id", url.queryParameter("select"))
        assertEquals("in.(o-1,o-2)", url.queryParameter("order_id"))
    }

    @Test
    fun `no orders, no request`() = runBlocking<Unit> {
        assertEquals(emptySet(), backend.signed(emptyList()))
        assertEquals(0, test.server.requestCount)
    }

    @Test
    fun `a database without the TSE has no receipts to offer`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(404, """{"code":"42P01","message":"relation \"public.tse_transactions\" does not exist"}""")
        assertEquals(emptySet(), backend.signed(listOf("o-1")))
    }

    @Test
    fun `reads a past sale's receipt, its Storno's and its Teilstornos'`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(
            200,
            """{"order_number":42,"total":14.49,"lines":[],"customer_name":"x","address":"",""" +
                """"tse":{"token":"$token","state":"signed","outage":false,"training":false,"env":"PROD"},""" +
                """"storno":{"number":7,"at":"2026-12-01T12:00:00Z","refund_method":"cash","token":"$stornoToken"},""" +
                """"part_stornos":[{"id":"p-1","number":6,"amount":2.5,"refund_method":"cash","token":"$partToken"},""" +
                """{"id":"p-2","number":8,"amount":1.0,"refund_method":"cash","token":null}]}""",
        )
        val past = backend.past(42)!!
        test.server.takeRequest()
        val sent = test.server.takeRequest()
        assertEquals("/rest/v1/rpc/order_receipt", sent.url.encodedPath)
        assertEquals(JsonPrimitive(42), json.parseToJsonElement(sent.body!!.utf8()).jsonObject["p_order_number"])

        assertEquals("https://www.hamzabistro.de/beleg/$token", PastReceipt.Sale.of(past)!!.link)
        assertTrue(PastReceipt.Sale.of(past)!!.signed)
        assertEquals("https://www.hamzabistro.de/beleg/$stornoToken", PastReceipt.Storno.of(past)!!.link)
        assertEquals("https://www.hamzabistro.de/beleg/$partToken", PastReceipt.PartStorno("p-1").of(past)!!.link)
        // Not signed by its till, or not there: no receipt.
        assertNull(PastReceipt.PartStorno("p-2").of(past))
        assertNull(PastReceipt.PartStorno("p-3").of(past))
    }

    @Test
    fun `an order nothing was signed for, or never taken back, has only what it has`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(200, """{"order_number":42,"tse":null,"storno":null}""")
        val past = backend.past(42)!!
        assertNull(PastReceipt.Sale.of(past))
        assertNull(PastReceipt.Storno.of(past))
        assertEquals(emptyList(), past.partStornos)
    }

    @Test
    fun `an order no longer delivered has no receipts`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(400, """{"code":"HB483","message":"no delivered order 42 for this account"}""")
        assertNull(backend.past(42))
    }
}
