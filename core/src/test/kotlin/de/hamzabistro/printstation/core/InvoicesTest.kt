package de.hamzabistro.printstation.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import mockwebserver3.MockResponse

class InvoicesTest {
    private val test = TestServer()
    private val store = MemorySessionStore(StoredSession("refresh-0", Account("user-1", null)))
    private val sessions = SessionManager(SupabaseAuth(test.config, test.client) { 0L }, store) { 0L }
    private val backend = SupabaseInvoiceBackend(test.config, test.client, sessions)
    private val receipts = SupabaseReceiptBackend(test.config, test.client, sessions)
    private val printer = SupabasePrintBackend(test.config, test.client, sessions)

    @AfterTest fun close() = test.close()

    private fun sentBody(): JsonObject {
        test.server.takeRequest()
        return json.parseToJsonElement(test.server.takeRequest().body!!.utf8()).jsonObject
    }

    // ---------------------------------------------------------------------
    // The numbers
    // ---------------------------------------------------------------------

    @Test
    fun `a number is the year and four digits at least, a test order's marked`() {
        assertEquals("2026-0001", InvoiceNumber(2026, 1).toString())
        assertEquals("2026-0042", InvoiceNumber(2026, 42).toString())
        assertEquals("2026-12345", InvoiceNumber(2026, 12345).toString())
        assertEquals("TEST-2026-0001", InvoiceNumber(2026, 1, test = true).toString())
        assertFailsWith<IllegalArgumentException> { InvoiceNumber(2026, 0) }
    }

    @Test
    fun `reads back what it writes, and nothing else`() {
        for (number in listOf(InvoiceNumber(2026, 7), InvoiceNumber(2027, 10_000), InvoiceNumber(2026, 3, test = true))) {
            assertEquals(number, InvoiceNumber.parse(number.toString()))
        }
        for (text in listOf("", "2026", "2026-1", "2026-0000", "26-0001", "R2026-0001", "test-2026-0001", "2026-00a1")) {
            assertNull(InvoiceNumber.parse(text), text)
        }
    }

    @Test
    fun `the next number follows the year's last, and a new year starts at one`() {
        val written = listOf(InvoiceNumber(2026, 1), InvoiceNumber(2026, 2), InvoiceNumber(2025, 90))
        assertEquals(InvoiceNumber(2026, 3), InvoiceNumber.next(written, 2026))
        assertEquals(InvoiceNumber(2027, 1), InvoiceNumber.next(written, 2027))
        assertEquals(InvoiceNumber(2026, 1), InvoiceNumber.next(emptyList(), 2026))
        // A gap is not filled: a number given is never given again.
        assertEquals(InvoiceNumber(2026, 6), InvoiceNumber.next(listOf(InvoiceNumber(2026, 5), InvoiceNumber(2026, 2)), 2026))
    }

    @Test
    fun `test orders count apart, and never move the real series`() {
        val written = listOf(InvoiceNumber(2026, 4), InvoiceNumber(2026, 9, test = true))
        assertEquals(InvoiceNumber(2026, 5), InvoiceNumber.next(written, 2026))
        assertEquals(InvoiceNumber(2026, 10, test = true), InvoiceNumber.next(written, 2026, test = true))
        assertEquals(InvoiceNumber(2026, 1, test = true), InvoiceNumber.next(listOf(InvoiceNumber(2026, 4)), 2026, test = true))
    }

    @Test
    fun `numbers sort by series, year and count`() {
        val sorted = listOf(InvoiceNumber(2026, 10), InvoiceNumber(2025, 99), InvoiceNumber(2026, 9)).sorted()
        assertEquals(listOf("2025-0099", "2026-0009", "2026-0010"), sorted.map { it.toString() })
    }

    // ---------------------------------------------------------------------
    // What may be on it
    // ---------------------------------------------------------------------

    @Test
    fun `up to 250 euros a name is enough, above it the address is needed`() {
        assertFalse(Invoices.needsAddress(250.00))
        assertTrue(Invoices.needsAddress(250.01))
        assertNull(Invoices.check("Muster GmbH", "", 250.00))
        assertEquals(InvoiceError.ADDRESS, Invoices.check("Muster GmbH", "", 312.50))
        assertEquals(InvoiceError.ADDRESS, Invoices.check("Muster GmbH", " \n \n", 312.50))
        assertNull(Invoices.check("Muster GmbH", "Musterweg 1\n04109 Leipzig", 312.50))
    }

    @Test
    fun `a name up to 80 characters, an address up to 200 in 4 lines, no control characters`() {
        for ((name, address) in listOf(
            "" to "",
            "   " to "",
            "x".repeat(81) to "",
            "Fir\tma" to "",
            "Firma" to "x".repeat(201),
            "Firma" to "a\nb\nc\nd\ne",
            "Firma" to "Weg\u00071",
        )) {
            assertEquals(InvoiceError.TEXT, Invoices.check(name, address, 10.0), "$name / $address")
        }
        assertNull(Invoices.check("x".repeat(80), "a\nb\nc\nd", 10.0))
        // Blank lines do not count: they are dropped.
        assertNull(Invoices.check("Firma", "a\n\n\nb\n\nc\nd", 10.0))
    }

