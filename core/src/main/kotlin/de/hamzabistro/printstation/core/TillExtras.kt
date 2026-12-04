package de.hamzabistro.printstation.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Lines at the Kasse that are not on the board (hamza-bistro-web:
// 20261128210000_counter_free_lines): a free amount with a text and the VAT
// rate staff pick (Freier Betrag, at most 20 € a line), and bottles brought
// back, their Pfand paid out (Pfand zurück). And something off the goods
// (20261205100000_counter_discounts): a Rabatt, a percentage or an amount,
// or a Personalessen, the goods for nothing; each with a reason, one of them
// per sale. The database checks all of them and prices them; these mirror
// its rules so the screen only offers what it would take and shows its sum.

/** A line that is not a dish. In the basket it rides on a [BasketLine] whose dish stands for it. */
sealed interface TillExtra {
    /** What it adds to the total per piece, in cents: below zero for Pfand paid out. */
    val unitCents: Long

    /** The most of it one line may have. */
    val maxQty: Int

    /** As counter_sale_price / _open take it beside the dishes. */
    fun toJson(qty: Int): JsonObject

    /** "Catering-Aufschlag", at [rate] % (7 or 19). */
    data class Free(val text: String, val cents: Long, val rate: Int) : TillExtra {
        override val unitCents: Long
            get() = cents

        override val maxQty: Int
            get() = minOf(TillExtras.FREE_QTY_MAX, (TillExtras.FREE_LINE_MAX_CENTS / cents).toInt())

        override fun toJson(qty: Int): JsonObject = buildJsonObject {
            put("kind", "free")
            put("text", text)
            put("price", CounterSales.euros(cents))
            put("vat", rate)
            put("qty", qty)
        }
    }

    /** Bottles back at [cents] each (25 Einweg, 15 or 8 Mehrweg). */
    data class PfandBack(val cents: Long) : TillExtra {
        override val unitCents: Long
            get() = -cents

        override val maxQty: Int
            get() = TillExtras.BOTTLES_MAX

        override fun toJson(qty: Int): JsonObject = buildJsonObject {
            put("kind", "pfand_back")
            put("price", CounterSales.euros(cents))
            put("qty", qty)
        }
    }

    /**
     * Something off the basket's goods (hamza-bistro-web
     * 20261205100000_counter_discounts): a Rabatt or a Personalessen, one
     * per sale, always the basket's last line. What it takes off depends on
     * the rest of the basket: [cutCents].
     */
    sealed interface Cut : TillExtra {
        /** The reason, on the receipt and in the closing. */
        val text: String

        /**
         * What it takes off goods of [goodsCents], in cents. An amount more
         * than the goods stays what was typed: the till refuses it (HB560).
         */
        fun cutCents(goodsCents: Long): Long

        /** Until [TillExtras.settle] has set it against the basket. */
        override val unitCents: Long
            get() = 0

        override val maxQty: Int
            get() = 1
    }

    /** "Rabatt": [percent] % of the goods, or [cents] off them, for [text]. Exactly one of the two. */
    data class Discount(override val text: String, val percent: Int? = null, val cents: Long? = null) : Cut {
        override fun cutCents(goodsCents: Long): Long =
            when {
                percent != null -> if (goodsCents > 0) TillExtras.percentOf(goodsCents, percent) else 0
                else -> cents ?: 0
            }

        override fun toJson(qty: Int): JsonObject = buildJsonObject {
            put("kind", TillExtras.KIND_DISCOUNT)
            put("text", text)
            if (percent != null) put("percent", percent) else put("amount", CounterSales.euros(cents ?: 0))
        }
    }

    /**
     * "Personalessen": the goods for nothing, for [text]. NOT USED: the Kasse
     * does not offer it ([TillExtras.STAFF_MEAL_OFFERED]); kept, with its
     * tests, for the day it is.
     */
    data class StaffMeal(override val text: String) : Cut {
        override fun cutCents(goodsCents: Long): Long = maxOf(goodsCents, 0)

        override fun toJson(qty: Int): JsonObject = buildJsonObject {
            put("kind", TillExtras.KIND_STAFF_MEAL)
            put("text", text)
        }
    }
}

object TillExtras {
    /** counter_extra_line(): the text of a free line. */
    const val FREE_TEXT_MAX = 40

    /** counter_extra_line(): the most one free line comes to (the owner, 28.11.2026). */
    const val FREE_LINE_MAX_CENTS = 2000L

    /** counter_extra_line(): how many times one free line. */
    const val FREE_QTY_MAX = 20

    /** counter_extra_line(): bottles in one Pfand line. */
    const val BOTTLES_MAX = 99

    /** The Pfand a bottle can have: Einweg first, the usual one. */
    val PFAND_CENTS = listOf(25L, 15L, 8L)

    /** The rates a free line can be at. */
    val RATES = listOf(19, 7)

    private val CONTROL = Regex("[\\u0000-\\u001f\\u007f-\\u009f]")

    /** A free line, or null for one the till would refuse (HB519). */
    fun free(text: String, cents: Long?, rate: Int): TillExtra.Free? {
        val clean = text.trim()
        if (clean.isEmpty() || clean.length > FREE_TEXT_MAX || CONTROL.containsMatchIn(clean)) return null
        if (cents == null || cents <= 0 || cents > FREE_LINE_MAX_CENTS || rate !in RATES) return null
        return TillExtra.Free(clean, cents, rate)
    }

    /** Bottles back, or null for what the till would refuse (HB520). */
    fun pfandBack(cents: Long): TillExtra.PfandBack? = if (cents in PFAND_CENTS) TillExtra.PfandBack(cents) else null

    /**
     * Whether the Kasse offers "Personalessen". It does not (the owner,
     * 04.12.2026): staff do not eat here, and the owner's own meals go by the
     * Pauschbeträge for unentgeltliche Wertabgaben, never through the till.
     * [TillExtra.StaffMeal], its dialog and the database's rules (HB561) are
     * kept, unused, for the day that changes; switching this on is all it takes.
     */
    val STAFF_MEAL_OFFERED: Boolean = false

    /** The kinds of the two lines, as sent and as the sale keeps them. */
    const val KIND_DISCOUNT = "rabatt"
    const val KIND_STAFF_MEAL = "personal"

    /** counter_discount_line(): the reason of a Rabatt or Personalessen. */
    const val CUT_TEXT_MAX = 40

    /** counter_discount_line(): a Rabatt's percentage, whole. */
    val PERCENT_RANGE = 1..100

    /** What the screen offers first. */
    val PERCENTS = listOf(5, 10, 20, 50)

    /** A reason the till takes, trimmed, or null (HB560 / HB561). */
    private fun reason(text: String): String? = text.trim().takeIf { it.isNotEmpty() && it.length <= CUT_TEXT_MAX && !CONTROL.containsMatchIn(it) }

    /**
     * A Rabatt of [percent] % or of [cents], or null for one the till would
     * refuse (HB560): a reason, and exactly one of the two. Whether an
     * amount is more than the goods only the basket says.
     */
    fun discount(text: String, percent: Int?, cents: Long?): TillExtra.Discount? {
        val clean = reason(text) ?: return null
        if ((percent == null) == (cents == null)) return null
        if (percent != null && percent !in PERCENT_RANGE) return null
        if (cents != null && cents <= 0) return null
        return TillExtra.Discount(clean, percent, cents)
    }

    /** A Personalessen, or null without a reason (HB561). */
    fun staffMeal(text: String): TillExtra.StaffMeal? = reason(text)?.let { TillExtra.StaffMeal(it) }

    /** [percent] % of [cents], to the cent, half up: Postgres' round(x, 2) for amounts above zero. */
    fun percentOf(cents: Long, percent: Int): Long = (cents * percent + 50) / 100

    /**
     * The goods a Rabatt or Personalessen comes off, in cents: every line
     * less its Pfand, the Pfand back and the cut itself left out, as
     * counter_price() counts them.
     */
    fun goodsCents(lines: List<BasketLine>): Long =
        lines
            .filter { it.extra !is TillExtra.PfandBack && it.extra !is TillExtra.Cut }
            .sumOf { (CounterSales.cents(it.unitPrice) - CounterSales.cents(it.dish.deposit)) * it.qty }

    /**
     * The basket as the till will price it: at most one Rabatt or
     * Personalessen (the one added last), as its last line, taking off what
     * it does of the goods now there. Every change to the basket goes through
     * here, so the sum shown before the database answers is the database's.
     */
    fun settle(lines: List<BasketLine>): List<BasketLine> {
        val cut = lines.lastOrNull { it.extra is TillExtra.Cut } ?: return lines
        val rest = lines.filter { it.extra !is TillExtra.Cut }
        val off = (cut.extra as TillExtra.Cut).cutCents(goodsCents(rest))
        val price = CounterSales.euros(-off)
        val settled = if (cut.dish.price == price && cut.qty == 1) cut else cut.copy(dish = cut.dish.copy(price = price), qty = 1)
        return rest + settled
    }

    /**
     * A cut of [cutCents] taken off food and drinks in proportion, as
     * counter_vat_parts() does (and order_vat_parts with an order-wide
     * discount): the drinks' share rounded to the cent, the food's the rest,
     * never more than there is of either. (food, drinks) taken off, in cents.
     */
    fun proRata(foodCents: Long, drinkCents: Long, cutCents: Long): Pair<Long, Long> {
        val goods = foodCents + drinkCents
        if (cutCents <= 0 || goods <= 0) return 0L to 0L
        val cut = minOf(cutCents, goods)
        // round(cut * drinks / goods): half away from zero, all of it above zero.
        var drinks = (2 * cut * drinkCents + goods) / (2 * goods)
        if (cut - drinks > foodCents) drinks = cut - foodCents else if (drinks > drinkCents) drinks = drinkCents
        return (cut - drinks) to drinks
    }

    /**
     * The basket line for [extra]: a dish that is none (id 0, nothing on the
     * menu has it) carrying the line's name and price, so the basket shows
     * and sums it as it does every line.
     */
    fun line(extra: TillExtra, name: String, qty: Int = 1): BasketLine =
        BasketLine(
            dish =
                MenuDish(
                    id = 0,
                    category = "",
                    name = name,
                    description = "",
                    price = CounterSales.euros(extra.unitCents),
                    prepMinutes = 0,
                    sortOrder = 0,
                    imageUrl = "",
                    available = true,
                    tags = emptyList(),
                    deposit = if (extra is TillExtra.PfandBack) CounterSales.euros(extra.unitCents) else 0.0,
                ),
            qty = qty.coerceIn(1, extra.maxQty),
            extra = extra,
        )
}
