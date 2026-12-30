package com.nikonlink.app.camera.gallery.studio.finish

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class CaptureRecovery49Test {
    private suspend fun fixture(block:suspend (File,CaptureSourceJournal11,(Int,Boolean)->CaptureSourceJournal11.Entry)->Unit) {
        val tmp=Files.createTempDirectory("capture-recovery49-").toFile()
        try {
            val root=File(tmp,"inbox").also{check(it.mkdir())}
            val journal=CaptureSourceJournal11(root)
            // Create using the production serializer without an O(N^2) fixture setup scan.
            val writer=CaptureSourceJournal11(File(tmp,"staging"))
            val src=File(tmp,"same.nef").apply{writeBytes(byteArrayOf(73,73,42,0,1,2))}
            val seed={ i:Int, paired:Boolean ->
                val e=writer.prepare(src,"shot$i.NEF","{}",false,null,0L,
                    {CaptureVersions11.hash("$i:$it")},{},AutoDelivery11.FULL,
                    if(paired)CaptureVersions11.hash("group:$i") else null)
                if(paired)writer.acknowledge(e)
                val dest=File(root,e.receipt)
                Files.move(e.dir.toPath(),dest.toPath())
                e.copy(dir=dest)
            }
            block(root,journal,seed)
        } finally {tmp.deleteRecursively()}
    }

    @Test fun largePendingAndAlreadyAcknowledgedBothCrossTheOldBoundary()=runBlocking {
        fixture {_,journal,seed->
            val pending=(1..257).map {seed(it,false).receipt}.toSet()
            val paired=(258..514).map {seed(it,true).receipt}.toSet()
            val admissions=mutableSetOf<String>()
            journal.recoverPages49(false,{_,e->throw e}){
                assertTrue(admissions.add(it.receipt))
                journal.acknowledge(it) // ownership must be released around consumer calls
            }
            assertEquals(pending,admissions)
            val companions=mutableSetOf<String>()
            journal.recoverPages49(true,{_,e->throw e}){
                assertTrue(companions.add(it.receipt))
                assertEquals(it,journal.companion49(it.receipt))
            }
            assertEquals(paired,companions)
            journal.recoverPages49(false,{_,e->throw e}){fail("already admitted")}
        }
    }

    @Test fun damagedRowsDoNotStarveLaterPagesAndOnlyOwnedMarkersAreRepaired()=runBlocking {
        fixture {_,journal,seed->
            val rows=(1..35).map {seed(it,false)}
            File(rows[0].dir,"source-v1").writeText("invalid")
            rows[1].queued.writeBytes(byteArrayOf())
            rows[2].queued.writeBytes(byteArrayOf(2))
            rows[3].queued.writeBytes(byteArrayOf(1,1))
            check(rows[4].queued.mkdir())
            val errors=mutableSetOf<String>()
            val received=mutableSetOf<String>()
            journal.recoverPages49(false,{name,_->errors+=name}){
                assertTrue(received.add(it.receipt))
                journal.acknowledge(it)
            }
            assertEquals(setOf(rows[0].receipt,rows[4].receipt),errors)
            assertTrue(rows[4].queued.isDirectory)
            assertEquals(33,received.size)
            for (i in 1..3) assertArrayEquals(byteArrayOf(1),rows[i].queued.readBytes())
            assertTrue(journal.admitted49(rows.last()))
        }
    }

    @Test fun cancellationReleasesTheDirectoryAndWriterAndNextWalkResumes()=runBlocking {
        fixture {_,journal,seed->
            repeat(34){seed(it,false)}
            val ready=CompletableDeferred<Unit>()
            var seen=0
            val work=launch {
                journal.recoverPages49(false,{_,e->throw e}){
                    if(++seen==17){ready.complete(Unit);awaitCancellation()}
                    journal.acknowledge(it)
                }
            }
            withTimeout(10000){ready.await()}
            work.cancelAndJoin()
            val left=mutableSetOf<String>()
            journal.recoverPages49(false,{_,e->throw e}){assertTrue(left.add(it.receipt))}
            assertEquals(18,left.size)
        }
    }
}
