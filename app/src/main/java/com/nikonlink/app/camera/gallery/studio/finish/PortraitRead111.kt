package com.nikonlink.app.camera.gallery.studio.finish

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as MC
import android.system.Os
import android.system.OsConstants
import kotlin.coroutines.cancellation.CancellationException

/** Use Android's authoritative MediaStore revision plus an independently opened regular file.
 * Never borrow a URI-only, size-only or editor proxy alias proof. No untrusted provider queries.
 */
internal object PortraitRead111 {
    fun stamp(c:Context,u:Uri):PortraitStamp111? {
        if(Build.VERSION.SDK_INT<30 || u.scheme!="content" || u.authority!="media" ||
            u.encodedQuery!=null || u.encodedFragment!=null)return null
        return try {
            val path=u.pathSegments
            if(!(path.size==3 && path[1]=="file" ||
                path.size==4 && path[1]=="images" && path[2]=="media"))return null
            val requested=ContentUris.parseId(u)
            if(requested<=0)return null
            val resolver=c.contentResolver
            resolver.openFileDescriptor(u,"r")?.use{fd->
                val st=Os.fstat(fd.fileDescriptor)
                if(!OsConstants.S_ISREG(st.st_mode))return null
                resolver.query(u,arrayOf(MC._ID,MC.VOLUME_NAME,MC.GENERATION_MODIFIED,MC.SIZE,MC.IS_PENDING,MC.IS_TRASHED),
                    null,null,null)?.use{r->
                    if(r.count!=1||!r.moveToFirst()||(0..5).any{r.isNull(it)}||r.getLong(0)!=requested||
                        r.getLong(3)!=st.st_size||r.getInt(4)!=0||r.getInt(5)!=0)return null
                    val volume=r.getString(1)?:return null
                    if(volume.isBlank()||volume==MediaStore.VOLUME_EXTERNAL)return null
                    val version=MediaStore.getVersion(c,volume)?:return null
                    run {
                        // StructStat equality is not structural. Explicitly compare mutable identity fields.
                        val end=Os.fstat(fd.fileDescriptor)
                        if(st.st_dev!=end.st_dev||st.st_ino!=end.st_ino||st.st_size!=end.st_size||
                            st.st_mtim.tv_sec!=end.st_mtim.tv_sec||st.st_mtim.tv_nsec!=end.st_mtim.tv_nsec||
                            st.st_ctim.tv_sec!=end.st_ctim.tv_sec||st.st_ctim.tv_nsec!=end.st_ctim.tv_nsec)return null
                    }
                    PortraitStamp111(u.toString(),volume,version,requested,r.getLong(2),
                        st.st_dev,st.st_ino,st.st_size,st.st_mtim.tv_sec,st.st_mtim.tv_nsec,
                        st.st_ctim.tv_sec,st.st_ctim.tv_nsec).takeIf{it.strong()}
                }
            }
        }catch(e:CancellationException){throw e}
        catch(e:InterruptedException){throw e}
        catch(_:Exception){null}
    }
}
