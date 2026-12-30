package com.nikonlink.app.camera.gallery.studio.finish

import com.nikonlink.app.camera.gallery.*
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OwnedPart186Test {
    @get:Rule val tmp=TemporaryFolder()

    // Host JVM lacks Android Os.lstat. Simulate its fields only; link, force, hashing,
    // commit, failure cleanup and reread operate on real private test files.
    internal class Metadata(private val part:File):OwnedPart186.Fs() {
        var deny=false
        var linked:File?=null
        var version=0L
        var n=1L
        var observed=false
        override fun stamp(file:File):OwnedPart186.Stamp? {
            val a=Files.readAttributes(file.toPath(),BasicFileAttributes::class.java,NOFOLLOW_LINKS)
            if(!a.isRegularFile)return null
            return OwnedPart186.Stamp(1,22,n,a.size(),a.lastModifiedTime().toMillis(),0,version,0)
        }
        override fun link(target:File,src:File){
            if(deny)throw IOException("EXDEV")
            super.link(target,src)
            check(Files.isSameFile(part.toPath(),target.toPath()))
            n=2
            version++
            linked=target
            observed=true
        }
    }

    internal class Box(base:File,val bytes:ByteArray=ByteArray(437145){(it*97+1).toByte()}) {
        val cache=File(base,"n-link_transfer").also{it.mkdirs()}
        val root=File(base,"journal")
        val original=usbTicketFile46(cache,null)
        val tag=UsbEpoch185(7,1,4)
        val file=CameraFile(77,"DEMO.NEF",bytes.size.toLong(),0xb103,1,CameraFileFormat.RAW,1709012345000L)
        val identity=captureFile(file,"usb:one")
        val plan=AutoOutput(false,true,FinishRecipe(),studioQueue=true,captureFingerprint=identity.fingerprint,
            captureReceipt=identity.durableKey,captureEpoch=1,usbSession45=7)
        val task=TransferTask(file,TransferTaskStatus.DOWNLOADING,original,automatic=plan)
        val stat=Metadata(original)
        var current=true
        init {task.bindPart185(cache,tag);original.writeBytes(bytes)}
        fun offer()=OwnedPart186.offer(cache,task,tag,{current},stat)
        fun journal()=CaptureSourceJournal11(root)
        fun commit(lease:OwnedPart186?,recipe:String="{one}",checkpoint:()->Unit={})=
            journal().prepare(original,file.fileName,recipe,false,null,1,plan::sourceReceipt,checkpoint,part186=lease)
        fun clean()=assertFalse(root.listFiles().orEmpty().any{it.name.startsWith(".new-")})
        fun verify(entry:CaptureSourceJournal11.Entry) {
            assertArrayEquals(bytes,entry.source.readBytes())
            val expected=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
            assertEquals(expected,entry.sha);assertEquals(plan.sourceReceipt(expected),entry.receipt)
            assertTrue(journal().verify(entry){})
            clean()
        }
    }
    @Test fun publishedEntrySurvivesRestartAndAck() {
        val b=Box(tmp.root)
        val lease=requireNotNull(b.offer())
        val e=b.commit(lease)
        assertTrue(lease.retired);assertTrue(b.stat.observed);assertNull(b.task.tempFile)
        assertFalse(b.original.exists())
        assertEquals(e,b.journal().pending().single())
        b.verify(e)
        b.journal().acknowledge(e)
        assertTrue(b.journal().pending().isEmpty())
        assertTrue(b.journal().admitted49(e))
    }
    @Test fun cancellationKeepsOwnedPrefixAndNoPartialReceipt() {
        val b=Box(tmp.root)
        val lease=requireNotNull(b.offer())
        var seen=false
        assertThrows(CancellationException::class.java) {
            b.commit(lease) {
                val out=b.stat.linked
                if(out!=null && File(out.parentFile,"source-v1").exists()){
                    seen=true
                    throw CancellationException("last checkpoint")
                }
            }
        }
        assertTrue(seen);assertFalse(lease.retired);b.clean()
        assertArrayEquals(b.bytes,b.original.readBytes())
        assertTrue(b.journal().pending().isEmpty())
        assertThrows(IllegalStateException::class.java){b.commit(lease)}
        b.stat.n=1
        b.verify(b.commit(requireNotNull(b.offer())))
    }
    @Test fun duplicateCannotResetImmutableRecipeOrLoseOriginal() {
        val first=Box(tmp.root)
        val e=first.commit(requireNotNull(first.offer()))
        val next=Box(tmp.root)
        val replay=checkNotNull(next.offer())
        assertEquals(e,next.commit(replay,"{changed}"))
        next.verify(e)
        assertFalse(replay.retired)
        assertArrayEquals(next.bytes,next.original.readBytes())
        assertEquals(1,next.journal().pending().size)
        assertFalse(Files.isSameFile(e.source.toPath(),next.original.toPath()))
    }
    @Test fun damagedOriginalRepairedFromEqualDigestOnly() {
        val first=Box(tmp.root)
        val e=first.commit(null)
        e.source.writeBytes(ByteArray(first.bytes.size))
        assertFalse(first.journal().verify(e){})
        val b=Box(tmp.root)
        val lease=checkNotNull(b.offer())
        assertEquals(e,b.commit(lease))
        assertTrue(lease.retired)
        b.verify(e)
    }
    @Test fun unsupportedLinkKeepsOriginalAndCopies() {
        val b=Box(tmp.root)
        b.stat.deny=true
        val lease=checkNotNull(b.offer())
        val e=b.commit(lease)
        assertFalse(lease.retired);assertFalse(b.stat.observed)
        assertFalse(Files.isSameFile(e.source.toPath(),b.original.toPath()))
        assertArrayEquals(b.bytes,b.original.readBytes())
        b.verify(e)
    }
    @Test fun mismatchedTaskAndPreexistingAliasRejected() {
        val b=Box(tmp.root)
        assertNull(OwnedPart186.offer(b.cache,b.task.copy(),b.tag,{true},b.stat))
        assertNull(OwnedPart186.offer(b.cache,b.task,b.tag.copy(session=8),{true},b.stat))
        assertNull(OwnedPart186.offer(tmp.root,b.task,b.tag,{true},b.stat))
        b.stat.n=2;assertNull(b.offer());b.stat.n=1
        val other=File(tmp.root,"personal.nef").apply{writeBytes(b.bytes)}
        val lease=requireNotNull(b.offer())
        assertThrows(IllegalStateException::class.java){
            b.journal().prepare(other,"DEMO.NEF","{}",false,null,1,b.plan::sourceReceipt,{},part186=lease)
        }
        assertArrayEquals(b.bytes,other.readBytes());assertArrayEquals(b.bytes,b.original.readBytes())
        b.clean()
    }
    @Test fun generationChangesAndSameLengthRewriteFailClosed() {
        for(swap in listOf(true,false)){
            val b=Box(tmp.newFolder())
            val lease=checkNotNull(b.offer())
            var once=true
            assertThrows(IllegalStateException::class.java){
                b.commit(lease){
                    if(once && b.stat.observed){
                        once=false
                        if(swap){b.original.writeBytes(ByteArray(b.bytes.size));b.stat.version++}
                        else b.current=false
                    }
                }
            }
            assertTrue(b.original.exists());assertFalse(lease.retired)
            assertTrue(b.journal().pending().isEmpty());b.clean()
        }
    }
    @Test fun twoWritersSameTicketCommitOnce() {
        val pool=Executors.newFixedThreadPool(2)
        try{
            val boxes=listOf(Box(tmp.root),Box(tmp.root))
            val start=CountDownLatch(1)
            val results=boxes.map { b->pool.submit<CaptureSourceJournal11.Entry>{
                start.await();b.commit(requireNotNull(b.offer()))
            }}
            start.countDown()
            val entries=results.map{it.get(10,TimeUnit.SECONDS)}
            assertEquals(entries.first(),entries.last())
            assertEquals(1,boxes.count{it.original.exists()})
            assertEquals(entries.first(),boxes.first().journal().pending().single())
            boxes.first().verify(entries.first())
        }finally{pool.shutdownNow()}
    }
    @Test fun tamperedFullPartCannotBecomeTheNextAutomaticAttempt() {
        val b=Box(tmp.root)
        val lease=checkNotNull(b.offer())
        val swapped=ByteArray(b.bytes.size){42}
        var once=true
        assertThrows(IllegalStateException::class.java) {
            b.commit(lease){
                if(once && b.stat.observed){
                    once=false
                    b.original.writeBytes(swapped)
                    b.stat.version++
                }
            }
        }
        b.clean()
        b.stat.n=1
        b.task.bindPart185(b.cache,b.tag)
        val remaining=checkNotNull(b.task.tempFile).length()
        println("RETRY186 existing="+b.original.length()+" nextOffset="+remaining)
        assertEquals(0L,remaining)
        assertNotEquals(b.original,b.task.tempFile)
        assertArrayEquals(swapped,b.original.readBytes())
        assertTrue(b.journal().pending().isEmpty())
    }
}
