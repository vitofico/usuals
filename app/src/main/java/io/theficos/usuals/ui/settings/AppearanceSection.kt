package io.theficos.usuals.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.theficos.usuals.R
import io.theficos.usuals.ui.components.SectionCard
import io.theficos.usuals.ui.theme.AppPalette
import io.theficos.usuals.ui.theme.BackgroundStyle
import io.theficos.usuals.ui.theme.BrandCollage
import io.theficos.usuals.ui.theme.paletteScheme

@Composable
internal fun AppearanceSection(
    selected: AppPalette,
    onSelect: (AppPalette) -> Unit,
    backgroundStyle: BackgroundStyle = BackgroundStyle.ARTWORK,
    onBackgroundStyleChange: (BackgroundStyle) -> Unit = {},
) {
    val dark = isSystemInDarkTheme()
    SectionCard {
        Text(stringResource(R.string.appearance_hint), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (selected == AppPalette.PLUM) {
            Text(stringResource(R.string.appearance_plum_current), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            AppPalette.selectable.forEach { palette ->
                val (name, description) = when (palette) {
                    AppPalette.AUBERGINE -> R.string.appearance_aubergine to R.string.appearance_aubergine_description
                    AppPalette.PLUM -> return@forEach
                    AppPalette.GROVE -> R.string.appearance_grove to R.string.appearance_grove_description
                    AppPalette.TIDE -> R.string.appearance_tide to R.string.appearance_tide_description
                    AppPalette.AEGEAN -> R.string.appearance_aegean to R.string.appearance_aegean_description
                }
                val scheme = paletteScheme(palette, dark)
                val active = palette == selected
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 76.dp)
                        .background(if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface,
                            RoundedCornerShape(14.dp))
                        .border(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                            RoundedCornerShape(14.dp))
                        .selectable(active, role = Role.RadioButton, onClick = { onSelect(palette) })
                        .padding(horizontal = 12.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    RadioButton(selected = active, onClick = null)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(name), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(description), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Row(Modifier.width(48.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                        listOf(scheme.primary, scheme.secondaryContainer, scheme.background).forEach { color ->
                            Box(Modifier.size(12.dp).background(color, CircleShape).border(1.dp, scheme.outline, CircleShape))
                        }
                    }
                }
            }
        }
        Text(stringResource(R.string.appearance_background), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Text(stringResource(R.string.appearance_background_hint), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            BackgroundStyle.entries.forEach { style ->
                val active = style == backgroundStyle
                val (name, description) = when (style) {
                    BackgroundStyle.PLAIN -> R.string.appearance_plain to R.string.appearance_plain_description
                    BackgroundStyle.ARTWORK -> R.string.appearance_artwork to R.string.appearance_artwork_description
                    BackgroundStyle.CUT_LETTER -> R.string.appearance_cut_letter to R.string.appearance_cut_letter_description
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 80.dp)
                    .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(14.dp))
                    .border(1.dp, if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(14.dp))
                    .selectable(active, role = Role.RadioButton, onClick = { onBackgroundStyleChange(style) })
                    .padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RadioButton(active, onClick = null)
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(name), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(description), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    BackgroundPreview(style)
                }
            }
        }
    }
}

@Composable
private fun BackgroundPreview(style: BackgroundStyle) {
    Box(Modifier.size(width = 60.dp, height = 52.dp).clip(RoundedCornerShape(8.dp))
        .background(MaterialTheme.colorScheme.background)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(8.dp))) {
        if (style != BackgroundStyle.PLAIN) BrandCollage(Modifier.matchParentSize(), style = style)
        Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            repeat(3) { Box(Modifier.fillMaxWidth(0.8f).height(6.dp)
                .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(2.dp))) }
        }
    }
}
