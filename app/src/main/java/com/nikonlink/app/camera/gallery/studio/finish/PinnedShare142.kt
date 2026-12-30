package com.nikonlink.app.camera.gallery.studio.finish

import android.content.Context
import android.net.Uri
import java.io.File

/** A pinned URI is a locator, not an identity. Render only the private bytes just verified.
 * The editor's evictable/retained preview is never an input to a share. */
internal fun EditorProxyStore.renderPinnedShare142(
    context:Context, uri:Uri, expected:String, name:String, checkpoint:()->Unit, render:(Uri)->File
):File {
    fun open()=checkNotNull(context.contentResolver.openInputStream(uri)){"原片无法读取，请恢复原片授权后重试。"}
    fun validate(digest:String){
        checkpoint()
        check(expected==digest && retainedSha142(uri)==expected){"保留原片已更换或失效，请恢复原片并重新打开后分享。"}
    }
    checkpoint()
    val lease=ShareTemp156.open(context.cacheDir.toPath(),name.endsWith(".nef",true))
    try {
        val input=lease.data.toFile()
        val (length,digest)=open().use{source->
            input.outputStream().use{output->
                ShareCopy156.transfer(context.cacheDir,source,output,checkpoint)
            }
        }
        check(input.length()==length){"分享暂存未写完"}
        validate(digest)
        val result=render(Uri.fromFile(input))
        try {
            // Require continued access and actual bytes. Reusing a provider revision can miss a replacement.
            checkpoint()
            val (actual,hash)=open().use{ShareCopy156.transfer(context.cacheDir,it,null,checkpoint,length)}
            check(actual==length){"保留原片已更换，请重新打开后分享。"}
            validate(hash)
            return result
        }catch(t:Throwable){
            result.delete()
            throw t
        }
    }finally{lease.close()}
}
