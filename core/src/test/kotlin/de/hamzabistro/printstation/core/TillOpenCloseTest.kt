package de.hamzabistro.printstation.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** #112: "Kasse öffnen" on the Kasse, and the count the morning after a day nobody closed. */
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
    fun `after a day that ended at midnight without the count, opening is a count`() {
        assertTrue(TillDay(opened = false, requireOpen = true, carry = 85.0, unclosed = "2026-12-03").mustCount)
        // Closed in the evening as it should be: the float in one tap.
        assertFalse(TillDay(opened = false, requireOpen = true, carry = 85.0).mustCount)
        // Opened already today: nothing more to count before sales.
        assertFalse(TillDay(opened = true, requireOpen = true, unclosed = "2026-12-03").mustCount)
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
