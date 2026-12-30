package com.nikonlink.app.camera.gallery.studio.finish

import android.os.Looper
import com.nikonlink.portrait.api.*
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
@LooperMode(LooperMode.Mode.PAUSED)
internal class Pickup198Test {
    private val ctx get()=RuntimeEnvironment.getApplication()
    private val key get()=Pickup198.Proof("content://docs/1","a".repeat(64),"f".repeat(64),
        PortraitHost.exportModelGeneration12(),"detector2026")
    private fun values()=AesCoefficients(FloatArray(6),FloatArray(12),FloatArray(96),2,2,2,2)
    private class Field(sha:String):PreparedPortrait {
        val closed=AtomicInteger()
        override val frame=FrameKey(sha,100,90,1,"none","upright")
        override val algorithm=Algorithm("fake","1","d".repeat(64),0)
        override val faces=emptyList<Face>()
        override fun render(request:RenderRequest):Status=error("not a renderer")
        override fun close(){check(closed.incrementAndGet()==1)}
        fun owner(epoch:Long)=PortraitHost.Session(null,this,frame,Outcome.READY,modelEpoch12=epoch)
    }

    @Test fun lateSourceRecipeEpochOrObjectInvalidates() {
        val proof=key
        val coeff=values()
        for(wrong in listOf(null,proof.copy(source="content://docs/2"),proof.copy(sha="b".repeat(64)),
            proof.copy(epoch=proof.epoch+1),proof.copy(recipe="8".repeat(64)),proof.copy(detector="old"),proof)){
            val slot=Pickup198()
            val f=Field(proof.sha)
            check(slot.offer(ctx,proof,coeff,f.owner(proof.epoch),1L))
            check(slot.take(wrong,if(wrong===proof)values() else coeff)==null)
            check(f.closed.get()==1 && slot.take(proof,coeff)==null)
        }
    }

