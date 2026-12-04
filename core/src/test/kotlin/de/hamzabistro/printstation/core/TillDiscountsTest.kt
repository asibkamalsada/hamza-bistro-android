package de.hamzabistro.printstation.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

// Rabatt and Personalessen at the Kasse (hamza-bistro-web
// 20261205100000_counter_discounts, android#107).

private val LENIENT = Json { ignoreUnknownKeys = true }

/** A till that prices nothing: these tests are about the basket. */
private class QuietTill : CounterBackend {
    override suspend fun status(): CounterStatus? = CounterStatus(enabled = true)

    override suspend fun price(lines: List<BasketLine>): CounterPrice = error("not asked")

    override suspend fun open(id: String, lines: List<BasketLine>, dineIn: Boolean, training: Boolean, expectedTotal: Double?): CounterSale = error("not asked")

    override suspend fun cardPending(id: String, pending: Boolean): CounterSale = error("not asked")

    override suspend fun pay(id: String, method: CounterPayment, cardTerminal: Int?, tip: Double?): CounterSale = error("not asked")

    override suspend fun abort(id: String): CounterSale = error("not asked")

    override suspend fun get(id: String): CounterSale = error("not asked")

    override suspend fun openSales(): List<CounterSale> = emptyList()
}

class TillDiscountsTest {
    private val doener = MenuDish(13, "Döner", "Döner", "", 6.0, 12, 0, "", true, emptyList())
    private val cola = MenuDish(48, "Getränke", "Cola", "", 2.5, 0, 0, "", true, emptyList(), deposit = 0.08)

    private fun ten() = TillExtras.line(TillExtras.discount("Stammkunde", 10, null)!!, "Rabatt 10 %")

    private fun staff() = TillExtras.line(TillExtras.staffMeal("Mittagessen Schicht")!!, "Personalessen")

    @Test
    fun `a Rabatt is a reason and a whole 1 to 100 percent or an amount, never both`() {
        assertEquals(TillExtra.Discount("Stammkunde", percent = 10), TillExtras.discount("  Stammkunde ", 10, null))
        assertEquals(TillExtra.Discount("Brot war aus", cents = 100), TillExtras.discount("Brot war aus", null, 100))
        assertNotNull(TillExtras.discount("x", 100, null))
        assertNotNull(TillExtras.discount("x".repeat(40), 1, null))
        assertNull(TillExtras.discount("x", 0, null))
        assertNull(TillExtras.discount("x", 101, null))
        assertNull(TillExtras.discount("x", null, 0))
        assertNull(TillExtras.discount("x", null, -100))
        assertNull(TillExtras.discount("x", 10, 100), "both")
        assertNull(TillExtras.discount("x", null, null), "neither")
        assertNull(TillExtras.discount("   ", 10, null), "no reason")
        assertNull(TillExtras.discount("x".repeat(41), 10, null))
        assertNull(TillExtras.discount("a\u0007b", 10, null))
    }

    @Test
    fun `a Personalessen needs a reason, and nothing else`() {
        assertEquals(TillExtra.StaffMeal("Mittagessen Schicht"), TillExtras.staffMeal(" Mittagessen Schicht "))
        assertNull(TillExtras.staffMeal(""))
        assertNull(TillExtras.staffMeal("x".repeat(41)))
    }

    @Test
    fun `a percentage is rounded to the cent, half up, as the database rounds`() {
        // 10 % of 15,34 € is 1,534 €: 1,53 € (RB3 in the rehearsal).
        assertEquals(153, TillExtras.percentOf(1534, 10))
        assertEquals(2, TillExtras.percentOf(15, 10), "1,5 cents up")
        assertEquals(1534, TillExtras.percentOf(1534, 100))
        assertEquals(0, TillExtra.Discount("x", percent = 10).cutCents(0), "nothing to take it off")
        // An amount stays as typed even over the goods: the till says no (HB560).
        assertEquals(500, TillExtra.Discount("x", cents = 500).cutCents(300))
    }

    @Test
    fun `the goods are the dishes less their Pfand and the free lines, never the Pfand back`() {
        val lines =
            listOf(
                BasketLine(doener, 1),
                BasketLine(cola, 2),
                TillExtras.line(TillExtras.free("Catering", 450, 7)!!, "Catering"),
                TillExtras.line(TillExtras.pfandBack(25)!!, "Pfand zurück", qty = 3),
                ten(),
            )
        assertEquals(600 + 2 * (250 - 8) + 450, TillExtras.goodsCents(lines))
    }

    @Test
    fun `the cut is split pro rata over food and drinks, as counter_vat_parts does`() {
        // RB3: food 6,00 + 4,50, drinks 2 × 2,42, 10 % off = 1,53: 1,05 off the food, 0,48 off the drinks.
        assertEquals(105L to 48L, TillExtras.proRata(1050, 484, 153))
        // The drinks' share is rounded, half up; the food takes the rest.
        assertEquals(0L to 1L, TillExtras.proRata(1, 1, 1))
        assertEquals(67L to 33L, TillExtras.proRata(200, 100, 100))
        // Only food, only drinks.
        assertEquals(100L to 0L, TillExtras.proRata(500, 0, 100))
        assertEquals(0L to 100L, TillExtras.proRata(0, 500, 100))
        // Every cent off exactly once, and never more than there is of either.
        for (food in listOf(1L, 7L, 333L, 1050L)) {
            for (drinks in listOf(0L, 1L, 99L, 484L)) {
                for (cut in 1L..(food + drinks) step maxOf(1L, (food + drinks) / 37)) {
                    val (f, d) = TillExtras.proRata(food, drinks, cut)
                    assertEquals(cut, f + d, "$food/$drinks/$cut")
                    assertTrue(f in 0..food && d in 0..drinks, "$food/$drinks/$cut gave $f/$d")
                }
            }
        }
        assertEquals(0L to 0L, TillExtras.proRata(0, 0, 100), "no goods, nothing off")
    }

