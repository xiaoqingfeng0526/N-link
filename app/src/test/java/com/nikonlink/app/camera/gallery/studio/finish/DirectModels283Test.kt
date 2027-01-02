package com.nikonlink.app.camera.gallery.studio.finish

import java.io.*
import java.net.URL
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test

class DirectModels283Test {
    private val dir=File("src/direct/assets/first-run")
    private fun rows()=File(dir,"sources.tsv").readLines()

    @Test fun catalogPinsEveryEngine() {
        val pins=DirectModels283.parse(rows()).associateBy { it.id }
        assertEquals(22,pins.size)
        assertEquals(369674666L,pins.values.sumOf { it.bytes })
        assertEquals(FaceEncoder282.SHA,pins.getValue("sface").hash)
        assertEquals(MaskModel.SUBJECT.hash,pins.getValue("subject").hash)
        for(line in File("src/main/assets/ai-default/index.tsv").readLines()) {
            val (name,size,hash)=line.split('\t')
            val p=pins.getValue(name)
            assertEquals(size.toInt(),p.out)
            assertEquals(hash,p.hash)
        }
        val layouts=pins.values.filter { it.hash!=it.sourceHash }
        assertEquals(4,layouts.size)
        for(p in layouts) {
            DataInputStream(GZIPInputStream(File(dir,p.id+".layout.bin").inputStream())).use {
                assertTrue(it.readInt() in 1..1024)
                assertEquals(p.out,it.readInt())
            }
        }
    }

    @Test fun foreignRedirectsAndDuplicateRowsFailClosed() {
        for(u in listOf("http://github.com/test","https://github.com.example.net",
            "https://user@github.com/test","https://huggingface.co:8443","https://evilcdn.hf.co"))
            assertFalse(u,DirectModels283.allowed(URL(u)))
        assertTrue(DirectModels283.allowed(URL("https://us.aws.cdn.hf.co/a")))
        assertThrows(IllegalStateException::class.java) { DirectModels283.parse(rows().dropLast(1)+rows().first()) }
    }

    @Test fun partialFilesCannotActivateAndRetrySkipsSuccessfulItems() {
        val folder=java.nio.file.Files.createTempDirectory("direct283").toFile()
        val data=ByteArray(200000){(it%251).toByte()}
        val hash=VerifiedModelFile.digest(data.inputStream())
        val pin=DirectModels283.Pin("test",data.size.toLong(),hash,data.size,hash,"https://github.com")
        var attempts=0
        fun run(b:ByteArray,cancel:Boolean=false) {
            DirectModels283.stage(pin,folder,{ error("no conversion") },
                { if(cancel)throw java.util.concurrent.CancellationException() },{}) {
                attempts++; it(b.inputStream())
            }
        }
        try {
            assertThrows(IllegalStateException::class.java){run(data.copyOf(777))}
            assertThrows(IllegalStateException::class.java){run(data.reversedArray())}
            assertThrows(java.util.concurrent.CancellationException::class.java){run(data,true)}
            assertEquals(0,folder.listFiles()!!.size)
            run(data);run(byteArrayOf())
            assertEquals(4,attempts)
            val seed=folder.listFiles()!!.single()
            seed.writeBytes(data.reversedArray())
            run(data)
            assertEquals(5,attempts)
            assertArrayEquals(data,seed.readBytes())
        }finally {folder.deleteRecursively()}
    }
}
