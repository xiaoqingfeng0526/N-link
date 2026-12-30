package com.nikonlink.app

import android.Manifest
import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import com.nikonlink.app.device.service.ConnectionService
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35],application=Application::class,manifest=Config.NONE)
class ConnectionLaunch214Test {
    private val app=RuntimeEnvironment.getApplication() as Application
    private val sh=Shadows.shadowOf(app)
    private val notify=Manifest.permission.POST_NOTIFICATIONS
    private val scan=Manifest.permission.BLUETOOTH_SCAN
    private val connect=Manifest.permission.BLUETOOTH_CONNECT

    @Test fun notificationRefusalKeepsServiceAvailableWithoutRePrompt() {
        sh.grantPermissions(connect,scan)
        sh.denyPermissions(notify)
        val host=Robolectric.buildActivity(ComponentActivity::class.java).create().start()
        val a=host.get()
        val gate=ConnectionLaunch214()
        val denied:()->Unit={error("Only notifications declined")}
        val start:()->Unit={ContextCompat.startForegroundService(a,Intent(a,ConnectionService::class.java));Unit}
        gate.bind(a,denied,start)
        assertEquals(listOf(notify),gate.requests(a))
        gate.resolved(a,denied,start)
        assertNull(sh.nextStartedService)
        host.resume().visible()
        assertEquals(ConnectionService::class.java.name,sh.nextStartedService.component?.className)
        gate.resolved(a,denied,start)
        host.pause().resume()
        assertNull(sh.nextStartedService)
        assertTrue(ConnectionLaunch214().requests(a).isEmpty())
        assertEquals(PackageManager.PERMISSION_DENIED,ContextCompat.checkSelfPermission(a,notify))
        host.pause().stop().destroy()
    }

    @Test fun noEmptyGrantAndNoBackgroundOrStaleStartup() {
        sh.denyPermissions(connect,scan,notify)
        val host=Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val a=host.get()
        val gate=ConnectionLaunch214()
        var denied=0
        var runs=0
        gate.bind(a,{denied++},{runs++})
        assertEquals(0,runs)
        assertTrue(gate.requests(a).containsAll(listOf(scan,connect)))
        gate.resolved(a,{denied++},{runs++})
        assertEquals(1,denied)
        host.pause().stop()
        sh.grantPermissions(scan,connect)
        gate.resolved(a,{denied++},{runs++})
        assertEquals(0,runs)
        host.restart().start().resume()
        assertEquals(1,runs)
        assertEquals(1,denied)
        host.pause().stop().destroy()
        ConnectionLaunch214().resolved(a,{error("destroyed")},{error("destroyed")})
    }

    @Test fun backgroundRefusalDefersUntilVisibleResumeAndUnexpectedErrorsRemainVisible() {
        sh.grantPermissions(connect,scan,notify)
        val host=Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val a=host.get()
        val gate=ConnectionLaunch214()
        var attempts=0
        val request:()->Unit={
            if(++attempts==1) throw ForegroundServiceStartNotAllowedException("background")
        }
        gate.bind(a,{fail()},request)
        gate.resolved(a,{fail()},request)
        assertEquals(1,attempts)
        host.pause().resume()
        host.pause().resume()
        assertEquals(2,attempts)
        val fault=IllegalStateException("unexpected")
        val got=runCatching{ConnectionLaunch214().resolved(a,{fail()},{throw fault})}.exceptionOrNull()
        assertSame(fault,got)
        a.finish()
        ConnectionLaunch214().resolved(a,{fail()},{fail()})
        host.pause().stop().destroy()
    }
}
