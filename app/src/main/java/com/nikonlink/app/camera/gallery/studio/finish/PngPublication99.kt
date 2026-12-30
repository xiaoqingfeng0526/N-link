package com.nikonlink.app.camera.gallery.studio.finish

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as M
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Explicit, ticketless SDR PNG only. Never adopts or updates a pre-existing output. */
internal object PngPublication99 {
    private const val MIME="image/png"

    @Suppress("DEPRECATION")
    fun publish(context:Context,table:Uri,folder:String,leaf:String,render:()->File,
                checkpoint:()->Unit,verified:((Uri,String,Long)->Unit)?,commit:(()->Unit)->Unit):Uri {
        val resolver=context.contentResolver
        val owner=context.packageName
        require(leaf.endsWith(".png") && '/' !in leaf && '\\' !in leaf)
        require((table==MediaStore.Images.Media.EXTERNAL_CONTENT_URI && folder=="Pictures/NLinkStudio/") ||
                (table==MediaStore.Downloads.EXTERNAL_CONTENT_URI && folder=="Download/NLinkStudio/"))
        checkpoint()
        val file=render()
        var removed=false
        try {
            checkpoint()
            val wanted=file.length()
            check(wanted>=57L){"PNG 文件不完整"}
            val values=ContentValues().apply {
                put(M.DISPLAY_NAME,leaf)
                put(M.MIME_TYPE,MIME)
                put(M.RELATIVE_PATH,folder)
                put(M.IS_PENDING,1)
            }
            val dest=checkNotNull(resolver.insert(table,values)){"无法预留 PNG 文件"}
            val id=checkNotNull(dest.lastPathSegment?.toLongOrNull()?.takeIf{it>0})
            check(dest.scheme==table.scheme && dest.authority==table.authority &&
                  dest.query==null && dest.fragment==null &&
                  dest.pathSegments.drop(1).dropLast(1) in setOf(table.pathSegments.drop(1),listOf("file")) &&
                  dest.pathSegments.first() in setOf("external","external_primary")){"PNG 图库记录地址不符"}
            val where="${M._ID}=? AND ${M.IS_PENDING}=? AND ${M.OWNER_PACKAGE_NAME}=? AND ${M.RELATIVE_PATH}=? AND ${M.MIME_TYPE}=?"
            val pins=arrayOf(id.toString(),"1",owner,folder,MIME)
            var display:String?=null
            var visible=false
            try {
                // Use the provider's final leaf for auto-renamed manual copies.
                display=checkNotNull(resolver.query(MediaStore.setIncludePending(dest),
                    arrayOf(M.DISPLAY_NAME),where,pins,null)).use{ c->
                    check(c.moveToFirst()){"无法确认 PNG 预留记录"}
                    checkNotNull(c.getString(0)).also{check(!c.moveToNext() && it.endsWith(".png",true))}
                }
                checkpoint()
                val buffer=ByteArray(128*1024)
                fun transfer(input:InputStream,output:OutputStream?):String {
                    val hash=PublicationSeal12.sha256()
                    var n=0L
                    while(true){
                        checkpoint()
                        val count=input.read(buffer)
                        if(count<0)break
                        check(count>0 && count<=wanted-n){"PNG 写入长度异常"}
                        hash.update(buffer,0,count)
                        output?.write(buffer,0,count)
                        n+=count
                    }
                    check(n==wanted){"PNG 文件不完整"}
                    return PublicationSeal12.toHex(hash.digest())
                }
                val digest=checkNotNull(resolver.openOutputStream(dest,"rwt")).use{out->
                    file.inputStream().use{transfer(it,out)}
                }
                check(file.delete()){"PNG 临时文件清理失败"}
                removed=true
                checkpoint()
                val readback=checkNotNull(resolver.openInputStream(dest)).use{transfer(it,null)}
                check(digest==readback){"PNG 回读内容不一致"}
                verified?.invoke(dest,digest,wanted)
                val selection=where+" AND "+M.DISPLAY_NAME+"=?"
                val args=pins+display
                val release=ContentValues().apply{put(M.IS_PENDING,0)}
                checkpoint()
                commit{
                    check(resolver.update(dest,release,selection,args)==1){"无法确认 PNG 发布"}
                    visible=true
                }
                check(visible)
                return dest
            }catch(failure:Throwable){
                if(!visible)try{
                    // A provider may commit and then throw. Never delete a visible or foreign row.
                    val key=display
                    if(key==null)resolver.delete(dest,where,pins)
                    else resolver.delete(dest,where+" AND "+M.DISPLAY_NAME+"=?",pins+key)
                }catch(cleanup:Throwable){if(cleanup!==failure)failure.addSuppressed(cleanup)}
                throw failure
            }
        }finally{
            if(!removed)file.delete()
        }
    }
}
