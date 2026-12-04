package de.hamzabistro.printstation.ui

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import de.hamzabistro.printstation.R
import de.hamzabistro.printstation.core.CounterStatus
import de.hamzabistro.printstation.core.DeliveryDay
import de.hamzabistro.printstation.core.ShopHours
import de.hamzabistro.printstation.core.TillClosing
import de.hamzabistro.printstation.core.TillDay
import de.hamzabistro.printstation.core.TillState
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** #112: "Kasse öffnen" on the Kasse itself, and "Kasse noch nicht geschlossen" at closing time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w1280dp-h1800dp")
class TillOpenCloseScreenTest {
    @get:Rule val compose = createComposeRule()

    private val app: Application = ApplicationProvider.getApplicationContext()

    private class Opening : NoTill() {
        var opened = 0

        override fun openTill() {
            opened++
        }
    }

    private fun status(till: TillDay) = TillState(status = CounterStatus(enabled = true, till = till), available = true)

    /** Every day closing at midnight in the morning: closing time has always come. */
    private val pastClosing = ShopHours(delivery = (0..6).map { DeliveryDay(it, delivers = true, opens = 0, closes = 0) }, openNow = false)

    private fun show(state: TillState, view: TillView, model: TillActions = NoTill()) {
        compose.setContent { AppTheme { TillContent(state, view, emptyMap(), model, onBack = {}, navigation = {}) } }
        compose.waitForIdle()
    }

    @Test
    fun notOpenedOffersTheFloatInOneTap() {
        val model = Opening()
        show(status(TillDay(opened = false, requireOpen = true, carry = 92.5)), TillView(), model)
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(92.5))).assertIsDisplayed().performClick()
        assertEquals(1, model.opened)
    }

    @Test
    fun anOpenTillOffersNoOpening() {
        show(status(TillDay(opened = true, requireOpen = true)), TillView())
        compose.onNodeWithText(app.getString(R.string.till_open_till, Format.euro(85.0))).assertDoesNotExist()
    }

    @Test
    fun anOpenTillAtClosingTimeIsReminded() {
        show(status(TillDay(opened = true, requireOpen = true)), TillView(hours = pastClosing))
        compose.onNodeWithText(app.getString(R.string.till_close_reminder)).assertIsDisplayed()
    }

    @Test
    fun aClosedTillIsNotReminded() {
        show(status(TillDay(opened = true, requireOpen = true, closed = TillClosing(id = "k"))), TillView(hours = pastClosing))
        compose.onNodeWithText(app.getString(R.string.till_close_reminder)).assertDoesNotExist()
    }
}
