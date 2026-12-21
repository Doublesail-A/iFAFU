package cn.ifafu.ifafu.db.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import cn.ifafu.ifafu.entity.SyllabusSetting
import cn.ifafu.ifafu.schedule.Campus

@Dao
abstract class SyllabusSettingDao {
    @Query("SELECT classroom FROM new_course WHERE account=:account AND year=:year AND term=:term AND local=0")
    protected abstract fun locations(account: String, year: String, term: String): List<String>

    @Query("SELECT * FROM SyllabusSetting WHERE account=:account")
    protected abstract fun getSetting(account: String): SyllabusSetting?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    abstract fun saveSetting(syllabusSetting: SyllabusSetting)

    fun getTimetableSetting(account: String, year: String, term: String): SyllabusSetting {
        val setting = getSetting(account) ?: SyllabusSetting(account)
        setting.applyCampus(Campus.detect(locations(account, year, term)))
        return setting
    }

    @Transaction
    open fun saveDisplay(setting: SyllabusSetting) {
        // An open display editor may predate a change made by the campus picker.
        setting.campusOverride = getSetting(setting.account)?.campusOverride
        saveSetting(setting)
    }

    @Transaction
    open fun changeCampus(account: String, campus: Campus?) {
        val setting = getSetting(account) ?: SyllabusSetting(account)
        setting.campusOverride = campus?.name
        saveSetting(setting)
    }
}
