package cn.ifafu.ifafu.ui.comment

import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import cn.ifafu.ifafu.R
import cn.ifafu.ifafu.ui.common.BaseActivity
import cn.ifafu.ifafu.bean.vo.Resource
import cn.ifafu.ifafu.databinding.CommentActivityBinding
import cn.ifafu.ifafu.ui.web.WebActivity
import com.blankj.utilcode.util.SPUtils
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class CommentActivity : BaseActivity() {

    private val mViewModel by viewModels<CommentViewModel>()

    private val mAdapter = CommentAdapter { item ->
        mViewModel.click(item)
    }

    companion object {
        private val REQUEST_COMMENT_ITEM = 1001
    }

    private lateinit var binding: CommentActivityBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = CommentActivityBinding.inflate(layoutInflater)
        setContentView(binding.root)
        setLightUiBar()
        binding.tbComment.setNavigationOnClickListener { finish() }
        binding.btnOne.isEnabled = false
        //检查是否同意过条款
        if (!SPUtils.getInstance().getBoolean("comment_agree", false)) {
            showCommentClause()
        }

        binding.rvComment.adapter = mAdapter

        binding.btnOne.setOnClickListener {
            mViewModel.buttonClick()
        }
        mViewModel.isAllCompleted.observe(this) { isAllCompleted ->
            if (isAllCompleted) {
                binding.btnOne.text = "提交最终评教"
            } else {
                binding.btnOne.text = "一键评教"
            }
        }

        //初始化ViewModel
        mViewModel.listRes.observe(this) { res ->
            when (res) {
                is Resource.Loading -> {
                    binding.progress.visibility = android.view.View.VISIBLE
                }
                is Resource.Success -> {
                    binding.progress.visibility = android.view.View.INVISIBLE
                    val page = res.data.firstOrNull()?.takeIf { it.formValue != null }
                    if (page != null) {
                        binding.btnOne.isEnabled = false
                        openForm = page.commentFullUrl
                        launchFormIfReady()
                    } else {
                        binding.btnOne.isEnabled = res.data.isNotEmpty()
                        mAdapter.setList(res.data)
                    }
                }
                is Resource.Failure -> {
                    binding.progress.visibility = android.view.View.INVISIBLE
                    res.message.let {
                        showToast(it)
                        finish()
                    }
                }
            }
        }
        mViewModel.autoCommentResult.observe(this, { res ->
            when (res) {
                is Resource.Loading -> {
                    binding.progress.visibility = android.view.View.VISIBLE
                }
                is Resource.Success -> {
                    binding.progress.visibility = android.view.View.INVISIBLE
                    mViewModel.refresh()
                    showToast("一键评教完成")
                }
                is Resource.Failure -> {
                    binding.progress.visibility = android.view.View.INVISIBLE
                    showToast(res.message)
                }
            }
        })
        mViewModel.commitResult.observe(this, { res ->
            when (res) {
                is Resource.Loading -> {
                    binding.progress.visibility = android.view.View.VISIBLE
                }
                is Resource.Success -> {
                    binding.progress.visibility = android.view.View.INVISIBLE
                    showToast("评价完成！")
                    finish()
                }
                is Resource.Failure -> {
                    binding.progress.visibility = android.view.View.INVISIBLE
                    showToast(res.message)
                }
            }
        })
        mViewModel.jumpToItemComment.observe(this, { jumpInfo ->
            val intent = Intent(this, WebActivity::class.java)
            jumpInfo.forEach { (k, u) ->
                intent.putExtra(k, u)
            }
            startActivityForResult(intent, REQUEST_COMMENT_ITEM)
        })
    }

    private var openForm: String? = null
    private fun launchFormIfReady() {
        val url = openForm ?: return
        if (!SPUtils.getInstance().getBoolean("comment_agree", false) || isFinishing) return
        startActivity(Intent(this, EvaluationActivity::class.java).putExtra("page", url))
        finish()
    }

    private fun showCommentClause() {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
            .setTitle("评教须知").setMessage(R.string.comment_1)
            .setCancelable(false)
            .setPositiveButton("同意") { _, _ ->
                SPUtils.getInstance().put("comment_agree", true)
                launchFormIfReady()
            }.setNegativeButton("取消") { _, _ -> finish() }.show()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode == REQUEST_COMMENT_ITEM) {
            mViewModel.refresh()
        } else {
            super.onActivityResult(requestCode, resultCode, data)
        }
    }
}