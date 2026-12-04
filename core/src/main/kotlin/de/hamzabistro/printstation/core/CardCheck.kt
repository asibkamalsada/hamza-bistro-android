package de.hamzabistro.printstation.core

// "Was hat S-POS abgebucht?" (#111): the amount is typed into the S-POS phone
// by hand, so before a card payment is booked, staff say what S-POS actually
// charged. The bill is booked only when that covers it; anything above it, up
// to Tips.MAX, is the tip. This is the one check at the moment of payment
// that needs no S-POS interface. The Tagesabgleich (CardReconcile) catches
// what still slips through.

/** What S-POS charged, held against the bill. */
sealed interface CardCharge {
    /** Nothing that reads as an amount. */
    data object NoAmount : CardCharge

    /** Just the bill. */
    data object Exact : CardCharge

    /** More than the bill, at most [Tips.MAX] more: the customer's tip. */
    data class WithTip(val tip: Double) : CardCharge

    /**
     * Less than the bill: [missing] was not paid. The rest goes onto S-POS as
     * a second payment, then the sum of both is said here; or S-POS is
     * cancelled and charged again.
     */
    data class Short(val missing: Double) : CardCharge

    /** More than the bill plus [Tips.MAX]: a typo on S-POS. Cancelled there and charged again. */
    data class TooMuch(val over: Double) : CardCharge
}

object CardCheck {
    /**
     * [charged] as staff typed it ("23,40", "23.40 €"), against the bill
     * [total]. Worked out in cents.
     */
    fun of(charged: String, total: Double): CardCharge {
        val amount = Kassenbuch.parseEuro(charged) ?: return CardCharge.NoAmount
        val diff = CounterSales.cents(amount) - CounterSales.cents(total)
        val max = CounterSales.cents(Tips.MAX)
        return when {
            diff == 0L -> CardCharge.Exact
            diff < 0L -> CardCharge.Short(CounterSales.euros(-diff))
            diff <= max -> CardCharge.WithTip(CounterSales.euros(diff))
            else -> CardCharge.TooMuch(CounterSales.euros(diff - max))
        }
    }

    /** Whether the payment can be booked on this answer. */
    fun bookable(charge: CardCharge): Boolean = charge == CardCharge.Exact || charge is CardCharge.WithTip

    /** The tip to send with the payment: null for just the bill (and for anything not bookable). */
    fun tip(charge: CardCharge): Double? = (charge as? CardCharge.WithTip)?.tip

    /** What the field starts with: the bill, plus the tip already said ("25,40"). */
    fun start(total: Double, tip: Double?): String = Tips.start(CounterSales.euros(CounterSales.cents(total) + CounterSales.cents(tip ?: 0.0)))
}
