package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import java.io.File
import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption

/** Only reclaims this app's regenerable private streaming JPEG scratch, never an original or
 * a MediaStore row. The non-evictable lock is held by the process until its last writer exits. */
internal object JpegStreamScratch11 {
    private var owner:Pair<FileChannel,FileLock>?=null
    private val mine=Regex("finish-stream-[0-9]{1,32}\\.jpg")
    internal fun reclaim(directory:File):Pair<Int,Long> {
        var files=0;var size=0L
        directory.listFiles()?.forEach{entry->
            if(entry.parentFile==directory&&mine.matches(entry.name)&&entry.isFile&&
                !Files.isSymbolicLink(entry.toPath())){
                val length=entry.length()
                if(entry.delete()){files++;size+=length}
            }
        }
        return files to size
    }
    @Synchronized fun create(context:Context):File {
        if(owner==null){
            // Unlike an app cache directory, this lock is not eligible for cache eviction.
            val lease=File(context.noBackupFilesDir,"jpeg-stream11.lock")
            val channel=FileChannel.open(lease.toPath(),StandardOpenOption.CREATE,StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS)
            try{
                val lock=channel.tryLock()?:throw IOException("已有出片进程正在使用临时目录，请稍后重试")
                val (files,bytes)=reclaim(context.cacheDir)
                if(files>0)android.util.Log.i("NLinkScratch11","oldIncompleteScratchReclaimed=$files bytes=$bytes")
                owner=channel to lock
            }finally{
                if(owner==null)channel.close()
            }
        }
        return File.createTempFile("finish-stream-", ".jpg", context.cacheDir)
    }
}
