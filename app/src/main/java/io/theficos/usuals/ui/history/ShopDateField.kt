@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package io.theficos.usuals.ui.history

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import io.theficos.usuals.R
import java.time.LocalDate

private const val DAY_MILLIS = 86_400_000L

/** The date of a past shop as YYYY-MM-DD, typed or picked. [today] is the last day a shop can have. */
@Composable
internal fun ShopDateField(value: String, onChange: (String) -> Unit, today: String, modifier: Modifier = Modifier, enabled: Boolean = true) {
    var picking by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(value, onChange, enabled = enabled, singleLine = true, label = { Text(stringResource(R.string.history_date_label)) },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        trailingIcon = { IconButton(onClick = { picking = true }, enabled = enabled) {
            Icon(Icons.Outlined.CalendarMonth, stringResource(R.string.history_choose_date))
        } }, modifier = modifier.fillMaxWidth())
    if (!picking) return
    val last = LocalDate.parse(today)
    val shown = runCatching { LocalDate.parse(value) }.getOrNull()?.takeIf { it <= last && it.year in DatePickerDefaults.YearRange } ?: last
    // The picker counts days in UTC, which here only stand for calendar dates.
    val picker = rememberDatePickerState(shown.toEpochDay() * DAY_MILLIS, yearRange = DatePickerDefaults.YearRange.first..last.year,
        selectableDates = remember(last) { object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis.floorDiv(DAY_MILLIS) <= last.toEpochDay()
        } })
    DatePickerDialog(onDismissRequest = { picking = false },
        confirmButton = { TextButton(enabled = picker.selectedDateMillis != null, onClick = {
            picking = false
            picker.selectedDateMillis?.let { onChange(LocalDate.ofEpochDay(it.floorDiv(DAY_MILLIS)).toString()) }
        }) { Text(stringResource(android.R.string.ok)) } },
        dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.edit_cancel)) } }) { DatePicker(picker) }
}
