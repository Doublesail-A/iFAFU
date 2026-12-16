package cn.ifafu.ifafu.ui.activity

import android.content.Intent
import android.os.Bundle
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.lifecycleScope
import cn.ifafu.ifafu.constant.Constants
import cn.ifafu.ifafu.db.dao.UserDao
import cn.ifafu.ifafu.ui.common.BaseActivity
import cn.ifafu.ifafu.ui.examlist.ExamListActivity
import cn.ifafu.ifafu.ui.login.LoginActivity
import cn.ifafu.ifafu.ui.main.MainActivity
import cn.ifafu.ifafu.ui.timetable.TimetableActivity
import cn.ifafu.ifafu.ui.widget.ScheduleWidget
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

/** Routing stays behind Android's launch screen; there is no second splash layout. */
@AndroidEntryPoint
class SplashActivity : BaseActivity() {
    @Inject lateinit var userDao: UserDao

    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        splash.setKeepOnScreenCondition { true }
        lifecycleScope.launch {
            val user = withContext(Dispatchers.IO) { userDao.getUsingUser() }
            val destination = if (user == null) LoginActivity::class.java else when (intent.getIntExtra("from", -1)) {
                Constants.ACTIVITY_SYLLABUS, Constants.SYLLABUS_WIDGET -> TimetableActivity::class.java
                Constants.ACTIVITY_EXAM -> ExamListActivity::class.java
                else -> MainActivity::class.java
            }
            val widget = user != null && (destination == TimetableActivity::class.java ||
                destination == ExamListActivity::class.java || intent.data?.host == "widget")
            val target = Intent(this@SplashActivity, if (widget) MainActivity::class.java else destination)
                .putExtra(Constants.EXTRA_ORIGIN, Constants.ACTIVITY_SPLASH)
            if (widget) target.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(ScheduleWidget.EXTRA_TARGET, intent.getIntExtra("from", -1))
                .putExtra(ScheduleWidget.EXTRA_EVENT, intent.getStringExtra(ScheduleWidget.EXTRA_EVENT))
            startActivity(target)
            overridePendingTransition(0, 0)
            finish()
        }
    }
}
