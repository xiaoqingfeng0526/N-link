package com.nikonlink.app.camera.gallery

import com.nikonlink.app.camera.gallery.studio.finish.*
import android.net.Uri
import io.mockk.*
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.*
import java.io.File
import androidx.room.Room
import com.nikonlink.app.shared.data.NLinkDatabase
import com.nikonlink.app.shared.common.AppSettings
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class Pair196Test {
    private val manager=spyk(mockk<TransferManager>())
    private fun file(jpeg:Boolean):CameraFile{
        val h=if(jpeg)21 else 22
        val t=if(jpeg)0x3801 else 0xb103
        val name=if(jpeg)"DSC_0001.JPG" else "DSC_0001.NEF"
        val b=ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(65537).putShort(t.toShort()).putShort(0).putInt(4096)
        b.position(38); b.putInt(17); b.position(52)
        for (s in listOf(name,"20240229T125959.123")) {
            b.put((s.length+1).toByte());b.put(s.toByteArray(Charsets.UTF_16LE));b.putShort(0)
        }
        return TransferManager::class.java.getDeclaredMethod("parseObjectInfo",Int::class.javaPrimitiveType,ByteArray::class.java)
                .apply{isAccessible=true}.invoke(manager,h,b.array().copyOf(b.position())) as CameraFile
    }
    private fun batch(files:List<CameraFile>,seen:Set<String> =emptySet())=
        planCameraIntake(CameraIntakeOrigin.CAPTURE,files,true,true,AutoOutput.Mode.BOTH,FinishRecipe(),"DCIM","usb:same",seen,delivery=AutoDelivery11.BOTH).outputs
    private fun receipts(p:AutoOutput)=setOf(p.captureReceipt!!,p.legacyReceipt188!!)
    private val ctx=RuntimeEnvironment.getApplication()
    private fun database()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"pair196.db").allowMainThreadQueries().build()
    private suspend fun open(db:NLinkDatabase)=spyk(FinishStore(ctx,AppSettings(ctx)).apply{database=db}).also {
        every {it.resumeJobs()} just Runs
        // The synthetic fixture supplies both roles. Do not schedule fallback for a missing companion.
        it.editorScope.coroutineContext.job.cancelAndJoin()
    }

    @Test fun secondShotNotAcknowledgedAsTheFirst()=runBlocking { collision(true, false) }
    @Test fun newJpegThenLateRawCannotAttachToOlderOrphan()=runBlocking { collision(false, false) }
    @Test fun newRawThenLateJpegCannotAttachToOlderOrphan()=runBlocking { collision(false, true) }

    private suspend fun collision(complete:Boolean,reverse:Boolean) {
        val input=listOf(file(true),file(false))
        val first=batch(input)
        val g=first.getValue(21).pairedDeliveryGroup!!
        val oldSet=receipts(first.getValue(21))+receipts(first.getValue(22))
        val identical=batch(input,oldSet)
        check(identical.isEmpty())
        val after=batch(input)
        check(after.keys==first.keys)
        val journal=CaptureSourceJournal11(File(ctx.noBackupFilesDir,CaptureSourceJournal11.DIRECTORY))
        var db=database()
        try{
            var store=open(db)
            fun prep(id:Int,version:Int):CaptureSourceJournal11.Entry {
                val plan=(if(version==0)first else after).getValue(id)
                val name=input.single{it.handle==id}.fileName
                val style=FinishRecipe(color=ColorLayer(adjust=Adjust(brightness=.1f*(version+1)+if(id==21)0f else .04f)))
                val temp=File(ctx.cacheDir,name).apply{writeBytes(ByteArray(4096){(it+3*version+id).toByte()})}
                return store.prepareCaptureSource(temp,name,style,false,"dcim",0,plan::sourceReceipt,{},
                    delivery=plan.delivery,pairedGroup=plan.pairedDeliveryGroup)
            }
            val order=if(reverse) listOf(22,21) else listOf(21,22)
            val start=if(complete) order else order.take(1)
            val initial=start.map { prep(it,0).also { e->store.acceptCapturedSource(e){} } }
            check(initial.all { it.recipe==initial.first().recipe && it.pairedGroup==g })
            val before=db.studioDao().pendingProgress47()
            check(before.size==initial.size)
            db.close()
            db=database()
            store=open(db)
            val originals=initial.map{it.receipt}
            val replay=start.map{prep(it,0).also{e->store.acceptCapturedSource(e){}}}
            assertEquals(originals,replay.map{it.receipt})
            assertEquals(initial.size,db.studioDao().pendingProgress47().size)
            val other=order.map { id->
                db.close()
                db=database()
                store=open(db)
                val e=prep(id,1)
                check(initial.none { it.sha==e.sha || it.receipt==e.receipt })
                store.acceptCapturedSource(e){}
                e
            }
            val jobs=db.studioDao().pendingProgress47()
            val ack=other.count{journal.admitted49(it)}
            val fromNew=jobs.count{row->other.any{StudioPhoto(Uri.fromFile(it.source),it.name).source==row.source}}
            val orphaned=other.count{e->journal.admitted49(e)&&jobs.none{it.source==StudioPhoto(Uri.fromFile(e.source),e.name).source}}
            println("PAIR196 complete=$complete reverse=$reverse sameCameraSlotStampHandles=true preEviction="+identical.size+" postEviction="+after.size+
                " sameGroup="+(after.values.all{it.pairedDeliveryGroup==g})+" frozenOld="+other.count{it.recipe==initial[0].recipe}+
                " room="+jobs.size+" ackNew=$ack jobsForNew=$fromNew orphaned=$orphaned")
            println("LINK196 complete=$complete reverse=$reverse detached="+other.count{it.pairedGroup==null}+" staleRecipe="+other.count{it.recipe==initial[0].recipe})
            assertEquals("a changed source cannot be marked as transferred against a prior ticket",0,orphaned)
            assertEquals(2,ack)
            assertEquals(2,fromNew)
            check(other.all{it.pairedGroup==null && it.recipe!=initial[0].recipe})
            check(other[0].recipe!=other[1].recipe)
            check(other.map{it.delivery}==order.map{if(it==21) AutoDelivery11.QUICK else AutoDelivery11.FULL})
            check(other.all{journal.verify(it){}})
            val second=order.reversed().map{prep(it,1).also{e->store.acceptCapturedSource(e){}}}
            check(second.reversed()==other)
            assertEquals(initial.size+2,db.studioDao().pendingProgress47().size)
            check(before.all { row->jobs.any{it.ticket==row.ticket && it.source==row.source} })
            assertTrue(initial.all{journal.verify(it){}})
            assertEquals(initial.size+2,jobs.size)
            assertEquals(initial.size,journal.capturedPairs().size)
        }finally{db.close()}
    }
}
