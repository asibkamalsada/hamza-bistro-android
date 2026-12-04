package de.hamzabistro.printstation.core

import java.time.Instant
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** #112: "Kasse öffnen" on the Kasse, and the reminder to close at closing time. */
class TillOpenCloseTest {
    // Friday 4 December 2026 (CET, UTC+1); the shop closes at 22:00 on Fridays.
    private val friday = LocalDate.of(2026, 12, 4)
    private val week =
        listOf(
            DeliveryDay(day = 5, delivers = true, opens = 11 * 60, closes = 22 * 60),
            DeliveryDay(day = 6, delivers = true, opens = 12 * 60, closes = 23 * 60),
            DeliveryDay(day = 1, delivers = false, opens = 11 * 60, closes = 21 * 60),
        )
    private val hours = ShopHours(delivery = week, openNow = true)

    private val open = TillDay(opened = true, requireOpen = true)

    private fun at(text: String): Instant = Instant.parse(text)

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
        assertFalse(open.canOpen)
        assertFalse(TillDay(opened = true, closed = TillClosing(id = "k")).canOpen)
    }

    @Test
    fun `the closing time is today's, Leipzig time`() {
        assertEquals(at("2026-12-04T21:00:00Z"), Kassenbuch.closingTime(hours, at("2026-12-04T12:00:00Z")))
        // 23:30 UTC on Friday is 00:30 on Saturday in Leipzig: Saturday's closing time.
        assertEquals(at("2026-12-05T22:00:00Z"), Kassenbuch.closingTime(hours, at("2026-12-04T23:30:00Z")))
        // A weekday without delivery keeps its times: a till opened there is still reminded.
        assertEquals(at("2026-12-07T20:00:00Z"), Kassenbuch.closingTime(hours, at("2026-12-07T10:00:00Z")))
        // Summer time: 22:00 in Leipzig is 20:00 UTC.
        val june = ShopHours(delivery = listOf(DeliveryDay(day = 5, delivers = true, opens = 660, closes = 1320)), openNow = true)
        assertEquals(at("2026-06-05T20:00:00Z"), Kassenbuch.closingTime(june, at("2026-06-05T10:00:00Z")))
        // No week sent, or none read.
        assertNull(Kassenbuch.closingTime(ShopHours(openNow = true), at("2026-12-04T12:00:00Z")))
        assertNull(Kassenbuch.closingTime(null, at("2026-12-04T12:00:00Z")))
    }

    @Test
    fun `a special day's hours win, and a closed special day has no closing time`() {
        val early = hours.copy(specialDays = listOf(SpecialDay(friday, closed = false, opens = 660, closes = 18 * 60)))
        assertEquals(at("2026-12-04T17:00:00Z"), Kassenbuch.closingTime(early, at("2026-12-04T12:00:00Z")))
        val shut = hours.copy(specialDays = listOf(SpecialDay(friday, closed = true)))
        assertNull(Kassenbuch.closingTime(shut, at("2026-12-04T12:00:00Z")))
        assertFalse(Kassenbuch.closeReminderDue(open, shut, at("2026-12-04T22:30:00Z")))
    }

    @Test
    fun `the reminder comes at closing time while the till is open`() {
        assertFalse(Kassenbuch.closeReminderDue(open, hours, at("2026-12-04T20:59:00Z")))
        assertTrue(Kassenbuch.closeReminderDue(open, hours, at("2026-12-04T21:00:00Z")))
        assertTrue(Kassenbuch.closeReminderDue(open, hours, at("2026-12-04T22:45:00Z")))
    }

    @Test
    fun `no reminder for a till not opened, closed already, or without hours`() {
        val late = at("2026-12-04T21:30:00Z")
        assertFalse(Kassenbuch.closeReminderDue(TillDay(opened = false, requireOpen = true), hours, late))
        assertFalse(Kassenbuch.closeReminderDue(open.copy(closed = TillClosing(id = "k")), hours, late))
        assertFalse(Kassenbuch.closeReminderDue(null, hours, late))
        assertFalse(Kassenbuch.closeReminderDue(open, null, late))
    }
}
