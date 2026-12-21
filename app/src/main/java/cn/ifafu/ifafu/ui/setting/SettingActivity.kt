package cn.ifafu.ifafu.ui.setting

import android.os.Bundle
import androidx.activity.viewModels
import cn.ifafu.ifafu.databinding.SettingActivityBinding
import cn.ifafu.ifafu.entity.GlobalSetting
import cn.ifafu.ifafu.ui.common.BaseActivity
import cn.ifafu.ifafu.util.ThemePreferences
import cn.ifafu.ifafu.util.TimetableWallpaper
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class SettingActivity : BaseActivity() {
    private val viewModel: SettingViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = SettingActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setLightUiBar()
        binding.tbSetting.setNavigationOnClickListener { finish() }
        bindCampusPicker(binding.campusPicker)
        ThemePicker(binding).show(ThemePreferences.getTheme(this)) { mode ->
            if (mode == GlobalSetting.THEME_WALLPAPER && !TimetableWallpaper.file(this).exists()) {
                showToast("请先在课程表中选择背景图片")
            } else if (mode != ThemePreferences.getTheme(this)) {
                viewModel.selectTheme(mode)
                recreate()
            }
        }
    }
}
