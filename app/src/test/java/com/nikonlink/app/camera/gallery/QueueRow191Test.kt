package com.nikonlink.app.camera.gallery

import android.app.Application
import androidx.recyclerview.widget.DiffUtil
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.*
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.junit.runner.RunWith
import org.junit.Assert.*

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=Application::class)
class QueueRow191Test {
    private val ctx=RuntimeEnvironment.getApplication()
    private val tx=TransferManager(ctx,mockk(),mockk(),mockk(),mockk(relaxed=true),mockk(),
        mockk { every { wifiFrequencyMhz } returns MutableStateFlow(0) },
        mockk { every { usbIntakeEpoch45 } returns MutableStateFlow(0L) },mockk(relaxed=true),
        mockk(),mockk(relaxed=true),mockk(relaxed=true),mockk())
    private val scope=CoroutineScope(Dispatchers.Default+SupervisorJob())
    private val serial="usb:191-test"
    private val marker=UsbPending131(ctx.noBackupFilesDir,UUID.randomUUID())
    private val root=File(ctx.cacheDir,"n-link_transfer").apply{mkdirs()}
    private fun field(name:String)=TransferManager::class.java.getDeclaredField(name).apply{isAccessible=true}
    @Suppress("UNCHECKED_CAST")
    private val active=field("transferQueue").get(tx) as MutableList<TransferTask>
    private fun snapshot():List<TransferTask> {
        TransferManager::class.java.getDeclaredMethod("publishQueue").apply{isAccessible=true}.invoke(tx)
        return tx.queue.value
    }
    private val observedPins=mutableListOf<String>()
    private fun row(i:Int,session:Int=21,status:TransferTaskStatus=TransferTaskStatus.PENDING):TransferTask{
        val f=CameraFile(42,"DSC_0001.NEF",16384L,0xb103,65537,CameraFileFormat.RAW,
            1734004800000L,captureProof158="123:20241212T120000.10$i")
        val id=captureFile(f,serial)
        val plan=AutoOutput(false,true,null,captureFingerprint=id.fingerprint,
            captureReceipt=id.durableKey,captureEpoch=1,usbSession45=session,legacyReceipt188=id.legacy188)
        val token=checkNotNull(marker.beginBatch(UsbBody47(session,rawHash47(serial)),
            listOf(f to plan),newAdmission=true).single())
        observedPins+=token
        return TransferTask(f,status,automatic=plan).also{
            it.bindPart185(root,UsbEpoch185(session,1,0))
            it.tempFile!!.writeBytes(ByteArray(32){(i+session).toByte()})
            it.admission131=CompletableDeferred(token)
            active+=it
        }
    }
    private suspend fun remove(shown:TransferTask) {
        tx.removeTask(shown)
        withTimeout(10000) {
            while(true){
                val jobs=scope.coroutineContext.job.children.toList()
                if(jobs.isEmpty())break
                jobs.joinAll()
            }
        }
    }
    private fun remaining()=UsbPending131(ctx.noBackupFilesDir,UUID.randomUUID())
        .previous(UsbBody47(99,rawHash47(serial))).map{it.token}.toSet()
    @Before fun start(){tx.pause();field("scope").set(tx,scope)}
    @After fun end(){scope.cancel()}
    @Test fun seventhTapOnlyRemovesTheSelectedRowAndItsInterruptedReceipt()=runBlocking{
        val all=(1..7).map{row(it)}
        val original=all.map{it.tempFile!!.readBytes()}
        remove(snapshot()[6])
        val retained=remaining()
        println("ROW191 live="+all.map{it in active}+" parts="+all.map{it.tempFile!!.isFile}+
            " markers="+observedPins.map{it in retained})
        assertEquals(observedPins.take(6).toSet(),retained)
        assertEquals(all.take(6),active)
        assertFalse(all.last().tempFile!!.exists())
        for(i in 0..5)assertArrayEquals(original[i],all[i].tempFile!!.readBytes())
    }
    @Test fun staleCallbackNeverClearsAReplacement()=runBlocking{
        row(1)
        val stale=snapshot().single()
        active.clear()
        val new=row(1,22)
        snapshot()
        remove(stale)
        println("STALE191 live="+active.size+" part="+new.tempFile!!.isFile+" pins="+remaining().size)
        assertSame(new,active.singleOrNull())
        assertTrue(new.tempFile!!.isFile)
        assertEquals(setOf(observedPins.last()),remaining())
    }
    @Test fun changedOrCompletedRowCannotBeRemovedFromAPreviousSnapshot()=runBlocking{
        val first=row(2)
        val shown=snapshot().single()
        first.status=TransferTaskStatus.DOWNLOADING
        val sibling=row(3)
        remove(shown)
        assertEquals(listOf(first,sibling),active)
        first.status=TransferTaskStatus.COMPLETED
        remove(shown)
        assertEquals(listOf(first,sibling),active)
        remove(snapshot().last())
        assertEquals(listOf(first),active)
    }
    @Test fun adapterKeysFollowTaskIncarnationsEvenForIdenticalPlan(){
        @Suppress("UNCHECKED_CAST")
        val diff=TransferQueueSheet::class.java.getDeclaredField("DIFF").apply{isAccessible=true}.get(null)
            as DiffUtil.ItemCallback<TransferTask>
        val initial=row(2)
        val copy=snapshot().single()
        assertTrue(diff.areItemsTheSame(initial,copy))
        assertFalse(diff.areItemsTheSame(initial,row(3)))
        assertFalse(diff.areItemsTheSame(initial,row(2,22)))
        assertFalse(diff.areItemsTheSame(initial,TransferTask(initial.file,initial.status,automatic=initial.automatic)))
    }
}
