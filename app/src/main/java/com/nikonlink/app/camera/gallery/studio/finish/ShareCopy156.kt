package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/** Never trust SIZE, available(), a provider revision, or a single read to delimit a source. */
internal object ShareCopy156 {
    // Storage brake only. Keeps >8 bytes per pixel for the 100MP image ceiling.
    const val MAX_BYTES = 1024L * 1024 * 1024

    fun transfer(cache:File, input:InputStream, output:OutputStream?, checkpoint:()->Unit,
                 maxBytes:Long=MAX_BYTES):Pair<Long,String> {
        require(maxBytes in 1L..MAX_BYTES)
        val hash=MessageDigest.getInstance("SHA-256")
        val buf=ByteArray(128*1024)
        var bytes=0L
        var claim=0L
        var spent=0L
        try {
            while(true){
                checkpoint()
                val n=input.read(buf)
                checkpoint()
                if(n==-1)break
                check(n in 1..buf.size){"原片读取中断"}
                check(n<=maxBytes-bytes){"原片过大或已更换，请重新打开后分享。"}
                if(output!=null){
                    if(n>claim-spent){
                        if(claim>0){
                            GuidedBandTone.releaseShare156(claim)
                            claim=0
                        }
                        claim=GuidedBandTone.reserveShare156(cache,n)
                        spent=0
                    }
                    output.write(buf,0,n)
                    spent+=n
                }
                hash.update(buf,0,n)
                bytes+=n
            }
            check(bytes>0){"原片为空"}
            checkpoint()
            return bytes to PublicationSeal12.toHex(hash.digest())
        }finally{
            if(claim>0)GuidedBandTone.releaseShare156(claim)
        }
    }
}
