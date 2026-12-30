package com.nikonlink.app.camera.gallery.studio.finish

import java.io.Closeable
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE

/** A sidecar carries the lease. Opening/closing input descriptors must not release
 * the POSIX process lock. Never scan cache/share or legacy, unleased originals. */
internal class ShareTemp156 private constructor(
    private val owner:Path, private val channel:FileChannel, val data:Path
):Closeable {
    override fun close():Unit = synchronized(active) {
        if(active.remove(owner)) try {
            discard(owner,data)
        } catch(_:IOException){
            // If removal failed, the signed lease remains for the next recovery.
        } finally { try{channel.close()}catch(_:IOException){} }
    }
    companion object {
        private const val DIR=".nlink-pinned156"
        private val active=hashSetOf<Path>()
        private val name=Regex("share-[-]?[0-9]+[.](img|nef)[.]lock")
        private val magic="nlink-pin-156".toByteArray(Charsets.US_ASCII)
        private fun original(owner:Path)=owner.resolveSibling(owner.fileName.toString().removeSuffix(".lock"))

        /** While holding the lock, remove the orphan first. Keep its lease file for
         * a later recovery if storage will not let us unlink the source right now. */
        private fun discard(owner:Path,data:Path):Boolean {
            if(Files.isRegularFile(data,NOFOLLOW_LINKS))Files.deleteIfExists(data)
            if(!Files.notExists(data,NOFOLLOW_LINKS))return false
            return Files.deleteIfExists(owner)
        }

        fun sweep(cache:Path):Int=synchronized(active){
            val dir=cache.resolve(DIR)
            var n=0
            try{
                if(!Files.isDirectory(cache,NOFOLLOW_LINKS)||!Files.isDirectory(dir,NOFOLLOW_LINKS))return@synchronized 0
                Files.newDirectoryStream(dir,"share-*.lock").use { sources->
                    for(lock in sources){
                        if(!name.matches(lock.fileName.toString()) || !Files.isRegularFile(lock,NOFOLLOW_LINKS))continue
                        if(lock.toAbsolutePath().normalize() in active)continue
                        try{
                            FileChannel.open(lock,READ,WRITE,NOFOLLOW_LINKS).use { held->
                                held.tryLock()?.use {
                                    val file=original(lock)
                                    val stamp=ByteArray(magic.size)
                                    val signed=held.size()==stamp.size.toLong() &&
                                        held.read(ByteBuffer.wrap(stamp))==stamp.size && stamp.contentEquals(magic)
                                    if(signed && discard(lock,file))n++
                                }
                            }
                        }catch(_:OverlappingFileLockException){}catch(_:IOException){}
                    }
                }
            }catch(_:java.nio.file.DirectoryIteratorException){}catch(_:IOException){}
            catch(_:SecurityException){}catch(_:UnsupportedOperationException){}
            n
        }

        fun open(cache:Path,raw:Boolean):ShareTemp156=synchronized(active){
            val dir=cache.toAbsolutePath().normalize().resolve(DIR)
            if(!Files.isDirectory(dir.parent,NOFOLLOW_LINKS))throw IOException("无法打开私有缓存目录")
            try{Files.createDirectory(dir)}catch(_:java.nio.file.FileAlreadyExistsException){}
            if(!Files.isDirectory(dir,NOFOLLOW_LINKS))throw IOException("无法创建私有分享目录")
            sweep(cache)
            val owner=Files.createTempFile(dir,"share-",if(raw)".nef.lock" else ".img.lock")
            val data=original(owner)
            val channel=FileChannel.open(owner,READ,WRITE,NOFOLLOW_LINKS)
            var ready=false
            var created=false
            try{
                if(channel.tryLock()==null || !Files.isRegularFile(owner,NOFOLLOW_LINKS))
                    throw IOException("分享暂存正由其他任务使用")
                val stamp=ByteBuffer.wrap(magic)
                // Create the empty, private file before signing its lease. No caller
                // data is ever written until the lease exists and is held.
                Files.createFile(data)
                created=true
                while(stamp.hasRemaining())if(channel.write(stamp)<=0)throw IOException("分享暂存锁写入失败")
                val result=ShareTemp156(owner,channel,data)
                check(active.add(owner))
                ready=true
                result
            }finally{
                if(!ready)try{if(created)discard(owner,data)}finally{channel.close()}
            }
        }
    }
}
