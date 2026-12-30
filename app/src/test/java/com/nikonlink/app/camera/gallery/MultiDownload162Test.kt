package com.nikonlink.app.camera.gallery

import org.junit.Assert.*
import org.junit.Test
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException

class MultiDownload162Test {
    private val body=UsbBody47(12,rawHash47("A"))
    private val original=List(4) { i->
        val jpg=i%2==0
        CameraFile(61+i,"DSC_1234."+if(jpg)"JPG" else "NEF",if(jpg)200L else 500L,
            if(jpg)0x3801 else 0xb103,7,if(jpg)CameraFileFormat.JPEG else CameraFileFormat.RAW,
            1734000000000L+i/2*70_000L,
            captureProof158=if(i<2)"220:20241212T120000.1" else "221:20241212T120110.3")
    }
    private inner class Port:RawCardPort47 {
        var usb=body
        var data=original
        var changed:List<CameraFile>?=null
        var after:()->Unit={}
        override fun body()=usb
        override suspend fun handles(card:Int)=data.map{it.handle}.toSet()
        override suspend fun info(handle:Int)=data.singleOrNull{it.handle==handle}.also{after()}
        override suspend fun names()=changed?:data
    }
    private fun receipt(jpeg:CameraFile=original[0])=StoredJpeg47(RawSource47(body.digest,jpeg,
        rawHash47("camera")),rawHash47("local"),385L)
    private suspend fun refuse(label:String,f:suspend ()->Unit){
        try{f();fail("unsafe: $label")}catch(_:IllegalStateException){}
    }

    @Test fun existingJpegOnlyAndSourceRechecked()=runBlocking {
        for(i in listOf(0,2)){
            val port=Port()
            val r=receipt(original[i])
            val batch=RawCardBatch47(port)
            val pair=batch.locate(r.source,r)
            assertEquals(original[i+1],pair.raw)
            assertTrue(RawJpegPairing.plan(original).isEmpty)
            assertTrue(rawSelection47(listOf(original[i]),original).isEmpty())
            assertEquals(listOf(original[i+1]),rawSelection47(listOf(original[i+1]),original))
            batch.confirmSource49(pair,r,{r},{r.localSha}){}
            refuse("same uri new content"){batch.confirmSource49(pair,r,{r},{rawHash47("new")}){}}
            refuse("receipt changed"){batch.confirmSource49(pair,r,{receipt(original[2-i])},{r.localSha}){}}
            var stamp=r
            refuse("same bytes new source during hash"){
                batch.confirmSource49(pair,r,{stamp},{stamp=receipt(original[2-i]);r.localSha}){}
            }
            val wrong=r.copy(localSha=rawHash47("changed"))
            refuse("replace both arguments"){batch.confirmSource49(pair,wrong,{wrong},{wrong.localSha}){}}
            try{batch.confirmSource49(pair,r,{r},{r.localSha}){throw CancellationException()};fail()}catch(_:CancellationException){}
            port.usb=body.copy(session=13)
            refuse("reconnect"){batch.confirm(pair)}
        }
    }

    @Test fun insufficientEvidenceNeverGuesses()=runBlocking {
        val r=receipt()
        val p=Port()
        val b=RawCardBatch47(p)
        refuse("no receipt"){b.locate(r.source)}
        val old=receipt(original[0].copy(captureProof158=null))
        refuse("legacy"){b.locate(old.source,old)}
        refuse("alternate receipt"){b.locate(r.source,receipt(original[2]))}
        refuse("foreign body"){b.locate(r.source.copy(body=rawHash47("B")),r)}
        p.data=original.take(2)
        assertEquals(original[1],b.locate(old.source,old).raw)
    }

    @Test fun adversarialSameNameCases()=runBlocking {
        val r=receipt()
        for(mode in listOf("other-time","same-time","parent","fraction","no-proof","other-slot","lost","new","reuse","stale-list","changed-after","swapped-body")){
            val port=Port()
            val b=RawCardBatch47(port)
            val pair=b.locate(r.source,r)
            val other=original[3]
            port.data=when(mode){
                "other-time"->original.dropLast(1)+other.copy(captureTimeMillis=1734000090000L)
                "same-time"->original.map{it.copy(captureTimeMillis=original[0].captureTimeMillis)}
                "parent"->original.dropLast(1)+other.copy(captureProof158="222:20241212T120110.3")
                "fraction"->original.dropLast(1)+other.copy(captureProof158="221:20241212T120110.4")
                "no-proof"->original.dropLast(1)+other.copy(captureProof158=null)
                "other-slot"->original.dropLast(1)+other.copy(storageId=8)
                "lost"->original.dropLast(1)
                "new"->original+other.copy(handle=99)
                "reuse"->original.dropLast(1)+other.copy(handle=63)
                "stale-list"->{port.changed=original;original.dropLast(1)+other.copy(fileName="B.NEF")}
                "changed-after"->original.map{if(it.handle>62)it.copy(size=318L)else it}
                else->{port.after={port.usb=body.copy(session=99)};original}
            }
            refuse("confirm $mode"){b.confirm(pair)}
            if(mode !in setOf("changed-after","reuse","lost"))refuse("locate $mode"){b.locate(r.source,r)}
        }
    }
}
