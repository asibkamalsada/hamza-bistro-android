package de.hamzabistro.printstation.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Trinkgeld at a tap (#141): the round totals, +1/+2, and the Nachtrag's room. */
class TipPickerTest {
    @Test
    fun `offers the next whole euro and the next five, at most 5 euros above the bill`() {
        assertEquals(listOf(10L), TipPicker.suggestions(9.0))
        assertEquals(listOf(15L), TipPicker.suggestions(14.0))
        assertEquals(listOf(15L), TipPicker.suggestions(12.0))
        assertEquals(listOf(13L, 15L), TipPicker.suggestions(12.5))
        assertEquals(listOf(19L, 20L), TipPicker.suggestions(18.9))
        assertEquals(listOf(25L), TipPicker.suggestions(20.0))
        // 14,50: the next whole euro is the next five.
        assertEquals(listOf(15L), TipPicker.suggestions(14.5))
        assertEquals(emptyList(), TipPicker.suggestions(0.0))
    }

    @Test
    fun `a round total sets what S-POS shows, and CardCheck reads the tip from it`() {
        val charged = TipPicker.charged(10)
        assertEquals("10,00", charged)
        assertEquals(1.0, TipPicker.tip(charged, 9.0))
        assertTrue(TipPicker.hasTip(charged, 9.0))
        assertFalse(TipPicker.hasTip(Tips.start(9.0), 9.0))
    }

    @Test
    fun `plus one and plus two go on top of what is there, never past the cap`() {
        assertEquals("13,40", TipPicker.plus("12,40", 12.4, 1))
        assertEquals("15,40", TipPicker.plus("13,40", 12.4, 2))
        assertEquals("16,00", TipPicker.plus("15,00", 12.4, 1))
        // Nothing usable in the field: from the bill.
        assertEquals("14,40", TipPicker.plus("abc", 12.4, 2))
        assertEquals("14,40", TipPicker.plus("5,00", 12.4, 2))
        assertEquals("62,40", TipPicker.plus("61,40", 12.4, 1))
        assertNull(TipPicker.plus("62,40", 12.4, 1))
        assertEquals(2.0, TipPicker.tip(TipPicker.plus("12,40", 12.4, 2)!!, 12.4))
    }

    private fun sale(tip: Double, vararg added: Double, method: String = "card") =
        CounterSale(
            "s-1",
            1,
            "paid",
            total = 9.0,
            paymentMethod = method,
            tip = tip,
            tipAdditions = added.mapIndexed { i, a -> TipAddition("n-$i", i.toLong(), a) },
        )

    @Test
    fun `a Nachtrag only on a paid card sale, with room under 50 euros left`() {
        assertTrue(TipPicker.canAdd(sale(0.0)))
        assertFalse(TipPicker.canAdd(sale(0.0, method = "cash")))
        assertFalse(TipPicker.canAdd(sale(0.0).copy(stateName = "open")))
        assertEquals(46.5, TipPicker.room(sale(1.5, 2.0)))
        assertFalse(TipPicker.canAdd(sale(48.0, 2.0)))
    }

    @Test
    fun `the Nachtrag's amount is a positive amount within the room`() {
        val s = sale(45.0)
        assertEquals(2.5, TipPicker.addition("2,50", s))
        assertNull(TipPicker.addition("0", s))
        assertNull(TipPicker.addition("5,01", s))
        assertNull(TipPicker.addition("zwei", s))
        assertEquals("1,00", TipPicker.addMore("", s, 1))
        assertEquals("3,00", TipPicker.addMore("1,00", s, 2))
        assertNull(TipPicker.addMore("4,00", s, 2))
    }
}
