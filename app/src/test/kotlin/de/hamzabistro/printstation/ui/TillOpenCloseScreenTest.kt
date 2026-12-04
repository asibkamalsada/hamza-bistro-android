package de.hamzabistro.printstation.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.CounterStatus
import de.hamzabistro.printstation.core.TillDay
import de.hamzabistro.printstation.core.TillState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #112: "Kasse öffnen" on the Kasse itself, and what the morning after a day nobody closed books. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h1800dp")
class TillOpenCloseScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()

    private class Opening : NoTill() {
        var opened = 0
        val carried = mutableListOf<String>()

        override fun openTill() {
            opened++
        }

        override fun loadCarryOver(day: String) {
            carried += day
        }
    }

    private fun status(till: TillDay) = TillState(status = CounterStatus(enabled = true, till = till), available = true)

    private fun show(state: TillState, model: TillActions = NoTill(), view: TillView = TillView()) {
        compose.setContent { AppTheme { TillContent(state, view, emptyMap(), model, onBack = {}, navigation = {}) } }
        compose.waitForIdle()
    }

    @Test
    fun notOpenedOffersTheFloatInOneTap() {
        val model = Opening()
        show(status(TillDay(opened = false, requireOpen = true, carry = 92.5)), model)
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(92.5))).assertIsDisplayed().performClick()
        assertEquals(1, model.opened)
    }

    @Test
    fun anOpenTillOffersNoOpening() {
        show(status(TillDay(opened = true, requireOpen = true)))
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(85.0))).assertDoesNotExist()
    }

    private val afterUnclosed = TillDay(opened = false, requireOpen = true, carry = 85.0, unclosed = "2026-12-03")

    @Test
    fun afterADayNobodyClosedTheTakingsAreBookedToTheSafeInTheSameTap() {
        val model = Opening()
        show(status(afterUnclosed), model, TillView(carryOver = "2026-12-03" to 412.3))
        assertEquals(listOf("2026-12-03"), model.carried)
        compose.onNodeWithText(app.getString(R.string.till_open_carry_text, "03.12.", Format.euro(327.3), Format.euro(85.0))).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(85.0))).performClick()
        assertEquals(1, model.opened)
    }

    @Test
    fun whileTheDayIsReadThereIsNoOneTap() {
        show(status(afterUnclosed), view = TillView(carryOver = "2026-12-01" to 99.0))
        compose.onNodeWithText(app.getString(R.string.till_open_carry_wait, "03.12.")).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(85.0))).assertDoesNotExist()
    }

    @Test
    fun aDayThatCannotBeReadStillOpensWithTheFloat() {
        show(status(afterUnclosed), view = TillView(carryOver = "2026-12-03" to null))
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(85.0))).assertIsDisplayed()
    }
}
