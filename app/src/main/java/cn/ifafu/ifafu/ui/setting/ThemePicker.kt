package cn.ifafu.ifafu.ui.setting

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.graphics.ColorUtils
import cn.ifafu.ifafu.R
import cn.ifafu.ifafu.databinding.SettingActivityBinding
import cn.ifafu.ifafu.entity.GlobalSetting
import cn.ifafu.ifafu.util.ThemePreferences
import com.google.android.material.R.attr
import com.google.android.material.color.MaterialColors
import com.google.android.material.textview.MaterialTextView
import kotlin.math.roundToInt

internal class ThemePicker(private val binding: SettingActivityBinding) {
    private val context = binding.root.context
    private fun dp(n: Int) = (n * context.resources.displayMetrics.density).roundToInt()
    private fun Context.color(id: Int) = MaterialColors.getColor(this, id, "theme picker")

    fun show(selected: Int, select: (Int) -> Unit) {
        binding.tvThemeValue.text = ThemePreferences.label(selected)
        listOf(binding.paletteGrid to ThemePreferences.presets.map { it.id },
            binding.themeGrid to ThemePreferences.dynamicModes.keys.toList()).forEach { (grid, modes) ->
            grid.removeAllViews()
            modes.chunked(3).forEach { group ->
                val row = LinearLayout(context).apply { isBaselineAligned = false }
                group.forEach { mode ->
                    val tile = tile(mode, mode == selected).apply {
                        setOnClickListener { select(mode) }
                    }
                    row.addView(tile, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f).apply {
                        setMargins(dp(4), dp(4), dp(4), dp(4))
                    })
                }
                grid.addView(row, MATCH_PARENT, WRAP_CONTENT)
            }
        }
    }

    private fun tile(mode: Int, checked: Boolean): View {
        val preset = ThemePreferences.preset(mode)
        val preview = preset?.let { ContextThemeWrapper(context, it.style) } ?: context
        val primary = preview.color(attr.colorPrimary)
        val ink = preview.color(if (checked) attr.colorOnPrimaryContainer else attr.colorOnSurface)
        val card = FrameLayout(context).apply {
            isFocusable = true
            isSelected = checked
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = ThemePreferences.label(mode)
            val fill = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(preview.color(if (checked) attr.colorPrimaryContainer else attr.colorSurfaceContainer))
            }
            background = RippleDrawable(ColorStateList.valueOf(ColorUtils.setAlphaComponent(primary, 44)), fill, null)
        }
        val stack = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            setPadding(dp(2), dp(14), dp(2), dp(12))
        }
        val size = if (preset == null) dp(30) else dp(if (context.resources.configuration.screenWidthDp < 360) 44 else 50)
        val swatch = if (preset != null) Swatch(context, primary, preview.color(attr.colorSecondaryContainer),
            preview.color(attr.colorTertiaryContainer)) else AppCompatImageView(context).apply {
            setImageResource(when (mode) {
                GlobalSetting.THEME_COURSE -> R.drawable.ic_m3_schedule
                GlobalSetting.THEME_WALLPAPER -> R.drawable.ic_m3_image
                else -> R.drawable.ic_m3_palette
            })
            setColorFilter(primary)
        }
        stack.addView(swatch, size, size)
        stack.addView(MaterialTextView(context).apply {
            text = ThemePreferences.label(mode)
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(ink)
            setPadding(0, dp(7), 0, 0)
        }, MATCH_PARENT, WRAP_CONTENT)
        card.addView(stack, MATCH_PARENT, WRAP_CONTENT)
        if (checked) card.addView(AppCompatImageView(context).apply {
            setImageResource(R.drawable.ic_m3_check)
            setColorFilter(preview.color(attr.colorOnPrimary))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(primary) }
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }, FrameLayout.LayoutParams(dp(20), dp(20), Gravity.TOP or Gravity.END).apply {
            marginEnd = dp(5)
            topMargin = dp(5)
        })
        return card
    }

    private class Swatch(context: Context, private val primary: Int, private val left: Int,
                         private val right: Int) : View(context) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val circle = RectF()

        override fun onDraw(canvas: Canvas) {
            circle.set(0f, 0f, width.toFloat(), height.toFloat())
            paint.color = left
            canvas.drawOval(circle, paint)
            paint.color = right
            canvas.drawArc(circle, 0f, 90f, true, paint)
            paint.color = primary
            canvas.drawArc(circle, 180f, 180f, true, paint)
        }
    }
}
