package com.nikonlink.app.camera.gallery.studio.finish
import android.content.*
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as M
import android.database.MatrixCursor
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

@RunWith(RobolectricTestRunner::class)
@Config(manifest=Config.NONE,sdk=[34],application=android.app.Application::class)
class PublicationGuard129Test{
    val ctx get()=RuntimeEnvironment.getApplication()
    class Shelf(val file:File,val fault:String,val type:String):ContentProvider(){
        var present=false; var pending=1;var owner="";var leaf="";var gen=1L
        var inserted=0;var published=0;var deleted=0;var writes=0
        val expected=Uri.parse("content://media/external_primary/images/media/42")
        override fun onCreate()=true
        override fun getType(u:Uri)=type
        fun fields()=linkedMapOf<String,Any>(M._ID to 42L,M.VOLUME_NAME to "external_primary",M.OWNER_PACKAGE_NAME to owner,M.DISPLAY_NAME to leaf,M.RELATIVE_PATH to "Pictures/NLinkStudio/",M.MIME_TYPE to type,M.IS_PENDING to pending,M.SIZE to file.length(),M.GENERATION_MODIFIED to gen)
        fun matches(where:String?,args:Array<out String>?):Boolean{
            if(where==null)return true
            val keys=where.split(" AND ").map{it.trim().removeSuffix("=?")}
            check(keys.size==args!!.size)
            return keys.indices.all{fields().getValue(keys[it]).toString()==args[it]}
        }
        override fun query(u:Uri,p:Array<out String>?,s:String?,a:Array<out String>?,t:String?):MatrixCursor{
            val c=MatrixCursor(p!!)
            if(present&&matches(s,a)&&(u.lastPathSegment?.toLongOrNull()?.let{it==42L}?:true)) c.addRow(p.map{fields().getValue(it)})
            return c
        }
        override fun insert(u:Uri,v:ContentValues?):Uri{
            check(!present);inserted++;pending=1;present=true;owner=context!!.packageName;leaf=v!!.getAsString(M.DISPLAY_NAME);return expected
        }
        override fun openFile(u:Uri,mode:String):ParcelFileDescriptor {
            check(present&&u.lastPathSegment=="42")
            if(mode=="rwt"){writes++;gen++}
            return ParcelFileDescriptor.open(file,ParcelFileDescriptor.parseMode(mode))
        }
        fun swap(){val b=file.readBytes();b[b.size/2]=b[b.size/2].inc();file.writeBytes(b)}
        override fun delete(u:Uri,w:String?,a:Array<out String>?):Int {
            if(!present||!matches(w,a))return 0
            present=false;deleted++;return 1
        }
        override fun update(u:Uri,v:ContentValues?,w:String?,a:Array<out String>?):Int {
            when(fault){
                "generation"->{swap();gen++}
                "blind"->swap()
                "name"->leaf="other.png"
                "owner"->owner="other.app"
                "cancel"->throw java.util.concurrent.CancellationException()
            }
            if(!present||!matches(w,a))return 0
            pending=0;published++;if(fault=="late")error("lost reply")
            return 1
        }
    }

    private fun shelf(fault:String,mime:String)=Shelf(File(ctx.filesDir,"out-$fault"),fault,mime).also{
        it.attachInfo(ctx,android.content.pm.ProviderInfo().apply{authority="media"})
        ShadowContentResolver.registerProviderInternal("media",it)
    }
    private fun hash(b:ByteArray)=PublicationSeal12.toHex(PublicationSeal12.sha256().digest(b))

    @Test fun jpegPublicationNeverAdoptsUnknownNonemptyRowsOrPublishesSwappedBytes(){
        val photo=File(ctx.filesDir,"sample.jpg")
        android.graphics.Bitmap.createBitmap(384,256,android.graphics.Bitmap.Config.ARGB_8888).also{
            photo.outputStream().use{stream->check(it.compress(android.graphics.Bitmap.CompressFormat.JPEG,95,stream))}
            it.recycle()
        }
        val original=photo.readBytes()
        val recipe=FinishRecipe()
        for(fault in listOf("ok","late","owner","name","generation","blind","same-name","stale-reservation","cancel")){
            val s=shelf(fault,"image/jpeg")
            val duplicate=fault in setOf("same-name","stale-reservation")
            val sentinel="another pending image".toByteArray()
            if(duplicate){
                s.present=true
                s.owner=ctx.packageName
                s.leaf="sample_finish_"+hash(fault.toByteArray()).take(20)+".jpg"
                s.file.writeBytes(sentinel)
            }
            val previous=if(fault=="stale-reservation")Uri.parse("content://media/external_primary/images/media/68")else null
            fun send(reserved:Uri?)=runCatching{
                FinishIo(ctx).publishVersion(Uri.fromFile(photo),photo.name,recipe,null,{},{},ticket=fault,reserved=reserved)
            }
            val request=send(previous)
            check(original.contentEquals(photo.readBytes()))
            println("publication129 fault=$fault success="+request.isSuccess+" inserted="+s.inserted+" writes="+s.writes+" published="+s.published+" deleted="+s.deleted+" cause="+request.exceptionOrNull()?.message)
            check(request.isSuccess==(fault=="ok")){fault}
            when(fault){
                "ok","late"->{
                    check(send(s.expected).getOrThrow()==s.expected)
                    check(s.present&&s.inserted==1&&s.writes==1&&s.published==1&&s.deleted==0)
                }
                "blind"->{
                    check(s.present&&s.deleted==0&&s.published==1)
                    check(send(s.expected).isFailure)
                    check(s.inserted==1&&s.writes==1&&s.published==1&&s.deleted==0)
                }
                "cancel"->check(request.exceptionOrNull() is java.util.concurrent.CancellationException&&s.published==0&&s.deleted==1)
                else->{
                    check(s.present&&s.deleted==0&&s.published==0&&s.pending==1){fault}
                    if(duplicate)check(s.inserted==0&&s.writes==0&&s.file.readBytes().contentEquals(sentinel))
                }
            }
        }
    }

    @Test fun rawPngVisibleRecoveryRequiresExactReceiptBytesAndOwner(){
        val s=shelf("recover-png","image/png")
        val ticket="png-test-129"
        val pin=hash(ticket.toByteArray())
        val leaf="raw_finish_"+pin.take(20)+".png"
        s.owner=ctx.packageName;s.leaf=leaf;s.present=true;s.pending=0
        PngBandSink97(s.file,8,8,byteArrayOf(73,73,42,0,8,0,0,0,0,0,0,0,0,0),null).use{
            it.write(IntArray(64){it*8},8);it.finish()
        }
        val png=s.file.readBytes()
        val recipe=FinishRecipe(export=ExportLayer(sizeMode=SizeMode.SOURCE,format=StillFormat129.PNG))
        fun recover()=runCatching{
            FinishIo(ctx).recoverVisiblePublishedVersion("raw.nef",recipe,ticket,s.expected){}
        }
        check(recover().isFailure)
        val store=PublicationSeal12(ctx.noBackupFilesDir.toPath())
        store.persist(PublicationSeal12.Entry(pin,ctx.packageName,"external_primary","images",42L,
            "Pictures/NLinkStudio/",leaf,png.size.toLong(),8,8,hash(png)),null)
        check(recover().getOrThrow()==s.expected)
        s.owner="other.app";check(recover().isFailure);s.owner=ctx.packageName
        s.swap();check(recover().isFailure)
        s.file.writeBytes(png);check(recover().getOrThrow()==s.expected)
        check(s.inserted==0&&s.writes==0&&s.deleted==0&&s.published==0)
    }
}
