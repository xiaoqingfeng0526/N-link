package com.nikonlink.app.ui.processing

import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class OriginalSession57Test {
    @Test fun sameSettingsDoNotRevivePreviousOwner()=runBlocking {
        val output=mutableListOf<String>()
        val first=OriginalSession57()
        val shape=OriginalSession57()
        val last=OriginalSession57()
        first.publish(first){output+="first"}
        first.publish(shape){output+="late first tile"}
        shape.publish(shape){output+="shape"}
        first.publish(last){output+="late first status"}
        shape.publish(last){output+="late shape tile"}
        last.publish(last){output+="last"}
        last.publish(null){output+="after close"}
        assertEquals(listOf("first","shape","last"),output)
    }

    @Test fun canceledEvenIfStillCurrent()=runBlocking {
        val owner=OriginalSession57()
        var attempted=false
        var published=false
        val job=launch {
            currentCoroutineContext().cancel()
            attempted=true
            owner.publish(owner){published=true}
        }
        job.join()
        assertTrue(attempted)
        assertTrue(job.isCancelled)
        assertFalse(published)
    }

    @Test fun lateProviderFailureCannotReplaceNewStatus()=runBlocking {
        val owner=OriginalSession57()
        val entered=CompletableDeferred<Unit>()
        val proceed=CountDownLatch(1)
        var status="loading"
        var attempted=false
        var current:OriginalSession57?=owner
        val job=launch {
            try {
                withContext(Dispatchers.IO) {
                    entered.complete(Unit)
                    check(proceed.await(5, TimeUnit.SECONDS))
                    throw IOException("late failure")
                }
            } catch(e:IOException) {
                attempted=true
                owner.publish(current){status=e.message.orEmpty()}
            }
        }
        try {
            withTimeout(5000){entered.await()}
            current=OriginalSession57()
            status="new"
        } finally {proceed.countDown()}
        job.join()
        assertTrue(attempted)
        assertEquals("new",status)
    }

    @Test fun cancelledDuringReadCannotPublishEvenOnIOException()=runBlocking {
        val owner=OriginalSession57()
        var result="retained"
        var attempted=false
        val job=launch {
            try {
                currentCoroutineContext().cancel()
                throw IOException("provider closed while leaving")
            } catch(e:IOException) {
                attempted=true
                owner.publish(owner){result=e.message.orEmpty()}
            }
        }
        job.join()
        assertTrue(attempted)
        assertTrue(job.isCancelled)
        assertEquals("retained",result)
    }
}
