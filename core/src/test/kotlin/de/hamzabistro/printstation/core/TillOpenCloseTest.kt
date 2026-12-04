package de.hamzabistro.printstation.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** #112: "Kasse öffnen" on the Kasse, and what the one tap books the morning after a day nobody closed. */
class TillOpenCloseTest {
    @Test
    fun `the float offered is what the last close left, else the usual`() {
        assertEquals(92.5, Kassenbuch.openingFloat(TillDay(carry = 92.5)))
        assertEquals(Kassenbuch.USUAL_FLOAT, Kassenbuch.openingFloat(TillDay()))
        assertEquals(Kassenbuch.USUAL_FLOAT, Kassenbuch.openingFloat(null))
    }

    @Test
    fun `opening is offered while no float is booked and the till is not closed`() {
        assertTrue(TillDay(opened = false, requireOpen = true).canOpen)
        assertTrue(TillDay(opened = false, requireOpen = false).canOpen)
        assertFalse(TillDay(opened = true, requireOpen = true).canOpen)
        assertFalse(TillDay(opened = true, closed = TillClosing(id = "k")).canOpen)
    }

    private val afterUnclosed = TillDay(opened = false, requireOpen = true, carry = 85.0, unclosed = "2026-12-03")

    @Test
    fun `after a day nobody closed, the one tap carries it over and takes all but the float to the safe`() {
        assertTrue(afterUnclosed.afterUnclosed)
        val open = Kassenbuch.morningOpen(afterUnclosed, 412.3, carriedRead = true)!!
        assertEquals(MorningOpen(412.3, 327.3), open)
        assertEquals(85.0, open.left)
        // A slow day, not more than the float: all of it stays.
        assertEquals(MorningOpen(60.5, 0.0), Kassenbuch.morningOpen(afterUnclosed, 60.5, carriedRead = true))
        assertEquals(MorningOpen(85.0, 0.0), Kassenbuch.morningOpen(afterUnclosed, 85.0, carriedRead = true))
    }

    @Test
    fun `the one tap waits for the day to be read, and never stops the counter`() {
        assertNull(Kassenbuch.morningOpen(afterUnclosed, null, carriedRead = false))
        // Could not be read, or nothing a float can be: the usual float alone.
        assertEquals(MorningOpen(Kassenbuch.USUAL_FLOAT, 0.0), Kassenbuch.morningOpen(afterUnclosed, null, carriedRead = true))
        assertEquals(MorningOpen(Kassenbuch.USUAL_FLOAT, 0.0), Kassenbuch.morningOpen(afterUnclosed, -3.0, carriedRead = true))
        assertEquals(MorningOpen(Kassenbuch.USUAL_FLOAT, 0.0), Kassenbuch.morningOpen(afterUnclosed, 10_000.5, carriedRead = true))
    }

    @Test
    fun `after an evening close, the one tap is the float it left`() {
        val closed = TillDay(opened = false, requireOpen = true, carry = 92.5)
        assertFalse(closed.afterUnclosed)
        assertEquals(MorningOpen(92.5, 0.0), Kassenbuch.morningOpen(closed, 412.3, carriedRead = true))
        assertEquals(MorningOpen(Kassenbuch.USUAL_FLOAT, 0.0), Kassenbuch.morningOpen(TillDay(), null, carriedRead = false))
        // Opened already today: nothing carried over.
        assertFalse(TillDay(opened = true, requireOpen = true, unclosed = "2026-12-03").afterUnclosed)
    }
}
