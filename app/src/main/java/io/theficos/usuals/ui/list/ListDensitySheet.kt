package io.theficos.usuals.ui.list

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.theficos.usuals.R
import io.theficos.usuals.ui.shopping.ListDensity
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListDensitySheet(
    density: ListDensity,
    onPreview: (ListDensity) -> Unit,
    onAutomatic: () -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        scrimColor = Color.Transparent,
    ) {
        val title = stringResource(R.string.list_density)
        val name = stringResource(when (density) {
            ListDensity.DENSE -> R.string.density_dense
            ListDensity.SNUG -> R.string.density_snug
            ListDensity.STANDARD -> R.string.density_standard
            ListDensity.ROOMY -> R.string.density_roomy
        })
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 24.dp)) {
            Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
            Slider(
                value = density.ordinal.toFloat(),
                onValueChange = { onPreview(ListDensity.entries[it.roundToInt()]) },
                valueRange = 0f..ListDensity.entries.lastIndex.toFloat(),
                steps = ListDensity.entries.size - 2,
                modifier = Modifier.fillMaxWidth().testTag("list_density_slider").semantics { contentDescription = title; stateDescription = name },
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.list_density_more_items), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.list_density_more_space), Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.End)
            }
            TextButton(onClick = onAutomatic, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.density_auto)) }
        }
    }
}
