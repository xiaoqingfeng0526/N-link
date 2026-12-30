package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Test

class CaptureSourceJournal11Test {
    @Test fun quotaRequiresPublicationAndAcknowledgmentAndPreservesEverySource() {
        val tmp=Files.createTempDirectory("nlink-journal-quota").toFile()
        try {
            val root=File(tmp,"lib")
            val a=File(tmp,"input").apply{writeText("abcdefgh")}
            val done=mutableSetOf<String>()
            fun journal()=CaptureSourceJournal11(root,8L){done}
            fun prep(key:String)=journal().prepare(a,"T.jpg","{}",false,null,0L,{sha(key+it)},{})
            fun refused(key:String) {
                val error=runCatching { prep(key) }.exceptionOrNull()
                assertTrue(error is java.io.IOException && error.message?.contains("待处理")==true)
            }
            val first=prep("a")
            done+=first.source.absolutePath
            refused("b") // No ack after simulated interruption.
            done.clear()
            journal().acknowledge(first)
            refused("b") // Room acknowledged but rendering still pending.
            assertEquals(first.receipt,prep("a").receipt)
            done+=first.source.absolutePath
            val second=prep("b")
            refused("c")
            assertTrue(journal().verify(first){})
            assertTrue(journal().verify(second){})
            assertEquals(listOf(second),journal().pending())
            assertEquals(first.receipt,prep("a").receipt)
            assertTrue(a.exists())
        }finally{tmp.deleteRecursively()}
    }

    private fun sha(s:String)=MessageDigest.getInstance("SHA-256").digest(s.encodeToByteArray()).joinToString("") {"%02x".format(it.toInt() and 255)}
    @Test fun prepareIsDurableAndSameCaptureCannotResetRecipeAfterAProcessRestart() {
        val a=Files.createTempDirectory("nlink-owned-test").toFile()
        try {
            val original=File(a,"camera-test.nef").apply{writeBytes(ByteArray(300000){it.toByte()})}
            val root=File(a,"private")
            val s=CaptureSourceJournal11(root)
            fun prep(scope:String,recipe:String)=s.prepare(original,"TEST.NEF",recipe,false,null,1,
                { bytes->sha("$scope:$bytes") },{})
            val first=prep("A","{old}")
            assertEquals(original.length(),first.bytes);assertTrue(s.usable(first))
            assertNotEquals(original.path,first.source.path)
            val restarted=CaptureSourceJournal11(root)
            assertEquals(first,restarted.pending().single())
            assertEquals("{old}",prep("A","{user changed}").recipe)
            val other=prep("B","{new}")
            assertNotEquals(first.receipt,other.receipt)
            assertEquals(first.sha,other.sha)
            restarted.acknowledge(first);restarted.acknowledge(first)
            assertEquals(listOf(other),CaptureSourceJournal11(root).pending())
            assertTrue(original.exists());assertTrue(first.source.exists())
        }finally{a.deleteRecursively()}
    }

    @Test fun restartMustRejectSameLengthOwnedCorruptionWithoutTouchingOriginal() {
        val a=Files.createTempDirectory("nlink-owned-test").toFile()
        try {
            val original=File(a,"camera-test.nef").apply{writeText("test raw input")}
            val home=File(a,"private")
            val s=CaptureSourceJournal11(home)
            val x=s.prepare(original,"TEST.NEF","{}",false,null,1,{sha(it)},{})
            x.source.writeText("test bad input")
            val reopened=CaptureSourceJournal11(home)
            assertTrue(reopened.usable(x))
            assertFalse(reopened.verify(x){})
            assertEquals("test raw input",original.readText())
            assertEquals(x,reopened.pending().single())
        }finally{a.deleteRecursively()}
    }
}
