package com.nikonlink.app.camera.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.common.AppSettings
import com.nikonlink.app.shared.data.NLinkDatabase
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class,manifest=Config.NONE)
class DeleteIntent130Test {
    @Test fun onlyConfirmedIdentityRestoresAfterLostDeleteReply() = runBlocking {
        val ctx=RuntimeEnvironment.getApplication()
        fun open()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"del130.db").allowMainThreadQueries().build()
        var db=open()
        val settings=AppSettings(ctx)
        val store=FinishStore(ctx,settings).also{it.database=db}
        val tm=TransferManager(ctx,mockk(),mockk(),mockk(),mockk(),mockk(),mockk(),settings,
            mockk(),mockk(),mockk(),store,mockk())
        val raw=Uri.parse("content://media/external/file/811")
        val jpeg="content://media/external/file/810"
        val next="content://media/external/file/812"
        val content=byteArrayOf(73,73,42,0)+ByteArray(147){it.toByte()}
        val card="DSC_130.NEF"
        val sha=shaOfStream47(content.inputStream())
        val capture=rawHash47("known pair 130")
        val marker=File(ctx.noBackupFilesDir,"raw-edit-refs83/deleted-"+capture)
        val intent=File(ctx.noBackupFilesDir,"raw-edit-refs83/intent130-"+capture)
        var present=true
        var unreadable=false
        var attempts=0
        var action="refuse"
        val provider=object:ContentProvider(){
            override fun onCreate()=true
            override fun getType(uri:Uri):String?=null
            override fun insert(uri:Uri,v:ContentValues?):Uri=error("no inserts")
            override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=error("no updates")
            override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor?{
                check(raw==uri)
                if(unreadable)return null
                return MatrixCursor(requireNotNull(p)).apply {
                    if(present)addRow(p.map { key -> when(key) {
                        "_id" -> 811L
                        "_display_name" -> card
                        "mime_type" -> "image/x-nikon-nef"
                        "_size" -> content.size
                        "date_modified" -> 146L
                        "generation_modified" -> 33L
                        "is_pending","is_trashed" -> 0
                        else->error(key)
                    } })
                }
            }
            override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int {
                check(raw==uri&&present)
                check(s?.contains("generation_modified=?")==true)
                check(a?.toList()==listOf("811",card,content.size.toString(),"146","33"))
                attempts++
                if(action=="refuse")return 0
                if(action=="cancel")throw kotlinx.coroutines.CancellationException("cancel")
                if(action=="lost-before")error("lost before provider commit")
                present=false
                if(action=="lost-after")error("lost after provider commit")
                return 1
            }
        }
        provider.attachInfo(ctx,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",provider)
        shadowOf(ctx.contentResolver).registerInputStreamSupplier(raw){content.inputStream()}
        val selected=listOf(CameraFile(-811,card,content.size.toLong(),0,811,CameraFileFormat.RAW))
        suspend fun plan()=planLocalRawDelete47(ctx,tm,store,selected).also{assertEquals(1,it.size)}
        suspend fun remove(rows:List<LocalRawDelete47>)=deleteLocalRaw47(ctx,tm,store,selected,rows)
        fun contrast(value:Float)=FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=value)))
        try {
            val j=store.studio.save(jpeg,contrast(.11f))
            store.studio.save(raw.toString(),contrast(-.31f))
            RawEditReturn83(ctx,raw.toString(),sha,capture,j).attached()
            fun lookup()=RawEditReturn83(ctx,next,sha,capture,j)
            val stale=plan()
            store.studio.rate(raw.toString(),5,true)
            val edit=store.studio.get(raw.toString())!!
            val fresh=plan()
            val blockedWrite=File(intent.absolutePath+".new")
            assertEquals(0,remove(stale))
            assertEquals(0,attempts)
            check(blockedWrite.mkdirs())
            check(File(blockedWrite,"held").createNewFile())
            assertEquals(0,remove(fresh))
            assertEquals(0,attempts)
            assertTrue(present)
            check(File(blockedWrite,"held").delete() && blockedWrite.delete())
            assertEquals(0,remove(fresh))
            assertEquals(1,attempts)
            assertFalse(lookup().hasMarker)
            action="lost-before"
            assertEquals(0,remove(fresh))
            assertTrue(present)
            assertNull(lookup().restore(store.studio))
            action="cancel"
            try {remove(fresh);fail("provider cancellation swallowed")}
            catch (_: kotlinx.coroutines.CancellationException) { }
            assertTrue(present)
            assertNull(lookup().restore(store.studio))
            action="lost-after"
            assertEquals(0,remove(fresh))
            assertFalse(present)
            db.close()
            db=open()
            store.database=db
            val restored=lookup().restore(store.studio)
            println("lost-after restores="+(restored!=null)+" calls="+attempts)
            assertNotNull(restored)
            assertEquals(edit.copy(source=next),restored)
            assertEquals(j,store.studio.get(jpeg))
            assertTrue(intent.readText().contains("|intent130|"))
            assertFalse(intent.readText().contains("recipe"))
            unreadable=true
            assertNull(lookup().restore(store.studio))
            unreadable=false
            present=true
            assertNull(lookup().restore(store.studio))
            present=false
            assertNull(RawEditReturn83(ctx,next,sha,rawHash47("other"),j).restore(store.studio))
            assertNull(RawEditReturn83(ctx,next,rawHash47("other"),capture,j).restore(store.studio))
            assertNull(RawEditReturn83(ctx,next,sha,capture,j.copy(revision=7L)).restore(store.studio))
            // A fresh acknowledged delete must still support legacy restoration.
            present=true
            action="ok"
            assertEquals(1,remove(plan()))
            assertFalse(present)
            assertNotNull(lookup().restore(store.studio))
            assertFalse(intent.exists())
            assertFalse(marker.readText().contains("intent130"))
            store.studio.save(next,contrast(.41f))
            assertNull(lookup().restore(store.studio))
            assertEquals(.41f,store.studio.get(next)!!.value().color.adjust.contrast)
            val third=RawEditReturn83(ctx,"content://media/external/file/813",sha,capture,j)
            assertNotNull(third.restore(store.studio))
            store.studio.save(raw.toString(),contrast(.33f))
            assertNull(third.restore(store.studio))
        }finally {store.editorScope.cancel();db.close()}
    }
}
