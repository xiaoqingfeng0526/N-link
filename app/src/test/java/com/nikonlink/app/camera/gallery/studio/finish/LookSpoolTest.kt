package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files

class LookSpoolTest {
    @get:Rule val dir=TemporaryFolder()
    // Inject through the owner handle; Windows rejects another handle's writes
    // to the locked region before the production read-path check can run.
    private fun ownerHandle(spool:LookSpool):FileChannel =
        LookSpool::class.java.getDeclaredField("channel").apply{isAccessible=true}.get(spool) as FileChannel
    private fun pixel(x:Int,y:Int)=0xff000000.toInt() or ((x*13 and 255) shl 16) or ((y*31 and 255) shl 8) or ((x+y) and 255)
    @Test fun rowScratchWritesAndReopensTheSameSignedPixelWords(){
        val w=43;val h=25;val band=9
        val buf=IntArray(w)
        val path=dir.root.toPath()
        val total=4L*w*h
        requireNotNull(LookSpool.open(path,w,h,band,total){ }).use { spool ->
            for(top in 0 until h step band){
                spool.appendRows(top,minOf(h-top,band),buf){i,row->for(x in row.indices)row[x]=pixel(x,top+i)}
            }
            spool.finish()
            for(top in listOf(19,2,10,0,4)){
                val count=minOf(h-top,7)
                val old=IntArray(count*w)
                spool.read(top,count,old)
                spool.readRows(top,count,buf){i,row->
                    assertArrayEquals(old.copyOfRange(i*w,(i+1)*w),row)
                    for(x in row.indices)assertEquals(pixel(x,top+i),row[x])
                }
            }
            assertEquals(total,spool.writeBytes)
        }
        Files.list(path).use{assertEquals(0L,it.count())}
    }
    @Test fun rowScratchDoesNotPublishATruncatedBand(){
        val path=dir.root.toPath()
        requireNotNull(LookSpool.open(path,17,8,8,17L*8*4){ }).use { spool ->
            val row=IntArray(17)
            spool.appendRows(0,8,row){i,a->for(x in a.indices)a[x]=pixel(x,i)}
            spool.finish()
            val owner=ownerHandle(spool)
            owner.truncate(owner.size()-1)
            var published=0
            try{
                spool.readRows(0,8,row){_,_->published++}
                fail("partial write was treated as complete")
            }catch(_:EOFException){ }
            assertEquals(0,published)
            assertEquals(0L,spool.readBytes)
        }
    }

    @Test fun detectsChangedBytesEvenWithTheSameLengthAndSpareFileIsTheOnlyRemoval(){
        val path=dir.root.toPath()
        val stale=path.resolve("nlink-ephemeral-look-v3-123.argb")
        val unrelated=path.resolve("unrelated.argb")
        Files.write(stale,byteArrayOf(3));Files.write(unrelated,byteArrayOf(7))
        requireNotNull(LookSpool.open(path,19,8,8,19L*8*4){ }).use { spool ->
            val live=Files.list(path).use{files->files.filter{it!=stale&&it!=unrelated}.findFirst().get()}
            assertEquals(1,LookSpool.removeAbandoned(path))
            assertTrue(Files.exists(live));assertTrue(Files.exists(unrelated));assertFalse(Files.exists(stale))
            val row=IntArray(19)
            spool.appendRows(0,8,row){i,a->for(x in a.indices)a[x]=pixel(x,i)}
            spool.finish()
            assertEquals(1,ownerHandle(spool).write(ByteBuffer.wrap(byteArrayOf(92)),1L))
            var delivered=0
            try{
                spool.readRows(0,8,row){_,_->delivered++}
                fail("modified same-length data escaped the integrity check")
            }catch(_:java.io.IOException){ }
            assertEquals(0,delivered)
            assertEquals(0L,spool.readBytes)
        }
    }
}
