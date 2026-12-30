package com.nikonlink.app.camera.gallery

import android.content.Context
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.common.AppSettings
import io.mockk.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class JointLease186Test {
    private fun manager(ctx:Context): TransferManager {
        val prefs=AppSettings(ctx)
        return TransferManager(ctx,mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),
            mockk(relaxed=true),mockk(relaxed=true),mockk {every {wifiFrequencyMhz} returns MutableStateFlow(0)},
            prefs,mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true),mockk(relaxed=true))
    }
    private fun TransferManager.field(key:String)=javaClass.getDeclaredField(key).apply{isAccessible=true}
    @Suppress("UNCHECKED_CAST")
    private fun TransferManager.live()=field("transferQueue").get(this) as MutableList<TransferTask>
    private fun TransferManager.put(key:String,x:Any?)=field(key).set(this,x)
    private fun TransferManager.get(key:String)=field(key).get(this)
    private suspend fun awaitUntil(ok:()->Boolean)=withTimeout(5000) { while(!ok())delay(5) }

    // The writer can still be inside a blocking read after cooperative cancellation.
    // Synchronise on actual release, without depending on any real USB or media provider.
    @Test fun pauseThenResetJoinsCancelledWriterBeforeReclaim()=runBlocking {
        val ctx:Context=RuntimeEnvironment.getApplication()
        val b=OwnedPart186Test.Box(ctx.cacheDir)
        val tx=manager(ctx)
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val canExit=CompletableDeferred<Unit>()
        val waiting=CompletableDeferred<Unit>()
        val writer=scope.launch{
            try{ awaitCancellation() }
            finally{ withContext(NonCancellable){waiting.complete(Unit);canExit.await()} }
        }
        try{
            tx.put("scope",scope)
            tx.live().add(b.task);tx.put("currentTask",b.task);tx.put("currentJob",writer)
            tx.pause();waiting.await()
            val remembered=tx.get("currentJob")===writer
            tx.cancelAll()
            awaitUntil{tx.live().isEmpty()}
            // Ensure a no-join implementation has run its retirement action.
            if(!remembered)awaitUntil{tx.get("detachCount132")==0}
            val active=b.original.isFile
            val resetHeld=(tx.get("detachCount132") as Int)>0
            println("RESET186 paused=true writerWaiting="+!writer.isCompleted+" joined=$remembered activeFile=$active blocked=$resetHeld")
            canExit.complete(Unit);writer.join()
            awaitUntil{tx.get("detachCount132")==0}
            check(!b.original.exists())
            check(remembered && active && resetHeld){"detached while old writer still active"}
        }finally{canExit.complete(Unit);scope.cancel()}
    }

    @Test fun staleDetachedAliasCannotDeleteAdoptedOriginal()=runBlocking {
        val ctx:Context=RuntimeEnvironment.getApplication()
        val b=OwnedPart186Test.Box(ctx.cacheDir)
        val detached=b.task.copy()
        val lease=requireNotNull(b.offer())
        val e=b.commit(lease)
        check(lease.retired && b.task.tempFile==null && !b.original.exists())
        // Reconstruct an interrupted post-rename, pre-unlink state. The stale UUID
        // may be cleaned, while the committed source and its ticket must survive.
        Files.createLink(b.original.toPath(),e.source.toPath())
        val manual=TransferTask(b.file,TransferTaskStatus.PENDING,detached.tempFile)
        val newPart=manual.bindManual186(b.cache)
        check(newPart!=b.original);newPart.writeText("unrelated")
        discardParts132(b.cache,listOf(detached,b.task),emptyList())
        check(!b.original.exists() && newPart.readText()=="unrelated")
        val pending=b.journal().pending().single()
        check(e==pending)
        b.verify(pending)
        println("JOINT186 staleAlias=false pending=1 bytes="+e.source.length()+" unrelated=true")
    }

    @Test fun cancelWhileLinkedThenRetryWithChangedEpoch()=runBlocking {
        val ctx:Context=RuntimeEnvironment.getApplication()
        val b=OwnedPart186Test.Box(ctx.cacheDir)
        val lease=requireNotNull(b.offer())
        val saved=runCatching{b.commit(lease){
            if(b.stat.observed){b.current=false;throw CancellationException("detach")}
        }}
        check(saved.exceptionOrNull() is CancellationException && b.journal().pending().isEmpty())
        check(!lease.retired && b.original.isFile)
        b.task.bindPart185(b.cache,b.tag.copy(card=8))
        val fresh=requireNotNull(b.task.tempFile)
        check(!b.original.exists()&&fresh!=b.original && !fresh.exists())
        b.clean()
        println("JOINT186 cancellationBeforeRename=true stale=false published=0")
    }

    @Test fun sameHandleReorderedQueueCannotAdoptAnotherPrefetch()=runBlocking {
        val ctx:Context=RuntimeEnvironment.getApplication()
        val tx=manager(ctx)
        val dir=File(ctx.cacheDir,"n-link_transfer").apply {mkdirs()}
        val f=CameraFile(75,"IMG_1.NEF",37L,0xb103,1)
        val old=TransferTask(f,TransferTaskStatus.PENDING)
        val newer=old.copy()
        val prefix=File.createTempFile("next_",".part",dir).apply{writeText("old bytes")}
        val type=TransferManager::class.java.declaredClasses.first{it.simpleName=="Prefix"}
        val ctor=type.declaredConstructors.first{it.parameterCount==3}.apply{isAccessible=true}
        val epoch=TransferManager::class.java.getDeclaredMethod("usbEpoch185").apply{isAccessible=true}.invoke(tx)
        val pin=ctor.newInstance(old,epoch,prefix)
        @Suppress("UNCHECKED_CAST")
        val map=tx.get("prefixes") as MutableMap<Int,Any>
        map[f.handle]=pin
        tx.live().addAll(listOf(newer,old))
        val method=TransferManager::class.java.getDeclaredMethod("processQueue",kotlin.coroutines.Continuation::class.java).apply{isAccessible=true}
        kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Unit> {c -> method.invoke(tx,c)}
        val selected=checkNotNull(newer.tempFile)
        check(!prefix.exists()&&map.isEmpty()&&!selected.exists()&&newer.ownsManual186()&&old.tempFile==null)
        check(newer.status==TransferTaskStatus.PENDING)
        println("JOINT186 sameHandleReselected=true noAdopt=true oldPrefixGone=true")
    }

    @Test fun crashedStagingReclaimsOnlyKnownAlias() {
        val ctx:Context=RuntimeEnvironment.getApplication()
        val b=OwnedPart186Test.Box(ctx.cacheDir)
        val unfinished=File(b.root,".new-910").apply { check(mkdirs()) }
        val alias=File(unfinished,"origin.nef")
        Files.createLink(alias.toPath(),b.original.toPath())
        File(unfinished,"source-v1").writeText("interrupted")
        val other=File(b.root,".new-911").apply { check(mkdirs()) }
        val unknown=File(other,"unknown.bin").apply{writeText("preserve")}
        check(b.journal().pending().isEmpty())
        assertArrayEquals(b.bytes,b.original.readBytes())
        check(!unfinished.exists() && unknown.readText()=="preserve")
        println("JOINT186 orphanReclaimed=true unknownRetained=true original=true")
    }

    @Test fun resetCannotInvalidateAReorderedManualTicket()=runBlocking {
        val ctx:Context=RuntimeEnvironment.getApplication()
        val b=OwnedPart186Test.Box(ctx.cacheDir)
        val tx=manager(ctx)
        val scope=CoroutineScope(SupervisorJob()+Dispatchers.Unconfined)
        val canExit=CompletableDeferred<Unit>()
        val blocked=CompletableDeferred<Unit>()
        val writer=scope.launch{
            try{awaitCancellation()}finally{withContext(NonCancellable){blocked.complete(Unit);canExit.await()}}
        }
        try {
            tx.put("scope",scope)
            tx.live().add(b.task);tx.put("currentTask",b.task);tx.put("currentJob",writer)
            tx.cancelAll();blocked.await()
            val newTask=TransferTask(b.file,TransferTaskStatus.PENDING)
            val fresh=newTask.bindManual186(b.cache).apply{writeText("fresh")}
            tx.put("isPaused",true)
            tx.live().add(newTask)
            check((tx.get("detachCount132") as Int)>0 && tx.get("currentTask")==null)
            check(b.original.isFile)
            canExit.complete(Unit);writer.join()
            awaitUntil{tx.get("detachCount132")==0}
            check(!b.original.exists() && fresh.readText()=="fresh")
            check(tx.live().single()===newTask)
            println("JOINT186 detaching=true heldReplacement=true isolated=true")
        }finally{canExit.complete(Unit);scope.cancel()}
    }
}
