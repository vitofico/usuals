package io.theficos.usuals.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.lerp
import com.google.common.truth.Truth.assertWithMessage
import io.theficos.usuals.model.ListColor
import org.junit.Test
import io.theficos.usuals.smart.Category

class ThemeContrastTest {
    private fun ratio(a: Color, b: Color): Float =
        (maxOf(a.luminance(), b.luminance()) + 0.05f) / (minOf(a.luminance(), b.luminance()) + 0.05f)

    @Test fun `every palette keeps light and dark content readable`() {
        for (palette in AppPalette.entries) for (dark in listOf(false, true)) {
            val name = "${palette.id}/${if (dark) "dark" else "light"}"
            val scheme = paletteScheme(palette, dark)
            val textPairs = listOf(
                scheme.onBackground to scheme.background,
                scheme.onSurface to scheme.surface,
                scheme.onSurfaceVariant to scheme.surface,
                scheme.onSurfaceVariant to scheme.surfaceVariant,
                scheme.onSurfaceVariant to scheme.background,
                scheme.primary to scheme.background,
                scheme.onSurfaceVariant to scheme.primaryContainer,
                scheme.onPrimary to scheme.primary,
                scheme.onSecondary to scheme.secondary,
                scheme.secondary to scheme.background,
                scheme.secondary to scheme.surface,
                scheme.onTertiary to scheme.tertiary,
                scheme.onPrimaryContainer to scheme.primaryContainer,
                scheme.onSecondaryContainer to scheme.secondaryContainer,
                scheme.onTertiaryContainer to scheme.tertiaryContainer,
                scheme.onErrorContainer to scheme.errorContainer,
                scheme.error to scheme.surface,
            )
            textPairs.forEachIndexed { i, (text, surface) ->
                assertWithMessage("%s text pair %s", name, i).that(ratio(text, surface).toDouble()).isAtLeast(4.5)
            }
            for (category in Category.entries) {
                val accent = categoryAccent(category, dark)
                val surface = accent.copy(alpha = 0.08f).compositeOver(scheme.background)
                assertWithMessage("%s category %s", name, category)
                    .that(ratio(accent, surface).toDouble()).isAtLeast(3.0)
            }
            for (surface in listOf(scheme.background, scheme.surface, scheme.surfaceContainerLow)) {
                assertWithMessage("%s allergen caution", name).that(ratio(cautionColor(dark), surface).toDouble()).isAtLeast(4.5)
            }
            assertWithMessage("%s control outlines", name)
                .that(ratio(scheme.outline, scheme.surface).toDouble()).isAtLeast(3.0)
            assertWithMessage("%s checked control fill", name)
                .that(ratio(scheme.primary, scheme.surface).toDouble()).isAtLeast(3.0)
        }
    }

    @Test fun `every grade glyph is readable on its fill`() {
        for (shade in GradeShade.entries) {
            assertWithMessage("grade %s", shade).that(ratio(shade.glyph, shade.fill).toDouble()).isAtLeast(4.5)
        }
    }

    @Test fun `ambient artwork preserves exposed labels and actions in every scheme`() {
        for (palette in AppPalette.entries) for (dark in listOf(false, true)) for (style in ARTWORK_STYLES) {
            val scheme = paletteScheme(palette, dark)
            val layers = collageLayers(scheme, style).map { it.second }
            val opacity = if (style == BackgroundStyle.ARTWORK) AmbientCollageOpacity else CutLetterBackdropOpacity
            // Muted metadata uses an opaque ambientLabelBacking, checked against background above.
            for ((index, layer) in layers.withIndex()) {
                val pigment = lerp(scheme.surface, layer, AmbientPigmentStrength)
                val ground = pigment.copy(alpha = opacity).compositeOver(scheme.background)
                for (text in listOf(scheme.onBackground, scheme.primary)) {
                    assertWithMessage("%s/%s/%s ambient layer %s text", palette, dark, style, index)
                        .that(ratio(text, ground).toDouble()).isAtLeast(4.5)
                }
            }
        }
    }

    @Test fun `paper collage preserves list heading contrast where artwork overlaps`() {
        for (palette in AppPalette.entries) for (dark in listOf(false, true)) {
            val scheme = paletteScheme(palette, dark)
            val pigments = collageLayers(scheme, BackgroundStyle.ARTWORK)
                .map { (_, color) -> lerp(scheme.surface, color, AmbientPigmentStrength) }
            val grounds = listOf(scheme.background) + pigments.map {
                it.copy(alpha = AmbientCollageOpacity).compositeOver(scheme.background)
            }
            for (ground in grounds) for (pigment in pigments) {
                val header = pigment.copy(alpha = AmbientCollageOpacity).compositeOver(ground)
                assertWithMessage("%s/%s list chooser over the paper artwork", palette, dark)
                    .that(ratio(scheme.onSurface, header).toDouble()).isAtLeast(4.5)
            }
        }
    }

    @Test fun `cut letter keeps the title and chooser readable on their opaque ground`() {
        for (palette in AppPalette.entries) for (dark in listOf(false, true)) {
            val scheme = paletteScheme(palette, dark)
            val foregrounds = listOf(scheme.onSurface, scheme.onSurfaceVariant) +
                (listOf(null) + ListColor.entries).map { listAccent(it, scheme) }
            for (foreground in foregrounds) {
                assertWithMessage("%s/%s cut letter list title and chooser", palette, dark)
                    .that(ratio(foreground, scheme.background).toDouble()).isAtLeast(4.5)
            }
        }
    }

    private companion object {
        val ARTWORK_STYLES = listOf(BackgroundStyle.ARTWORK, BackgroundStyle.CUT_LETTER)
    }
}
