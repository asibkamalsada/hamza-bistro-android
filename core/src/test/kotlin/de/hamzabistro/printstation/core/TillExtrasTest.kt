package de.hamzabistro.printstation.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val LENIENT = Json { ignoreUnknownKeys = true }

class TillExtrasTest {
    private val cola = MenuDish(48, "Getränke", "Cola", "", 2.5, 0, 0, "", true, emptyList(), deposit = 0.25)

    @Test
    fun `a free line is a text of 40 characters, 0,01 to 20,00 euros, at 7 or 19 percent`() {
        assertEquals(TillExtra.Free("Catering", 1250, 7), TillExtras.free("  Catering ", 1250, 7))
        assertNotNull(TillExtras.free("x", 2000, 19))
        assertNull(TillExtras.free("x", 2001, 19), "over 20 €")
        assertNull(TillExtras.free("x", 0, 19))
        assertNull(TillExtras.free("x", null, 19))
        assertNull(TillExtras.free("x", 100, 10))
        assertNull(TillExtras.free("   ", 100, 19))
        assertNull(TillExtras.free("x".repeat(41), 100, 19))
        assertNull(TillExtras.free("a\u0007b", 100, 19))
    }

    @Test
    fun `bottles back are at 0,25, 0,15 or 0,08 euros`() {
        assertEquals(TillExtra.PfandBack(25), TillExtras.pfandBack(25))
        assertNotNull(TillExtras.pfandBack(8))
        assertNull(TillExtras.pfandBack(10))
        assertEquals(-25, TillExtras.pfandBack(25)!!.unitCents)
    }

    @Test
    fun `in the basket, summed below zero, merged by what they are, never over their limit`() {
        val back = TillExtras.line(TillExtras.pfandBack(25)!!, "Pfand zurück", qty = 6)
        val free = TillExtras.line(TillExtras.free("Becher", 450, 19)!!, "Becher")
        var lines = Baskets.add(emptyList(), BasketLine(cola, 2))
        lines = Baskets.add(lines, back)
        lines = Baskets.add(lines, free)
        assertEquals(500 - 150 + 450, CounterSales.subtotal(lines))
        // The same again is one line with more of it; another Pfand is another line.
        lines = Baskets.add(lines, TillExtras.line(TillExtras.pfandBack(25)!!, "Pfand zurück", qty = 2))
        lines = Baskets.add(lines, TillExtras.line(TillExtras.pfandBack(8)!!, "Pfand zurück"))
        assertEquals(listOf(2, 8, 1, 1), lines.map { it.qty })
        // A free line of 4,50 € stays at 4 (18,00 €); bottles at 99.
        lines = Baskets.setQty(lines, 2, 9)
        lines = Baskets.setQty(lines, 1, 150)
        assertEquals(4, lines[2].qty)
        assertEquals(99, lines[1].qty)
        assertEquals(1, TillExtras.line(TillExtras.free("x", 2000, 7)!!, "x", qty = 3).qty)
    }

    @Test
    fun `sent beside the dishes as counter_sale_price takes them`() {
        val lines =
            listOf(
                BasketLine(cola, 2),
                TillExtras.line(TillExtras.free("Becher", 450, 19)!!, "Becher"),
                TillExtras.line(TillExtras.pfandBack(25)!!, "Pfand zurück", qty = 3),
            )
        val items = CounterSales.items(lines)
        assertEquals(
            Json.parseToJsonElement(
                """[{"id":48,"qty":2,"options":[]},""" +
                    """{"kind":"free","text":"Becher","price":4.5,"vat":19,"qty":1},""" +
                    """{"kind":"pfand_back","price":0.25,"qty":3}]"""
            ),
            items,
        )
        val body = CounterSales.openBody("s-1", lines, false, false, 9.25, CounterDevice("dev-12345", "Tablet", "B", "M", "1"))
        assertEquals("pfand_back", (body["p_items"] as JsonArray)[2].jsonObject["kind"]!!.jsonPrimitive.content)
    }

    @Test
    fun `a sale of only Pfand back is paid out, and the till says why it refuses`() {
        assertTrue(CounterSale("s", 1, "open", total = -1.5).payOut)
        assertTrue(CounterSale("s", 1, "open", total = 0.0).payOut)
        assertFalse(CounterSale("s", 1, "open", total = 0.01).payOut)
        assertEquals(CounterError.FREE_LINE, CounterError.of("HB519"))
        assertEquals(CounterError.PFAND, CounterError.of("HB520"))
        assertEquals(CounterError.PAY_OUT, CounterError.of("HB521"))
        val line = LENIENT.decodeFromString(
            CounterLine.serializer(),
            """{"kind":"pfand_back","name":"Pfand zurück","qty":6,"price":-0.25,"deposit":-0.25,"options":[]}""",
        )
        assertEquals("pfand_back", line.kind)
        assertEquals(0L, line.id)
    }
}