    @Test fun oneBorrowNoLateTimerTouch() {
        val p=key
        val slot=Pickup198()
        val f=Field(p.sha)
        val value=values()
        check(slot.offer(ctx,p,value,f.owner(p.epoch),Pickup198.LIMIT))
        val acquired=java.util.Collections.synchronizedList(mutableListOf<PortraitHost.Session>())
        val start=CountDownLatch(1)
        val jobs=(1..8).map{Thread{start.await();slot.take(p,value)?.let{acquired.add(it)}}.apply{start()}}
        start.countDown()
        jobs.forEach{it.join(5000);check(!it.isAlive)}
        check(acquired.size==1 && f.closed.get()==0)
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Pickup198.TTL+500))
        ctx.onTrimMemory(80)
        check(f.closed.get()==0)
        acquired.single().close()
        check(f.closed.get()==1)
    }

    @Test fun budgetSourceAndExistingModelEpoch() {
        val p=key
        val slot=Pickup198()
        val value=values()
        for((bytes,sha,epoch) in listOf(Triple(0L,p.sha,p.epoch),Triple(Pickup198.LIMIT+1,p.sha,p.epoch),
            Triple(1L,"0".repeat(64),p.epoch),Triple(1L,p.sha,p.epoch+1))){
            val f=Field(sha)
            check(!slot.offer(ctx,p,value,f.owner(epoch),bytes))
            check(f.closed.get()==1 && slot.take(p,value)==null)
        }
        val f=Field(p.sha)
        check(slot.offer(ctx,p,value,f.owner(p.epoch),1))
        PortraitHost.modelFilesChanged()
        check(slot.take(p,value)==null && f.closed.get()==1)
    }

    @Test fun timeoutReplacementTrimAndNoDuplicateClose() {
        val p=key
        val slot=Pickup198()
        val value=values()
        fun put()=Field(p.sha).also{check(slot.offer(ctx,p,value,it.owner(p.epoch),1))}
        val first=put()
        val second=put()
        check(first.closed.get()==1 && second.closed.get()==0)
        ctx.onTrimMemory(80)
        check(second.closed.get()==1 && slot.take(p,value)==null)
        val last=put()
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Pickup198.TTL+1))
        check(last.closed.get()==1 && slot.take(p,value)==null)
        slot.discard()
        check(last.closed.get()==1)
    }
    private var pinned205=false
    @org.junit.After fun reset205(){
        if(pinned205)io.mockk.unmockkObject(RenderMemory)
    }
    private fun idle205(){
        // Pin only the Java heap input. The test suite shares a 512 MiB JVM.
        // Keep the same real packet, monitor signal and production admission gate.
        io.mockk.mockkObject(RenderMemory)
        pinned205=true
        io.mockk.every { RenderMemory.remainingHeap() } returns (256L shl 20)
        val app=ctx
        val am=app.getSystemService(android.app.ActivityManager::class.java)
        Shadows.shadowOf(am).setMemoryInfo(android.app.ActivityManager.MemoryInfo().apply{
            availMem=2L shl 30;totalMem=8L shl 30})
        ExportPressure.connect(app)
        // Robolectric resets uptime between tests, but not the pressure cache.
        val pressure=ExportPressure::class.java
        val sample=(pressure.getDeclaredField("cached").apply{isAccessible=true}
            .get(ExportPressure) as java.util.concurrent.atomic.AtomicReference<*>).get()!!
        val stamp=sample.javaClass.getDeclaredField("stamp").apply{isAccessible=true}.getLong(sample)
        val draw=pressure.getDeclaredField("latestDraw").apply{isAccessible=true}.getLong(ExportPressure)
        val now=android.os.SystemClock.uptimeMillis()
        android.os.SystemClock.sleep(maxOf(now,stamp,draw)+901L-now)
        val p=ExportPressure.packetPressure76()
        check(RawSpool145.idle187(p,RenderMemory.remainingHeap()) && p.backlog==0L){
            "Idle test packet=$p, free="+RenderMemory.remainingHeap()
        }
    }
    @Test fun unacknowledgedStaleOrWrongOwnerCannotShare205(){
        idle205()
        val a=key;val b=a.copy(recipe="3".repeat(64))
        val c=values();val owner=Any()
        val slot=Pickup198()
        val f=Field(a.sha)
        check(slot.offer(ctx,a,c,f.owner(a.epoch),1,owner))
        check(!slot.finish205(Any(),true))
        check(slot.take(a,c)==null && f.closed.get()==1)
        check(!slot.finish205(owner,true))
        val next=Field(a.sha)
        check(slot.offer(ctx,a,c,next.owner(a.epoch),1,owner))
        check(slot.finish205(owner,true))
        check(!slot.stage205(Any(),a,b,c))
        for(wrong in listOf(b.copy(sha="4".repeat(64)),b.copy(source="content://other/1"),
            b.copy(epoch=a.epoch+1),b.copy(detector="new"))){
            check(!slot.stage205(owner,a,wrong,c))
        }
        check(!slot.stage205(owner,b,a,c))
        check(!slot.stage205(owner,a,b,values()))
        check(slot.stage205(owner,a,b,c))
        check(!slot.finish205(owner,false))
        check(next.closed.get()==1 && slot.take(b,c)==null)
    }
    @Test fun originalDeadlineSurvivesAcceptedHsl205(){
        idle205()
        val a=key;val b=a.copy(recipe="b".repeat(64))
        val c=values();val owner=Any()
        val slot=Pickup198()
        fun seed()=Field(a.sha).also {f->
            check(slot.offer(ctx,a,c,f.owner(a.epoch),1,owner))
            check(slot.finish205(owner,true))
        }
        val first=seed()
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Pickup198.TTL-1))
        check(slot.stage205(owner,a,b,c))
        check(slot.finish205(owner,true))
        Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1))
        check(first.closed.get()==1 && slot.take(b,c)==null)
        val pending=seed()
        check(slot.stage205(owner,a,b,c))
        ctx.onTrimMemory(80)
        check(pending.closed.get()==1 && !slot.finish205(owner,true))
        val last=seed()
        check(slot.stage205(owner,a,b,c) && slot.finish205(owner,true))
        check(slot.take(a,c)==null && last.closed.get()==1 && slot.take(b,c)==null)
    }
    @Test fun oneShotHslAndOldOwner205(){
        idle205()
        val a=key;val b=a.copy(recipe="2".repeat(64))
        val slot=Pickup198()
        val c=values();val owner=Any()
        val first=Field(a.sha)
        check(slot.offer(ctx,a,c,first.owner(a.epoch),1L,Any()))
        val fresh=Field(a.sha)
        check(slot.offer(ctx,a,c,fresh.owner(a.epoch),Pickup198.LIMIT,owner))
        check(first.closed.get()==1 && !slot.finish205(Any(),false))
        check(slot.finish205(owner,true))
        check(slot.stage205(owner,a,b,c))
        check(slot.finish205(owner,true))
        checkNotNull(slot.take(b,c)).close()
        check(fresh.closed.get()==1 && slot.take(b,c)==null)
        check(!slot.stage205(owner,b,a,c))
    }
    @Test fun noRetargetOnMonitorPressure205(){
        idle205()
        val a=key;val c=values();val owner=Any();val slot=Pickup198()
        val field=Field(a.sha)
        check(slot.offer(ctx,a,c,field.owner(a.epoch),1,owner))
        check(slot.finish205(owner,true))
        check(slot.current205(owner,a))
        ExportPressure.monitorDrawn()
        try{
            val pressure=ExportPressure.packetPressure76()
            check(pressure.status!=QueuedMonitorPressure.PASSIVE)
            check(!RawSpool145.idle187(pressure,RenderMemory.remainingHeap()))
            check(!slot.stage205(owner,a,a.copy(recipe="5".repeat(64)),c))
            check(field.closed.get()==1 && slot.take(a,c)==null)
        }finally{android.os.SystemClock.sleep(1000)}
    }
}
