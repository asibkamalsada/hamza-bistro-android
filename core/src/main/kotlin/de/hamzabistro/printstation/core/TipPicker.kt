package de.hamzabistro.printstation.core

// Trinkgeld at a tap (#141, grilled with the owner on 12.12.2026). The card
// page used to ask for the whole amount S-POS took; at the counter staff hear
// "mach 10" or "noch 1 € drauf" and had to work the total out. Now:
//
//   - up to two round totals: the next whole euro, and the next five above
//     the bill when it is at most 5 € more ("10" for 9,00, "13" and "15" for
//     12,50). A tap sets the amount S-POS shows to that total.
//   - "+1 €" and "+2 €" put that much more on top of what is there.
//   - "Zurücksetzen" takes the tip back to nothing.
//   - "Anderer Betrag" still opens the field for any amount (CardCheck).
//
// What S-POS charged stays the one thing held (the field's text), so
// CardCheck reads it as before: the tip is what is above the bill, at most
// Tips.MAX.

object TipPicker {
    /** The "+1 €" and "+2 €" buttons, in euros. */
    val STEPS = listOf(1, 2)

    /**
     * The round totals offered for a bill of [total], in euros, at most two,
     * smallest first: the next whole euro when the bill is not one, the next
     * five above it when that is at most 5 € more. A tip within [Tips.MAX].
     */
    fun suggestions(total: Double): List<Long> {
        val bill = CounterSales.cents(total)
        if (bill <= 0) return emptyList()
        val whole = if (bill % 100 == 0L) null else (bill / 100 + 1) * 100
        val five = (bill / 500 + 1) * 500
        return listOfNotNull(whole, five.takeIf { it - bill <= 500 })
            .filter { it - bill <= CounterSales.cents(Tips.MAX) }
            .distinct()
            .sorted()
            .map { it / 100 }
    }

    /** The field's text for S-POS charging [euros] in all. */
    fun charged(euros: Long): String = Tips.start(euros.toDouble())

    /**
     * [charged] with [euros] more on top; null when that would take the tip
     * above [Tips.MAX] or the field holds no amount that covers the bill (it
     * is then the bill plus [euros]).
     */
    fun plus(charged: String, total: Double, euros: Int): String? {
        val bill = CounterSales.cents(total)
        val now = Kassenbuch.parseEuro(charged)?.let { CounterSales.cents(it) }?.takeIf { it >= bill } ?: bill
        val next = now + euros * 100L
        if (next - bill > CounterSales.cents(Tips.MAX)) return null
        return Tips.start(CounterSales.euros(next))
    }

    /** Whether "Zurücksetzen" has anything to take back. */
    fun hasTip(charged: String, total: Double): Boolean = CardCheck.of(charged, total) != CardCharge.Exact

    /** The tip [charged] holds for [total]; 0.0 for none, or for anything that is not bookable. */
    fun tip(charged: String, total: Double): Double = CardCheck.tip(CardCheck.of(charged, total)) ?: 0.0

    // -----------------------------------------------------------------------
    // The Trinkgeld-Nachtrag (hamza-bistro-web 20261212130000, ADR 0013): a tip
    // the customer adds after "Karte bezahlt", as a second charge on S-POS.
    // -----------------------------------------------------------------------

    /** The tips a sale has had so far: its own and every Nachtrag. */
    fun given(sale: CounterSale): Double = CounterSales.euros(CounterSales.cents(sale.tip) + sale.tipAdditions.sumOf { CounterSales.cents(it.amount) })

    /** At most this can still be added to [sale]: the tips together stay within [Tips.MAX]. */
    fun room(sale: CounterSale): Double = CounterSales.euros(maxOf(0L, CounterSales.cents(Tips.MAX) - CounterSales.cents(given(sale))))

    /** Whether a Nachtrag can be offered on [sale]: a counter sale paid by card, with room left. */
    fun canAdd(sale: CounterSale): Boolean = sale.state == SaleState.PAID && sale.payment == CounterPayment.CARD && room(sale) >= 0.01

    /**
     * The Nachtrag's amount as typed ("2", "2,50"), or null when it is none:
     * not an amount, 0, finer than a cent, or more than [room] of [sale].
     */
    fun addition(text: String, sale: CounterSale): Double? {
        val cents = CounterSales.parse(text) ?: return null
        if (cents <= 0 || cents > CounterSales.cents(room(sale))) return null
        return CounterSales.euros(cents)
    }

    /** [text] with [euros] more, for the Nachtrag's "+1 €" and "+2 €"; null past [room] of [sale]. */
    fun addMore(text: String, sale: CounterSale, euros: Int): String? {
        val now = CounterSales.parse(text)?.takeIf { it > 0 } ?: 0L
        val next = now + euros * 100L
        if (next > CounterSales.cents(room(sale))) return null
        return Tips.start(CounterSales.euros(next))
    }
}
