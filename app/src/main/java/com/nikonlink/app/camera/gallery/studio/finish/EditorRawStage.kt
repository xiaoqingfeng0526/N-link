package com.nikonlink.app.camera.gallery.studio.finish

import java.io.Closeable
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** One synchronous editor decode owns this lease, never a process or URI cache.
 * Public editor NEFs always use one verified snapshot. Outside editing, keep the
 * original optional fallback for descriptors that LibRaw cannot reopen.
 * Every native call still opens a fresh read-only FD at offset 0. */
internal class EditorRawStage(private val owner:String, private val expectedSha:String?) : Closeable {
    class SourceChanged : IllegalStateException("读取期间原片已更换，请重新打开照片。")
    private var snapshot:File?=null
    private var closed=false
    private var verified151:String?=null

    /** Only the live owner of the bytes passed to LibRaw may bind this digest. */
    fun digest151(source:String):String {
        checkNotNull(current(source))
        return checkNotNull(verified151)
    }

    fun current(source:String):File? {
        check(!closed && source==owner)
        return snapshot
    }

    fun capture(source:String, directory:File, checkpoint:()->Unit, open:()->InputStream):File =
        copyOnce(source,directory,checkpoint,expectedSha!=null,open)

    fun captureVerified151(source:String, directory:File, checkpoint:()->Unit, open:()->InputStream):File =
        copyOnce(source,directory,checkpoint,true,open).also { digest151(source) }

    private fun copyOnce(source:String,directory:File,checkpoint:()->Unit,verify:Boolean,open:()->InputStream):File {
        current(source)?.let { return it }
        checkpoint()
        val file=File.createTempFile("nlink-raw-original-",".nef",directory)
        try {
            val maxBytes=minOf(256L shl 20,file.usableSpace-(560L shl 20))
            require(maxBytes>0){"原片临时空间不足"}
            val md=if(verify)MessageDigest.getInstance("SHA-256") else null
            var total=0L
            open().use { input ->
                file.outputStream().buffered(128*1024).use { output ->
                    val chunk=ByteArray(128*1024)
                    while(true) {
                        checkpoint()
                        val read=input.read(chunk)
                        if(read<0)break
                        require(read>0){"NEF 原件读取中断"}
                        total+=read
                        require(total<=maxBytes){"原片超过安全临时文件上限"}
                        md?.update(chunk,0,read)
                        output.write(chunk,0,read)
                    }
                }
            }
            require(total>0){"NEF 原件为空"}
            checkpoint()
            // Compare the bytes actually handed to LibRaw against the proxy key.
            val sha=md?.digest()?.joinToString("") { (it.toInt() and 255).toString(16).padStart(2,'0') }
            if(expectedSha!=null && sha!=expectedSha)throw SourceChanged()
            verified151=sha
            snapshot=file
            return file
        } finally {
            if(snapshot==null)file.delete()
        }
    }

    override fun close() {
        closed=true
        snapshot?.delete()
        snapshot=null
        verified151=null
    }
}
