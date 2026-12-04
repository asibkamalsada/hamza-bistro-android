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

/** #112: "Kasse öffnen" on the Kasse itself, and the count the morning after a day nobody closed. */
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

    private fun show(state: TillState, model: TillActions = NoTill()) {
        compose.setContent { AppTheme { TillContent(state, TillView(), emptyMap(), model, onBack = {}, navigation = {}) } }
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

    @Test
    fun afterADayNobodyClosedTheDrawerIsCountedFirst() {
        val model = Opening()
        show(status(TillDay(opened = false, requireOpen = true, carry = 85.0, unclosed = "2026-12-03")), model)
        // No float in one tap: the drawer holds the day's takings.
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(85.0))).assertDoesNotExist()
        compose.onNodeWithText(app.getString(R.string.till_count_first_text, "03.12.")).assertIsDisplayed()
        compose.onNodeWithText(app.getString(R.string.till_count_first)).performClick()
        compose.onNodeWithText(app.getString(R.string.till_count_book)).assertIsNotEnabled()
        // Counted 412,30 €: all but the usual float goes to the safe.
        compose.onNode(hasSetTextAction() and hasText(app.getString(R.string.kb_counted))).performTextInput("412,30")
        compose.onNodeWithText(app.getString(R.string.till_count_book)).assertIsEnabled().performClick()
        assertEquals(listOf(412.3 to 327.3), model.counts)
        assertEquals(0, model.opened)
    }
}
