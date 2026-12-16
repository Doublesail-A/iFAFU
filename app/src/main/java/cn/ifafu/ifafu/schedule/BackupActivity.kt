package cn.ifafu.ifafu.schedule

import android.os.Bundle
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isInvisible
import androidx.lifecycle.lifecycleScope
import cn.ifafu.ifafu.databinding.BackupActivityBinding
import cn.ifafu.ifafu.ui.common.BaseActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import dagger.hilt.android.AndroidEntryPoint
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.*

@AndroidEntryPoint
class BackupActivity : BaseActivity() {
    @Inject lateinit var repository: ManualBackupRepository
    @Inject lateinit var schedule: ScheduleRepository
    private lateinit var binding: BackupActivityBinding
    private lateinit var user: String

    private val exportFile = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) work({
            val json = snapshot()
            val stream = contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
            stream.use { it.write(json.toByteArray()) }
        }) { showToast("已导出备份文件") }
    }
    private val importFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work({
            val stream = contentResolver.openInputStream(uri) ?: throw IOException()
            BackupJson.decode(BackupJson.read(stream), user)
        }, ::confirm)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = BackupActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setLightUiBar()
        user = runCatching { repository.account() }.getOrNull() ?: run { finish(); return }
        val prefs = getSharedPreferences("backup_" + ScheduleEvents.key(user), MODE_PRIVATE)
        binding.toolbar.setNavigationOnClickListener { finish() }
        binding.exportFile.setOnClickListener { exportFile.launch("iFAFU-" + java.time.LocalDate.now() + ".json") }
        binding.importFile.setOnClickListener { importFile.launch(arrayOf("*/*")) }
        binding.directory.setText(prefs.getString("directory", ""))
        binding.username.setText(prefs.getString("username", ""))
        fun connect(): BackupDav? {
            val url = binding.directory.text.toString().trim()
            val username = binding.username.text.toString().trim()
            return try {
                BackupDav(url, username, binding.password.text.toString()).also {
                    prefs.edit().putString("directory", url).putString("username", username).apply()
                }
            } catch (_: IllegalArgumentException) {
                showToast("请填写 HTTPS 目录地址、用户名和应用密码")
                null
            }
        }
        binding.upload.setOnClickListener {
            val dav = connect() ?: return@setOnClickListener
            work({ dav.upload(snapshot()) }) { showToast("备份已上传") }
        }
        binding.restore.setOnClickListener {
            val dav = connect() ?: return@setOnClickListener
            work({ dav.list() }) { names ->
                if (names.isEmpty()) showToast("这个目录中还没有 iFAFU 备份")
                else MaterialAlertDialogBuilder(this).setTitle("选择备份")
                    .setItems(names.toTypedArray()) { _, index ->
                        work({ BackupJson.decode(dav.download(names[index]), user) }, ::confirm)
                    }.setNegativeButton("取消", null).show()
            }
        }
    }

    private suspend fun snapshot(): String {
        val data = repository.snapshot()
        require(data.account == user) { "账号已切换，请重新打开备份页面" }
        require(data.size > 0) { "还没有可备份的日程或手动课程" }
        return BackupJson.encode(data)
    }

    private fun confirm(data: ManualBackup) {
        MaterialAlertDialogBuilder(this).setTitle("合并到当前账号？")
            .setMessage(data.summary + "\n\n相同的记录将跳过，保留本机已有内容。")
            .setNegativeButton("取消", null).setPositiveButton("合并") { _, _ ->
                work({ repository.merge(data) }) { added ->
                    schedule.refresh()
                    showToast("已导入 " + added + " 项，跳过 " + (data.size - added) + " 项")
                }
            }.show()
    }

    private fun <T> work(action: suspend () -> T, complete: (T) -> Unit) {
        fun busy(value: Boolean) {
            binding.progress.isInvisible = !value
            listOf(binding.exportFile, binding.importFile, binding.upload, binding.restore).forEach { it.isEnabled = !value }
        }
        lifecycleScope.launch {
            busy(true)
            try {
                val result = withContext(Dispatchers.IO) {
                    require(repository.account() == user) { "账号已切换，请重新打开备份页面" }
                    action()
                }
                complete(result)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val message = e.message.orEmpty()
                showToast(if ((message.firstOrNull()?.code ?: 0) in 0x4e00..0x9fff || message.startsWith("WebDAV ")) message
                    else "操作失败，请检查文件、网络和访问权限")
            } finally { busy(false) }
        }
    }
}
