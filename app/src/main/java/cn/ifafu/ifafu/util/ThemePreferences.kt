package cn.ifafu.ifafu.util

import android.content.Context
import androidx.annotation.StyleRes
import cn.ifafu.ifafu.R
import cn.ifafu.ifafu.entity.GlobalSetting

/** Small synchronous mirror of the account setting used before an Activity inflates its UI. */
object ThemePreferences {

    private const val PREFS = "material_you_theme"
    private const val KEY_MODE = "mode"
    private const val KEY_COURSE_SEED = "course_seed"
    private const val KEY_WALLPAPER_SEED = "wallpaper_seed"
    private const val KEY_COURSE_DEFAULT_MIGRATED = "course_default_migrated_v2"
    private const val DEFAULT_COURSE_SEED = 0xFF6750A4.toInt()

    data class Preset(val id: Int, val label: String, @StyleRes val style: Int)

    val presets = listOf(
        Preset(GlobalSetting.THEME_GREEN, "林间绿", R.style.AppTheme_Forest),
        Preset(GlobalSetting.THEME_BLUE, "晴空蓝", R.style.AppTheme_Sky),
        Preset(GlobalSetting.THEME_ROSE, "春樱粉", R.style.AppTheme_Blossom),
        Preset(6, "柠檬黄", R.style.AppTheme_Lemon),
        Preset(7, "晚霞橙", R.style.AppTheme_Sunset),
        Preset(8, "蔷薇红", R.style.AppTheme_Rose),
        Preset(9, "藤花紫", R.style.AppTheme_Wisteria),
        Preset(10, "海岸金", R.style.AppTheme_Coast),
        Preset(11, "月影灰", R.style.AppTheme_Moon)
    )

    val dynamicModes = linkedMapOf(
        GlobalSetting.THEME_COURSE to "下一节课",
        GlobalSetting.THEME_WALLPAPER to "课表背景",
        GlobalSetting.THEME_SYSTEM to "系统壁纸"
    )

    fun preset(mode: Int): Preset? = presets.firstOrNull { it.id == mode }
    private fun valid(mode: Int) = mode in dynamicModes || preset(mode) != null

    fun getTheme(context: Context): Int {
        val preferences = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!preferences.getBoolean(KEY_COURSE_DEFAULT_MIGRATED, false)) {
            preferences.edit()
                .putInt(KEY_MODE, GlobalSetting.THEME_COURSE)
                .putBoolean(KEY_COURSE_DEFAULT_MIGRATED, true)
                .apply()
            return GlobalSetting.THEME_COURSE
        }
        val value = preferences
            .getInt(KEY_MODE, GlobalSetting.THEME_COURSE)
        return if (valid(value)) value else GlobalSetting.THEME_SYSTEM
    }

    fun setTheme(context: Context, theme: Int) {
        val value = if (valid(theme)) theme else GlobalSetting.THEME_COURSE
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_MODE, value)
            .apply()
        cn.ifafu.ifafu.ui.widget.ScheduleWidget.requestUpdate(context)
    }

    fun label(theme: Int) = preset(theme)?.label ?: dynamicModes[theme].orEmpty()

    fun getCourseSeed(context: Context): Int = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getInt(KEY_COURSE_SEED, DEFAULT_COURSE_SEED)

    fun getWallpaperSeed(context: Context): Int = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        .getInt(KEY_WALLPAPER_SEED, DEFAULT_COURSE_SEED)

    fun setWallpaperSeed(context: Context, seed: Int) {
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putInt(KEY_WALLPAPER_SEED, seed).apply()
        cn.ifafu.ifafu.ui.widget.ScheduleWidget.requestUpdate(context)
    }

    /** Returns true only when a new seed was persisted. */
    fun setCourseSeed(context: Context, seed: Int): Boolean {
        if (getCourseSeed(context) == seed) return false
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putInt(KEY_COURSE_SEED, seed)
            .apply()
        cn.ifafu.ifafu.ui.widget.ScheduleWidget.requestUpdate(context)
        return true
    }
}
