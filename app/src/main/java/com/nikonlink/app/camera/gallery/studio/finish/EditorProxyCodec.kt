package com.nikonlink.app.camera.gallery.studio.finish

import android.graphics.Bitmap
import android.net.Uri
import com.nikonlink.app.camera.gallery.export.ExportFrame
import java.io.*
import java.nio.ByteBuffer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Lossless base work raster, never an edited/export result. Deflate CRC is checked before presentation. */
internal object EditorProxyCodec {
    const val format = 2
    const val maxEdge = 2560
    const val maxRecordBytes = 128L * 1024 * 1024
    private const val magic = 0x4e4c5035

    private class FastGzip(out:OutputStream):GZIPOutputStream(out,65536) {
        init { def.setLevel(1) }
    }

    fun write(out:FileOutputStream,key:String,input:FinishIo.Decoded) {
        val zipped=FastGzip(out)
        try {
            val s=DataOutputStream(BufferedOutputStream(zipped,65536))
            s.writeInt(magic);s.writeInt(format);s.writeUTF(key)
            s.writeFloat(input.scale);s.writeInt(input.limit);s.writeUTF(input.warning);s.writeUTF(input.sourceDescription)
            s.writeInt(input.sourceWidth);s.writeInt(input.sourceHeight);s.writeInt(input.originalOrientation)
            s.optString(input.timestamp)
            val photo=input.photo;val x=photo.exif
            s.writeUTF(photo.date);s.writeUTF(photo.filename);s.writeUTF(photo.time)
            listOf(x.camera,x.lens,x.focal,x.aperture,x.shutter,x.iso).forEach{s.optString(it)}
            s.writeLens(input.optics)
            val meta=input.editorRawInfo
            s.writeBoolean(meta!=null)
            if(meta!=null){
                s.writeInt(meta.bits);s.writeInt(meta.libRawFlip);s.putNumbers(meta.wb.toList())
                s.writeBoolean(meta.cameraMatrix!=null)
                meta.cameraMatrix?.let{s.putFloats(it)}
            }
            val raw=input.rawPreview
            s.writeBoolean(raw!=null)
            if(raw!=null){
                s.writeInt(raw.width);s.writeInt(raw.height);s.putFloats(raw.rgb)
                val camera=raw.camera
                s.writeBoolean(camera!=null)
                if(camera!=null){s.writeUTF(camera.source);s.writeFloat(camera.chroma);s.putFloats(camera.table)}
            }
            val bitmap=input.bitmap
            val row=IntArray(bitmap.width)
            val bytes=ByteBuffer.allocate(row.size*4)
            s.writeInt(bitmap.width);s.writeInt(bitmap.height);s.writeBoolean(bitmap.hasAlpha())
            for(y in 0 until bitmap.height){
                bitmap.getPixels(row,0,row.size,0,y,row.size,1)
                bytes.asIntBuffer().put(row);s.write(bytes.array())
            }
            s.flush();zipped.finish();out.fd.sync()
        } finally {zipped.close()}
    }

