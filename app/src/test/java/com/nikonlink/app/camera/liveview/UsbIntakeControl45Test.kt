package com.nikonlink.app.camera.liveview

import android.content.Context
import android.content.SharedPreferences
import com.nikonlink.app.capture.*
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.device.usb.UsbPtpManager
import io.mockk.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class UsbIntakeControl45Test {
    private val context=mockk<Context>()
    private val prefs=mockk<SharedPreferences>()
    private val editor=mockk<SharedPreferences.Editor>(relaxed=true)
    private val monitor=mockk<LiveViewManager>(relaxed=true)
    private val shooting=mockk<RemoteShootingManager>()
    private val shot=MutableStateFlow(ShootingState.IDLE)
    private val movie=MutableStateFlow(MoviePresentation())
    private var saved=false
    private val settings:AppSettings
    private val control:UsbIntakeControl
    init {
        every {context.getSharedPreferences("nl_settings",Context.MODE_PRIVATE)} returns prefs
        every {prefs.edit()} returns editor
        every {prefs.getBoolean("usb_intake_only",false)} answers {saved}
        every {editor.putBoolean("usb_intake_only",any())} answers {saved=secondArg(); editor}
        every {shooting.commandPending178} returns false
        every {shooting.hasActiveSchedule} returns false
        every {shooting.shootingState} returns shot
        every {shooting.moviePresentation} returns movie
        settings=AppSettings(context)
        control=UsbIntakeControl(settings,monitor,shooting)
    }

    @Test fun oneSwitchStopsWarmStreamAndSurvivesColdStartWithoutCardSync() {
        assertFalse(settings.usbIntakeOnly)
        assertNull(control.setEnabled(true))
        assertTrue(control.enabled.value)
        assertTrue(AppSettings(context).usbIntakeOnly)
        assertNull(control.setEnabled(true))
        assertEquals(1L,settings.usbIntakeEpoch45.value)
        assertNull(control.setEnabled(false))
        assertFalse(AppSettings(context).usbIntakeOnly)
        assertEquals(2L,settings.usbIntakeEpoch45.value)
        verify(exactly=1){monitor.stopLiveView(byUser=true)}
        verify(exactly=0){editor.putBoolean("auto_download",any())}
        coVerify(exactly=0){monitor.startLiveView()}
    }

    @Test fun refuseIntakeInIdleIntervalBetweenScheduledShots() {
        shot.value=ShootingState.IDLE
        every {shooting.hasActiveSchedule} returns true
        assertNotNull(control.setEnabled(true))
        assertFalse(settings.usbIntakeOnly)
        assertEquals(0L,settings.usbIntakeEpoch45.value)
    }

    @Test fun preserveRemoteOperationsAndRecording() {
        shot.value=ShootingState.BULB_EXPOSING
        assertNotNull(control.setEnabled(true))
        shot.value=ShootingState.IDLE
        movie.value=MoviePresentation(body=BodyMovieState.RECORDING)
        assertNotNull(control.setEnabled(true))
        movie.value=MoviePresentation(needsReadback=true)
        assertNotNull(control.setEnabled(true))
        assertFalse(settings.usbIntakeOnly)
        verify(exactly=0){monitor.stopLiveView(any())}
    }

    @Test fun actualManagerRejectsStartBeforeTouchingUsb()=runBlocking {
        settings.usbIntakeOnly=true
        val usb=mockk<UsbPtpManager>()
        val actual=LiveViewManager(mockk(),usb,mockk(),mockk(),mockk(),mockk(),mockk(),settings,context)
        repeat(3){assertFalse(actual.startLiveView())}
        assertEquals(LiveViewState.STOPPED,actual.liveViewState.value)
        verify {usb wasNot Called}
    }
}
