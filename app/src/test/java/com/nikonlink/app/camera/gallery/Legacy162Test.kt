package com.nikonlink.app.camera.gallery

import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.MatrixCursor
import android.net.Uri
import androidx.room.Room
import com.nikonlink.app.camera.gallery.studio.finish.*
import com.nikonlink.app.shared.data.NLinkDatabase
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],application=android.app.Application::class)
class Legacy162Test {
    @Test fun preserveLegacyReceipt() {
        val ctx=RuntimeEnvironment.getApplication()
        val media=object:ContentProvider(){
            override fun onCreate()=true
            override fun getType(uri:Uri):String?=null
            override fun insert(uri:Uri,values:ContentValues?):Uri?=error("read only")
            override fun delete(uri:Uri,s:String?,a:Array<out String>?):Int=error("read only")
            override fun update(uri:Uri,v:ContentValues?,s:String?,a:Array<out String>?):Int=error("read only")
            override fun query(uri:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,o:String?):MatrixCursor {
                val raw=uri.lastPathSegment in listOf("13","15")
                return MatrixCursor(requireNotNull(p)).apply {
                    addRow(arrayOf<Any>(if(raw)12000L else 567L,if(raw)"DSC.NEF" else "DSC.JPG",0))
                }
            }
        }
        media.attachInfo(ctx,ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",media)
        val store=RawPairStore47(ctx)
        val j=Uri.parse("content://media/external/file/12")
        val n=Uri.parse("content://media/external/file/13")
        val jpegBytes=ByteArray(567){it.toByte()}
        val rawBytes=ByteArray(12000){it.toByte()}
        val local=shaOfStream47(jpegBytes.inputStream())
        val sha=shaOfStream47(rawBytes.inputStream())
        val camera=rawHash47("JPEG from camera before local compression")
        val body=rawHash47("legacy-body")
        val jpeg=CameraFile(42,"DSC.JPG",700L,0x3801,1,CameraFileFormat.JPEG,1734000000000L)
        val raw=jpeg.copy(handle=43,fileName="DSC.NEF",format=CameraFileFormat.RAW,formatCode=0xb103,size=12000L)
        val resolver=org.robolectric.Shadows.shadowOf(ctx.contentResolver)
        resolver.registerInputStreamSupplier(j){jpegBytes.inputStream()}
        resolver.registerInputStreamSupplier(n){rawBytes.inputStream()}
        val jKey="j-"+rawHash47("media:12")
        val nKey="n56-"+rawHash47(jKey+":"+local+":"+body+":"+fileFingerprint(jpeg)+":"+camera)
        val link=rawHash47(fileFingerprint(raw))
        val legacyIdentity=rawHash47(listOf(nKey,567L,link,12000L,sha).joinToString("|"))
        val dir=java.io.File(ctx.noBackupFilesDir,"raw-links-47").apply{mkdirs()}
        val oldJ=java.io.File(dir,jKey)
        val oldN=java.io.File(dir,nKey)
        oldJ.writeText(org.json.JSONObject().put("key",jKey).put("device",body).put("handle",42)
            .put("name","DSC.JPG").put("code",0x3801).put("card",1).put("time",1734000000000L)
            .put("size",700L).put("sha",camera).put("localSha",local).put("localSize",567L).toString())
        oldN.writeText(org.json.JSONObject().put("key",nKey).put("uri",n.toString()).put("size",12000L)
            .put("name","DSC.NEF").put("sha",sha).put("object83",link).toString())
        val before=listOf(oldJ,oldN).map{it.readText()}
        val weak=StoredJpeg47(RawSource47(body,jpeg,camera),local,567L)
        val strong=weak.source.copy(jpeg=jpeg.copy(captureProof158="77:20241212T120000",protectionStatus=1))
        fun open()=Room.databaseBuilder(ctx,NLinkDatabase::class.java,"legacy162.db").allowMainThreadQueries().build()
        val db=open()
        db.studioDao().save(n.toString(),FinishRecipe(color=ColorLayer(adjust=Adjust(contrast=.27f))))
        db.studioDao().rate(n.toString(),4,true)
        val edit=checkNotNull(db.studioDao().get(n.toString()))
        db.close()
        repeat(3) { i->
            val fresh=RawPairStore47(ctx)
            if(i==1)assertEquals(weak,fresh.remember(j,strong,local))
            if(i==2)assertEquals(weak,fresh.remember(j,weak.source,local))
            val src=checkNotNull(fresh.source(j))
            assertEquals(weak,src)
            val pair=checkNotNull(fresh.forDownload56(j,src){})
            assertTrue(pair.reused)
            assertEquals(n,pair.raw)
            assertEquals(sha,fresh.expectedRawSha56(j,src))
            assertEquals(legacyIdentity,fresh.editIdentity83(pair,src))
            assertEquals(before,listOf(oldJ,oldN).map{it.readText()})
            assertEquals(setOf(jKey,nKey),dir.list()!!.toSet())
            val reopened=open()
            assertEquals(edit,reopened.studioDao().get(n.toString()))
            reopened.close()
            println("legacy round="+i+" reuse="+pair.reused+" receipt="+legacyIdentity.take(8)+" files="+dir.list()!!.size)
        }
    }
}
