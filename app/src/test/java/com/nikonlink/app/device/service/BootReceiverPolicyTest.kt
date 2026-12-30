package com.nikonlink.app.device.service

import android.app.Application
import android.app.ForegroundServiceStartNotAllowedException
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[35])
class BootReceiverPolicyTest {
    private class StartContext(private val failure:IllegalStateException?=null):
        ContextWrapper(RuntimeEnvironment.getApplication() as Application) {
        val attempts=ArrayList<Intent>()
        override fun startForegroundService(service:Intent):ComponentName? {
            attempts+=service
            failure?.let{throw it}
            return service.component
        }
    }

    @Test fun backgroundPolicyDenialIsDeferredWithoutRetry() {
        for(action in listOf(Intent.ACTION_BOOT_COMPLETED,"android.intent.action.QUICKBOOT_POWERON")){
            val context=StartContext(ForegroundServiceStartNotAllowedException("background start not allowed"))
            BootReceiver().onReceive(context,Intent(action))
            assertEquals(1,context.attempts.size)
            assertEquals(ConnectionService::class.java.name,context.attempts.single().component?.className)
        }
    }

    @Test fun allowedBootAndUnexpectedErrorsAreNotSuppressed() {
        val context=StartContext()
        BootReceiver().onReceive(context,Intent("com.nikonlink.unrelated"))
        assertTrue(context.attempts.isEmpty())
        BootReceiver().onReceive(context,Intent(Intent.ACTION_BOOT_COMPLETED))
        assertEquals(1,context.attempts.size)
        val fault=IllegalStateException("not a background-start decision")
        val e=runCatching{BootReceiver().onReceive(StartContext(fault),Intent(Intent.ACTION_BOOT_COMPLETED))}.exceptionOrNull()
        assertSame(fault,e)
    }
}
