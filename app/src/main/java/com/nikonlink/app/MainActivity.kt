package com.nikonlink.app

import android.content.Intent
import android.hardware.usb.UsbManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.withResumed
import com.nikonlink.app.camera.gallery.TransferFragment
import com.nikonlink.app.camera.liveview.LiveViewFragment
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.View
import androidx.lifecycle.Lifecycle
import com.nikonlink.app.databinding.ActivityMainBinding
import com.nikonlink.app.device.DashboardFragment
import com.nikonlink.app.device.service.ConnectionService
import com.nikonlink.app.device.usb.UsbAutoEntryPolicy
import com.nikonlink.app.device.usb.UsbConnectionState
import com.nikonlink.app.device.usb.UsbPtpManager
import com.nikonlink.app.settings.ProcessingFragment
import com.nikonlink.app.settings.SettingsFragment
import com.nikonlink.app.shared.common.AppEventLogger
import com.nikonlink.app.shared.common.UsbDiagnostics.Action as UsbAction
import com.nikonlink.app.shared.common.UsbDiagnostics.Source as UsbSource
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.ui.NlFeedback
import com.nikonlink.app.shared.ui.glass.NlGlass
import com.nikonlink.app.ui.component.NLinkNavigationBar
import com.nikonlink.app.ui.theme.NLinkTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "MainActivity"
        const val TAB_HOME = 0
        const val TAB_ALBUM = 1
        const val TAB_REMOTE = 2
        const val TAB_PROCESSING = 3
        const val TAB_SETTINGS = 4
        const val EXTRA_OPEN_TAB = "open_tab"
        const val EXTRA_PHOTO_URI = "photo_uri"
        private const val STATE_SELECTED_TAB = "selected_tab"
        private const val STATE_BEFORE_SHOOTING = "before_shooting"

        /** 双击退出的时间窗：2 秒内再次按返回键才退出，超时重新计时 */
        private const val BACK_EXIT_INTERVAL_MS = 2_000L

        /**
         * USB 上电后等「连接就绪」的上限：枚举 + OpenSession 真机约 2–6s，
         * 给到 25s 是为了容忍相机刚从睡眠里被点亮的那一次慢启动。
         */
        private const val USB_AUTO_ENTRY_TIMEOUT_MS = 25_000L

        /**
         * 进程内 MainActivity 实例数。
         *
         * 用来识别「系统为了传 USB 上电广播而新起了一个 MainActivity」：本 Activity 是
         * `singleTop`，只有它在栈顶时才复用实例，否则（预览 / 分享 / 全屏监看压在栈上）
         * 会新建一个盖在用户当前页面上 —— 那种打断不是用户要的。
         */
        @Volatile
        private var liveInstances = 0

        /** 本次启动 Intent 是否是 USB 相机上电（`USB_DEVICE_ATTACHED`）。 */
        private fun isUsbAttachIntent(intent: Intent?): Boolean =
            intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED
    }

    private lateinit var binding: ActivityMainBinding

    @Inject
    lateinit var eventLogger: AppEventLogger

    @Inject
    lateinit var settings: AppSettings

    @Inject
    lateinit var usbPtpManager: UsbPtpManager

    internal val shootingLocked = androidx.compose.runtime.mutableStateOf(false)
    private var wasWide = false
    private val shootingBack = ShootingBack(BACK_EXIT_INTERVAL_MS)
    private var uprightListener: android.view.OrientationEventListener? = null

    private fun clearShootingBack() {
        shootingBack.reset()
        uprightListener?.disable()
        uprightListener = null
    }

    private fun leaveLandscape() {
        // The rotate button explicitly pins portrait. Back is different: leave
        // unlocked, but do not bounce straight back into auto-locked landscape
        // while the user's phone is still physically horizontal.
        shootingLocked.value = false
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        val listener = object : android.view.OrientationEventListener(this) {
            override fun onOrientationChanged(degrees: Int) {
                if (uprightListener !== this || wasWide ||
                    !ShootingBack.upright(degrees) || shootingLocked.value) return
                clearShootingBack()
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
            }
        }
        if (listener.canDetectOrientation()) {
            uprightListener = listener
            listener.enable()
        } else requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
    }

    internal fun toggleShootingLock() {
        shootingLocked.value = !shootingLocked.value
        clearShootingBack()
        requestedOrientation = if (shootingLocked.value) ActivityInfo.SCREEN_ORIENTATION_LOCKED
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR
    }

    internal fun rotateShooting() {
        clearShootingBack()
        shootingLocked.value = wasWide
        requestedOrientation = if (wasWide) ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }

    private var lastBackPressedAt = 0L

    private var usbAutoEntryJob: Job? = null

    private lateinit var tabFragments: Map<Int, Fragment>
    private lateinit var activeFragment: Fragment
    private val selectedTabState = mutableIntStateOf(TAB_REMOTE)
    private var beforeShooting = TAB_ALBUM
    // The sheet has its own visibility. The underlying camera/editor remains active.
    private val settingsOpen = androidx.compose.runtime.mutableStateOf(false)
    internal val settingsVisible: Boolean get() = settingsOpen.value
    private var cold = ColdConnection(false)
    internal val connectionSheet = androidx.compose.runtime.mutableStateOf(false)
    internal val connectionLabel = androidx.compose.runtime.mutableStateOf("检查连接")
    private var lastRoute: String? = null
    private var editorUri: Uri? = null
    private var editorPreviousStatusAppearance: Boolean? = null
    private var editorPreviousBarsBehavior: Int? = null
    private val galleryEditorBack = mutableListOf<() -> Boolean>()

    private val connectionLaunch214 = ConnectionLaunch214()
    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { permissionsResolved214() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        liveInstances++
        // USB 相机上电：若栈上已有 MainActivity（预览 / 分享 / 全屏监看压在上面），
        // 系统会再起一个实例盖住用户当前页面 —— 让这个新实例当场退场，后台连接照旧。
        usbPtpManager.trace(UsbAction.CREATED, UsbSource.ACTIVITY_CREATE, matched = isUsbAttachIntent(intent))
        val attached = isUsbAttachIntent(intent) &&
            usbPtpManager.onActivityAttach(intent, UsbSource.ACTIVITY_CREATE)
        if (isUsbAttachIntent(intent) && liveInstances > 1) {
            Timber.tag(TAG).i("USB attach launched a duplicate MainActivity -> finish, keep current page")
            finish()
            overridePendingTransition(0, 0)
            return
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = android.graphics.Color.TRANSPARENT
        window.navigationBarColor = android.graphics.Color.TRANSPARENT
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        beforeShooting = savedInstanceState?.getInt(STATE_BEFORE_SHOOTING, TAB_ALBUM) ?: TAB_ALBUM
        lastRoute = savedInstanceState?.getString("lastRoute")
        editorUri = savedInstanceState?.getString("editorUri")?.let(Uri::parse)
        cold = ColdConnection(savedInstanceState?.getBoolean("cold") ?:
            (!intent.hasExtra(EXTRA_OPEN_TAB) && !isUsbAttachIntent(intent)))
        val initial = savedInstanceState?.getInt(STATE_SELECTED_TAB)
            ?: StudioRoute.legacy(intent.getIntExtra(EXTRA_OPEN_TAB, -1), photoOf(intent) != null)?.id
            ?: TAB_REMOTE
        val start = settingsStart59(
            initial, savedInstanceState?.getInt("settingsOrigin", TAB_REMOTE),
            savedInstanceState?.getBoolean("settingsDrawer") == true,
            savedInstanceState?.getBoolean("connect") == true,
        )
        settingsOpen.value = start.settings
        setupFragments(start.underlying)
        if (start.underlying == StudioRoute.EDITOR.id) editorUri?.let { (activeFragment as ProcessingFragment).openPhoto(it) }
        if (start.settings) cold.pending = false
        if (start.connection) showConnection()
        setupBottomNav()
        applyWindowInsets()
        updateShootingWindow()
        setupBackExit()
        if (savedInstanceState == null) {
            handleOpenTab(intent)
            if (attached) handleUsbAttachEntry(intent)
        }
        checkPermissionsAndStart()
        if(!attached) com.nikonlink.app.camera.gallery.studio.finish.DirectSetup283.firstLaunch(this)
    }

    override fun onResume() {
        super.onResume()
        usbPtpManager.trace(UsbAction.RESUME, UsbSource.ACTIVITY)
        usbPtpManager.onActivityResumed()
        uprightListener?.enable()
        if (::tabFragments.isInitialized) {
            (tabFragments[TAB_REMOTE] as? LiveViewFragment)?.setAppBackground(false)
        }
    }

    override fun onPause() {
        usbPtpManager.trace(UsbAction.PAUSE, UsbSource.ACTIVITY)
        uprightListener?.disable()
        shootingBack.reset()
        super.onPause()
    }

    override fun onStop() {
        usbPtpManager.trace(UsbAction.STOP, UsbSource.ACTIVITY)
        if (::tabFragments.isInitialized && !isChangingConfigurations) {
            (tabFragments[TAB_REMOTE] as? LiveViewFragment)?.setAppBackground(true)
        }
        super.onStop()
    }

    override fun onDestroy() {
        usbPtpManager.trace(UsbAction.DESTROY, UsbSource.ACTIVITY)
        clearShootingBack()
        liveInstances = (liveInstances - 1).coerceAtLeast(0)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_SELECTED_TAB, selectedTabState.intValue)
        outState.putInt(STATE_BEFORE_SHOOTING, beforeShooting)
        outState.putBoolean("settingsDrawer", settingsVisible)
        outState.putBoolean("cold", cold.pending)
        outState.putBoolean("connect", connectionSheet.value)
        outState.putString("lastRoute", lastRoute)
        outState.putString("editorUri", editorUri?.toString())
        super.onSaveInstanceState(outState)
    }

    private fun applyWindowInsets() {
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { _, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout(),
            )
            val immersive = wasWide
            binding.contentBody.setPadding(if (immersive) 0 else bars.left, 0, if (immersive) 0 else bars.right,
                if (immersive) 0 else bars.bottom)
            val lp = binding.statusBarSpacer.layoutParams
            if (lp.height != bars.top) {
                lp.height = bars.top
                binding.statusBarSpacer.layoutParams = lp
            }
            insets
        }
    }

    /** 兼容保留：底部导航已改为标准不透明占位 NavigationBar，无需额外底栏遮挡内衬 */
    fun dockSpace(): Int = 0

    /** Gallery owns its momentary dialogs/layers even after a system picker pauses this activity. */
    internal fun registerGalleryEditorBack(handler: () -> Boolean): () -> Unit {
        // Old and new editor compositions can briefly coexist. Disposing one
        // must not drop the remaining visible editor back handler.
        galleryEditorBack.add(handler)
        return { galleryEditorBack.removeAll { it === handler } }
    }

    private fun setupBackExit() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (handleTabBackPress()) return
                val now = System.currentTimeMillis()
                if (now - lastBackPressedAt > BACK_EXIT_INTERVAL_MS) {
                    lastBackPressedAt = now
                    NlFeedback.show(this@MainActivity, "再按一次退出")
                    return
                }
                lastBackPressedAt = 0L
                finish()
            }
        })
    }

    /** 当前可见 Tab 是否消费本次返回；目前只有相册多选态会消费。 */
    private fun handleTabBackPress(): Boolean {
        if (connectionSheet.value) { dismissConnection(); return true }
        if (settingsVisible) { returnFromSettings(); return true }
        if (selectedTabState.intValue == StudioRoute.EDITOR.id) {
            if (galleryEditorBack.lastOrNull()?.invoke() == true) return true
            switchToTab(TAB_ALBUM)
            return true
        }
        (activeFragment as? LiveViewFragment)?.let { shooting ->
            when (shootingBack.consume(shooting.closeParameterSheet(), wasWide,
                android.os.SystemClock.elapsedRealtime())) {
                ShootingBack.Action.SHEET -> Unit
                ShootingBack.Action.HINT -> NlFeedback.show(this, "再返回一次退出横屏")
                ShootingBack.Action.PORTRAIT_UNLOCKED -> leaveLandscape()
                ShootingBack.Action.LEAVE -> closeShooting()
            }
            return true
        }
        return (activeFragment as? TransferFragment)?.handleBackPress() == true
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        usbPtpManager.trace(UsbAction.NEW_INTENT, UsbSource.ACTIVITY_INTENT, matched = isUsbAttachIntent(intent))
        val attached = isUsbAttachIntent(intent) &&
            usbPtpManager.onActivityAttach(intent, UsbSource.ACTIVITY_INTENT)
        handleOpenTab(intent)
        // App 就在前台时收到的是这里，而不是 onCreate：`singleTop` 已保证复用同一实例。
        if (attached) handleUsbAttachEntry(intent)
    }

    private fun photoOf(source: Intent): Uri? {
        @Suppress("DEPRECATION")
        val stream = source.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
        return (source.data ?: source.getStringExtra(EXTRA_PHOTO_URI)?.let(Uri::parse) ?: stream)
            ?.takeIf { it.scheme == "content" || it.scheme == "android.resource" }
    }

    private fun handleOpenTab(intent: Intent?) {
        val tab = intent?.getIntExtra(EXTRA_OPEN_TAB, -1) ?: return
        val photo = photoOf(intent)
        val destination = StudioRoute.legacy(tab, photo != null) ?: return
        val token = listOf(tab, photo, intent.identifier, intent.action).joinToString("|")
        intent.removeExtra(EXTRA_OPEN_TAB)
        if (lastRoute == token && !settingsVisible && selectedTabState.intValue == TAB_REMOTE &&
            ((tab == TAB_HOME && connectionSheet.value) || (tab == TAB_REMOTE && !connectionSheet.value))) return
        lastRoute = token
        cold.pending = false
        if (destination == StudioRoute.EDITOR && photo != null) openEditor(photo)
        else switchToTab(tab)
        if (destination == StudioRoute.GALLERY) (activeFragment as? TransferFragment)?.consumeDeepLink()
    }

    fun returnFromSettings() = closeDrawer59(resumeCamera = true)

    internal fun openVisibleGalleryPhoto59(photo: Uri) {
        if (canOpenGallery59(selectedTabState.intValue, settingsVisible, connectionSheet.value) &&
            !supportFragmentManager.isStateSaved) openEditor(photo)
    }

    private fun closeDrawer59(resumeCamera: Boolean) {
        if (!settingsVisible) return
        settingsOpen.value = false
        if (!isFinishing && !isDestroyed) {
            supportFragmentManager.beginTransaction().hide(tabFragments.getValue(TAB_SETTINGS))
                .commitAllowingStateLoss()
            if (resumeCamera) (activeFragment as? LiveViewFragment)?.onSettingsClosed59()
        }
    }
    fun rememberEditorPhoto(photo: Uri) { editorUri = photo }

    fun openEditor(photo: Uri) {
        editorUri = photo
        switchToTab(StudioRoute.EDITOR.id)
        (activeFragment as? ProcessingFragment)?.openPhoto(photo)
    }

    fun showConnection() {
        cold.pending = false
        if (connectionSheet.value || supportFragmentManager.isStateSaved) return
        returnFromSettings()
        (activeFragment as? LiveViewFragment)?.coverMonitorPicker62()
        connectionSheet.value = true
        supportFragmentManager.beginTransaction().show(tabFragments.getValue(TAB_HOME)).commit()
    }

    fun dismissConnection() {
        if (!connectionSheet.value) return
        connectionSheet.value = false
        if (!supportFragmentManager.isStateSaved)
            supportFragmentManager.beginTransaction().hide(tabFragments.getValue(TAB_HOME)).commit()
    }

    internal fun onConnectionStatus(disconnected: Boolean?, label: String) {
        connectionLabel.value = label
        if (cold.decide(disconnected, selectedTabState.intValue == TAB_REMOTE)) showConnection()
    }

    /**
     * USB 相机上电自动入场：切到「拍摄」页并等连接就绪后自动开始取景。
     *
     * Activity 和动态广播都可先到；只在实际匹配当前设备后跳转，由连接管理器复核权限。
     */
    private fun handleUsbAttachEntry(intent: Intent?) {
        if (!isUsbAttachIntent(intent)) return
        cancelEntry58()
        if (settingsVisible || activeFragment is LiveViewFragment) return
        val request = UsbEntry58(selectedTabState.intValue, settings.usbIntakeEpoch45.value)
        pendingEntry58 = request
        val decision = UsbAutoEntryPolicy.decide(
            tabIndex = selectedTabState.intValue,
            quietTabIndex = TAB_ALBUM,
            duplicateLaunch = false, // 重复实例已在 onCreate 里退场，这里只处理留在场上的那一个
        )
        if (decision != UsbAutoEntryPolicy.Decision.OPEN_MONITOR) {
            Timber.tag(TAG).i("USB attach: quiet connect only (decision=$decision)")
            eventLogger.event("usb_auto_entry", "action" to decision.name.lowercase())
            return
        }
        if (!currentEntry58(request)) return
        eventLogger.event("usb_auto_entry", "action" to "open_monitor")
        awaitUsbAutoEntry(request)
    }

    private var pendingEntry58: UsbEntry58? = null

    private fun cancelEntry58() {
        pendingEntry58 = null
        usbAutoEntryJob?.cancel()
    }

    private fun currentEntry58(request: UsbEntry58) = !settingsVisible && pendingEntry58 === request && request.allowed(
        selectedTabState.intValue, settings.usbIntakeEpoch45.value, settings.usbIntakeOnly,
        settings.usbOpenShooting, usbPtpManager.handedOff,
    )

    /** 相机连接就绪后切入拍摄页。失败时留在当前页面并显示原因。 */
    private fun awaitUsbAutoEntry(request: UsbEntry58) {
        usbAutoEntryJob = lifecycleScope.launch {
            val settled = withTimeoutOrNull(USB_AUTO_ENTRY_TIMEOUT_MS) {
                usbPtpManager.usbState.first {
                    it == UsbConnectionState.CONNECTED ||
                        it == UsbConnectionState.ERROR ||
                        it == UsbConnectionState.PERMISSION_DENIED
                }
            }
            if (settled == UsbConnectionState.CONNECTED) {
                eventLogger.event("usb_auto_entry", "action" to "connected")
                val connectedSession = usbPtpManager.sessionGeneration
                lifecycle.withResumed {
                    if (currentEntry58(request) && usbPtpManager.isConnected() &&
                        connectedSession == usbPtpManager.sessionGeneration) switchToTab(TAB_REMOTE)
                }
                return@launch
            }
            if (!currentEntry58(request)) return@launch
            val reason = usbPtpManager.usbErrorMessage.value
                ?: if (settled == null) {
                    "USB 连接超时：请确认相机已开机、USB 模式为 PTP，然后重新插线"
                } else {
                    "USB 连接失败：请确认相机 USB 模式为 PTP 后重新插线"
                }
            NlFeedback.show(this@MainActivity, reason, long = true)
            eventLogger.event(
                "usb_auto_entry",
                "action" to "failed",
                "state" to (settled?.name ?: "timeout"),
            )
        }
    }

    private fun setupFragments(initialTab: Int) {
        val manager = supportFragmentManager
        val tabs = mapOf(
            TAB_HOME to ("dashboard" to ::DashboardFragment),
            TAB_ALBUM to ("transfer" to ::TransferFragment),
            TAB_REMOTE to ("shooting" to ::LiveViewFragment),
            TAB_PROCESSING to ("processing" to ::ProcessingFragment),
            StudioRoute.EDITOR.id to ("photoEditor" to ::ProcessingFragment),
            TAB_SETTINGS to ("settings" to ::SettingsFragment),
        )
        val transaction = manager.beginTransaction()
        manager.findFragmentByTag("remote")?.let { transaction.remove(it) }
        tabFragments = tabs.mapValues { (_, destination) ->
            val (tag, create) = destination
            manager.findFragmentByTag(tag) ?: create().also {
                transaction.add(R.id.fragmentContainer, it, tag)
            }
        }
        selectedTabState.intValue = initialTab.takeIf { it != TAB_HOME && it in tabFragments } ?: TAB_REMOTE
        activeFragment = tabFragments.getValue(selectedTabState.intValue)
        for (fragment in tabFragments.values) {
            if (fragment == activeFragment || (settingsVisible && fragment is SettingsFragment)) transaction.show(fragment)
            else transaction.hide(fragment)
            if (fragment is LiveViewFragment) transaction.setMaxLifecycle(fragment,
                if (fragment == activeFragment) Lifecycle.State.RESUMED else Lifecycle.State.CREATED)
        }
        transaction.commitNow()
    }

    private fun setupBottomNav() {
        binding.bottomNavCompose.apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                NLinkTheme {
                    NLinkNavigationBar(
                        selectedIndex = selectedTabState.intValue,
                        onSelect = { index -> switchToTab(index) },
                    )
                }
            }
        }
    }

    /** 供 Fragment 快捷入口跳转 Tab */
    fun switchToTab(index: Int, immediate: Boolean = true) {
        if (supportFragmentManager.isStateSaved) return
        cold.pending = false
        if (index == TAB_SETTINGS) {
            cancelEntry58()
            dismissConnection()
            if (!settingsVisible) {
                (activeFragment as? LiveViewFragment)?.coverMonitorPicker62()
                settingsOpen.value = true
                supportFragmentManager.beginTransaction().show(tabFragments.getValue(TAB_SETTINGS)).commit()
            }
            return
        }
        closeDrawer59(resumeCamera = index == TAB_REMOTE)
        if (index == TAB_HOME) {
            switchToTab(TAB_REMOTE)
            showConnection()
            return
        }
        dismissConnection()
        val target = tabFragments[index] ?: return
        if (target == activeFragment) return
        if (index == TAB_REMOTE && selectedTabState.intValue in listOf(TAB_ALBUM, TAB_PROCESSING))
            beforeShooting = selectedTabState.intValue
        cancelEntry58()
        val returningFromEditor = selectedTabState.intValue == StudioRoute.EDITOR.id && index == TAB_ALBUM
        val tx = supportFragmentManager.beginTransaction().setReorderingAllowed(true)
            .hide(activeFragment).show(target)
        (activeFragment as? LiveViewFragment)?.let { shooting ->
            shooting.prepareForTabSwitch()
            tx.setMaxLifecycle(shooting, Lifecycle.State.CREATED)
        }
        if (target is LiveViewFragment) tx.setMaxLifecycle(target, Lifecycle.State.RESUMED)
        activeFragment = target
        selectedTabState.intValue = index
        if (immediate) tx.commitNow() else tx.commit()
        if (returningFromEditor) (target as? TransferFragment)?.refreshAfterEditor()
        updateShootingWindow()
    }

    fun selectStudioPhoto() {
        switchToTab(TAB_ALBUM)
        (activeFragment as? TransferFragment)?.beginStudioPick()
    }

    fun openStudioPhoto(uri: Uri) {
        switchToTab(TAB_PROCESSING)
        (activeFragment as? ProcessingFragment)?.openPhoto(uri)
    }

    fun closeShooting() = switchToTab(beforeShooting)

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::binding.isInitialized) updateShootingWindow(changeOrientation = false)
    }

    private fun updateShootingWindow(changeOrientation: Boolean = true) {
        val shooting = selectedTabState.intValue == TAB_REMOTE
        val wide = shooting && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val rail = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val editing = selectedTabState.intValue == StudioRoute.EDITOR.id
        val hideDock = wide || editing
        binding.bottomNavCompose.visibility = if (hideDock) View.GONE else View.VISIBLE
        val dockSize = ((if (rail) 76 else 64) * resources.displayMetrics.density).toInt()
        binding.fragmentContainer.layoutParams = android.widget.FrameLayout.LayoutParams(-1, -1).apply {
            if (!hideDock) {
                if (rail) marginStart = dockSize else bottomMargin = dockSize
            }
        }
        binding.bottomNavCompose.layoutParams = android.widget.FrameLayout.LayoutParams(
            if (rail) dockSize else -1, if (rail) -1 else dockSize,
            if (rail) android.view.Gravity.START else android.view.Gravity.BOTTOM)
        ViewCompat.requestApplyInsets(binding.root)
        binding.statusBarSpacer.visibility = if (wide) View.GONE else View.VISIBLE
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        if (editing) {
            if (editorPreviousStatusAppearance == null) {
                editorPreviousStatusAppearance = controller.isAppearanceLightStatusBars
                editorPreviousBarsBehavior = controller.systemBarsBehavior
            }
            controller.isAppearanceLightStatusBars = false
            binding.statusBarSpacer.setBackgroundColor(android.graphics.Color.rgb(16, 16, 16))
        } else {
            editorPreviousStatusAppearance?.let {
                controller.isAppearanceLightStatusBars = it
                editorPreviousBarsBehavior?.let { previous -> controller.systemBarsBehavior = previous }
                editorPreviousBarsBehavior = null
                binding.statusBarSpacer.setBackgroundResource(R.color.background)
                editorPreviousStatusAppearance = null
            }
        }
        when {
            wide -> {
                controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.hide(WindowInsetsCompat.Type.systemBars())
            }
            editing -> {
                controller.systemBarsBehavior = androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                controller.show(WindowInsetsCompat.Type.statusBars())
                controller.hide(WindowInsetsCompat.Type.navigationBars())
            }
            else -> controller.show(WindowInsetsCompat.Type.systemBars())
        }
        val enteringWide = wide && !wasWide
        if (wide != wasWide || !shooting) shootingBack.reset()
        if (enteringWide || !shooting) clearShootingBack()
        wasWide = wide
        when {
            !shooting -> {
                shootingLocked.value = false
                if (changeOrientation) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            }
            enteringWide -> {
                shootingLocked.value = true
                requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED
            }
            changeOrientation && !shootingLocked.value -> requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR
        }
    }

    private fun checkPermissionsAndStart() {
        connectionLaunch214.bind(this, ::connectionDenied214, ::startWithPrompt214)
        val requests = connectionLaunch214.requests(this)
        if (requests.isEmpty()) permissionsResolved214()
        else permissionLauncher.launch(requests.toTypedArray())
    }

    private fun permissionsResolved214() {
        connectionLaunch214.resolved(this, ::connectionDenied214, ::startWithPrompt214)
    }

    private fun connectionDenied214() {
        val reason = if (Build.VERSION.SDK_INT >= 31) "附近设备" else "位置"
        NlFeedback.show(this, "连接服务未启动，请在系统设置中允许" + reason + "权限", long = true)
    }

    private fun startWithPrompt214() {
        startConnectionService()
        maybePromptBackgroundRun()
    }

    private fun maybePromptBackgroundRun() {
        if (settings.backgroundRunPromptShown) return
        val powerManager = getSystemService(PowerManager::class.java)
        val alreadyAllowed = powerManager?.isIgnoringBatteryOptimizations(packageName) == true
        settings.backgroundRunPromptShown = true
        if (alreadyAllowed) return
        NlGlass.dialog(this)
            .setTitle("允许后台运行")
            .setMessage(
                "为了在息屏或切到其他应用时继续下载照片、保持相机连接，" +
                    "请允许 N-Link 在后台运行。\n\n" +
                    "选择「暂不」后不再自动提示；以后可在「设置 → 通用设置 → 后台运行」中开启。"
            )
            .setPositiveButton("允许") { _, _ -> requestBatteryOptimizationExemption() }
            .setNegativeButton("暂不", null)
            .show()
    }

    private fun requestBatteryOptimizationExemption() {
        val powerManager = getSystemService(PowerManager::class.java)
        if (powerManager.isIgnoringBatteryOptimizations(packageName)) return
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            })
        } catch (e: Exception) {
            Timber.tag(TAG).w("Cannot request battery optimization: ${e.message}")
        }
    }

    private fun startConnectionService() {
        ContextCompat.startForegroundService(this, Intent(this, ConnectionService::class.java))
        Timber.tag(TAG).i("ConnectionService started")
    }

}

/** Keep gesture timing independent of lock toggles, panel dismissal and app back. */
internal class ShootingBack(private val timeout: Long) {
    enum class Action { SHEET, HINT, PORTRAIT_UNLOCKED, LEAVE }
    private var first: Long? = null

    fun reset() { first = null }

    fun consume(sheetDismissed: Boolean, wide: Boolean, now: Long): Action {
        val previous = first
        reset()
        return when {
            sheetDismissed -> Action.SHEET
            !wide -> Action.LEAVE
            previous != null && now - previous in 0..timeout -> Action.PORTRAIT_UNLOCKED
            else -> Action.HINT.also { first = now }
        }
    }

    companion object {
        fun upright(degrees: Int) = degrees in 0..32 || degrees in 328..359
    }
}
