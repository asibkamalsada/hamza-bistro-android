package de.hamzabistro.printstation.core

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TillCloseWizardTest {
    private val drawer = CashDrawer(day = "2026-12-12", opening = 85.0, cash = 300.0, expected = 412.30, opened = true)

    private fun order(id: String, total: Double, method: PaymentMethod, pickup: Boolean = false, phone: Int? = null) =
        CashUpOrder(id = id, orderNumber = id.hashCode().toLong(), total = total, paymentMethod = method, pickup = pickup, cardTerminalId = phone)

    private val driverA =
        CashUpDriver(label = "Fahrer A", count = 2, cash = 42.5, orders = listOf(order("a1", 20.0, PaymentMethod.CASH), order("a2", 22.5, PaymentMethod.CASH)))
    private val counter =
        CashUpDriver(label = "Tablet", count = 1, cash = 12.0, orders = listOf(order("c1", 12.0, PaymentMethod.CASH, pickup = true)))
    private val cardOnly =
        CashUpDriver(label = "Fahrer B", count = 1, cash = 0.0, card = 30.0, orders = listOf(order("b1", 30.0, PaymentMethod.CARD, phone = 1)))

    private val cashUp =
        CashUp(
            day = "2026-12-12",
            drivers = listOf(driverA, counter, cardOnly),
            cardTerminals =
                listOf(
                    CashUpTerminal(id = 1, name = "S-POS 1", card = 30.0),
                    CashUpTerminal(id = 2, name = "S-POS 2", card = 0.0),
                ),
        )

    private fun report(id: String, phone: Int, amount: Double, at: Long = 0) =
        CardReport(id = id, day = "2026-12-12", terminal = phone, reported = amount, at = Instant.ofEpochSecond(1_800_000_000 + at))

    private fun sale(id: String, training: Boolean = false) = CounterSale(id = id, number = 7, stateName = "open", training = training, total = 9.5)

    /** Read in, nothing to resolve. */
    private fun loaded(reports: List<CardReport>? = emptyList(), sales: List<CounterSale> = emptyList()) =
        TillCloseWizard().withDrawer(drawer).withCashUp(cashUp).withReports(reports).withSales(sales)

    /** Step 1 and 2 done: on the count. */
    private fun atCount(): TillCloseWizard =
        loaded(listOf(report("r1", 1, 30.0))).driver("Fahrer A", DriverCash.HANDED_IN).next().next().also {
            assertEquals(TillCloseStep.COUNT, it.step)
        }

    // Step 1: open sales and drivers' cash.

    @Test fun `starts on the first step and waits for the reads`() {
        val w = TillCloseWizard()
        assertEquals(TillCloseStep.BEFORE, w.step)
        assertFalse(w.done(TillCloseStep.BEFORE))
        assertEquals(TillCloseStep.BEFORE, w.next().step)
    }

    @Test fun `an open sale blocks the first step, a training sale does not`() {
        val w = loaded(sales = listOf(sale("s1"), sale("s2", training = true))).driver("Fahrer A", DriverCash.HANDED_IN)
        assertEquals(listOf("s1"), w.sales.map { it.id })
        assertFalse(w.done(TillCloseStep.BEFORE))
        assertTrue(w.withSales(emptyList()).done(TillCloseStep.BEFORE))
    }

    @Test fun `only drivers holding cash are asked, not the counter nor a card-only driver`() {
        val w = loaded()
        assertEquals(listOf("Fahrer A"), w.people.map { it.key })
        assertEquals(42.5, w.people.single().driver.cash)
        assertFalse(w.done(TillCloseStep.BEFORE))
        assertTrue(w.driver("Fahrer A", DriverCash.HANDED_IN).done(TillCloseStep.BEFORE))
        assertTrue(w.driver("Fahrer A", DriverCash.ON_THE_WAY).done(TillCloseStep.BEFORE))
        assertFalse(w.driver("Fahrer A", DriverCash.HANDED_IN).driver("Fahrer A", null).done(TillCloseStep.BEFORE))
    }

    @Test fun `a driver nobody knows is asked under a key of its own`() {
        val nobody = driverA.copy(label = null)
        val w = loaded().withCashUp(cashUp.copy(drivers = listOf(nobody, driverA)))
        assertEquals(2, w.people.size)
        assertNotEquals(w.people[0].key, w.people[1].key)
    }

    // Step 2: S-POS-Abgleich.

    @Test fun `every phone with card money is asked, one without is not`() {
        val w = loaded()
        assertEquals(listOf(1), w.phones.map { it.terminal.id })
        assertFalse(w.phoneDone(w.phones.single()))
        assertFalse(w.done(TillCloseStep.CARDS))
    }

    @Test fun `a phone without card money is asked once it has a report that is off`() {
        val w = loaded(listOf(report("r2", 2, 5.0)))
        assertEquals(listOf(1, 2), w.phones.map { it.terminal.id })
    }

    @Test fun `a matching report settles the phone`() {
        val w = loaded(listOf(report("r1", 1, 30.0)))
        assertTrue(w.phoneDone(w.phones.single()))
        assertTrue(w.done(TillCloseStep.CARDS))
    }

    @Test fun `the field is prefilled only with the phone's last report, never with the till's amount`() {
        assertNull(loaded().prefill(1))
        val w = loaded(listOf(report("old", 1, 25.0, at = 0), report("new", 1, 28.0, at = 60)))
        assertEquals(28.0, w.prefill(1))
    }

    @Test fun `a difference has to be ticked off, for this very report`() {
        val w = loaded(listOf(report("r1", 1, 33.0)))
        val line = w.phones.single()
        assertFalse(w.phoneDone(line))
        val seen = w.see("r1")
        assertTrue(seen.phoneDone(seen.phones.single()))
        // A new report of the phone wants its own tick.
        val again = seen.withReports(listOf(report("r1", 1, 33.0), report("r2", 1, 34.0, at = 60)))
        assertFalse(again.phoneDone(again.phones.single()))
    }

    @Test fun `a difference of 20 euros or more needs a comment`() {
        val w = loaded(listOf(report("r1", 1, 50.0))).see("r1")
        val line = w.phones.single()
        assertTrue(w.needsComment(line))
        assertFalse(w.phoneDone(line))
        assertFalse(w.cardComment(1, "  ").phoneDone(line))
        assertTrue(w.cardComment(1, "Trinkgeld doppelt").phoneDone(line))
        val small = loaded(listOf(report("r1", 1, 49.99 - 20.0))).see("r1")
        assertFalse(small.needsComment(small.phones.single()))
    }

    @Test fun `a phone can be skipped with a reason, not without`() {
        val w = loaded()
        val line = w.phones.single()
        assertFalse(w.skip(1, "").phoneDone(line))
        assertFalse(w.skip(1, "   ").phoneDone(line))
        val skipped = w.skip(1, "Akku leer")
        assertTrue(skipped.phoneDone(line))
        assertTrue(skipped.done(TillCloseStep.CARDS))
        assertFalse(skipped.skip(1, null).phoneDone(line))
    }

    @Test fun `a database without the reports asks no phone`() {
        val w = loaded(reports = null)
        assertTrue(w.phones.isEmpty())
        assertTrue(w.done(TillCloseStep.CARDS))
    }

    // hamza-bistro-web#287: a Trinkgeld-Nachtrag is a line of its own, card +X on its phone, marked tip_of.

    private val withTipAddition =
        """{"day":"2026-12-12","totals":{"count":1,"cash":18.0,"card":32.0,"tips":2.0},""" +
            """"card_terminals":[{"id":1,"name":"S-POS 1","card":32.0,"tips":2.0}],""" +
            """"drivers":[{"label":"Tablet","count":1,"cash":18.0,"card":32.0,"tips":2.0,"orders":[""" +
            """{"id":"s1","order_number":501,"total":30.0,"payment_method":"card","card_terminal_id":1,"pickup":true,"tip":0,"tip_of":null},""" +
            """{"id":"n1","order_number":502,"total":0,"payment_method":"card","card_terminal_id":1,"pickup":true,"tip":2.0,"tip_of":501}""" +
            """]}]}"""

    @Test fun `a Trinkgeld-Nachtrag is expected on its phone and asks nobody for cash`() {
        val sums = json.decodeFromString(CashUp.serializer(), withTipAddition)
        val w = TillCloseWizard().withDrawer(drawer).withCashUp(sums).withReports(listOf(report("r1", 1, 32.0))).withSales(emptyList())
        // The counter's row, Nachtrag included, is no driver to ask.
        assertTrue(w.people.isEmpty())
        assertTrue(w.done(TillCloseStep.BEFORE))
        // S-POS took the sale and the second charge: 32,00 € expected, and it matches.
        assertEquals(3200L, w.phones.single().booked)
        assertTrue(w.phoneDone(w.phones.single()))
        // A phone that misses the Nachtrag is off by exactly it, and the Prüfliste names it.
        val short = w.withReports(listOf(report("r1", 1, 30.0)))
        assertEquals(-200L, short.phones.single().difference)
        val list = CardReconcile.checkList(sums, short.reconciliation!!, short.phones.single())
        assertEquals(listOf(502L), list.likely.map { it.orderNumber })
    }

    // Step 3: the count.

    @Test fun `the count is not prefilled and the expected amount is known`() {
        val w = atCount()
        assertEquals("", w.counted)
        assertEquals(412.30, w.expected)
        assertFalse(w.done(TillCloseStep.COUNT))
    }

    @Test fun `a small difference goes through`() {
        val w = atCount().counted("410")
        assertEquals(-230L, w.differenceCents)
        assertFalse(w.recountAsked)
        assertFalse(w.commentNeeded)
        assertTrue(w.done(TillCloseStep.COUNT))
    }

    @Test fun `5 euros off asks to count again or to say it is right`() {
        val w = atCount().counted("407,30")
        assertTrue(w.recountAsked)
        assertFalse(w.done(TillCloseStep.COUNT))
        val again = w.recount()
        assertEquals("", again.counted)
        val accepted = w.accept()
        assertFalse(accepted.recountAsked)
        assertTrue(accepted.done(TillCloseStep.COUNT))
        // Another amount asks again.
        assertTrue(accepted.counted("406").recountAsked)
    }

    @Test fun `20 euros off needs a comment as well`() {
        val w = atCount().counted("440").accept()
        assertTrue(w.commentNeeded)
        assertFalse(w.done(TillCloseStep.COUNT))
        assertTrue(w.countComment("Wechselgeld vom Tresor").done(TillCloseStep.COUNT))
    }

    @Test fun `no amount the till takes, no next`() {
        assertFalse(atCount().counted("abc").done(TillCloseStep.COUNT))
        assertFalse(atCount().counted("12,345").done(TillCloseStep.COUNT))
    }

    // Step 4: the safe.

    @Test fun `the safe is offered all but the float`() {
        val w = atCount().counted("410").next()
        assertEquals(TillCloseStep.SAFE, w.step)
        assertEquals(325.0, w.toSafeValue)
        assertEquals(85.0, w.left)
        assertTrue(w.canClose)
    }

    @Test fun `the float kept is what the last close left`() {
        val w = atCount().withDrawer(drawer.copy(carry = 100.0)).counted("410").next()
        assertEquals(310.0, w.toSafeValue)
    }

    @Test fun `another amount for the safe, within the count`() {
        val w = atCount().counted("410").next()
        assertEquals(300.0, w.toSafe("300").toSafeValue)
        assertFalse(w.toSafe("500").canClose)
        assertFalse(w.toSafe("x").canClose)
    }

    @Test fun `a closed till cannot be closed again`() {
        val w = atCount().counted("410").next().withDrawer(drawer.copy(closed = TillClosing(id = "x")))
        assertFalse(w.canClose)
    }

    // Moving.

    @Test fun `next is refused while a step is not done, back always goes`() {
        val w = loaded()
        assertEquals(TillCloseStep.BEFORE, w.next().step)
        val cards = w.driver("Fahrer A", DriverCash.HANDED_IN).next()
        assertEquals(TillCloseStep.CARDS, cards.step)
        assertEquals(TillCloseStep.CARDS, cards.next().step)
        assertEquals(TillCloseStep.BEFORE, cards.back().step)
        assertEquals(TillCloseStep.BEFORE, w.back().step)
    }

    @Test fun `a sale opened since sends the close back to the first step`() {
        val w = atCount().counted("410").next()
        val reopened = w.withSales(listOf(sale("late")))
        assertFalse(reopened.canClose)
        assertEquals(TillCloseStep.BEFORE, reopened.firstOpen)
    }

    // The note.

    private val words = TillCloseWords()

    private fun names(line: CardLine) = line.terminal.name ?: "?"

    /** The note with plain spaces and minus signs, as the euro format may use others. */
    private fun TillCloseWizard.plainNote(): String? = note(words, ::names)?.replace('\u00a0', ' ')?.replace('\u202f', ' ')?.replace('\u2212', '-')

    @Test fun `nothing to say, no note`() {
        val w = atCount().counted("410")
        assertNull(w.note(words, ::names))
    }

    @Test fun `the note says who is still out, which phone was skipped and why, and the comments`() {
        val w =
            loaded(listOf(report("r1", 1, 55.0)))
                .driver("Fahrer A", DriverCash.ON_THE_WAY)
                .see("r1")
                .cardComment(1, "doppelt gebucht")
                .counted("370")
                .accept()
                .countComment("Fahrer A fehlt")
        assertEquals(
            "Fahrer A noch unterwegs mit 42,50 €; S-POS 1: Differenz +25,00 € (doppelt gebucht); Zählung: Fahrer A fehlt",
            w.plainNote(),
        )
        val skipped = loaded().skip(1, " Akku leer ").counted("412,30")
        assertEquals("S-POS 1 nicht abgeglichen: Akku leer", skipped.plainNote())
    }

    @Test fun `a small phone difference without a comment is still named`() {
        val w = loaded(listOf(report("r1", 1, 29.0))).see("r1")
        assertEquals("S-POS 1: Differenz -1,00 €", w.plainNote())
    }

    @Test fun `the note is cut to what the column keeps`() {
        val w = loaded().skip(1, "x".repeat(400))
        assertEquals(Kassenbuch.NOTE_MAX, w.note(words, ::names)!!.length)
    }
}
