package de.hamzabistro.printstation.core

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Lines at the Kasse that are not on the board (hamza-bistro-web:
// 20261128210000_counter_free_lines): a free amount with a text and the VAT
// rate staff pick (Freier Betrag, at most 20 € a line), and bottles brought
// back, their Pfand paid out (Pfand zurück). The database checks both; these
// mirror its rules so the screen only offers what it would take.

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
