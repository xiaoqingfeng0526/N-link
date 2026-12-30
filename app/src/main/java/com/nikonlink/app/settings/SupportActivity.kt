package com.nikonlink.app.settings

import android.app.Dialog
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.ImageView
import androidx.activity.compose.setContent
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.R
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.ui.support.SupportScreen
import com.nikonlink.app.ui.theme.NLinkTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.io.File
import java.io.FileOutputStream

/**
 * 打赏支持页（P2-2a Compose 迁移：setContent 承载 SupportScreen，纯静态开源支持页）。
 */
@AndroidEntryPoint
class SupportActivity : AppCompatActivity() {

    companion object {
        private const val GITHUB_URL = "https://github.com/Wan-1230/N-link"
        private const val QR_FILE_NAME = "n-link-donate-wechat.png"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            NLinkTheme {
                SupportScreen(
                    onBack = { finish() },
                    onZoomQr = { showZoomDialog() },
                    onSaveQr = { saveQrImage() },
                    onShareQr = { shareQrImage() },
                    onOpenGithub = {
                        runCatching {
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(GITHUB_URL)))
                        }.onFailure {
                            NlFeedback.show(this@SupportActivity, "未找到可打开网页的应用")
                        }
                    },
                )
            }
        }
    }

    private fun showZoomDialog() {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val imageView = ImageView(this).apply {
            setImageResource(R.drawable.ic_donate_wechat_qr)
            adjustViewBounds = true
        }
        imageView.setOnClickListener { dialog.dismiss() }
        dialog.setContentView(
            imageView,
            ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
        dialog.window?.setLayout(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
        )
        dialog.show()
    }

    private suspend fun loadQrBitmap(): Bitmap = withContext(Dispatchers.IO) {
        BitmapFactory.decodeResource(resources, R.drawable.ic_donate_wechat_qr)
    }

    private suspend fun materializeQrFile(): File = withContext(Dispatchers.IO) {
        val dir = File(cacheDir, "share").apply { mkdirs() }
        val file = File(dir, QR_FILE_NAME)
        if (!file.isFile || file.length() == 0L) {
            loadQrBitmap().compress(Bitmap.CompressFormat.PNG, 100, FileOutputStream(file))
        }
        file
    }

    private fun saveQrImage() {
        lifecycleScope.launch {
            runCatching {
                val bitmap = loadQrBitmap()
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, QR_FILE_NAME)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        android.os.Environment.DIRECTORY_PICTURES + "/N-Link",
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("MediaStore insert failed")
                resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }.onSuccess {
                NlFeedback.show(this@SupportActivity, "已保存到相册 Pictures/N-Link")
            }.onFailure { e ->
                Timber.w(e, "Save QR failed")
                NlFeedback.show(this@SupportActivity, "保存失败：${e.message}")
            }
        }
    }

    private fun shareQrImage() {
        lifecycleScope.launch {
            runCatching {
                val file = materializeQrFile()
                val uri = FileProvider.getUriForFile(
                    this@SupportActivity,
                    "${packageName}.fileprovider",
                    file,
                )
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "image/png"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(intent, "分享收款码"))
            }.onFailure { e ->
                Timber.w(e, "Share QR failed")
                NlFeedback.show(this@SupportActivity, "没有可用的分享应用")
            }
        }
    }
}
