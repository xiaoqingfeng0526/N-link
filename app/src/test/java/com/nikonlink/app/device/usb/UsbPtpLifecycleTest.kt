package com.nikonlink.app.device.usb

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.hardware.usb.*
import com.nikonlink.app.device.ap.ApConnectionService
import com.nikonlink.app.device.connect.ConnFlags
import com.nikonlink.app.shared.common.AppEventLogger
import com.nikonlink.app.shared.common.UsbDiagnostics
import io.mockk.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class UsbPtpLifecycleTest {
    @Test
    fun `重复连接通知不会重复打开或拆除正在建立的连接`() = runBlocking {
        Fixture().use { f ->
            f.blockOpen()
            f.start()
            assertTrue(f.openEntered.await(3, TimeUnit.SECONDS))
            repeat(4) { f.manager.checkExistingDevice() }
            verify(exactly = 1) { f.usb.openDevice(f.device) }
            f.openRelease.countDown()
            f.awaitConnected()
            repeat(3) { f.manager.checkExistingDevice() }
            verify(exactly = 1) { f.usb.openDevice(f.device) }
            verify(exactly = 0) { f.connection.close() }
        }
    }

    @Test
    fun `断开后迟到的打开结果不能恢复已取消连接`() = runBlocking {
        Fixture().use { f ->
            f.blockOpen()
            f.start()
            assertTrue(f.openEntered.await(3, TimeUnit.SECONDS))
            f.manager.disconnect()
            f.openRelease.countDown()
            withTimeout(3000) {
                while (f.connectJob()?.isActive == true) delay(10)
                while (!f.closed) delay(10)
            }
            assertEquals(UsbConnectionState.DISCONNECTED, f.manager.usbState.value)
            verify(exactly = 0) { f.connection.claimInterface(any(), any()) }
        }
    }

    @Test
    fun `其它USB设备拔出不能中断相机`() = runBlocking {
        Fixture().use { f ->
            f.start()
            f.awaitConnected()
            val other = mockk<UsbDevice> { every { deviceName } returns "/dev/bus/usb/other" }
            f.detach(other)
            assertTrue(f.manager.isConnected())
            verify(exactly = 0) { f.connection.close() }
        }
    }

    @Test
    fun `手动断开取消宽限任务而不会自动重连`() = runBlocking {
        Fixture(grace = true).use { f ->
            f.start()
            f.awaitConnected()
            f.detach(f.device)
            val grace = f.job("detachGraceJob")
            assertNotNull(grace)
            f.manager.disconnect()
            grace?.join()
            assertTrue(grace!!.isCancelled)
            assertEquals(UsbConnectionState.DISCONNECTED, f.manager.usbState.value)
            verify(exactly = 1) { f.usb.openDevice(f.device) }
        }
    }

    @Test
    fun `AP使用时USB自动检测不请求权限也不打开设备`() = runBlocking {
        Fixture(apActive = true).use { f ->
            f.start()
            f.manager.checkExistingDevice()
            verify(exactly = 0) { f.usb.openDevice(any()) }
            verify(exactly = 0) { f.usb.requestPermission(any<UsbDevice>(), any<android.app.PendingIntent>()) }
        }
    }

    @Test
    fun `失败后的重连任务正常交接给新连接`() = runBlocking {
        Fixture().use { f ->
            every { f.usb.openDevice(f.device) } returnsMany listOf(null, f.connection)
            f.start()
            f.awaitConnected()
            verify(exactly = 2) { f.usb.openDevice(f.device) }
        }
    }

    @Test
    fun `手动断开取消失败后的退避重连`() = runBlocking {
        Fixture().use { f ->
            every { f.usb.openDevice(f.device) } returns null
            f.start()
            withTimeout(3000) {
                while (f.job("reconnectJob") == null) delay(10)
            }
            val retry = f.job("reconnectJob")!!
            f.manager.disconnect()
            retry.join()
            assertTrue(retry.isCancelled)
            assertEquals(UsbConnectionState.DISCONNECTED, f.manager.usbState.value)
            verify(exactly = 1) { f.usb.openDevice(f.device) }
        }
    }

    @Test fun fiveSimulatedDetachAttachCyclesIgnoreStaleMonitorFailure() = runBlocking {
        Fixture().use { f ->
            f.start()
            f.awaitConnected()
            repeat(5) {
                val old = f.manager.sessionGeneration
                f.detach(f.device)
                assertFalse(f.manager.isConnected())
                f.manager.checkExistingDevice()
                f.awaitConnected()
                f.manager.onMonitorLinkLost(old)
                assertTrue(f.manager.isConnected())
                assertNotEquals(old, f.manager.sessionGeneration)
            }
            verify(exactly = 6) { f.usb.openDevice(f.device) }
            verify(exactly = 0) { f.usb.requestPermission(any<UsbDevice>(), any<android.app.PendingIntent>()) }
        }
    }

    @Test fun lateSystemGrantOpensOnceWithoutPrompt() = runBlocking {
        Fixture().use { f ->
            every { f.usb.hasPermission(f.device) } returns false
            f.start()
            repeat(4) { f.manager.checkExistingDevice() }
            assertNotNull(f.job("grantProbe"))
            every { f.usb.hasPermission(f.device) } returns true
            f.awaitConnected()
            verify(exactly = 1) { f.usb.openDevice(f.device) }
            verify(exactly = 0) { f.usb.requestPermission(any<UsbDevice>(), any<android.app.PendingIntent>()) }
        }
    }

    @Test fun explicitHandoffRequiresNewUserAction() = runBlocking {
        Fixture().use { f ->
            f.start()
            f.awaitConnected()
            f.manager.releaseToBody(f.manager.sessionGeneration)
            repeat(3) { f.manager.checkExistingDevice() }
            assertFalse(f.manager.isConnected())
            assertTrue(f.manager.handedOff)
            f.manager.checkExistingDevice(notifyWhenAbsent = true)
            f.awaitConnected()
            assertFalse(f.manager.handedOff)
            verify(exactly = 2) { f.usb.openDevice(f.device) }
        }
    }

    @Test fun lateDetachOfPreviousEnumerationDoesNotCancelReplacementGrant() = runBlocking {
        Fixture().use { f ->
            f.start()
            f.awaitConnected()
            val old = f.manager.sessionGeneration
            val next = mockk<UsbDevice> {
                every { deviceName } returns "/dev/bus/usb/replacement"
                every { vendorId } returns 0x04b0
                every { productId } returns 0x0455
            }
            every { f.usb.deviceList } returns hashMapOf(next.deviceName to next)
            every { f.usb.hasPermission(next) } returns false
            f.manager.checkExistingDevice()
            assertFalse(f.manager.isConnected())
            assertNotEquals(old, f.manager.sessionGeneration)
            val probe = requireNotNull(f.job("grantProbe"))
            f.detach(f.device)
            repeat(3) { f.manager.checkExistingDevice() }
            assertSame(probe, f.job("grantProbe"))
            assertTrue(probe.isActive)
            verify(exactly = 0) { f.usb.openDevice(next) }
            verify(exactly = 0) { f.usb.requestPermission(any<UsbDevice>(), any<android.app.PendingIntent>()) }
        }
    }

    @Test fun manualEntryAppearsBeforeFullTimeoutButLateSystemGrantStillWorks() = runBlocking {
        Fixture().use { f ->
            every { f.usb.hasPermission(f.device) } returns false
            f.start()
            withTimeout(2200) {
                while (f.manager.usbState.value != UsbConnectionState.PERMISSION_DENIED) delay(10)
            }
            assertTrue(f.job("grantProbe")!!.isActive)
            every { f.usb.hasPermission(f.device) } returns true
            f.awaitConnected()
            verify(exactly = 1) { f.usb.openDevice(f.device) }
            verify(exactly = 0) { f.usb.requestPermission(any<UsbDevice>(), any<android.app.PendingIntent>()) }
        }
    }

    @Test fun localLossBeforeHostDetachKeepsBothEventsWithoutDeviceIdentifiers() = runBlocking {
        Fixture().use { f ->
            f.start()
            f.awaitConnected()
            val old = f.manager.sessionGeneration
            f.diagnostics.frame(old)
            f.manager.onMonitorLinkLost(old)
            f.detach(f.device)
            val report = f.diagnostics.snapshot(f.manager.usbState.value, false, true).render()
            assertTrue(report, "action=CHECK source=STARTUP" in report)
            assertTrue(report, "action=OPEN source=PTP" in report)
            assertTrue(report, "action=LOST source=MONITOR" in report)
            assertTrue(report, "action=CHECK source=LINK_PROBE enum_id=1 session=$old granted=true" in report)
            assertTrue(report, report.indexOf("action=DETACH") > report.indexOf("action=LOST"))
            assertTrue("standby=true" in report)
            assertFalse("/dev/" in report)
            verify(exactly = 0) { f.usb.requestPermission(any<UsbDevice>(), any<android.app.PendingIntent>()) }
        }
    }

    @Test fun usbFilterIsDiscoverableByDefaultAndRegularQueries() {
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        val pm = app.packageManager
        val intent = Intent(UsbManager.ACTION_USB_DEVICE_ATTACHED).setPackage(app.packageName)
        for (flags in listOf(0, android.content.pm.PackageManager.MATCH_DEFAULT_ONLY)) {
            val result = pm.queryIntentActivities(intent, flags or android.content.pm.PackageManager.GET_META_DATA)
            val main = result.single { it.activityInfo.name == "com.nikonlink.app.MainActivity" }
            assertTrue(main.activityInfo.exported)
            assertTrue(main.activityInfo.metaData.getInt(UsbManager.ACTION_USB_DEVICE_ATTACHED) != 0)
            intent.addCategory(Intent.CATEGORY_DEFAULT)
        }
    }

    @Test fun coldIntentPrecedesConnectionServiceAndOnlyItsCurrentTargetOpens() = runBlocking {
        Fixture().use { f ->
            val other = mockk<UsbDevice> {
                every { deviceName } returns "second"
                every { vendorId } returns 1200
                every { productId } returns 1100
            }
            every { f.usb.deviceList } returns linkedMapOf("second" to other, f.device.deviceName to f.device)
            val intent = mockk<Intent>()
            every { intent.action } returns UsbManager.ACTION_USB_DEVICE_ATTACHED
            every { intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) } returns f.device
            assertTrue(f.manager.onActivityAttach(intent, UsbDiagnostics.Source.ACTIVITY_CREATE))
            verify(exactly = 0) { f.usb.openDevice(any()) }
            f.start()
            f.awaitConnected()
            verify(exactly = 1) { f.usb.openDevice(f.device) }
            verify(exactly = 0) { f.usb.openDevice(other) }
            val report = f.diagnostics.snapshot(f.manager.usbState.value, true, false).render()
            val entry = report.indexOf("action=CHECK source=ACTIVITY_CREATE")
            val opening = report.indexOf("action=OPEN_CHECK source=PTP")
            val opened = report.indexOf("action=OPEN source=PTP")
            assertTrue(report, entry >= 0 && opening > entry && opened > opening)
            assertFalse("action=REQUEST " in report)
        }
    }

    @Test fun attachActivityUsesItsCurrentTargetBeforePromptColdAndWarm() = runBlocking {
        for (source in listOf(UsbDiagnostics.Source.ACTIVITY_CREATE, UsbDiagnostics.Source.ACTIVITY_INTENT)) {
            Fixture().use { f ->
                every { f.usb.hasPermission(f.device) } returns false
                f.start()
                val stale = mockk<UsbDevice> { every { deviceName } returns "old-camera" }
                val intent = mockk<Intent>()
                every { intent.action } returns UsbManager.ACTION_USB_DEVICE_ATTACHED
                every { intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) } returns stale
                assertFalse(f.manager.onActivityAttach(intent, source))
                verify(exactly = 0) { f.usb.openDevice(any()) }
                val other = mockk<UsbDevice> {
                    every { deviceName } returns "other"
                    every { vendorId } returns 1200
                    every { productId } returns 1100
                }
                every { f.usb.deviceList } returns linkedMapOf("other" to other, f.device.deviceName to f.device)
                every { intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) } returns f.device
                every { f.usb.hasPermission(f.device) } returns true
                assertTrue(f.manager.onActivityAttach(intent, source))
                f.awaitConnected()
                f.manager.onActivityResumed()
                f.manager.onActivityAttach(intent, source)
                verify(exactly = 1) { f.usb.openDevice(f.device) }
                verify(exactly = 0) { f.usb.openDevice(other) }
                verify(exactly = 0) { f.usb.requestPermission(any<UsbDevice>(), any<android.app.PendingIntent>()) }
                val report = f.diagnostics.snapshot(f.manager.usbState.value, true, false).render()
                assertTrue(report, "action=ATTACH_TARGET source=$source" in report)
                assertTrue(report, "action=OPEN_CHECK source=PTP" in report)
                assertFalse(report, "action=REQUEST " in report)
                assertFalse("/dev/" in report)
            }
        }
    }

    @Test fun grantRevokedBeforeOpenIsNotTrustedAndReturningGrantIsObserved() = runBlocking {
        Fixture().use { f ->
            every { f.usb.hasPermission(f.device) } returnsMany listOf(true, false)
            f.start()
            withTimeout(3000) { while (f.manager.usbState.value != UsbConnectionState.PERMISSION_DENIED) delay(5) }
            verify(exactly = 0) { f.usb.openDevice(any()) }
            every { f.usb.hasPermission(f.device) } returns true
            f.manager.onActivityResumed()
            f.awaitConnected()
            verify(exactly = 1) { f.usb.openDevice(f.device) }
            verify(exactly = 0) { f.usb.requestPermission(any<UsbDevice>(), any<android.app.PendingIntent>()) }
        }
    }

    @Test fun authorizedDeviceSurvivesPtpFailureWithoutPretendingUsbDetached() = runBlocking {
        Fixture().use { f ->
            f.start()
            f.awaitConnected()
            val previous = f.manager.sessionGeneration
            f.manager.onMonitorLinkLost(previous)
            assertEquals(UsbConnectionState.ERROR, f.manager.usbState.value)
            assertTrue(f.manager.recoveringMonitor)
            assertEquals("monitor_link_stalled", f.manager.usbFailCode.value)
            f.awaitConnected()
            f.manager.onMonitorLinkLost(previous)
            assertTrue(f.manager.isConnected())
            assertFalse(f.manager.recoveringMonitor)
            val report = f.diagnostics.snapshot(f.manager.usbState.value, true, false).render()
            assertTrue(report, "action=SAME_DEVICE_RECOVERY source=MONITOR enum_id=1" in report)
            assertFalse(report, "action=NO_DEVICE" in report)
            assertFalse(report, "action=REQUEST " in report)
            verify(exactly = 2) { f.usb.openDevice(f.device) }
        }
    }

    private fun Fixture.prompts173(fail: () -> Boolean = { false }): MutableList<android.app.PendingIntent> {
        val ctx = org.robolectric.RuntimeEnvironment.getApplication()
        every { context.packageName } returns ctx.packageName
        every { context.applicationContext } returns ctx
        every { context.contentResolver } returns ctx.contentResolver
        every { usb.hasPermission(device) } returns false
        val requests = mutableListOf<android.app.PendingIntent>()
        every { usb.requestPermission(any<UsbDevice>(), any()) } answers {
            if (fail()) throw SecurityException("test")
            requests.add(secondArg())
            Unit
        }
        start()
        manager.checkExistingDevice(true)
        assertEquals(1, requests.size)
        return requests
    }

    private fun Fixture.reply173(prompt: android.app.PendingIntent, grant: Boolean, target: UsbDevice = device) {
        val original = org.robolectric.Shadows.shadowOf(prompt).savedIntent
        val reply = mockk<Intent>(relaxed = true)
        every { reply.action } returns original.action
        every { reply.identifier } returns original.identifier
        every { reply.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) } returns target
        every { reply.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false) } returns grant
        receive(reply)
    }

    @Test fun samePathLateGrant173() = permissionSwap173(true)
    @Test fun samePathLateDenial173() = permissionSwap173(false)
    private fun permissionSwap173(grant: Boolean) = runBlocking {
        Fixture().use { f ->
            val requests = f.prompts173()
            f.detach(f.device)
            f.manager.checkExistingDevice(true)
            assertEquals(2, requests.size)
            if (grant) every { f.usb.hasPermission(f.device) } returns true
            f.reply173(requests.first(), grant)
            assertEquals(UsbConnectionState.REQUESTING_PERMISSION, f.manager.usbState.value)
            f.reply173(requests.last(), grant)
            if (grant) f.awaitConnected()
            else assertEquals(UsbConnectionState.PERMISSION_DENIED, f.manager.usbState.value)
            f.reply173(requests.last(), !grant)
            verify(exactly = if (grant) 1 else 0) { f.usb.openDevice(any()) }
        }
    }

    @Test fun missedDetachWithSameAddressDifferentBody173() {
        Fixture().use { f ->
            val requests = f.prompts173()
            val address = f.device.deviceName
            val next = mockk<UsbDevice> {
                every { deviceName } returns address
                every { vendorId } returns 0x04b0
                every { productId } returns 0x044c
            }
            every { f.usb.deviceList } returns hashMapOf(address to next)
            every { f.usb.hasPermission(next) } returns false
            f.manager.checkExistingDevice(true)
            assertEquals(2, requests.size)
            f.reply173(requests.first(), false)
            f.reply173(requests.last(), false, f.device)
            assertEquals(UsbConnectionState.REQUESTING_PERMISSION, f.manager.usbState.value)
            f.reply173(requests.last(), false, next)
            assertEquals(UsbConnectionState.PERMISSION_DENIED, f.manager.usbState.value)
            verify(exactly = 0) { f.usb.openDevice(any()) }
        }
    }

    @Test fun permissionAfterRemoval173() {
        Fixture().use { f ->
            val requests = f.prompts173()
            every { f.usb.deviceList } returns hashMapOf()
            f.reply173(requests.first(), false)
            assertEquals(UsbConnectionState.DISCONNECTED, f.manager.usbState.value)
            verify(exactly = 0) { f.usb.openDevice(any()) }
        }
    }

    @Test fun revokedGrantAndDisconnect173() {
        Fixture().use { f ->
            val requests = f.prompts173()
            f.reply173(requests.first(), true)
            assertEquals(UsbConnectionState.PERMISSION_DENIED, f.manager.usbState.value)
            f.manager.checkExistingDevice(true)
            assertEquals(2, requests.size)
            f.manager.disconnect()
            every { f.usb.hasPermission(f.device) } returns true
            f.reply173(requests.last(), true)
            assertEquals(UsbConnectionState.DISCONNECTED, f.manager.usbState.value)
            verify(exactly = 0) { f.usb.openDevice(any()) }
        }
    }

    @Test fun permissionChooserFailureCanRetry173() {
        Fixture().use { f ->
            var fail = false
            val requests = f.prompts173 { fail }
            f.reply173(requests.first(), false)
            fail = true
            f.manager.checkExistingDevice(true)
            assertEquals(UsbConnectionState.ERROR, f.manager.usbState.value)
            fail = false
            f.manager.checkExistingDevice(true)
            assertEquals(2, requests.size)
            f.reply173(requests.last(), false)
            assertEquals(UsbConnectionState.PERMISSION_DENIED, f.manager.usbState.value)
        }
    }
    private fun replacement174(path: String) = mockk<UsbDevice> {
        every { deviceName } returns path
        every { vendorId } returns 0x04b0
        every { productId } returns 0x044c
    }

    @Test fun lateSystemGrantCannotFollowChangedModel174() = runBlocking {
        Fixture().use { f ->
            val path = f.device.deviceName
            val next = replacement174(path)
            every { f.usb.hasPermission(f.device) } returns false
            every { f.usb.hasPermission(next) } returns true
            every { f.usb.openDevice(next) } returns null
            val bus = java.util.concurrent.atomic.AtomicReference(hashMapOf(path to f.device))
            every { f.usb.deviceList } answers { bus.get() }
            f.start()
            val probe = requireNotNull(f.job("grantProbe"))
            bus.set(hashMapOf(path to next))
            withTimeout(4000) { probe.join() }
            verify(exactly = 0) { f.usb.openDevice(next) }
            verify(exactly = 0) { f.usb.hasPermission(next) }
        }
    }

    @Test fun retryDoesNotMoveToOtherCamera174() = retryTarget174(true)
    @Test fun retryDoesNotAdoptChangedModel174() = retryTarget174(false)
    private fun retryTarget174(alsoOriginal: Boolean) = runBlocking {
        Fixture().use { f ->
            val path = f.device.deviceName
            val other = if (alsoOriginal) "/dev/bus/usb/other" else path
            val next = replacement174(other)
            val bus = java.util.concurrent.atomic.AtomicReference(hashMapOf(path to f.device))
            every { f.usb.deviceList } answers { bus.get() }
            every { f.usb.hasPermission(next) } returns true
            every { f.usb.openDevice(next) } returns null
            every { f.usb.openDevice(f.device) } returnsMany listOf(null, f.connection)
            f.start()
            withTimeout(4000) { while (f.job("reconnectJob") == null) delay(5) }
            val retry = requireNotNull(f.job("reconnectJob"))
            bus.set(linkedMapOf(other to next).apply { if (alsoOriginal) put(path,f.device) })
            withTimeout(4000) { retry.join() }
            if (alsoOriginal) f.awaitConnected()
            verify(exactly = 0) { f.usb.openDevice(next) }
            verify(exactly = 0) { f.usb.hasPermission(next) }
            verify(exactly = if (alsoOriginal) 2 else 1) { f.usb.openDevice(f.device) }
        }
    }

    private class Fixture(grace: Boolean = false, apActive: Boolean = false) : AutoCloseable {
        val context = mockk<Context>(relaxed = true)
        val usb = mockk<UsbManager>()
        val device = mockk<UsbDevice>()
        val connection = mockk<UsbDeviceConnection>(relaxed = true)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val openEntered = CountDownLatch(1)
        val openRelease = CountDownLatch(1)
        @Volatile var closed = false
        private var tx = 0
        val manager: UsbPtpManager
        val diagnostics = UsbDiagnostics()

        init {
            every { context.getSystemService(Context.USB_SERVICE) } returns usb
            every { device.deviceName } returns "/dev/bus/usb/camera"
            every { device.vendorId } returns 0x04b0
            every { device.productId } returns 0x0455
            every { device.serialNumber } returns null
            every { device.configurationCount } returns 1
            every { device.interfaceCount } returns 1
            val intf = mockk<UsbInterface>()
            val input = mockk<UsbEndpoint>()
            val output = mockk<UsbEndpoint>()
            every { device.getInterface(0) } returns intf
            every { intf.interfaceClass } returns 6
            every { intf.interfaceSubclass } returns 1
            every { intf.interfaceProtocol } returns 1
            every { intf.endpointCount } returns 2
            every { intf.getEndpoint(0) } returns input
            every { intf.getEndpoint(1) } returns output
            every { input.type } returns UsbConstants.USB_ENDPOINT_XFER_BULK
            every { input.direction } returns UsbConstants.USB_DIR_IN
            every { output.type } returns UsbConstants.USB_ENDPOINT_XFER_BULK
            every { output.direction } returns UsbConstants.USB_DIR_OUT
            every { usb.deviceList } returns hashMapOf(device.deviceName to device)
            every { usb.hasPermission(device) } returns true
            every { usb.openDevice(device) } returns connection
            every { connection.claimInterface(intf, true) } returns true
            every { connection.close() } answers { closed = true }
            every { connection.bulkTransfer(output, any(), any(), any()) } answers {
                tx = UsbPtpProtocol.parseContainerHeader(secondArg())!!.transactionId
                thirdArg()
            }
            every { connection.bulkTransfer(input, any(), any(), any()) } answers {
                val response = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
                    .putInt(12).putShort(3).putShort(0x2001).putInt(tx).array()
                response.copyInto(secondArg())
                response.size
            }
            val flags = mockk<ConnFlags>()
            every { flags.isEnabled(any()) } returns false
            every { flags.isEnabled(ConnFlags.USB_GRACE) } returns grace
            val ap = mockk<ApConnectionService>()
            every { ap.engaged } returns apActive
            val logger = mockk<AppEventLogger>(relaxed = true)
            every { logger.usbDiagnostics } returns diagnostics
            manager = UsbPtpManager(context, logger, flags, ap)
        }

        fun start() = manager.start(scope)
        fun blockOpen() {
            every { usb.openDevice(device) } answers {
                openEntered.countDown()
                check(openRelease.await(4, TimeUnit.SECONDS))
                connection
            }
        }
        suspend fun awaitConnected() {
            withTimeout(4000) {
                while (!manager.isConnected()) delay(10)
            }
        }
        fun connectJob(): Job? = job("connectJob")
        fun job(name: String): Job? = field(name) as? Job
        private fun field(name: String): Any? =
            UsbPtpManager::class.java.getDeclaredField(name).apply { isAccessible = true }.get(manager)
        fun receive(reply: Intent) = (field("usbReceiver") as BroadcastReceiver).onReceive(context, reply)
        fun detach(detached: UsbDevice) {
            val intent = mockk<Intent>()
            every { intent.action } returns UsbManager.ACTION_USB_DEVICE_DETACHED
            every { intent.getParcelableExtra<UsbDevice>(UsbManager.EXTRA_DEVICE) } returns detached
            (field("usbReceiver") as BroadcastReceiver).onReceive(context, intent)
        }
        override fun close() {
            openRelease.countDown()
            manager.stop()
            scope.cancel()
        }
    }
}
