package cn.ifafu.ifafu.ui.timetable

import android.net.Uri
import androidx.lifecycle.*
import cn.ifafu.ifafu.annotation.GetCourseStrategy
import cn.ifafu.ifafu.bean.dto.Term
import cn.ifafu.ifafu.bean.dto.TermOptions
import cn.ifafu.ifafu.bean.vo.*
import cn.ifafu.ifafu.entity.NewCourse
import cn.ifafu.ifafu.entity.SyllabusSetting
import cn.ifafu.ifafu.repository.TimetableRepository
import cn.ifafu.ifafu.ui.common.BaseViewModel
import cn.ifafu.ifafu.ui.view.timetable.TimetableItem
import cn.ifafu.ifafu.util.addLivedata
import cn.ifafu.ifafu.util.TimetableWallpaper
import cn.ifafu.ifafu.util.CourseSchedule
import com.blankj.utilcode.util.Utils
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import timber.log.Timber
import java.io.File
import javax.inject.Inject

@HiltViewModel
class TimetableViewModel @Inject constructor(
    private val agendas: cn.ifafu.ifafu.schedule.AgendaRepository,
    private val repository: TimetableRepository
) : BaseViewModel() {

    /**
     * 正在显示的学年学期
     */
    private var requestedScope: String? = null
    private var knownOptions: TermOptions? = null
    private var userSelected = false

    fun focusWidget(scope: String) {
        requestedScope = scope
        userSelected = false
        knownOptions?.let(::showOptions)
    }

    private fun showOptions(options: TermOptions) {
        knownOptions = options
        val account = agendas.account()
        val selected = if (userSelected) showingYearTerm.value ?: options.selected else {
            val scope = requestedScope
            options.options.firstOrNull { scope != null &&
                cn.ifafu.ifafu.schedule.ScheduleEvents.key(account + "|" + it.year + "|" + it.term) == scope
            } ?: options.selected
        }
        if (showingYearTerm.value != selected) showingYearTerm.value = selected
        updateTimetablePreviews(TermOptions(selected, options.options))
    }

    private val showingYearTerm = MutableLiveData<Term>()

    /**
     * 开学日期，用于计算`当前周`和`课表的日期栏`
     * 监听[showingYearTerm]来切换开学日期
     */
    val openingDay = MutableLiveData<OpeningDayVO>()
    private var timetableJob: Job? = null

    val timetablePreviews = MutableLiveData<Resource<List<TimetablePreviewSource>>>()

    /**
     * 当前课表
     * 与[showingYearTerm]关联，随着其改变而改变
     */
    val timetableVO = MediatorLiveData<Resource<TimetableVO>>()
        .addLivedata(showingYearTerm) { ops ->
            if (ops == null) return@addLivedata
            updateTimetable(ops.year, ops.term, GetCourseStrategy.NETWORK_IF_LOCAL_EMPTY)
        }


    /**
     * 课表设置
     */
    val timetableSetting = MutableLiveData<SyllabusSetting>()

    val background = MutableLiveData<Uri?>()
    val nextCourseSeed = MutableLiveData<Int>()

    fun refreshCourseThemeSeed() {
        val opening = openingDay.value ?: return
        if (!opening.isCurrentTerm) return
        val setting = timetableSetting.value ?: return
        val timetable = (timetableVO.value as? Resource.Success)?.data ?: return
        val courses = timetable.data.flatten().mapNotNull { it.tag as? NewCourse }.distinct()
        val next = CourseSchedule.nextCourse(courses, opening.getOpeningDay(), setting) ?: return
        nextCourseSeed.value = CourseColorPalette.forCourses(Utils.getApp(), courses.map { it.name })
            .seedFor(next.name)
    }

    val agendaItems = MutableLiveData<List<cn.ifafu.ifafu.entity.AgendaItem>>()
    private var agendaJob: Job? = null
    fun refreshAgenda() {
        agendaJob?.cancel()
        val account = agendas.account()
        agendaJob = viewModelScope.launch { agendas.observe(account).collect { agendaItems.value = it } }
    }
    val message = MutableLiveData<String>()

    init {
        refreshAgenda()
        viewModelScope.launch {
            updateBackground()
            repository.getTermOptionsResource()
                .flowOn(Dispatchers.IO)
                .catch { e -> Timber.e(e, "初始化课表失败") }
                .collect { options ->
                    Timber.d("Options: $options")
                    showOptions(options)
                }
        }
    }

    /**
     * 从网络获取课表
     */
    fun updateSyllabusFromNet() {
        val ops = showingYearTerm.value ?: return
        updateTimetable(ops.year, ops.term, GetCourseStrategy.NETWORK, true)
    }

    private fun updateTimetable(
        year: String,
        term: String,
        @GetCourseStrategy strategy: Int,
        showLoading: Boolean = false
    ) {
        timetableJob?.cancel()
        timetableJob = viewModelScope.launch {
            var networkFailed = false
            if (showLoading) {
                timetableVO.postValue(Resource.Loading())
            }
            repository.getCoursesFlow(year, term, strategy)
                .flowOn(Dispatchers.IO)
                .map { TimetableVO.create(it) }
                .catch { e ->
                    if (e is CancellationException) throw e
                    networkFailed = true
                    val failure = e.errorMessage("查询课表失败")
                    message.value = failure
                    val local = repository.getCourses(year, term, GetCourseStrategy.LOCAL)
                    emit(TimetableVO.create(local))
                }
                .collectLatest {
                    val selected = showingYearTerm.value
                    if (selected?.year != year || selected.term != term) return@collectLatest
                    val setting = repository.getTimetableSetting(year, term)
                    if (timetableSetting.value != setting) timetableSetting.value = setting
                    val opening = repository.getOpeningDay(year, term)
                    if (openingDay.value != opening) openingDay.value = opening
                    if (showLoading && !networkFailed) {
                        message.postValue("课表刷新成功")
                    }
                    timetableVO.postValue(Resource.Success(it))
                }
        }
    }

    /**
     * 切换学期
     */
    fun switchOption(year: String, term: String) {
        userSelected = true
        showingYearTerm.value = Term(year, term)
    }

    /**
     * 更新课表。用于修改课程后刷新课表
     */
    fun updateTimetableLocal() {
        showingYearTerm.value = showingYearTerm.value
    }

    /**
     * 更新课表设置
     */
    fun updateTimetableSetting() {
        viewModelScope.launch {
            val scope = showingYearTerm.value ?: return@launch
            val setting = repository.getTimetableSetting(scope.year, scope.term)
            if (scope == showingYearTerm.value && timetableSetting.value != setting) timetableSetting.value = setting
        }
    }

    /**
     * 当[Uri]相同时，调用[android.widget.ImageView.setImageURI]不重绘
     * 背景，则需要先emit null，将ImageView中的Uri设置为null，再设置Uri
     */
    fun updateBackground() {
        viewModelScope.launch {
            val image = TimetableWallpaper.file(Utils.getApp())
            background.value = null
            if (image.exists()) {
                background.value = Uri.fromFile(image)
            }
        }
    }

    /**
     * 重置背景
     */
    fun resetBackground() {
        viewModelScope.launch {
            TimetableWallpaper.clear(Utils.getApp())
            background.value = null
        }
    }

    private fun updateTimetablePreviews(termOptions: TermOptions) {
        viewModelScope.launch {
            val selected = termOptions.selected
            val vos = termOptions.options.map { op ->
                val year = op.year
                val term = op.term
                getTimePreviewSource(year, term).apply {
                    this.selected = (year == selected.year && term == selected.term)
                }
            }
            timetablePreviews.postValue(Resource.Success(vos))
        }
    }

    private fun getTimePreviewSource(year: String, term: String): TimetablePreviewSource {
        return TimetablePreviewSource(year, term, viewModelScope.async(Dispatchers.IO) {
            repository.getCoursesFlow(year, term, GetCourseStrategy.NETWORK_IF_LOCAL_EMPTY)
                .filter { it.isNotEmpty() }
                .map { it.findFirstWeekHasCourse() }
                .catch { }
                .firstOrNull() ?: emptyList()
        })
    }

    private fun List<NewCourse>.findFirstWeekHasCourse(): List<TimetableItem> {
        var firstHaveCourseWeek = Int.MAX_VALUE
        for (course in this) {
            val first = course.weeks.firstOrNull() ?: continue
            if (firstHaveCourseWeek > first) {
                firstHaveCourseWeek = first
            }
        }
        return this.filter { it.weeks.contains(firstHaveCourseWeek) }
            .map { it.toTimetableItem() }
    }


}
