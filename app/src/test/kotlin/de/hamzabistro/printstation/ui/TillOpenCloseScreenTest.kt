package de.hamzabistro.printstation.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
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

/** #112: "Kasse öffnen" on the Kasse itself, and what the morning after a day nobody closed offers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h1800dp")
class TillOpenCloseScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()

    private class Opening : NoTill() {
        var opened = 0
        val counts = mutableListOf<Pair<Double, Double>>()

        override fun openTill() {
            opened++
        }

        override fun countAndOpen(counted: Double, toSafe: Double) {
            counts += counted to toSafe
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
        compose.onNodeWithText(app.getString(R.string.till_count_first)).assertDoesNotExist()
    }

    private val afterUnclosed = TillDay(opened = false, requireOpen = true, carry = 85.0, unclosed = "2026-12-03")

    @Test
    fun afterADayNobodyClosedTheOneTapCarriesOverWhatItEndedWith() {
        val model = Opening()
        show(status(afterUnclosed), model, TillView(carryOver = "2026-12-03" to 412.3))
        // Not the older close's 85,00 €: the day's takings are still in the drawer.
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(85.0))).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.till_open_carry_text, "03.12.", Format.euro(412.3))).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(412.3))).performClick()
        assertEquals(1, model.opened)
        assertEquals(emptyList<Pair<Double, Double>>(), model.counts)
    }

    @Test
    fun whileWhatItEndedWithIsReadThereIsNoOneTap() {
        show(status(afterUnclosed), view = TillView(carryOver = "2026-12-01" to 99.0))
        compose.onNodeWithText(app.getString(R.string.till_open_carry_wait, "03.12.")).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(99.0))).assertDoesNotExist()
    }

    @Test
    fun countingIsThereForWhoeverWants() {
        val model = Opening()
        show(status(afterUnclosed), model, TillView(carryOver = "2026-12-03" to 412.3))
        compose.onNodeWithText(app.getString(R.string.till_count_first)).performClick()
        compose.onNodeWithText(app.getString(R.string.till_count_book)).assertIsNotEnabled()
        // Counted 410,00 €: all but the usual float goes to the safe.
        compose.onNode(hasSetTextAction() and hasText(app.getString(R.string.kb_counted))).performTextInput("410")
        compose.onNodeWithText(app.getString(R.string.till_count_book)).assertIsEnabled().performClick()
        assertEquals(listOf(410.0 to 325.0), model.counts)
        assertEquals(0, model.opened)
    }

    @Test
    fun afterAnEveningCloseThereIsNoCountOffered() {
        show(status(TillDay(opened = false, requireOpen = true, carry = 85.0)))
        compose.onNodeWithText(app.getString(R.string.till_count_first)).assertDoesNotExist()
    }
}
