package com.nikonlink.app.camera.gallery.studio.finish

import androidx.exifinterface.media.ExifInterface
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToLong

/** Payload of one PNG eXIf chunk. All offsets are relative to the TIFF header.
 * Do not pass source APP1 bytes or append an Exif identifier, CRC or thumbnail. */
internal object PngExif97 {
    private data class Entry(val tag:Int,val type:Int,val count:Int,val bytes:ByteArray)
    private fun buffer(n:Int)=ByteBuffer.allocate(n).order(ByteOrder.LITTLE_ENDIAN)
    private fun long(tag:Int,n:Int)=Entry(tag,4,1,buffer(4).putInt(n).array())
    private fun short(tag:Int,n:Int)=Entry(tag,3,1,buffer(2).putShort(n.toShort()).array())
    private fun ascii(tag:Int,s:String)=Entry(tag,2,s.length+1,(s+"\u0000").toByteArray(Charsets.US_ASCII))
    private fun version(tag:Int,s:String)=Entry(tag,7,4,s.toByteArray(Charsets.US_ASCII))

    /** capture() already bounds values. AndroidX normally returns ExposureTime
     * and FNumber as decimals; recover common reciprocal shutter times exactly. */
    private fun ratio(tag:Int,text:String,signed:Boolean=false):Entry? {
        val parts=text.split('/',limit=3)
        val n:Long
        val d:Long
        if(parts.size==2) {
            n=parts[0].toLongOrNull()?:return null
            d=parts[1].toLongOrNull()?:return null
        } else {
            val v=FinishJpegExif.positiveDecimal(text)?:return null
            val inv=(1.0/v).roundToLong()
            var scale=if(inv>0 && abs(v*inv-1.0)<1e-12)inv else 1_000_000_000L
            while(v*scale>0xffffffffL)scale/=10
            var a=(v*scale).roundToLong()
            var b=scale
            while(b!=0L){val r=a%b;a=b;b=r}
            n=(v*scale).roundToLong()/a
            d=scale/a
        }
        if(signed) {
            if(n !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() || d !in 1L..Int.MAX_VALUE.toLong())return null
        } else if(n !in 1L..0xffffffffL || d !in 1L..0xffffffffL)return null
        return Entry(tag,if(signed)10 else 5,1,buffer(8).putInt(n.toInt()).putInt(d.toInt()).array())
    }

    fun payload(source:ExifInterface?,width:Int,height:Int,stripCaptureMetadata:Boolean=false,
                normalizedSrgb:Boolean=true):ByteArray =
        encode(width,height,stripCaptureMetadata,normalizedSrgb){source?.getAttribute(it)}

    internal fun encode(width:Int,height:Int,stripCaptureMetadata:Boolean,normalizedSrgb:Boolean,
                        raw:(String)->String?):ByteArray {
        require(width>0 && height>0)
        val capture=if(stripCaptureMetadata)emptyMap() else FinishJpegExif.capture(normalizedSrgb,raw)
        val root=mutableListOf(long(0x100,width),long(0x101,height),short(0x112,1))
        val photo=mutableListOf(version(0x9000,"0232"),version(0xa000,"0100"),
            short(0xa001,if(normalizedSrgb)1 else 65535),long(0xa002,width),long(0xa003,height))
        capture[ExifInterface.TAG_MAKE]?.let{root+=ascii(0x10f,it)}
        capture[ExifInterface.TAG_MODEL]?.let{root+=ascii(0x110,it)}
        capture[ExifInterface.TAG_DATETIME]?.let{root+=ascii(0x132,it)}
        capture[ExifInterface.TAG_DATETIME_ORIGINAL]?.let{photo+=ascii(0x9003,it)}
        capture[ExifInterface.TAG_DATETIME_DIGITIZED]?.let{photo+=ascii(0x9004,it)}
        capture[ExifInterface.TAG_LENS_MAKE]?.let{photo+=ascii(0xa433,it)}
        capture[ExifInterface.TAG_LENS_MODEL]?.let{photo+=ascii(0xa434,it)}
        capture[ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY]?.let{photo+=short(0x8827,it.toInt())}
        capture[ExifInterface.TAG_EXPOSURE_TIME]?.let{ratio(0x829a,it)}?.let{photo+=it}
        capture[ExifInterface.TAG_F_NUMBER]?.let{ratio(0x829d,it)}?.let{photo+=it}
        capture[ExifInterface.TAG_FOCAL_LENGTH]?.let{ratio(0x920a,it)}?.let{photo+=it}
        capture[ExifInterface.TAG_EXPOSURE_BIAS_VALUE]?.let{ratio(0x9204,it,true)}?.let{photo+=it}
        fun size(count:Int)=2+count*12+4
        val photoOffset=8+size(root.size+1)
        root+=long(0x8769,photoOffset)
        var next=photoOffset+size(photo.size)
        fun aligned(n:Int)=n+(n and 1)
        val tail=(root+photo).sumOf { if(it.bytes.size<=4)0 else aligned(it.bytes.size) }
        val out=buffer(next+tail)
        out.putShort(0x4949).putShort(42).putInt(8)
        fun write(entries:List<Entry>) {
            out.putShort(entries.size.toShort())
            for(e in entries.sortedBy { it.tag }) {
                out.putShort(e.tag.toShort()).putShort(e.type.toShort()).putInt(e.count)
                if(e.bytes.size<=4) {
                    out.put(e.bytes)
                    repeat(4-e.bytes.size){out.put(0)}
                } else {
                    out.putInt(next)
                    e.bytes.copyInto(out.array(),next)
                    next+=aligned(e.bytes.size)
                }
            }
            out.putInt(0) // no next IFD
        }
        write(root)
        check(out.position()==photoOffset)
        write(photo)
        check(next==out.capacity())
        return out.array()
    }
}
