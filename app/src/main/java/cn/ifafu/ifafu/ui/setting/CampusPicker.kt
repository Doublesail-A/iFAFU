package cn.ifafu.ifafu.ui.setting

import android.app.Activity
import androidx.activity.viewModels
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import cn.ifafu.ifafu.databinding.CampusPickerBinding
import cn.ifafu.ifafu.entity.SyllabusSetting
import cn.ifafu.ifafu.repository.TimetableRepository
import cn.ifafu.ifafu.schedule.Campus
import cn.ifafu.ifafu.ui.common.BaseActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CampusViewModel @Inject constructor(
    private val repository: TimetableRepository,
    private val state: SavedStateHandle
) : ViewModel() {
    val setting = MutableLiveData<SyllabusSetting>()
    var changed = false
        private set

    fun refresh() {
        viewModelScope.launch {
            setting.value = repository.getTimetableSetting(state["year"], state["term"])
        }
    }

    fun select(account: String, choice: Campus?) {
        viewModelScope.launch {
            try {
                repository.changeCampus(account, choice)
                changed = true
            } catch (_: IllegalArgumentException) {
                // A picker left open across an account change must not edit another account.
            }
            refresh()
        }
    }
}

internal fun BaseActivity.bindCampusPicker(binding: CampusPickerBinding) {
    val model: CampusViewModel by viewModels()
    binding.root.isEnabled = false
    model.setting.observe(this) { setting ->
        if (model.changed) setResult(Activity.RESULT_OK)
        val manual = Campus.fromPreference(setting.campusOverride)
        val detected = setting.detectedCampus
        val effective = manual ?: detected ?: Campus.CANGSHAN
        val source = when {
            manual != null -> "手动"
            detected != null -> "自动识别"
            else -> "暂用"
        }
        val first = setting.getBeginTimeText()[1]
        binding.campusValue.text = source + " · " + effective.label + " · " + first + " 上课"
        binding.root.isEnabled = setting.account.isNotBlank()
        binding.root.setOnClickListener {
            val choices = listOf(null, Campus.CANGSHAN, Campus.UNIVERSITY_TOWN)
            val labels = arrayOf(
                "自动识别 · " + (detected?.label ?: "暂无明确地点"),
                "仓山校区 · 08:00 上课",
                "大学城校区 · 08:20 上课"
            )
            MaterialAlertDialogBuilder(this)
                .setTitle("上课校区")
                .setSingleChoiceItems(labels, choices.indexOf(manual)) { dialog, index ->
                    dialog.dismiss()
                    val choice = choices[index]
                    if (choice != manual) model.select(setting.account, choice)
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }
    model.refresh()
}
