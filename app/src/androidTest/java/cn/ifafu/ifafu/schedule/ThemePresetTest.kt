package cn.ifafu.ifafu.schedule

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import cn.ifafu.ifafu.databinding.SettingActivityBinding
import cn.ifafu.ifafu.ui.setting.ThemePicker
import cn.ifafu.ifafu.ui.widget.ScheduleWidget
import cn.ifafu.ifafu.util.ThemePreferences
import com.google.android.material.R.attr
import android.util.TypedValue
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.roundToInt

@RunWith(AndroidJUnit4::class)
class ThemePresetTest {
    private val ins = InstrumentationRegistry.getInstrumentation()
    private val ctx = ins.targetContext

    @Test fun everyPaletteHasMatchingWidgetAndLegibleTextDayAndNight() {
        val saved = ThemePreferences.getTheme(ctx)
        try {
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                val base = ctx.createConfigurationContext(Configuration(ctx.resources.configuration).apply {
                    uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                })
                val colors = mutableSetOf<Int>()
                for (preset in ThemePreferences.presets) {
                    val theme = ContextThemeWrapper(base, preset.style)
                    fun color(id: Int): Int {
                        val value = TypedValue()
                        check(theme.theme.resolveAttribute(id, value, true))
                        return value.data
                    }
                    colors.add(color(attr.colorPrimary))
                    for ((text, bg) in listOf(attr.colorOnPrimary to attr.colorPrimary,
                        attr.colorOnPrimaryContainer to attr.colorPrimaryContainer,
                        attr.colorOnSecondaryContainer to attr.colorSecondaryContainer,
                        attr.colorOnTertiaryContainer to attr.colorTertiaryContainer,
                        attr.colorOnSurface to attr.colorSurface, attr.colorOnSurfaceVariant to attr.colorSurfaceContainer,
                        attr.colorPrimary to attr.colorSurface)) {
                        assertTrue(preset.label, ColorUtils.calculateContrast(color(text), color(bg)) >= 4.5)
                    }
                    ThemePreferences.setTheme(ctx, preset.id)
                    assertEquals(preset.id, ThemePreferences.getTheme(base))
                    val widget = ScheduleWidget.palette(base, emptyList(), 0)
                    assertEquals(color(attr.colorPrimary), widget.accent)
                    assertEquals(color(attr.colorSurface), widget.card)
                }
                assertEquals(9, colors.size)
            }
        } finally {
            ThemePreferences.setTheme(ctx, saved)
        }
    }

    @Test fun pickerShowsSelectablePalettesAndDynamicSourcesOnNarrowScreens() = ins.runOnMainSync {
        for ((width, night) in listOf(384 to Configuration.UI_MODE_NIGHT_NO, 320 to Configuration.UI_MODE_NIGHT_YES)) {
            val config = Configuration(ctx.resources.configuration).apply {
                screenWidthDp = width
                uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
            }
            val selected = ThemePreferences.presets[if (width == 384) 0 else 6]
            val theme = ContextThemeWrapper(ctx.createConfigurationContext(config), selected.style)
            val b = SettingActivityBinding.inflate(LayoutInflater.from(theme))
            val taps = mutableListOf<Int>()
            ThemePicker(b).show(selected.id) { taps.add(it) }
            assertEquals(selected.label, b.tvThemeValue.text.toString())
            val w = (width * theme.resources.displayMetrics.density).roundToInt()
            val h = (765 * theme.resources.displayMetrics.density).roundToInt()
            b.root.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
            b.root.layout(0, 0, w, h)
            var checked = 0
            for (group in listOf(b.paletteGrid, b.themeGrid)) {
                for (row in 0 until group.childCount) {
                    val line = group.getChildAt(row) as LinearLayout
                    for (i in 0 until line.childCount) {
                        val tile = line.getChildAt(i)
                        assertTrue(tile.width > 0 && tile.height > 0)
                        assertTrue(tile.performClick())
                        if (tile.isSelected) checked++
                    }
                }
            }
            assertEquals(1, checked)
            assertEquals(ThemePreferences.presets.map { it.id } + ThemePreferences.dynamicModes.keys, taps)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            b.root.draw(Canvas(bitmap))
            File(ctx.getExternalFilesDir(null), "eval-theme" + width + ".png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }
}