    @Test
    fun `the Kasse does not offer a Personalessen`() {
        // The owner, 04.12.2026: staff do not eat here, the owner's meals go by the Pauschbeträge.
        assertFalse(TillExtras.STAFF_MEAL_OFFERED)
    }

    // Personalessen is kept, unused, for the day it is offered: its rules still hold.
    @Test
    fun `a Personalessen takes all the goods off, so only the Pfand is paid`() {
        assertEquals(1234, TillExtra.StaffMeal("x").cutCents(1234))
        assertEquals(0, TillExtra.StaffMeal("x").cutCents(0))
        // Food alone: 0,00 €. With bottles, their Pfand.
        assertEquals(0, CounterSales.subtotal(TillExtras.settle(listOf(BasketLine(doener, 2), staff()))))
        assertEquals(16, CounterSales.subtotal(TillExtras.settle(listOf(BasketLine(doener, 1), BasketLine(cola, 2), staff()))))
        // The whole of it, food and drinks alike.
        assertEquals(600L to 484L, TillExtras.proRata(600, 484, 1084))
        assertTrue(CounterSale("s", 1, "open", total = 0.0).nothingToPay)
        assertFalse(CounterSale("s", 1, "open", total = 0.16).nothingToPay)
        val sale =
            CounterSale(
                "s",
                1,
                "paid",
                lines =
                    listOf(
                        CounterLine(13, "Döner", price = 6.0, qty = 2),
                        LENIENT.decodeFromString(
                            CounterLine.serializer(),
                            """{"kind":"personal","name":"Mittagessen Schicht","qty":1,"price":-12.0,"deposit":0,"percent":null,"options":[]}""",
                        ),
                    ),
            )
        assertTrue(sale.staffMeal)
        assertFalse(CounterSale("s", 1, "paid", lines = listOf(CounterLine(13, "Döner"))).staffMeal)
    }

    @Test
    fun `one per basket, the last one added, always the last line, set against the basket`() {
        var lines = TillExtras.settle(listOf(BasketLine(doener, 1), ten(), BasketLine(cola, 2)))
        assertEquals(listOf(13L, 48L, 0L), lines.map { it.dish.id })
        // 10 % of 6,00 + 2 × 2,42 = 1,08 off; the Pfand stays.
        assertEquals(-108, CounterSales.cents(lines.last().dish.price))
        assertEquals(600 + 500 - 108, CounterSales.subtotal(lines))
        // A Personalessen after it replaces it.
        lines = TillExtras.settle(lines + staff())
        assertEquals(listOf<TillExtra?>(null, null, TillExtra.StaffMeal("Mittagessen Schicht")), lines.map { it.extra })
        assertEquals(16, CounterSales.subtotal(lines))
        // Never more than one of it.
        assertEquals(1, Baskets.setQty(lines, 2, 5).single { it.extra is TillExtra.Cut }.qty)
    }

    @Test
    fun `the Kasse settles it on every tap, so the sum shown is the till's`() = runTest {
        val till = Till(QuietTill(), newId = { "s-1" })
        till.add(BasketLine(doener, 1))
        till.add(ten())
        assertEquals(600 - 60, till.state.value.totalCents)
        // Another dish: the Rabatt grows with the goods and stays last.
        till.add(BasketLine(doener, 1))
        assertEquals(1200 - 120, till.state.value.totalCents)
        assertTrue(till.state.value.lines.last().extra is TillExtra.Discount)
        // The dishes out: nothing to take it off, and the till would say so.
        till.setQty(0, 0)
        assertEquals(0, till.state.value.totalCents)
        assertEquals(listOf<TillExtra?>(TillExtra.Discount("Stammkunde", percent = 10)), till.state.value.lines.map { it.extra })
    }

    @Test
    fun `sent as counter_sale_price takes them, and the till says why it refuses`() {
        assertEquals(
            Json.parseToJsonElement(
                """[{"id":13,"qty":1,"options":[]},""" +
                    """{"kind":"rabatt","text":"Stammkunde","percent":10}]"""
            ),
            CounterSales.items(TillExtras.settle(listOf(BasketLine(doener, 1), ten()))),
        )
        assertEquals(
            Json.parseToJsonElement("""[{"kind":"rabatt","text":"Brot war aus","amount":1.5}]"""),
            CounterSales.items(listOf(TillExtras.line(TillExtras.discount("Brot war aus", null, 150)!!, "Rabatt"))),
        )
        assertEquals(
            Json.parseToJsonElement("""[{"kind":"personal","text":"Mittagessen Schicht"}]"""),
            CounterSales.items(listOf(staff())),
        )
        assertEquals(CounterError.DISCOUNT, CounterError.of("HB560"))
        assertEquals(CounterError.STAFF_MEAL, CounterError.of("HB561"))
    }
}
