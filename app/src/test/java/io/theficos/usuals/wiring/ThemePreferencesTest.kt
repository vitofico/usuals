package io.theficos.usuals.wiring

import android.content.Context
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import io.theficos.usuals.R
import io.theficos.usuals.di.PreferenceSettingsStore
import io.theficos.usuals.di.ThemePreferences
import io.theficos.usuals.ui.theme.AppPalette
import io.theficos.usuals.ui.theme.BackgroundStyle
import io.theficos.usuals.ui.theme.paletteScheme
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class ThemePreferencesTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test fun `new installs default to Aubergine while saved Plum and unknown values retain the old appearance`() {
        val prefs = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)
        assertThat(ThemePreferences(context).palette.value).isEqualTo(AppPalette.AUBERGINE)
        assertThat(AppPalette.selectable).containsExactly(AppPalette.AUBERGINE, AppPalette.GROVE, AppPalette.TIDE, AppPalette.AEGEAN).inOrder()
        for (stored in listOf("plum", "future")) {
            prefs.edit().putString("palette", stored).commit()
            assertThat(ThemePreferences(context).palette.value).isEqualTo(AppPalette.PLUM)
            assertThat(prefs.getString("palette", null)).isEqualTo(stored)
        }
    }

    @Test fun `every selection is immediate and survives a new preferences instance`() = runTest {
        val themes = ThemePreferences(context)
        for (palette in AppPalette.entries) {
            themes.select(palette)
            assertThat(themes.palette.value).isEqualTo(palette)
            assertThat(ThemePreferences(context).palette.value).isEqualTo(palette)
            assertThat(PreferenceSettingsStore(context).load().scanLookupEnabled).isFalse()
        }
    }

    @Test fun `light widget surfaces match their application palettes`() = widgetSurfaces(false)

    @Test fun `paper collage defaults and each background persists independently of the palette`() {
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().clear().commit()
        val themes = ThemePreferences(context)
        assertThat(themes.backgroundStyle.value).isEqualTo(BackgroundStyle.ARTWORK)
        themes.selectBackground(BackgroundStyle.PLAIN)
        themes.select(AppPalette.TIDE)
        themes.select(AppPalette.PLUM)
        assertThat(themes.backgroundStyle.value).isEqualTo(BackgroundStyle.PLAIN)
        val reopened = ThemePreferences(context)
        assertThat(reopened.backgroundStyle.value).isEqualTo(BackgroundStyle.PLAIN)
        assertThat(reopened.palette.value).isEqualTo(AppPalette.PLUM)
        for (style in listOf(BackgroundStyle.CUT_LETTER, BackgroundStyle.ARTWORK)) {
            reopened.selectBackground(style)
            assertThat(ThemePreferences(context).backgroundStyle.value).isEqualTo(style)
            assertThat(ThemePreferences(context).palette.value).isEqualTo(AppPalette.PLUM)
        }
    }

    @Test fun `unknown background preferences fall back to artwork`() {
        context.getSharedPreferences("appearance", Context.MODE_PRIVATE).edit().putString("background_style", "future").commit()
        assertThat(ThemePreferences(context).backgroundStyle.value).isEqualTo(BackgroundStyle.ARTWORK)
    }

    @Test @Config(qualifiers = "night")
    fun `dark widget surfaces match their application palettes`() = widgetSurfaces(true)

    private fun widgetSurfaces(dark: Boolean) {
        for ((palette, surface, line) in listOf(
            Triple(AppPalette.AUBERGINE, R.color.widget_aubergine_surface, R.color.widget_aubergine_outline),
            Triple(AppPalette.PLUM, R.color.widget_surface, R.color.widget_outline),
            Triple(AppPalette.GROVE, R.color.widget_grove_surface, R.color.widget_grove_outline),
            Triple(AppPalette.TIDE, R.color.widget_tide_surface, R.color.widget_tide_outline),
            Triple(AppPalette.AEGEAN, R.color.widget_aegean_surface, R.color.widget_aegean_outline),
        )) {
            val scheme = paletteScheme(palette, dark)
            assertThat(context.getColor(surface)).isEqualTo(scheme.surface.toArgb())
            assertThat(context.getColor(line)).isEqualTo(scheme.outlineVariant.toArgb())
            val layout = when (palette) {
                AppPalette.AUBERGINE -> R.layout.shopping_widget_aubergine
                AppPalette.PLUM -> R.layout.shopping_widget
                AppPalette.GROVE -> R.layout.shopping_widget_grove
                AppPalette.TIDE -> R.layout.shopping_widget_tide
                AppPalette.AEGEAN -> R.layout.shopping_widget_aegean
            }
            val widget = RemoteViews(context.packageName, layout).apply(context, FrameLayout(context))
            assertThat(widget.findViewById<TextView>(R.id.widget_title).currentTextColor).isEqualTo(scheme.primary.toArgb())
            assertThat(widget.findViewById<TextView>(R.id.widget_items).currentTextColor).isEqualTo(scheme.onSurface.toArgb())
            assertThat(widget.findViewById<TextView>(R.id.widget_count).currentTextColor).isEqualTo(scheme.onSurfaceVariant.toArgb())
        }
    }
}
