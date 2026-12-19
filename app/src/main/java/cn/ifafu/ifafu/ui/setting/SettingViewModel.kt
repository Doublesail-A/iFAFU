package cn.ifafu.ifafu.ui.setting

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.ifafu.ifafu.repository.GlobalSettingRepository
import cn.ifafu.ifafu.util.ThemePreferences
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

@HiltViewModel
class SettingViewModel @Inject constructor(
    private val repository: GlobalSettingRepository,
    @ApplicationContext private val appContext: Context
) : ViewModel() {
    private val saving = Mutex()

    fun selectTheme(theme: Int) {
        ThemePreferences.setTheme(appContext, theme)
        viewModelScope.launch {
            saving.withLock {
                val settings = repository.get()
                settings.theme = ThemePreferences.getTheme(appContext)
                repository.save(settings)
            }
        }
    }
}
