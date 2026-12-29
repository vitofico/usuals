package io.theficos.usuals.ui.list

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import io.theficos.usuals.R
import io.theficos.usuals.model.MeasureUnit
import io.theficos.usuals.model.Quantity
import java.text.NumberFormat

internal fun editableAmount(quantity: Quantity?, locale: java.util.Locale): String =
    quantity?.let {
        // Shared lines and edited amounts use the same dot/comma grammar as the line importer.
        val separator = java.text.DecimalFormatSymbols.getInstance(locale).decimalSeparator
        val amount = java.math.BigDecimal.valueOf(it.amount).stripTrailingZeros()
        // That grammar reads "1.125 g" as over a kilo, so there three decimals are written as four.
        val grouped = amount.scale() == 3 && it.unit != MeasureUnit.KILOGRAM && it.unit != MeasureUnit.LITRE
        (if (grouped) amount.setScale(4) else amount).toPlainString()
            .replace('.', if (separator == ',') ',' else '.')
    }.orEmpty()

internal fun parseEditableAmount(text: String): Double? = buildString(text.length) {
    for (char in text) append(when (char) {
        ',', '\u066B' -> '.'
        else -> char.digitToIntOrNull()?.digitToChar() ?: char
    })
}.toDoubleOrNull()

/** The browser's plain-text line: with [details], the store and note follow the name in brackets. */
internal fun shareLine(context: Context, row: ListRow, details: Boolean = false): String {
    val prefix = row.quantity?.let { q ->
        val unit = when (q.unit) {
            MeasureUnit.PIECE -> R.string.unit_pieces
            MeasureUnit.PACK -> R.string.unit_pack
            MeasureUnit.KILOGRAM -> R.string.unit_kilogram
            MeasureUnit.GRAM -> R.string.unit_gram
            MeasureUnit.LITRE -> R.string.unit_litre
            MeasureUnit.MILLILITRE -> R.string.unit_millilitre
        }
        editableAmount(q, context.resources.configuration.locales[0]) + " " + context.getString(unit)
    }.orEmpty()
    val more = if (details) listOfNotNull(row.store, row.note).filter(String::isNotBlank).joinToString(" · ") else ""
    val name = (row.name + if (more.isEmpty()) "" else " ($more)").replace(Regex("[\\r\\n\\u2028\\u2029]+"), " ")
    return context.getString(if (row.checked) R.string.share_checked_item else R.string.share_open_item,
        prefix.ifEmpty { name }, if (prefix.isEmpty()) "" else name).trim()
}

@Composable
internal fun quantityText(quantity: Quantity): String = formatQuantity(LocalContext.current, quantity)

internal fun formatQuantity(context: Context, quantity: Quantity): String {
    val amount = NumberFormat.getNumberInstance(context.resources.configuration.locales[0]).apply {
        maximumFractionDigits = if (quantity.amount > 0 && quantity.amount <= 0.0005) 340 else 3
        isGroupingUsed = false
    }.format(quantity.amount)
    return context.getString(
        when (quantity.unit) {
            MeasureUnit.PIECE -> R.string.item_quantity_pieces
            MeasureUnit.GRAM -> R.string.quantity_gram
            MeasureUnit.KILOGRAM -> R.string.quantity_kilogram
            MeasureUnit.MILLILITRE -> R.string.quantity_millilitre
            MeasureUnit.LITRE -> R.string.quantity_litre
            MeasureUnit.PACK -> R.string.quantity_pack
        },
        amount,
    )
}
