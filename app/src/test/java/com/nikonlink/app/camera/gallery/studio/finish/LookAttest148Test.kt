package com.nikonlink.app.camera.gallery.studio.finish

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CancellationException

class LookAttest148Test {
    @get:Rule val files=TemporaryFolder()
    private val image=IntArray(7*5){0xff000000.toInt() or (it*710011 and 0xffffff)}
    private fun open()=requireNotNull(LookSpool.open(files.root.toPath(),7,5,3,140L){})
    private fun row(y:Int,a:IntArray){System.arraycopy(image,y*7,a,0,7)}
    private fun prepared():LookSpool.Rows148 = open().use{spool->
        val proof=spool.expect148(0,3)
        spool.appendRows(0,3,IntArray(7),::row)
        // Deliberately only the first three rows went through the test accelerator.
        spool.appendRows(3,2,IntArray(7)){y,a->row(y+3,a)}
        spool.finish()
        proof
    }
    @Test fun originalCrcVerifiesSubrangeAfterCloseAndSkipsCpuSuffix() {
        val proof=prepared()
        assertTrue(files.root.listFiles()!!.isEmpty())
        val rows=mutableListOf<Int>()
        proof.verify(7,5,1,4,{}){y,a->rows+=y;row(y+1,a)}
        assertEquals(listOf(0,1),rows)
        proof.verify(7,5,3,2,{error("unused")}){_,_->error("suffix untouched")}
    }
    @Test fun tinyDifferenceCoordinateMismatchAndMissingRowsFailClosed(){
        val proof=prepared()
        assertThrows(AesRetryWholeImage::class.java){proof.verify(7,5,1,2,{}){y,a->row(y+1,a);if(y==1)a[6]++}}
        assertThrows(AesRetryWholeImage::class.java){proof.verify(7,5,1,1,{},::row)}
        assertThrows(AesRetryWholeImage::class.java){proof.verify(6,5,0,2,{},::row)}
        assertThrows(AesRetryWholeImage::class.java){proof.verify(7,6,0,2,{},::row)}
        assertThrows(AesRetryWholeImage::class.java){proof.verify(7,5,4,2,{},::row)}
        val missing=open().use{it.expect148(0,2)}
        assertThrows(AesRetryWholeImage::class.java){missing.verify(7,5,0,1,{},::row)}
    }
    @Test fun cancellationStaysCancellation(){
        val proof=prepared()
        assertThrows(CancellationException::class.java){
            proof.verify(7,5,0,2,{throw CancellationException()},::row)
        }
    }
    @Test fun separateTicketsNeverShareChecksums() {
        val one=prepared()
        image[7]++
        val two=prepared()
        two.verify(7,5,0,3,{},::row)
        assertThrows(AesRetryWholeImage::class.java){one.verify(7,5,0,3,{},::row)}
    }
}
