package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardOpenOption.READ

/** Only a path capability. All passes must read the single SHA-attested RawLease157;
 * a filename, size or inode alone never establishes the photograph's identity. */
internal class PrivateFace188 private constructor(
    private val file:File, private val root:File, private val expected:String?
) {
    private fun plain():Boolean {
        val path=file.toPath()
        if(!path.startsWith(root.toPath()) || path.normalize()!=path ||
            !Files.isRegularFile(path,NOFOLLOW_LINKS))return false
        var parent=file.parentFile
        while(parent!=root) {
            if(parent==null || !Files.isDirectory(parent.toPath(),NOFOLLOW_LINKS))return false
            parent=parent.parentFile
        }
        return file.canonicalFile==File(root.canonicalFile,root.toPath().relativize(path).toString())
    }
    fun attest(sha:String) {
        check((expected==null || expected==sha) && plain()){"相机原片已改变，请重新打开照片。"}
    }
    fun open(uri:Uri):java.io.InputStream {
        check(uri==Uri.fromFile(file) && plain()){"无法复核本次导出的 NEF 原片。"}
        return Files.newInputStream(file.toPath(),READ,NOFOLLOW_LINKS)
    }

    companion object {
        private val studio=Regex("unpaired47-([a-f0-9]{64})[.]nef")
        fun select(context:Context,uri:Uri,recipe:FinishRecipe,route:AesColorRoute,
                   pressure:JpegPacket76.Pressure,heap:Long):PrivateFace188? {
            if(uri.scheme!="file" || !uri.authority.isNullOrEmpty() || uri.query!=null || uri.fragment!=null ||
                !RawSpool145.privateField225(recipe,ExportPerf.current()!=null,route) ||
                PortraitHost.reuse120()!=PortraitHost.Reuse120.WARN ||
                !RawSpool145.idle187(pressure,heap))return null
            val file=File(uri.path?:return null)
            if(!file.isAbsolute || !file.name.endsWith(".nef",true) || uri!=Uri.fromFile(file))return null
            val cache=context.cacheDir
            val candidate=when {
                file.parentFile==File(cache,"studio-source") -> {
                    val hash=studio.matchEntire(file.name)?.groupValues?.get(1)?:return null
                    PrivateFace188(file,cache,hash)
                }
                file.toPath().startsWith(context.filesDir.toPath())->PrivateFace188(file,context.filesDir,null)
                else -> return null
            }
            // A private journal or retained share must never acquire this alternate capability.
            return try {
                if(!candidate.plain() || file.canonicalFile.toPath().startsWith(context.noBackupFilesDir.canonicalFile.toPath()) ||
                    file.length() !in 1L..minOf(RawLease157.MAX_BYTES,GuidedBandTone.rawRoom157(cache)))null
                else candidate
            }catch(_:java.io.IOException){null}catch(_:SecurityException){null}
        }
    }
}
