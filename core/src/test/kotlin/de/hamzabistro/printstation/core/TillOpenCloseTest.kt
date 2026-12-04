package de.hamzabistro.printstation.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** #112: "Kasse öffnen" on the Kasse, and the one tap or the count the morning after a day nobody closed. */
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

    @Test
    fun `after a day nobody closed, the one tap carries over what that day ended with`() {
        val after = TillDay(opened = false, requireOpen = true, carry = 85.0, unclosed = "2026-12-03")
        assertTrue(after.afterUnclosed)
        // Not the older close's 85,00 €: the day's takings are still in the drawer.
        assertEquals(412.3, Kassenbuch.oneTapFloat(after, 412.3))
        // Not known yet: no one tap, only the count.
        assertNull(Kassenbuch.oneTapFloat(after, null))
        // Nothing a float can be.
        assertNull(Kassenbuch.oneTapFloat(after, -3.0))
        assertNull(Kassenbuch.oneTapFloat(after, 10_000.5))
        assertEquals(0.0, Kassenbuch.oneTapFloat(after, 0.0))
    }

    @Test
    fun `after an evening close, the one tap is what the close left`() {
        val closed = TillDay(opened = false, requireOpen = true, carry = 92.5)
        assertFalse(closed.afterUnclosed)
        assertEquals(92.5, Kassenbuch.oneTapFloat(closed, 412.3))
        assertEquals(Kassenbuch.USUAL_FLOAT, Kassenbuch.oneTapFloat(TillDay(), null))
        // Opened already today: nothing carried over.
        assertFalse(TillDay(opened = true, requireOpen = true, unclosed = "2026-12-03").afterUnclosed)
    }

    @Test
    fun `the morning count takes the evening close's amounts`() {
        assertTrue(Kassenbuch.morningCountAllowed(412.3, 327.3))
        assertTrue(Kassenbuch.morningCountAllowed(85.0, 0.0))
        assertTrue(Kassenbuch.morningCountAllowed(0.0, 0.0))
        assertFalse(Kassenbuch.morningCountAllowed(null, 0.0))
        assertFalse(Kassenbuch.morningCountAllowed(85.0, null))
        assertFalse(Kassenbuch.morningCountAllowed(85.0, 90.0))
        assertFalse(Kassenbuch.morningCountAllowed(85.001, 0.0))
        assertFalse(Kassenbuch.morningCountAllowed(10_000.01, 0.0))
    }
}
