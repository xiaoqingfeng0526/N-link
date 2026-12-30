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
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class RawDeleteSwap59Test {
    @Test fun replacementChecksAllSelectionPaths() = runBlocking {
        val ctx=RuntimeEnvironment.getApplication()
        val db=Room.inMemoryDatabaseBuilder(ctx,NLinkDatabase::class.java).allowMainThreadQueries().build()
        try {
            val prefs=AppSettings(ctx)
            val store=spyk(FinishStore(ctx,prefs).also{it.database=db})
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
            var deny=false
            val attempted=mutableListOf<String>()
            val media=object:ContentProvider(){
                override fun onCreate()=true
                override fun getType(uri:Uri):String?=null
                override fun insert(uri:Uri,values:ContentValues?):Uri?=error("no write")
                override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int {
                    check(uri==raw)
                    check(s?.contains("generation_modified=?")==true)
                    check(a?.toList()==listOf("101",rName,nef.size.toString(),"123","17"))
                    attempted+=if(!nef.contentEquals(rBytes))"unexpected" else "original"
                    return 1 // Only count dispatch against an in-memory fixture.
                }
                override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=error("no write")
                override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor {
                    if(deny)throw SecurityException("no permission")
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
            tx.rawPairs47.rememberNef(jpeg,stamp,StoredNef47(raw,tx.rawPairs47.sha(raw),nef.size.toLong(),rName))
            val r=CameraFile(-101,rName,nef.size.toLong(),0,101,CameraFileFormat.RAW)
            val j=CameraFile(-102,jName,jpg.size.toLong(),0,102,CameraFileFormat.JPEG)
            var reads=0
            var during=0; var swapJpeg=false
            coEvery { store.captureSources47(raw) } coAnswers {
                if(++reads==during){ if(swapJpeg)jpg[55]++ else nef[97]++ }
                setOf(raw.toString())
            }
            val errors=mutableListOf<String>()
            for((path,selection) in listOf("R" to listOf(r),"J" to listOf(j),"RJ" to listOf(r,j),"JR" to listOf(j,r))) {
                for(stage in listOf("control","rawBeforeConfirm","jpegBeforeConfirm","lostPermission","sourceLookup","jpegLookup","selectionChanged")) {
                    if(path=="R" && stage.startsWith("jpeg"))continue
                    nef=rBytes.copyOf();jpg=jBytes.copyOf();attempted.clear()
                    reads=0; during=0;deny=false; swapJpeg=stage=="jpegLookup"
                    val planned=planLocalRawDelete47(ctx,tx,store,selection)
                    assertEquals(101L,planned.single().id)
                    when(stage){
                        "rawBeforeConfirm"->nef[97]++
                        "jpegBeforeConfirm"->jpg[55]++
                        "lostPermission"->deny=true
                        "sourceLookup","jpegLookup"->during=reads*2+1 // after the second complete plan, before transaction
                    }
                    val n=deleteLocalRaw47(ctx,tx,store,if(stage=="selectionChanged") emptyList() else selection,planned)
                    val allow=stage=="control"
                    println(path+" "+stage+" calls="+attempted+" result="+n+" lookup="+reads)
                    if(stage.endsWith("Lookup"))assertEquals(during,reads)
                    if(attempted!= (if(allow)listOf("original") else emptyList<String>())||n!=attempted.size)
                        errors+=path+"/"+stage+":"+attempted
                }
            }
            nef=rBytes.copyOf();jpg=jBytes.copyOf();attempted.clear();deny=false;during=0
            val pending=planLocalRawDelete47(ctx,tx,store,listOf(r))
            assertEquals(1,pending.size)
            store.studio.enqueueReceipt(raw.toString(),rName,FinishRecipe(),true,rawHash47("busy"))
            assertEquals(0,deleteLocalRaw47(ctx,tx,store,listOf(r),pending))
            assertTrue(attempted.isEmpty())
            println("busy after dialog: no calls")
            assertTrue(errors.toString(),errors.isEmpty())
        } finally {db.close()}
    }
}
