package com.nikonlink.app.camera.gallery.studio.finish

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class FinishWake51Test {
    @Test fun stalledReadMergesRequestsAndRechecksOnce() = runBlocking {
        val parent = SupervisorJob()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runs = AtomicInteger()
        val gate = FinishStore.Wake49(CoroutineScope(parent)) {
            if (runs.incrementAndGet() == 1) {
                started.complete(Unit)
                release.await()
            }
        }
        try {
            withTimeout(10_000) {
                gate.signal()
                started.await()
                coroutineScope {
                    repeat(4) { launch(Dispatchers.Default) { repeat(1024) { gate.signal() } } }
                }
                assertEquals(1, parent.children.count())
                release.complete(Unit)
                parent.children.toList().joinAll()
                assertEquals(2, runs.get())
                gate.signal()
                parent.children.toList().joinAll()
                assertEquals(3, runs.get())
            }
        } finally { parent.cancelAndJoin() }
    }

    @Test fun cancellationDiscardsPendingWake() = runBlocking {
        val parent = SupervisorJob()
        val started = CompletableDeferred<Unit>()
        val runs = AtomicInteger()
        val gate = FinishStore.Wake49(CoroutineScope(parent)) {
            runs.incrementAndGet()
            started.complete(Unit)
            awaitCancellation()
        }
        try {
            gate.signal()
            withTimeout(10_000) { started.await() }
            gate.signal()
        } finally { parent.cancelAndJoin() }
        gate.signal()
        assertEquals(1, runs.get())
        assertFalse(parent.children.any())
    }
}
