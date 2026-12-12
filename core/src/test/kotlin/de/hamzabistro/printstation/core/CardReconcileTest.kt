package de.hamzabistro.printstation.core

import java.time.Instant
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** The S-POS check at "Karte bezahlt" and the S-POS-Abgleich at Kasse schließen (#111). */
class CardReconcileTest {
    // ---------------------------------------------------------------------
    // F1, F2, F12: "Was hat S-POS abgebucht?"
    // ---------------------------------------------------------------------

    @Test
    fun `the bill exactly is booked with no tip`() {
        assertEquals(CardCharge.Exact, CardCheck.of("23,40", 23.40))
        assertEquals(CardCharge.Exact, CardCheck.of("23.40 €", 23.40))
        assertTrue(CardCheck.bookable(CardCharge.Exact))
        assertNull(CardCheck.tip(CardCharge.Exact))
    }

    @Test
    fun `more than the bill is the tip, in cents, up to 50 euros`() {
        val charge = CardCheck.of("25", 23.40)
        assertEquals(CardCharge.WithTip(1.60), charge)
        assertEquals(1.60, CardCheck.tip(charge))
        assertTrue(CardCheck.bookable(charge))
        assertEquals(CardCharge.WithTip(50.0), CardCheck.of("73,40", 23.40))
        // 10,30 on 10,10 is 0,20, not 0,2000000001.
        assertEquals(CardCharge.WithTip(0.20), CardCheck.of("10,30", 10.10))
    }

    @Test
    fun `less than the bill is never booked, the rest is missing`() {
        val charge = CardCheck.of("2,34", 23.40)
        assertEquals(CardCharge.Short(21.06), charge)
        assertFalse(CardCheck.bookable(charge))
        assertNull(CardCheck.tip(charge))
    }

    @Test
    fun `more than bill plus 50 is a typo on S-POS, never a tip`() {
        val charge = CardCheck.of("234,00", 23.40)
        assertEquals(CardCharge.TooMuch(160.60), charge)
        assertFalse(CardCheck.bookable(charge))
    }

    @Test
    fun `no amount, no booking`() {
        assertEquals(CardCharge.NoAmount, CardCheck.of("", 23.40))
        assertEquals(CardCharge.NoAmount, CardCheck.of("zwanzig", 23.40))
        assertEquals(CardCharge.NoAmount, CardCheck.of("23,456", 23.40))
        assertFalse(CardCheck.bookable(CardCharge.NoAmount))
    }

    @Test
    fun `the field starts at the bill plus the tip already said`() {
        assertEquals("23,40", CardCheck.start(23.40, null))
        assertEquals("25,00", CardCheck.start(23.40, 1.60))
    }

    // ---------------------------------------------------------------------
    // F9: the S-POS-Abgleich
    // ---------------------------------------------------------------------

    private val day = "2026-12-04"
    private var n = 0L

    private fun order(total: Double, method: PaymentMethod?, phone: Int? = null, tip: Double = 0.0) =
        CashUpOrder(id = "o-${++n}", orderNumber = 100 + n, total = total, paymentMethod = method, cardTerminalId = phone, tip = tip)

    private fun phone(id: Int?, card: Double, tips: Double = 0.0) =
        CashUpTerminal(id = id, name = id?.let { "S-POS $it" }, active = id?.let { true }, card = card, tips = tips)

    private fun cashUp(phones: List<CashUpTerminal>, orders: List<CashUpOrder>) =
        CashUp(day = day, cardTerminals = phones, drivers = listOf(CashUpDriver(label = "Kasse", orders = orders)))

    private fun report(phone: Int, amount: Double, at: Long = 0, day: String = this.day) =
        CardReport("r-$phone-$at", day, phone, amount, at = Instant.ofEpochSecond(at))

    @Test
    fun `every phone agrees, ok`() {
        val up = cashUp(listOf(phone(1, 25.0, 1.6), phone(2, 0.0)), listOf(order(23.4, PaymentMethod.CARD, 1, 1.6)))
        val r = CardReconcile.of(up, listOf(report(1, 25.0), report(2, 0.0)))
        assertTrue(r.complete)
        assertTrue(r.ok)
        assertEquals(0, r.difference)
        assertTrue(r.hints.isEmpty())
    }

    @Test
    fun `a phone not reported yet leaves it incomplete, never ok, and is not off`() {
        val up = cashUp(listOf(phone(1, 25.0), phone(2, 10.0)), emptyList())
        val r = CardReconcile.of(up, listOf(report(1, 25.0)))
        assertFalse(r.complete)
        assertFalse(r.ok)
        assertTrue(r.reportedAny)
        assertNull(r.lines[1].difference)
        assertEquals(0, r.difference)
    }

    @Test
    fun `the last report of a phone counts, and another day's does not`() {
        val up = cashUp(listOf(phone(1, 25.0)), emptyList())
        val r = CardReconcile.of(up, listOf(report(1, 20.0, at = 1), report(1, 25.0, at = 2), report(1, 99.0, at = 3, day = "2026-12-03")))
        assertEquals(2500, r.lines.single().reported)
        assertTrue(r.ok)
    }

    @Test
    fun `the unknown phone is not asked, and a reported phone the Kassensturz does not list is still shown`() {
        val up = cashUp(listOf(phone(1, 0.0), phone(null, 12.0)), emptyList())
        assertEquals(listOf(1), CardReconcile.phones(up).map { it.id })
        val r = CardReconcile.of(up, listOf(report(1, 0.0), report(7, 5.0)))
        assertEquals(listOf(1, 7), r.lines.map { it.terminal.id })
        assertEquals(1200, r.noPhone)
        assertEquals(500, r.lines[1].difference)
    }

    @Test
    fun `F2 a declined card booked as paid, S-POS short by exactly that sale, named`() {
        val declined = order(18.9, PaymentMethod.CARD, 1)
        val up = cashUp(listOf(phone(1, 42.3)), listOf(order(23.4, PaymentMethod.CARD, 1), declined))
        val r = CardReconcile.of(up, listOf(report(1, 23.4)))
        assertEquals(-1890, r.lines.single().difference)
        assertEquals(listOf(CardHint(CardHintKind.NOT_CHARGED, 1, -1890, orders = listOf(declined))), r.hints)
    }

    @Test
    fun `F4 a sale booked twice in the till looks the same, both twins named`() {
        val a = order(12.0, PaymentMethod.CARD, 1)
        val b = order(12.0, PaymentMethod.CARD, 1)
        val r = CardReconcile.of(cashUp(listOf(phone(1, 24.0)), listOf(a, b)), listOf(report(1, 12.0)))
        assertEquals(CardHintKind.NOT_CHARGED, r.hints.single().kind)
        assertEquals(listOf(a, b), r.hints.single().orders)
    }

    @Test
    fun `F3 charged twice on S-POS, over by exactly a card sale on that phone`() {
        val sale = order(23.4, PaymentMethod.CARD, 1, tip = 1.6)
        val r = CardReconcile.of(cashUp(listOf(phone(1, 25.0, 1.6)), listOf(sale)), listOf(report(1, 50.0)))
        assertEquals(listOf(CardHint(CardHintKind.CHARGED_TWICE, 1, 2500, orders = listOf(sale))), r.hints)
    }

    @Test
    fun `F10 a card payment booked as cash, over by exactly a cash sale`() {
        val cash = order(9.5, PaymentMethod.CASH)
        val r = CardReconcile.of(cashUp(listOf(phone(1, 0.0)), listOf(cash)), listOf(report(1, 9.5)))
        assertEquals(listOf(CardHint(CardHintKind.BOOKED_AS_CASH, 1, 950, orders = listOf(cash))), r.hints)
    }

    @Test
    fun `F8 the wrong phone picked, one over and one short by the same, the sale named`() {
        val sale = order(30.0, PaymentMethod.CARD, 1)
        val up = cashUp(listOf(phone(1, 30.0), phone(2, 0.0)), listOf(sale))
        val r = CardReconcile.of(up, listOf(report(1, 0.0), report(2, 30.0)))
        assertEquals(listOf(CardHint(CardHintKind.WRONG_PHONE, 2, 3000, other = 1, orders = listOf(sale))), r.hints)
        assertEquals(0, r.difference)
        assertFalse(r.ok)
    }

    @Test
    fun `F11 card money with no phone named explains a phone over by as much`() {
        val up = cashUp(listOf(phone(1, 10.0), phone(null, 7.0)), listOf(order(7.0, PaymentMethod.CARD, null)))
        val r = CardReconcile.of(up, listOf(report(1, 17.0)))
        assertEquals(listOf(CardHint(CardHintKind.NO_PHONE, 1, 700)), r.hints)
    }

    @Test
    fun `F11 spread over two phones, it explains both`() {
        val up = cashUp(listOf(phone(1, 0.0), phone(2, 0.0), phone(null, 10.0)), emptyList())
        val r = CardReconcile.of(up, listOf(report(1, 4.0), report(2, 6.0)))
        assertEquals(listOf(CardHint(CardHintKind.NO_PHONE, 1, 400), CardHint(CardHintKind.NO_PHONE, 2, 600)), r.hints)
    }

    @Test
    fun `F13 a card Storno not given back on S-POS, over by exactly the refund`() {
        val sale = order(20.0, PaymentMethod.CARD, 1)
        val storno = order(-20.0, PaymentMethod.CARD, 1)
        val r = CardReconcile.of(cashUp(listOf(phone(1, 0.0)), listOf(sale, storno)), listOf(report(1, 20.0)))
        // As much as the sale too: it may have been charged twice, or not refunded. Both are named.
        assertEquals(listOf(CardHintKind.CHARGED_TWICE, CardHintKind.REFUND_MISSING), r.hints.map { it.kind })
        assertEquals(listOf(storno), r.hints[1].orders)
    }

    @Test
    fun `F1 and F14 nothing matches, over or short, with the amount`() {
        val up = cashUp(listOf(phone(1, 23.4), phone(2, 0.0)), listOf(order(23.4, PaymentMethod.CARD, 1)))
        val r = CardReconcile.of(up, listOf(report(1, 2.34), report(2, 5.0)))
        assertEquals(
            listOf(CardHint(CardHintKind.SHORT, 1, -2106), CardHint(CardHintKind.OVER, 2, 500)),
            r.hints,
        )
    }

    @Test
    fun `the Pruefliste of a phone over with nothing matching lists its card sales in order, and the ones with no phone`() {
        // A 17,00 € payment on S-POS nobody typed into the till.
        val late = order(23.4, PaymentMethod.CARD, 1, tip = 1.6).copy(deliveredAt = Instant.ofEpochSecond(200))
        val early = order(12.0, PaymentMethod.CARD, 1).copy(deliveredAt = Instant.ofEpochSecond(100))
        val other = order(9.0, PaymentMethod.CARD, 2)
        val loose = order(5.0, PaymentMethod.CARD, null)
        val cash = order(17.5, PaymentMethod.CASH)
        val up = cashUp(listOf(phone(1, 37.0, 1.6), phone(2, 9.0), phone(null, 5.0)), listOf(late, early, other, loose, cash))
        val r = CardReconcile.of(up, listOf(report(1, 54.0), report(2, 9.0)))
        val list = CardReconcile.checkList(up, r, r.lines[0])
        assertEquals(1700, list.line.difference)
        assertTrue(list.likely.isEmpty())
        assertEquals(listOf(early, late), list.onPhone)
        assertEquals(listOf(loose), list.noPhone)
        assertEquals(2500, CardReconcile.shown(late))
    }

    @Test
    fun `the Pruefliste puts first what the hints name, on either phone of a wrong-phone pair`() {
        val sale = order(30.0, PaymentMethod.CARD, 1)
        val up = cashUp(listOf(phone(1, 30.0), phone(2, 0.0)), listOf(sale))
        val r = CardReconcile.of(up, listOf(report(1, 0.0), report(2, 30.0)))
        for (line in r.lines) {
            val list = CardReconcile.checkList(up, r, line)
            assertEquals(listOf(sale), list.likely)
            assertTrue(list.isLikely(sale))
        }
        val cash = order(9.5, PaymentMethod.CASH)
        val up2 = cashUp(listOf(phone(1, 0.0)), listOf(cash))
        val r2 = CardReconcile.of(up2, listOf(report(1, 9.5)))
        assertEquals(listOf(cash), CardReconcile.checkList(up2, r2, r2.lines.single()).likely)
        assertEquals(950, CardReconcile.shown(cash))
    }

    @Test
    fun `F12 a wrong tip is a phone off by the difference`() {
        // 2,00 € tip booked, S-POS charged 1,00 € on top.
        val up = cashUp(listOf(phone(1, 22.0, 2.0)), listOf(order(20.0, PaymentMethod.CARD, 1, tip = 2.0)))
        val r = CardReconcile.of(up, listOf(report(1, 21.0)))
        assertEquals(-100, r.lines.single().difference)
        assertEquals(CardHintKind.SHORT, r.hints.single().kind)
    }

    @Test
    fun `a report takes 0 to 100 000 euros, in cents`() {
        assertTrue(CardReconcile.amountAllowed(0.0))
        assertTrue(CardReconcile.amountAllowed(1234.56))
        assertFalse(CardReconcile.amountAllowed(null))
        assertFalse(CardReconcile.amountAllowed(-1.0))
        assertFalse(CardReconcile.amountAllowed(1.234))
        assertFalse(CardReconcile.amountAllowed(100_000.01))
    }

    // ---------------------------------------------------------------------
    // The server
    // ---------------------------------------------------------------------

    private val test = TestServer()
    private val store = MemorySessionStore(StoredSession("refresh-0", Account("user-1", null)))
    private val sessions = SessionManager(SupabaseAuth(test.config, test.client) { 0L }, store) { 0L }
    private val device = CounterDevice("device-0001", "Tablet", "HONOR", "Pad X8a", "0.3.1")
    private val backend = SupabaseCardReportBackend(test.config, test.client, sessions) { device }

    @AfterTest fun close() = test.close()

    private fun sentBody(): JsonObject {
        test.server.takeRequest()
        return json.parseToJsonElement(test.server.takeRequest().body!!.utf8()).jsonObject
    }

    private val reportBody =
        """{"id":"r-1","day":"2026-12-04","card_terminal_id":2,"reported":312.4,"booked":310.0,""" +
            """"at":"2026-12-04T21:30:00Z","by":"tresen","on":"Tablet"}"""

    @Test
    fun `sends a report and reads it back`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(200, reportBody)
        val got = backend.add("r-1", null, 2, 312.4)
        val body = sentBody()
        assertEquals("r-1", body["p_id"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, body["p_day"])
        assertEquals(JsonPrimitive(2), body["p_card_terminal"])
        assertEquals(JsonPrimitive(312.4), body["p_reported"])
        assertEquals("device-0001", body["p_device"]!!.jsonObject["id"]!!.jsonPrimitive.content)
        assertEquals(2, got.terminal)
        assertEquals(310.0, got.booked)
        assertEquals("Tablet", got.on)
    }

    @Test
    fun `reads a day's reports, and a server without them says so`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(200, "[$reportBody]")
        assertEquals(312.4, backend.reports(LocalDate.parse("2026-12-04"))!!.single().reported)
        assertEquals("/rest/v1/rpc/card_reports_of", test.requests().last().url.encodedPath)

        test.reply(404, """{"code":"PGRST202","message":"Could not find the function"}""")
        assertNull(backend.reports(null))
        test.reply(404, """{"code":"PGRST202","message":"Could not find the function"}""")
        assertEquals(CardReconcile.MIGRATION, assertFailsWith<NeedsServerUpdateException> { backend.add("r-2", null, 1, 1.0) }.migration)
    }

    @Test
    fun `the till's refusals come back by their reason`() = runBlocking<Unit> {
        test.token("access-1", "refresh-1")
        test.reply(400, """{"code":"HB551","message":"no S-POS phone 9"}""")
        assertEquals(CardReportError.BAD_VALUE, assertFailsWith<CardReportException> { backend.add("r-1", null, 9, 1.0) }.reason)
        test.reply(400, """{"code":"HB552","message":"this id is another report"}""")
        assertEquals(CardReportError.KEY_REUSED, assertFailsWith<CardReportException> { backend.add("r-1", null, 1, 2.0) }.reason)
    }
}