    fun read(file:File,key:String,uri:Uri,checkpoint:()->Unit):FinishIo.Decoded {
        require(file.length() in 1..maxRecordBytes)
        var owned:Bitmap?=null
        try{
            return DataInputStream(BufferedInputStream(GZIPInputStream(file.inputStream(),65536),65536)).use{s->
                require(s.readInt()==magic&&s.readInt()==format&&s.readUTF()==key)
                val scale=s.readFloat();require(scale.isFinite()&&scale>0f)
                val limit=s.readInt();require(limit in 1..maxEdge)
                val warning=s.readUTF();val description=s.readUTF()
                val sw=s.readInt();val sh=s.readInt();val orientation=s.readInt()
                require(sw in 1..65535&&sh in 1..65535&&orientation in 1..8)
                val timestamp=s.optString()
                val date=s.readUTF();val name=s.readUTF();val time=s.readUTF()
                val photo=FinishPhoto(ExportFrame.ExifSummary(s.optString(),s.optString(),s.optString(),
                    s.optString(),s.optString(),s.optString()),date,name,time)
                val optics=s.readLens()
                val meta=if(s.readBoolean()){
                    val bits=s.readInt();val flip=s.readInt()
                    val wb=requireNotNull(s.getNumbers()).toDoubleArray()
                    require(bits in 0..32&&wb.size in 3..4)
                    val matrix=if(s.readBoolean())s.getFloats(9,checkpoint)else null
                    FinishIo.EditorRawInfo(bits,flip,wb,matrix)
                }else null
                val raw=if(s.readBoolean()){
                    val w=s.readInt();val h=s.readInt();require(w in 1..maxEdge&&h in 1..maxEdge)
                    val rgb=s.getFloats(w*h*3,checkpoint)
                    val camera=if(s.readBoolean()){val label=s.readUTF();val chroma=s.readFloat()
                        CameraReference.restoreEditorProxy(s.getFloats(65537,checkpoint),chroma,label)
                    }else null
                    NikonRaw.Preview(w,h,rgb,camera)
                }else null
                val w=s.readInt();val h=s.readInt();require(w in 1..maxEdge&&h in 1..maxEdge)
                val alpha=s.readBoolean()
                val bitmap=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888).also{owned=it}
                bitmap.setHasAlpha(alpha)
                val bytes=ByteBuffer.allocate(w*4);val row=IntArray(w)
                for(y in 0 until h){
                    checkpoint();s.readFully(bytes.array());bytes.asIntBuffer().get(row)
                    bitmap.setPixels(row,0,w,0,y,w,1)
                }
                require(s.read()==-1)
                FinishIo.Decoded(bitmap,photo,timestamp,scale,warning,limit,raw,false,description,optics,uri,sw,sh,orientation,
                    editorRawInfo=meta)
            }
        }catch(t:Throwable){owned?.recycle();throw t}
    }

    private fun DataOutputStream.optString(x:String?){writeBoolean(x!=null);if(x!=null)writeUTF(x)}
    private fun DataInputStream.optString():String?=if(readBoolean())readUTF()else null
    private fun DataOutputStream.putNumbers(x:List<Double>?){writeInt(x?.size?:-1);x?.forEach{writeDouble(it)}}
    private fun DataInputStream.getNumbers():List<Double>?{
        val n=readInt();require(n in -1..128);return if(n<0)null else List(n){readDouble().also{require(it.isFinite())}}
    }
    private fun DataOutputStream.writeLens(v:OpticsCalibration?){
        writeBoolean(v!=null);if(v==null)return
        writeUTF(v.maker);writeUTF(v.model);writeDouble(v.focal)
        writeBoolean(v.aperture!=null);v.aperture?.let{writeDouble(it)}
        writeDouble(v.crop);writeDouble(v.cx);writeDouble(v.cy)
        putNumbers(v.distortion);writeInt(v.chromatic?.size?:-1)
        v.chromatic?.forEach{putNumbers(it)};putNumbers(v.vignette)
    }
    private fun DataInputStream.readLens():OpticsCalibration?{
        if(!readBoolean())return null
        val make=readUTF();val model=readUTF();val focal=readDouble()
        val aperture=if(readBoolean())readDouble()else null
        val crop=readDouble();val cx=readDouble();val cy=readDouble()
        require(listOfNotNull(focal,aperture,crop,cx,cy).all{it.isFinite()})
        val distortion=getNumbers();val c=readInt();require(c in -1..16)
        return OpticsCalibration(make,model,focal,aperture,crop,cx,cy,distortion,
            if(c<0)null else List(c){requireNotNull(getNumbers())},getNumbers())
    }
    private fun DataOutputStream.putFloats(x:FloatArray){
        val bytes=ByteBuffer.allocate(65536);var i=0
        while(i<x.size){
            val n=minOf(x.size-i,bytes.capacity()/4)
            bytes.asFloatBuffer().put(x,i,n);write(bytes.array(),0,n*4);i+=n
        }
    }
    private fun DataInputStream.getFloats(n:Int,checkpoint:()->Unit):FloatArray {
        val result=FloatArray(n);val bytes=ByteBuffer.allocate(65536);var i=0
        while(i<n){
            checkpoint();val count=minOf(n-i,bytes.capacity()/4)
            readFully(bytes.array(),0,count*4);bytes.asFloatBuffer().get(result,i,count);i+=count
        }
        require(result.all{it.isFinite()})
        return result
    }
}
