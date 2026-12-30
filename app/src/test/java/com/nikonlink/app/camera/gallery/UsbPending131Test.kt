package com.nikonlink.app.camera.gallery

import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class UsbPending131Test {
    @get:Rule val folder = TemporaryFolder()
    private val serial = "usb:exampleSerial001"
    private val body = UsbBody47(4,rawHash47(serial))
    private val process = UUID.randomUUID()
    private fun active() = UsbPending131(folder.root,process)
    private fun restarted() = UsbPending131(folder.root,UUID.randomUUID())
    private fun photo(id:Int=1) = CameraFile(id,"DSC_0001.JPG",17434L,0x3801,123,CameraFileFormat.JPEG,1750000000000L+id)
    private fun plan(file:CameraFile):AutoOutput {
        val capture=captureFile(file,serial)
        return AutoOutput(true,false,null,captureFingerprint=capture.fingerprint,captureReceipt=capture.durableKey,
            captureEpoch=3,usbSession45=body.session)
    }

    @Test fun interruptedBurstOnlyReportsUnfinishedNeverDownloadsAndDoesNotUseSerialText() {
        val jobs=(1..3).map { val f=photo(it);f to plan(f) }
        val journal=active()
        val marks=journal.beginBatch(body,jobs)
        check(marks.all { it!=null } && marks.distinct().size==3)
        check(active().beginBatch(body,jobs)==marks)
        check(active().previous(body).isEmpty() && active().notice(body)==null)
        check(journal.finish(marks.first()))
        val next=restarted()
        val changedSession=body.copy(session=28)
        check(next.previous(changedSession).map { it.token }==marks.drop(1))
        check(next.notice(body)!!.contains("2 项"))
        check(next.previous(body,setOf(jobs[1].second.captureReceipt!!)).single().token==marks.last())
        check(next.previous(body).size==2)
        check(next.previous(body.copy(digest=rawHash47("usb:another"))).isEmpty())
        check(next.previous(null).isEmpty())
        check(!next.finish(null)&&!next.finish(marks.first())&&!next.finish("../../bad"))
        check(next.finish(marks[1]))
        check(next.previous(body).single().token==marks.last())
        check(folder.root.walk().filter{it.isFile}.all{serial !in it.readBytes().toString(Charsets.ISO_8859_1)})
    }

    @Test fun staleCompletionCannotEraseReplacementOrSameNameDifferentCard() {
        val f=photo()
        val second=f.copy(storageId=124)
        val journal=active()
        val old=checkNotNull(journal.begin(body,f,plan(f)))
        val different=checkNotNull(journal.begin(body,second,plan(second)))
        check(journal.finish(old))
        val next=checkNotNull(journal.begin(body,f,plan(f)))
        check(next!=old&&!journal.finish(old))
        check(restarted().previous(body).map{it.token}==listOf(different,next))
        val newProcess=restarted()
        val newer=checkNotNull(newProcess.begin(body,f,plan(f)))
        check(newer!=next && journal.finish(next))
        check(restarted().previous(body).map{it.token}==listOf(different,newer))
    }

    @Test fun unsupportedAndStaleIdentitiesAreSeparatedBeforeCommitting() {
        val f=photo()
        val out=plan(f)
        val journal=active()
        val jobs=listOf(f to out, f.copy(handle=92) to out, f to null, f to out.copy(captureReceipt=null),
            f to out.copy(usbSession45=7),f.copy(captureTimeMillis=null) to out,
            f.copy(fileName="../fake.JPG") to out, f to out.copy(captureFingerprint="x"),
            f to out.copy(captureReceipt="0".repeat(64)),f to out)
        val tokens=journal.beginBatch(body,jobs)
        check(tokens.first()!=null&&tokens.first()==tokens.last())
        check(tokens.subList(1,tokens.lastIndex).all { it==null })
        check(journal.begin(null,f,out)==null && journal.begin(UsbBody47(4,"bad"),f,out)==null)
        check(restarted().previous(body).single().token==tokens.first())
        val g=photo(2)
        // Faked receipt collision within one run cannot replace a different identity.
        val rejected=journal.beginBatch(body,listOf(g to plan(g),photo(3) to plan(photo(3)).copy(captureReceipt=out.captureReceipt)))
        check(rejected.all{it==null}&&restarted().previous(body).size==1)
    }

    @Test fun corruptSnapshotAndFailedAtomicStagePreserveOldBytes() {
        val j=active()
        val old=checkNotNull(j.begin(body,photo(),plan(photo())))
        val root=File(folder.root,"usb-pending131")
        val disk=File(root,"pending.v1")
        val initial=disk.readBytes()
        val blocker=File(root,".new")
        check(blocker.mkdir())
        check(j.begin(body,photo(2),plan(photo(2)))==null)
        check(disk.readBytes().contentEquals(initial))
        check(blocker.delete())
        blocker.writeText("interrupted staging")
        check(restarted().previous(body).single().token==old)
        val bad=initial.copyOf().also{it[12]=it[12].inc()}
        disk.writeBytes(bad)
        check(j.begin(body,photo(3),plan(photo(3)))==null&&!j.finish(old))
        check(restarted().previous(body).isEmpty()&&restarted().notice(body)!!.contains("无法读取"))
        check(disk.readBytes().contentEquals(bad))
    }

    @Test fun simultaneousManagersShareOneSnapshotAndToken() {
        val pool=Executors.newFixedThreadPool(3)
        try {
            val tasks=(0..11).map{i->pool.submit<String?> {
                val photo=photo(i%4+1)
                active().begin(body,photo,plan(photo))
            }}
            val tokens=tasks.map{checkNotNull(it.get())}
            check(tokens.toSet().size==4)
            check(restarted().previous(body).map{it.token}.toSet()==tokens.toSet())
        } finally { pool.shutdownNow() }
    }

    @Test fun capacityIsAllOrNoneAndOneRetirementMakesRoom(){
        val j=active()
        fun item(n:Int)=photo(n).let{it to plan(it)}
        val retained=j.beginBatch(body,(1..2047).map(::item))
        check(retained.all{it!=null} && retained.distinct().size==2047)
        val extra=listOf(item(2048),item(2049))
        check(j.beginBatch(body,extra)==listOf(null,null))
        check(restarted().previous(body).map{it.token}==retained)
        check(j.finish(retained.first()))
        val added=j.beginBatch(body,extra)
        check(added.all{it!=null})
        check(restarted().previous(body).map{it.token}==retained.drop(1)+added)
    }
    @Test fun admittedBatchOnlyReleasesAfterDurableAttemptAndNeverSharesUiPin() {
        val tasks=(1..3).map { id->val file=photo(id)
            TransferTask(file,TransferTaskStatus.PENDING,automatic=plan(file))
        }
        val barrier=UsbAdmission131(body,tasks)
        check(tasks.all{it.admission131?.isCompleted==false && it.copy().admission131==null})
        check(barrier.commit(active()))
        barrier.release()
        val receipts=kotlinx.coroutines.runBlocking { tasks.map { it.admission131!!.await() } }
        check(receipts.none{it==null} && receipts.distinct().size==3)
        check(active().finish(receipts[0]))
        check(restarted().previous(body).map{it.token}.toSet()==receipts.drop(1).toSet())
    }

    @Test fun weakRecordOrAbortedBatchDoesNotDeadlock() {
        val photo=photo()
        val a=TransferTask(photo,TransferTaskStatus.PENDING,automatic=plan(photo).copy(captureReceipt=null))
        val b=a.copy()
        val bad=UsbAdmission131(body,listOf(a))
        check(!bad.commit(active()))
        UsbAdmission131(body,listOf(b)).release()
        check(listOf(a,b).all{it.admission131!!.isCompleted})
        check(restarted().previous(body).isEmpty())
    }

    @Test fun freshTaskRetiredOutOfOrderCannotRemoveReplacement() {
        val f=photo()
        fun fresh()=TransferTask(f,TransferTaskStatus.PENDING,automatic=plan(f))
        val a=fresh()
        val first=UsbAdmission131(body,listOf(a))
        check(first.commit(active()))
        val old=kotlinx.coroutines.runBlocking{checkNotNull(a.admission131!!.await())}
        val b=fresh()
        val second=UsbAdmission131(body,listOf(b))
        check(second.commit(active()))
        val now=kotlinx.coroutines.runBlocking{checkNotNull(b.admission131!!.await())}
        check(now!=old)
        check(!first.commit(active())&&!second.commit(active()))
        first.release()
        check(!active().finish(old))
        check(restarted().previous(body).single().token==now)
        val aborted=UsbAdmission131(body,listOf(fresh()))
        aborted.release()
        check(!aborted.commit(active()))
        check(active().finish(now))
        check(restarted().previous(body).isEmpty())
    }

    @Test fun oneRotationPerKeyAndNoCommitAfterConflictingFingerprint() {
        val f=photo()
        val old=checkNotNull(active().begin(body,f,plan(f)))
        val pair=f to plan(f)
        val tokens=active().beginBatch(body,listOf(pair,pair),newAdmission=true)
        val current=checkNotNull(tokens.first())
        check(current!=old&&tokens.last()==current)
        val wrong=photo(99)
        val conflict=wrong to plan(wrong).copy(captureReceipt=pair.second.captureReceipt)
        check(active().beginBatch(body,listOf(pair,conflict),newAdmission=true).all{it==null})
        check(restarted().previous(body).single().token==current)
        check(active().begin(body,f,plan(f))==current)
    }
}
