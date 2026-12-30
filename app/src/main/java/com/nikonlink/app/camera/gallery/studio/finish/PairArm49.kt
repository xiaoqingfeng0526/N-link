package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File

/** Read under FinishIo's DEBUG + HTP14 + globalGuide15 + jpeg-look-spool17 branch only.
 * No URI, name, digest or preference is used to arm the diagnostic. */
internal object PairArm49 {
    fun arm(dir:File,trace:ExportPerf.Trace) {
        if(trace.variant!="F" || trace.value("globalGuide15")!=1L ||
            trace.value("jpegLookSpool17")!=1L || trace.value("pair49Depth")!=0L)return
        val one=File(dir,"pair49-single").isFile
        val two=File(dir,"pair49-double").isFile
        if(one==two||!File(dir,"pair50-group").isFile)return
        val issue=File(dir,"pair49-drop-submit")
        val drain=File(dir,"pair49-drop-read")
        if(issue.isFile&&drain.isFile)return
        if(issue.isFile||drain.isFile){
            val f=if(issue.isFile)issue else drain
            val n=try {
                if(f.length() !in 1L..12L)return
                f.inputStream().use {
                    val a=ByteArray(12)
                    val end=it.read(a)
                    if(end<1||it.read()!=-1)return
                    String(a,0,end,Charsets.US_ASCII).trim().toLongOrNull()
                }
            }catch(_:java.io.IOException){null}
            if(n==null||n !in 1L..65536L)return
            trace.count(if(f==issue)"pair49FailAfterSubmit" else "pair49FailAfterRead",n)
        }
        trace.count("pair49Depth",if(one)1L else 2L)
        trace.count("pair50Prepare",1)
    }
}
