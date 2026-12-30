package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/**
 * Delays a not-yet-started queued render only if a live view was just late.
 * Returning never grants a GPU lease: the existing renderer rechecks pressure
 * and reserves the actual working set as before.
 */
internal enum class QueuedMonitorPressure { READY, TEMP_OR_MEMORY_DENIED, PASSIVE, LATE }
internal enum class QueuedMonitorWaitEnd { SKIPPED, STABLE, DEADLINE, NO_MONITOR, TEMP_OR_MEMORY }
internal data class QueuedMonitorWaitResult(val outcome:QueuedMonitorWaitEnd,val waitedMs:Long)

internal suspend fun waitForQueuedMonitor(
    now:()->Long,
    read:()->QueuedMonitorPressure,
    pause:suspend (Long)->Unit,
    budgetMs:Long=1250L,
    stableMs:Long=180L,
    sampleMs:Long=30L,
):QueuedMonitorWaitResult {
    require(budgetMs in 1..2000&&stableMs in 1..budgetMs&&sampleMs in 1..budgetMs)
    currentCoroutineContext().ensureActive()
    val started=now()
    if(read()!=QueuedMonitorPressure.LATE)return QueuedMonitorWaitResult(QueuedMonitorWaitEnd.SKIPPED,0)
    var stableFrom:Long?=null
    while(true){
        currentCoroutineContext().ensureActive()
        val clock=now()
        val elapsed=(clock-started).coerceAtLeast(0)
        val state=read()
        if(state==QueuedMonitorPressure.TEMP_OR_MEMORY_DENIED)
            return QueuedMonitorWaitResult(QueuedMonitorWaitEnd.TEMP_OR_MEMORY,elapsed)
        if(state==QueuedMonitorPressure.PASSIVE)
            return QueuedMonitorWaitResult(QueuedMonitorWaitEnd.NO_MONITOR,elapsed)
        if(elapsed>=budgetMs)
            return QueuedMonitorWaitResult(QueuedMonitorWaitEnd.DEADLINE,elapsed)
        if(state==QueuedMonitorPressure.LATE)stableFrom=null
        else {
            if(stableFrom==null)stableFrom=clock
            if(clock-stableFrom>=stableMs)
                return QueuedMonitorWaitResult(QueuedMonitorWaitEnd.STABLE,elapsed)
        }
        pause(minOf(sampleMs,budgetMs-elapsed))
    }
}

