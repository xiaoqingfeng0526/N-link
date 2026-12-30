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
import io.mockk.*
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.cancel
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],manifest=Config.NONE,application=android.app.Application::class)
class PairedOrigin158Test {
    @Test fun newContinuationSealsVerifiedRawAcrossReopenAndRejectsAReplacement() = runBlocking {
        val ctx=RuntimeEnvironment.getApplication()
        fun open()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"raw158.db").allowMainThreadQueries().build()
        var db=open()
        val store=FinishStore(ctx,AppSettings(ctx)).also{it.database=db}
        mockkObject(NikonRaw)
        try {
            val prefs=AppSettings(ctx)
            val tx=TransferManager(ctx,mockk(),mockk(),mockk(),mockk(),mockk(),mockk(),prefs,
                mockk(),mockk(),mockk(),store,mockk())
            val raw=Uri.parse("content://media/external/file/101")
            val jpeg=Uri.parse("content://media/external/file/102")
            val rName="DSC_201.NEF"
            val jName="DSC_201.JPG"
            val rBytes=byteArrayOf(73,73,42,0)+ByteArray(1200){it.toByte()}
            val jBytes=byteArrayOf(-1,-40,-1)+ByteArray(100){it.toByte()}
            var nef=rBytes.copyOf()
            var jpg=jBytes.copyOf()
            val media=object:ContentProvider(){
                override fun onCreate()=true
                override fun getType(uri:Uri):String?=null
                override fun insert(uri:Uri,values:ContentValues?):Uri?=error("no write")
                override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int=error("no deletion")
                override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=error("no write")
                override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor {
                    require(uri==raw||uri==jpeg)
                    val rawFile=uri==raw
                    return MatrixCursor(requireNotNull(p)).apply {
                        addRow(p.map{key->when(key){
                            "_id"->uri.lastPathSegment!!.toLong()
                            "_display_name"->if(rawFile)rName else jName
                            "mime_type"->if(rawFile)"image/x-nikon-nef" else "image/jpeg"
                            "_size"->if(rawFile)nef.size else jpg.size
                            "date_modified"->123L
                            "generation_modified"->17L
                            "is_pending","is_trashed"->0
                            else->error(key)
                        }})
                    }
                }
            }
            media.attachInfo(ctx,ProviderInfo().apply{authority="media"})
            ShadowContentResolver.registerProviderInternal("media",media)
            shadowOf(ctx.contentResolver).registerInputStreamSupplier(raw){nef.copyOf().inputStream()}
            shadowOf(ctx.contentResolver).registerInputStreamSupplier(jpeg){jpg.copyOf().inputStream()}
            val cameraFile=CameraFile(11,jName,jpg.size.toLong(),0x3801,17,CameraFileFormat.JPEG,2016L)
            val stamp=tx.rawPairs47.remember(jpeg,RawSource47(rawHash47("body"),cameraFile,tx.rawPairs47.sha(jpeg)))
            tx.rawPairs47.rememberNef(jpeg,stamp,StoredNef47(raw,tx.rawPairs47.sha(raw),nef.size.toLong(),rName),
                CameraFile(12,rName,nef.size.toLong(),0x3800,17,CameraFileFormat.RAW,2016L))
            val pair=checkNotNull(tx.rawPairs47.verify(jpeg,stamp){})
            val j=jpeg.toString()
            val u=raw.toString()
            val auto=FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=.15f)))
            val edited=auto.copy(color=auto.color.copy(adjust=Adjust(contrast=.38f)))
            store.studio.rate(j,3,true)
            val intake=store.studio.enqueue(j,jName,auto,true)
            store.studio.finish(intake,"content://media/external/file/493")

            check(store.studio.get(j)?.value()==auto)
            store.studio.save(j,edited)
            store.studio.rate(u,4,true)
            val from=checkNotNull(store.studio.get(j))
            val info=NikonRaw.Info(8280,5520,0,14,1024L,doubleArrayOf(1.0,1.0,1.0),null)
            every { NikonRaw.probe(any(),raw,any()) } answers { nef[97]++;info }
            val changed=store.continueRaw47(pair,j)
            check(changed.status==RawContinuationStatus47.DEFERRED&&store.studio.get(u)?.revision==0L)
            nef=rBytes.copyOf()
            every { NikonRaw.probe(any(),raw,any()) } returns info
            val completed=store.continueRaw47(pair,j)
            check(completed.status==RawContinuationStatus47.COPIED){completed.message}
            db.close()
            db=open()
            store.database=db
            val row=checkNotNull(store.studio.get(u))
            check(row.stars==4&&row.favorite&&row.value().color.adjust.contrast==.38f)
            check(store.studio.get(j)==from&&from.stars==3&&from.favorite)
            check(store.continueRaw47(pair,j).status==RawContinuationStatus47.EXISTING)
            val job=checkNotNull(EditorBatch154.enqueue(db,u,rName))
            val digest=EditorOrigin150.read(job)
            nef[97]++
            val replacement=tx.rawPairs47.sha(raw)
            check(replacement!=pair.rawSha256&&nef.size==rBytes.size)
            val io=store.io
            val blocked=io.withEditorDigest150(raw,digest) {
                val k=Class.forName("com.nikonlink.app.camera.gallery.studio.finish.FinishIo\$PublicRaw150")
                val guard=k.getDeclaredConstructor(FinishIo::class.java,Uri::class.java)
                    .apply{isAccessible=true}.newInstance(io,raw)
                val validate=k.getDeclaredMethod("acquired",String::class.java).apply{isAccessible=true}
                validate.invoke(guard,pair.rawSha256)
                val fail=runCatching{validate.invoke(guard,replacement)}.exceptionOrNull()
                fail?.cause is IllegalStateException
            }
            println("paired158 rating=4 auto=.15 manual=.38 digestBound="+(digest==pair.rawSha256)+" replacementDenied="+blocked)
            check(blocked&&digest==pair.rawSha256&&EditorBatch154.identity(row)==digest)
        }finally{
            unmockkObject(NikonRaw)
            store.editorScope.cancel()
            db.close()
        }
    }
}
