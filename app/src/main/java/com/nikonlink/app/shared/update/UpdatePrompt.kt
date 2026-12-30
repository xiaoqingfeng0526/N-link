package com.nikonlink.app.shared.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.View
import android.widget.Button
import android.widget.TextView
import com.nikonlink.app.shared.ui.glass.NlGlass
import com.nikonlink.app.R
import com.nikonlink.app.shared.common.AppEventLogger
import timber.log.Timber

/** 仅在设置页手动检查后显示 GitHub 更新。 */
object UpdatePrompt {
    @Volatile
    private var showing = false

    /** 展示新版本弹窗；已有弹窗在展示时静默跳过，返回是否真正弹出 */
    fun showIfNotShowing(context: Context, eventLogger: AppEventLogger, result: UpdateResult.Available): Boolean {
        if (showing) return false
        val view = View.inflate(context, R.layout.dialog_update_available, null)
        view.findViewById<TextView>(R.id.tvUpdateVersion).text = "新版本：${result.versionLabel}"

        val meta = buildString {
            result.publishedAtLabel?.let { append("发布于 ").append(it) }
            if (result.versionUnknown) {
                if (isNotEmpty()) append("\n")
                append("（无法自动判断版本高低，请到发布页确认后再更新）")
            }
            // BK-25：可选标记。不写时这一行不出现，弹窗与旧版逐字一致。
            result.sha256?.let {
                if (isNotEmpty()) append("\n")
                append("SHA-256：").append(it.take(16)).append("…（完整值见发布页，可核对下载文件）")
            }
            if (result.forceUpdate) {
                if (isNotEmpty()) append("\n")
                append("此版本为强制更新。")
            }
        }
        view.findViewById<TextView>(R.id.tvUpdateMeta).apply {
            text = meta
            visibility = if (meta.isBlank()) View.GONE else View.VISIBLE
        }
        view.findViewById<TextView>(R.id.tvUpdateNotes).text = result.notes.ifBlank { "暂无更新说明。" }

        showing = true
        val dialog = NlGlass.dialog(context)
            .setTitle("发现新版本")
            .setView(view)
            .create()
        dialog.setOnDismissListener { showing = false }
        if (result.forceUpdate) {
            // 强制更新：不可取消、隐藏「稍后」；下载入口与「查看完整日志」保留
            dialog.setCancelable(false)
            view.findViewById<Button>(R.id.btnLater).visibility = View.GONE
        }

        view.findViewById<Button>(R.id.btnUpdateGithub).setOnClickListener {
            dialog.dismiss()
            openUrl(context, eventLogger, result.url)
        }
        view.findViewById<Button>(R.id.btnViewLog).apply {
            if (result.releaseUrl.isNullOrBlank()) {
                visibility = View.GONE
            } else {
                setOnClickListener {
                    dialog.dismiss()
                    openUrl(context, eventLogger, result.releaseUrl!!)
                }
            }
        }
        view.findViewById<Button>(R.id.btnLater).setOnClickListener { dialog.dismiss() }
        dialog.show()
        return true
    }

    /**
     * 跳转下载：优先浏览器打开；无浏览器等场景退化成对话框展示完整 URL 供复制。
     */
    fun openUrl(context: Context, eventLogger: AppEventLogger, url: String) {
        eventLogger.event("update_check", "action" to "open_url", "url" to url)
        val opened = runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
            )
        }.onFailure { e ->
            Timber.w(e, "Open update url failed: $url")
        }.isSuccess
        if (opened) return

        NlGlass.dialog(context)
            .setTitle("无法打开链接")
            .setMessage("请手动复制以下地址到浏览器打开：\n\n$url")
            .setPositiveButton("确定", null)
            .show()
    }
}
