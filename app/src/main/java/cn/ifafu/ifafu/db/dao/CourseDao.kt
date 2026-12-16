package cn.ifafu.ifafu.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import cn.ifafu.ifafu.bean.dto.TermOptions
import cn.ifafu.ifafu.bean.dto.Term
import cn.ifafu.ifafu.entity.NewCourse
import cn.ifafu.ifafu.entity.OptionDO
import com.blankj.utilcode.util.SPUtils

@Dao
abstract class CourseDao : BaseDao() {

    @Query("SELECT * FROM new_course WHERE id=:id")
    abstract fun getCourseById(id: Int): NewCourse?

    @Query("SELECT * FROM new_course WHERE account=:account AND year=:year AND term=:term")
    abstract fun getAllCourses(account: String, year: String, term: String): List<NewCourse>

    @Query("SELECT * FROM new_course WHERE account=:account")
    abstract fun getAllCourses(account: String): List<NewCourse>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun saveCourse(course: NewCourse)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    abstract fun saveCourses(vararg course: NewCourse)

    @Insert(onConflict = OnConflictStrategy.ABORT)
    protected abstract fun insert(course: NewCourse)

    /** All callers hold a Room transaction. IDs are global, even across accounts and terms. */
    fun insertNew(course: NewCourse) {
        while (course.id == -1 || getCourseById(course.id) != null) {
            course.id = java.util.UUID.randomUUID().hashCode()
        }
        insert(course)
    }

    @Query("SELECT DISTINCT year, term FROM new_course WHERE account=:account AND local=1")
    protected abstract fun manualTerms(account: String): List<Term>

    @Query("DELETE FROM new_course WHERE account=:account")
    abstract fun delete(account: String)

    @Query("DELETE FROM new_course WHERE id=:id")
    abstract fun deleteCourseById(id: Int)

    @Query("DELETE FROM new_course WHERE account=:account AND year=:year AND term=:term AND local=0")
    abstract fun deleteDownloaded(account: String, year: String, term: String)

    @Query("SELECT * FROM option WHERE account=:account")
    protected abstract fun getOptions(account: String): List<OptionDO>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract fun saveOption(vararg option: OptionDO)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract fun saveOption(option: OptionDO)

    @Query("DELETE FROM option WHERE account=:account")
    protected abstract fun deleteOption(account: String)

    /**
     * 保存课表选项，同时删除旧选项
     */
    fun saveOptions(list: List<Term>) {
        val account = getAccount()
        deleteOption(account)
        list.onEach {
            val option = OptionDO(year = it.year, term = it.term, account = account)
            saveOption(option)
        }
    }

    /**
     * 保存默认显示的课表选项
     */
    fun saveDefaultOptions(term: Term) {
        val sp = SPUtils.getInstance(getAccount())
        sp.put("default_year", term.year)
        sp.put("default_term", term.term)
    }

    /**
     * 获取默认显示的课表选项
     */
    fun getDefaultOptions(): Term? {
        val sp = SPUtils.getInstance(getAccount())
        val defaultYear = sp.getString("default_year")
        val defaultTerm = sp.getString("default_term")
        if (defaultYear.isEmpty() || defaultTerm.isEmpty()) {
            return null
        }
        return Term(defaultYear, defaultTerm)
    }


    /**
     * @return 不存在时返回null
     */
    fun getOptions(): TermOptions? {
        val account = getAccount()
        val o = (getOptions(account).map { Term(it.year, it.term) } + manualTerms(account)).distinct()
        if (o.isEmpty()) return null

        val options = o.sortedWith { o1, o2 ->
            o2.year.compareTo(o1.year).let {
                if (it == 0) {
                    o1.term.compareTo(o2.term)
                } else {
                    it
                }
            }
        }
        return TermOptions(getDefaultOptions()?.takeIf { it in options } ?: options.first(), options)
    }

}