package com.nikonlink.app.camera.gallery

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

/** Only paths owned by the detached queue. Do not inspect other contents of the cache. */
internal fun discardParts132(directory:File,tasks:List<TransferTask>,prefixes:List<File>){
    val root=directory.absoluteFile
    if(!Files.isDirectory(root.toPath(),NOFOLLOW_LINKS))return
    fun discard(f:File) {
        val path=f.absoluteFile
        if(path.parentFile==root && Files.isRegularFile(path.toPath(),NOFOLLOW_LINKS))
            path.delete()
    }
    for(task in tasks){
        val file=task.tempFile ?: continue
        if(task.automatic?.usbSession45!=null || task.ownsManual186()){
            if(file.name.matches(Regex("usb46_[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}\\.part")))discard(file)
        }else{
            val key=task.automatic?.captureFingerprint?.let { "${task.file.handle}_$it" } ?: task.file.handle.toString()
            if(file.name=="tmp_$key.bin")discard(file)
        }
    }
    prefixes.forEach { if(it.name.startsWith("next_") && it.name.endsWith(".part"))discard(it) }
}
