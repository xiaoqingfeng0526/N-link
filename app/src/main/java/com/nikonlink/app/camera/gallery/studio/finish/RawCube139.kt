package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.system.Os
import android.system.OsConstants
import com.nikonlink.app.camera.gallery.export.CubeLut
import com.nikonlink.app.camera.gallery.shaOfStream47
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes

/** Session-confined immutable LUT. No global image, path-only cache or untrusted recipe file reads. */
internal class RawCube139(private val root:File):AutoCloseable {
    private data class Entry(val sha:String,val stamp:String,val table:CubeLut)
    private var last:Entry?=null
    private var closed=false

    companion object {
        private val sha=Regex("[0-9a-f]{64}")
        fun supported(c:ColorLayer)=c.source==ColorSource.CUBE && sha.matches(c.cubeSha256) &&
            c.cubePath?.let{File(it).isAbsolute&&File(it).name==c.cubeSha256+".cube"}==true

        /** Equivalent to CubeLut.apply on an owned, opaque, packed tile. Keep only one row. */
        fun applyOwned(table:CubeLut,b:Bitmap,checkpoint:()->Unit) {
            require(b.isMutable)
            val row=IntArray(b.width)
            for(y in 0 until b.height){
                checkpoint()
                if(Thread.currentThread().isInterrupted)throw InterruptedException()
                b.getPixels(row,0,row.size,0,y,row.size,1)
                for(x in row.indices)row[x]=table.packedExact(row[x])
                b.setPixels(row,0,row.size,0,y,row.size,1)
            }
            checkpoint()
        }
    }

    private fun file(c:ColorLayer):File {
        check(!closed)
        require(supported(c))
        val f=File(root,c.cubeSha256+".cube")
        require(f.path==c.cubePath)
        return f
    }
    private fun stamp(f:File,checkpoint:()->Unit):String {
        require(Files.isDirectory(root.toPath(),NOFOLLOW_LINKS))
        if(File.separatorChar=='/'){
            val s=Os.lstat(f.path)
            require(OsConstants.S_ISREG(s.st_mode)&&s.st_dev!=0L&&s.st_ino>0L&&s.st_size in 1L..(5L shl 20))
            return listOf(s.st_dev,s.st_ino,s.st_size,s.st_mtim.tv_sec,s.st_mtim.tv_nsec,
                s.st_ctim.tv_sec,s.st_ctim.tv_nsec).toString()
        }
        val a=Files.readAttributes(f.toPath(),BasicFileAttributes::class.java,NOFOLLOW_LINKS)
        require(a.isRegularFile&&a.size() in 1L..(5L shl 20))
        // Off-device providers may expose no inode or ctime. Never treat an absent
        // fileKey as continuity, or let an equal-length rewrite kept at the old mtime pass.
        val digest=Files.newInputStream(f.toPath(),NOFOLLOW_LINKS).use { shaOfStream47(it,checkpoint) }
        return listOf(a.fileKey(),a.creationTime(),a.size(),a.lastModifiedTime(),digest).toString()
    }

    @Synchronized fun resolve(color:ColorLayer,checkpoint:()->Unit):CubeLut {
        checkpoint()
        val f=file(color)
        val first=stamp(f,checkpoint)
        val existing=last
        if(existing!=null&&existing.sha==color.cubeSha256){
            require(first==existing.stamp){"摄影 LUT 已更换，请重新打开"}
            return existing.table
        }
        // Full export parser and full SHA check, never the preview-only cache.
        val table=ColorPipeline.readCube(color)
        checkpoint()
        check(!closed&&first==stamp(f,checkpoint)){"摄影 LUT 已更换，请重新打开"}
        last=Entry(color.cubeSha256,first,table)
        return table
    }

    @Synchronized fun verify(color:ColorLayer,full:Boolean,checkpoint:()->Unit) {
        if(color.source!=ColorSource.CUBE)return
        checkpoint()
        val f=file(color)
        val loaded=checkNotNull(last)
        require(loaded.sha==color.cubeSha256&&loaded.stamp==stamp(f,checkpoint)){"摄影 LUT 已更换，请重新打开"}
        if(full){
            val actual=Files.newInputStream(f.toPath(),NOFOLLOW_LINKS).use { shaOfStream47(it,checkpoint) }
            checkpoint()
            check(!closed&&loaded===last&&actual==loaded.sha&&stamp(f,checkpoint)==loaded.stamp){"摄影 LUT 内容已变化"}
        }
    }
    @Synchronized override fun close(){closed=true;last=null}
}
