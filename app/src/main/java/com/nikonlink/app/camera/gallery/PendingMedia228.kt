package com.nikonlink.app.camera.gallery

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore.MediaColumns as M
import java.io.File

/** Only the exceptional insert-to-publish interval uses this probe. An ambiguous
 * outcome is not permission to reinsert. Re-read the exact URI, never a namesake. */
internal object PendingMedia228 {
    enum class Result { REMOVED, VISIBLE, UNCERTAIN }
    private data class Row(val pending:Int,val values:List<String>,val size:Long)

    fun resolve(context:Context, collection:Uri, uri:Uri, file:File, name:String, mime:String,
                folder:String, publishing:Boolean, expected:String?,mayRemove230:Boolean=true,checkpoint230:()->Unit={}):Result {
        val id=uri.lastPathSegment?.toLongOrNull()?.takeIf{it>0}?:return Result.UNCERTAIN
        if(uri.scheme!="content" || uri.authority!="media" || uri.query!=null || uri.fragment!=null ||
            uri.pathSegments.drop(1)!=collection.pathSegments.drop(1)+id.toString() ||
            uri.pathSegments.firstOrNull() !in setOf("external","external_primary"))return Result.UNCERTAIN
        val resolver=context.contentResolver
        val keys=mutableListOf(M._ID,M.OWNER_PACKAGE_NAME,M.RELATIVE_PATH,M.DISPLAY_NAME,M.MIME_TYPE)
        if(Build.VERSION.SDK_INT>=30)keys.add(M.GENERATION_MODIFIED)
        val columns=(keys+M.IS_PENDING+M.SIZE).toTypedArray()
        fun row():Row?=resolver.query(uri,columns,null,null,null)?.use { cursor->
            if(cursor.count!=1 || !cursor.moveToFirst() || (0..keys.size).any{cursor.isNull(it)})return@use null
            val values=keys.indices.map{cursor.getString(it)}
            if(values[0]!=id.toString() || values[1]!=context.packageName ||
                values[2].removeSuffix("/")!=folder.removeSuffix("/") || values[3]!=name ||
                values[4]!=mime || (keys.size>5 && (values[5].toLongOrNull()?:0)<=0))return@use null
            Row(cursor.getInt(keys.size),values,cursor.getLong(keys.size+1))
        }
        var r=row()?:return Result.UNCERTAIN
        if(r.pending==1) {
            if(!mayRemove230)return Result.UNCERTAIN
            // Keep identity and pending state in the delete itself. The provider
            // may publish or replace the row after the preceding query.
            val where=(keys+M.IS_PENDING).joinToString(" AND "){"$it=?"}
            if(resolver.delete(uri,where,(r.values+"1").toTypedArray())==1)return Result.REMOVED
            r=row()?:return Result.UNCERTAIN
        }
        if(!publishing || r.pending!=0 || r.size<=0 || r.size!=file.length())return Result.UNCERTAIN
        val sha=expected ?: file.inputStream().use{shaOfStream47(it,checkpoint230)}
        if(resolver.openInputStream(uri)?.use{shaOfStream47(it,checkpoint230)}!=sha || row()!=r)return Result.UNCERTAIN
        return Result.VISIBLE
    }
}
