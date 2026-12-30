package com.nikonlink.app.camera.gallery.studio.finish
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Test

class Pair52Test {
    @Test fun noStaleArm() {
        val dir=Files.createTempDirectory("group52").toFile()
        val flags=listOf("pair49-single","pair49-double","pair50-group")
        var checks=0
        try {
            for(bits in 0..7) {
                for(i in flags.indices) {
                    val f=File(dir,flags[i])
                    if((bits and (1 shl i)) != 0)f.writeText("flag") else f.delete()
                }
                for (variant in listOf("F","F-coal","F-fft","C"))for(tone in 0..1)for(spool in 0..1)
                    for(drop in listOf(null, "", "1","0","19","65536","65537","1.0","bad","2 3"))for(kind in 0..2) {
                        val err=File(dir,"pair49-drop-read")
                        val issue=File(dir,"pair49-drop-submit")
                        if(drop!=null && kind!=0)err.writeText(drop) else err.delete()
                        if(drop!=null && kind!=1)issue.writeText(drop) else issue.delete()
                        val trace=ExportPerf.Trace(variant,bandRows=96)
                        trace.count("globalGuide15",tone.toLong())
                        trace.count("jpegLookSpool17",spool.toLong())
                        val valid=variant=="F" && tone+spool==2 && (bits==5 || bits==6) &&
                            (drop==null || (drop in listOf("1","19","65536") && kind!=2))
                        repeat(2){PairArm49.arm(dir,trace)}
                        assertEquals(if(valid)(bits-4).toLong() else 0L,trace.value("pair49Depth"))
                        assertEquals(if(valid)1L else 0L,trace.value("pair50Prepare"))
                        assertEquals(if(valid&&kind==0)drop?.toLong()?:0L else 0L,trace.value("pair49FailAfterSubmit"))
                        assertEquals(if(valid&&kind==1)drop?.toLong()?:0L else 0L,trace.value("pair49FailAfterRead"))
                        checks++
                    }
            }
        }finally {
            dir.listFiles()?.forEach { it.delete() }
            dir.delete()
        }
        println("arm checks=$checks")
    }
}