    @Test
    fun `name and address go as they are kept, trimmed line by line`() {
        assertEquals("Muster GmbH", Invoices.cleanName("  Muster GmbH "))
        assertEquals("Musterweg 1\n04109 Leipzig", Invoices.cleanAddress(" Musterweg 1 \r\n\r\n 04109 Leipzig \n"))
        assertEquals("", Invoices.cleanAddress(" \n "))
        val body = Invoices.body("o-1", " Firma ", "Weg 1\r\n")
        assertEquals(JsonPrimitive("o-1"), body["p_order_id"])
        assertEquals(JsonPrimitive("Firma"), body["p_name"])
        assertEquals(JsonPrimitive("Weg 1"), body["p_address"])
    }

    @Test
    fun `whom it is to, as printed`() {
        assertEquals(listOf("Muster GmbH", "Musterweg 1", "04109 Leipzig"), Invoice("2026-0001", name = "Muster GmbH", address = "Musterweg 1\n04109 Leipzig").recipient)
        assertEquals(listOf("Muster GmbH"), Invoice("2026-0001", name = "Muster GmbH").recipient)
    }

    // ---------------------------------------------------------------------
    // Writing one
    // ---------------------------------------------------------------------

    @Test
    fun `writes the invoice and answers it`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(200, """{"number":"2026-0007","issued_at":"2026-12-04T12:00:00+00:00","name":"Muster GmbH","address":"Musterweg 1\n04109 Leipzig"}""")
        val invoice = backend.issue("o-1", " Muster GmbH ", "Musterweg 1\r\n04109 Leipzig")
        assertEquals("2026-0007", invoice.number)
        assertEquals(InvoiceNumber(2026, 7), InvoiceNumber.parse(invoice.number))
        assertEquals("Musterweg 1\n04109 Leipzig", invoice.address)
        test.server.takeRequest()
        val sent = test.server.takeRequest()
        assertEquals("/rest/v1/rpc/order_invoice", sent.url.encodedPath)
        val body = json.parseToJsonElement(sent.body!!.utf8()).jsonObject
        assertEquals(JsonPrimitive("Muster GmbH"), body["p_name"])
        assertEquals(JsonPrimitive("Musterweg 1\n04109 Leipzig"), body["p_address"])
    }

    @Test
    fun `the till's refusals come back as reasons`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        for ((code, reason) in listOf(
            "HB556" to InvoiceError.TEXT,
            "HB557" to InvoiceError.ADDRESS,
            "HB558" to InvoiceError.NOT_DELIVERED,
            "HB559" to InvoiceError.ALREADY,
        )) {
            test.reply(400, """{"code":"$code","message":"refused"}""")
            assertEquals(reason, assertFailsWith<InvoiceException> { backend.issue("o-1", "Firma", "") }.reason)
        }
    }

    @Test
    fun `a database without invoices asks for the server update`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(404, """{"code":"PGRST202","message":"Could not find the function public.order_invoice"}""")
        assertEquals(Invoices.MIGRATION, assertFailsWith<NeedsServerUpdateException> { backend.issue("o-1", "Firma", "") }.migration)
    }

    // ---------------------------------------------------------------------
    // On the receipt
    // ---------------------------------------------------------------------

    @Test
    fun `a past sale's receipt says its invoice, or none`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(
            200,
            """{"order_number":42,"tse":{"token":"${"a".repeat(32)}","state":"signed"},"storno":null,"part_stornos":[],""" +
                """"invoice":{"number":"2026-0003","issued_at":"2026-12-04T12:00:00+00:00","name":"Erika Muster","address":""}}""",
        )
        val past = receipts.past(42)!!
        assertEquals(Invoice("2026-0003", "2026-12-04T12:00:00+00:00", "Erika Muster", ""), past.invoice)

        test.reply(200, """{"order_number":43,"tse":null,"invoice":null}""")
        assertNull(receipts.past(43)!!.invoice)
        // A database from before the invoice says nothing of it.
        test.reply(200, """{"order_number":44,"tse":null}""")
        assertNull(receipts.past(44)!!.invoice)
    }

    @Test
    fun `prints the Bewirtungsbeleg, and never the plain receipt in its place`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.server.enqueue(
            MockResponse.Builder().code(200).setHeader("Content-Type", "application/octet-stream").setHeader("X-Ticket", "bewirtung-receipt").body("bewirtung").build()
        )
        assertContentEquals("bewirtung".toByteArray(), printer.bewirtungReceipt("o-1", "de"))
        val body = sentBody()
        assertEquals(JsonPrimitive("o-1"), body["order"])
        assertEquals(JsonPrimitive(true), body["receipt"])
        assertEquals(JsonPrimitive(true), body["bewirtung"])

        // A print-ticket from before it sends the receipt without the form.
        test.server.enqueue(
            MockResponse.Builder().code(200).setHeader("Content-Type", "application/octet-stream").setHeader("X-Ticket", "receipt").body("beleg").build()
        )
        assertFailsWith<NeedsServerUpdateException> { printer.bewirtungReceipt("o-1", "de") }
        test.reply(404, """{"error":"this order has no signed receipt"}""")
        assertNull(printer.bewirtungReceipt("o-1", "de"))
    }
}
