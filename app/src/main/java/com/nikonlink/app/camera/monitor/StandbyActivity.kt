package com.nikonlink.app.camera.monitor

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.nikonlink.app.R
import com.nikonlink.app.databinding.ActivityStandbyBinding
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.shared.common.AppEventLogger
import com.nikonlink.app.shared.common.UsbDiagnosticFiles
import com.nikonlink.app.shared.common.UsbDiagnostics.Action as UsbAction
import com.nikonlink.app.shared.common.UsbDiagnostics.Source as UsbSource
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject

/**
 * 相机断电后的待机黑屏（任务 3）。
 *
 * 为什么是一个 Activity 而不是页内浮层：待机要求**整屏纯黑**，而 `MainActivity` 里
 * 底部导航栏一直在（`activity_main.xml` 的 bottomNavCompose），盖不住就会出现一条
 * 持续发光的亮带。独立全屏 Activity 才能同时做到：纯黑、隐藏系统栏、保持屏幕常亮。
 *
 * 三条边界（用户明确要求）：
 * - **不改屏幕亮度**：OLED 上黑像素本来就不发光，纯黑即省电手段；
 * - **保持常亮**：`FLAG_KEEP_SCREEN_ON`，不进系统休眠、不锁屏；
 * - **隐藏系统栏**：状态栏/导航栏也是会亮的像素。
 *
 * 点诊断按钮只保存最近30秒；点其他区域才退出待机并马上重连。
 */
@AndroidEntryPoint
class StandbyActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "StandbyActivity"

        /** 幂等：拍摄页与全屏页都可能观察到待机态，只有第一个能真的拉起本页。 */
        @Volatile
        private var showing = false

        fun isShowing(): Boolean = showing

        /** 从任一监看页面把待机黑屏盖上来（已在显示 / 页面正在退出时忽略）。 */
        fun showFor(activity: Activity) {
            if (showing || activity.isFinishing || activity.isDestroyed) return
            activity.startActivity(Intent(activity, StandbyActivity::class.java))
        }
    }

    @Inject
    lateinit var controller: CameraStandbyController
    @Inject lateinit var usb: UsbPtpManager
    @Inject lateinit var eventLogger: AppEventLogger

    private lateinit var binding: ActivityStandbyBinding
    private var tickerJob: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        usb.trace(UsbAction.CREATED, UsbSource.STANDBY)
        showing = true
        // 保持屏幕常亮：不进系统休眠、不锁屏（也不去动屏幕亮度）
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val insets = WindowCompat.getInsetsController(window, window.decorView)
        insets.hide(WindowInsetsCompat.Type.systemBars())
        insets.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE

        binding = ActivityStandbyBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.standbySaveDiagnostic.setOnClickListener {
            UsbDiagnosticFiles.save(this, eventLogger, usb, standby = true)
        }
        // Only taps outside the save control exit standby and retry.
        binding.standbyRoot.setOnClickListener { controller.onUserTap() }

        observeState()
        startTicker()
    }

    override fun onDestroy() {
        usb.trace(UsbAction.DESTROY, UsbSource.STANDBY)
        tickerJob?.cancel()
        tickerJob = null
        showing = false
        super.onDestroy()
    }

    private fun observeState() {
        lifecycleScope.launch {
            controller.state.collect { state ->
                if (state.phase == CameraStandbyController.Phase.IDLE) {
                    // 相机回来（或用户点了屏幕）→ 让位，后面的监看页自己恢复取景
                    Timber.tag(TAG).i("Standby state IDLE -> finish")
                    finish()
                } else {
                    render()
                }
            }
        }
    }

    /** 秒级刷新「已等待 x 分 y 秒」。 */
    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = lifecycleScope.launch {
            while (isActive) {
                render()
                delay(1_000L)
            }
        }
    }

    private fun render() {
        val state = controller.state.value
        val text = when (state.phase) {
            CameraStandbyController.Phase.GAVE_UP -> getString(R.string.standby_gave_up)
            CameraStandbyController.Phase.WAITING -> getString(
                R.string.standby_waiting,
                StandbyWaitClock.formatElapsed(controller.elapsedSeconds()),
            )
            CameraStandbyController.Phase.IDLE -> return
        }
        if (binding.standbyText.text != text) binding.standbyText.text = text
    }
}
