package com.nikonlink.app.camera.liveview

import android.content.Intent
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.nikonlink.app.MainActivity
import com.nikonlink.app.databinding.ActivityLiveviewBinding
import dagger.hilt.android.AndroidEntryPoint

/**
 * 「拍摄」入口的实时取景页。横竖屏共用同一个宿主和取景会话。
 */
@AndroidEntryPoint
class LiveViewActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivityLiveviewBinding.inflate(layoutInflater)
        setContentView(binding.root)

        // 先让内容绘制到系统栏区域，再由 Fragment 用 insets 自己避让。
        // 不打开这一项的话，insets 会被 DecorView 消费掉，Fragment 拿到的全是 0，
        // 挖孔屏横屏时顶栏左侧的关闭按钮就会被切掉一块。
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insetsController = WindowCompat.getInsetsController(window, window.decorView)
        insetsController.hide(WindowInsetsCompat.Type.systemBars())
        insetsController.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction()
                .replace(binding.fragmentContainer.id, LiveViewFragment())
                .commit()
        }
    }

    fun selectTab(index: Int) {
        if (index == MainActivity.TAB_REMOTE) return
        setResult(RESULT_OK, Intent().putExtra(MainActivity.EXTRA_OPEN_TAB, index))
        finish()
    }
}
