package com.nikonlink.app.camera.gallery.studio.finish

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** ExifInterface may insert APP1 before the MPF segment without replacing the primary MP-entry
 * file size. This repair is only for the two-image JPEG just encoded by Android in this app. */
internal object UltraHdrMpf {
    data class Layout(val firstBytes:Long,val secondStart:Long,val secondBytes:Long)
    /** Remux a known app-created map onto an independently encoded exact SDR JPEG.
     * Keep SDR EXIF/entropy unchanged. Template supplies APP2 index/ICC/ISO and
     * XMP metadata. No full-resolution bitmap or manipulation of arbitrary input MPF. */
    fun graft(sdr:File,template:File,dst:File,checkpoint:()->Unit):Layout {
        val known=normalizeEncodedPair(template)
        val templateSegments=readPrimaryColorSegments(template,known.firstBytes)
        val baseSegments=readPrimaryColorSegments(sdr,sdr.length())
        // The base is already encoded in the same working color space, never an
        // arbitrary preexisting pair. Do not discard or layer conflicting tags.
        require(baseSegments.all(::isIcc)) { "HDR source base already has XMP/MPF/ISO metadata" }
        val templateProfile=requireNotNull(iccProfile(templateSegments)) { "HDR template has no RGB ICC profile" }
        val baseProfile=iccProfile(baseSegments)
        require(baseProfile==null||baseProfile.contentEquals(templateProfile)) {
            "SDR base and HDR gain-map template use different ICC profiles"
        }
        val segments=if(baseProfile==null)templateSegments else templateSegments.filterNot(::isIcc)
        fun segment(accept:(Int,ByteArray)->Boolean)=segments.single{accept(it.first,it.second)}.second
        val mp=segment{code,data->code==0xe2&&startsWith(data,MPF)}
        segment{code,data->code==0xe1&&startsWith(data,XMP)}
        val order=when(String(mp,4,2,Charsets.US_ASCII)){
            "MM"->ByteOrder.BIG_ENDIAN;"II"->ByteOrder.LITTLE_ENDIAN;else->error("无效 HDR 图谱")
        }
        val b=ByteBuffer.wrap(mp).order(order)
        fun u16(at:Int)=b.getShort(at).toInt() and 0xffff
        check(u16(6)==42)
        val ifd=4+b.getInt(8);check(ifd in 12..mp.size-2)
        val entries=u16(ifd);check(entries in 1..12&&ifd+2+entries*12<=mp.size)
        val field=(0 until entries).map{ifd+2+it*12}.single{u16(it)==0xb002}
        val table=4+b.getInt(field+8);check(table in 12..mp.size-32)
        val pre=2+segments.takeWhile{it.second!==mp}.sumOf{it.second.size+4}+8
        val first=sdr.length()+segments.sumOf{it.second.size+4}
        check(first>100&&first+known.secondBytes<Int.MAX_VALUE&&first>pre)
        check(b.getInt(table+20).toLong()==known.secondBytes)
        b.putInt(table+4,first.toInt());b.putInt(table+24,(first-pre).toInt())
        RandomAccessFile(sdr,"r").use {
            check(it.length()>100&&it.readUnsignedShort()==0xffd8)
            it.seek(it.length()-2);check(it.readUnsignedShort()==0xffd9)
        }
        val buf=ByteArray(128*1024)
        dst.outputStream().buffered(buf.size).use { out->
            out.write(0xff);out.write(0xd8)
            for((type,data) in segments){
                out.write(0xff);out.write(type)
                val n=data.size+2;out.write(n ushr 8);out.write(n and 255);out.write(data)
            }
            sdr.inputStream().use { f->
                check(f.read()==0xff&&f.read()==0xd8)
                while(true){checkpoint();val n=f.read(buf);if(n<0)break;out.write(buf,0,n)}
            }
            RandomAccessFile(template,"r").use { f->
                f.seek(known.secondStart)
                var remaining=known.secondBytes
                while(remaining>0){
                    checkpoint();val n=minOf(remaining,buf.size.toLong()).toInt()
                    f.readFully(buf,0,n);out.write(buf,0,n);remaining-=n
                }
            }
        }
        return normalizeEncodedPair(dst).also{check(it.firstBytes==first&&it.secondBytes==known.secondBytes)}
    }
    private val ICC="ICC_PROFILE\u0000".toByteArray(Charsets.US_ASCII)
    private val MPF="MPF\u0000".toByteArray(Charsets.US_ASCII)
    private val XMP="http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
    private val EXT_XMP="http://ns.adobe.com/xmp/extension/\u0000".toByteArray(Charsets.US_ASCII)
    private val ISO="urn:iso:std:iso:ts:21496:-1".toByteArray(Charsets.US_ASCII)
    private const val ICC_LIMIT=1048576

    private fun startsWith(bytes:ByteArray,prefix:ByteArray)=
        bytes.size>=prefix.size&&prefix.indices.all { bytes[it]==prefix[it] }

    private fun isIcc(s:Pair<Int,ByteArray>)=s.first==0xe2&&startsWith(s.second,ICC)

    /** Inspect only baseline JPEG headers, not JPEG pixels or gain-map contents. */
    private fun readPrimaryColorSegments(file:File,limit:Long):List<Pair<Int,ByteArray>> =
        RandomAccessFile(file,"r").use { f->
            require(limit>=4&&limit<=f.length()&&f.readUnsignedShort()==0xffd8)
            val selected=ArrayList<Pair<Int,ByteArray>>()
            var payloadTotal=0
            repeat(1024) {
                require(f.filePointer+4<=limit&&f.filePointer<=4L*1024*1024)
                require(f.readUnsignedByte()==0xff)
                var mark=f.readUnsignedByte()
                while(mark==0xff){
                    require(f.filePointer+2<=limit&&f.filePointer<=4L*1024*1024)
                    mark=f.readUnsignedByte()
                }
                require(mark in 0xc0..0xfe&&mark !in 0xd0..0xd9)
                val len=f.readUnsignedShort()
                val end=f.filePointer+len-2
                require(len>=2&&end<=limit)
                if(mark==0xda) return@use selected
                if(mark==0xe1||mark==0xe2){
                    val payload=ByteArray(len-2).also(f::readFully)
                    if(mark==0xe1&&(startsWith(payload,XMP)||startsWith(payload,EXT_XMP))||
                        mark==0xe2&&(startsWith(payload,MPF)||startsWith(payload,ICC)||startsWith(payload,ISO))){
                        payloadTotal+=payload.size
                        require(payloadTotal<=ICC_LIMIT+256*1024) { "HDR JPEG header metadata exceeds budget" }
                        selected.add(mark to payload)
                    }
                }
                f.seek(end)
            }
            error("HDR JPEG primary scan not found in bounded header")
        }

    /** ICC-in-JPEG has one-based chunk indices, with a common count. Reassemble only to
     * compare the RGB profile; preserve the destination's original segments and order. */
    private fun iccProfile(segments:List<Pair<Int,ByteArray>>):ByteArray? {
        val chunks=segments.filter(::isIcc).map { it.second }
        if(chunks.isEmpty())return null
        val p=ICC.size
        require(chunks.all{it.size>p+2}) { "Truncated JPEG ICC fragment" }
        val count=chunks[0][p+1].toInt() and 255
        require(count==chunks.size) { "Incomplete or duplicate JPEG ICC fragments" }
        val ordered=arrayOfNulls<ByteArray>(count)
        val total=chunks.sumOf { it.size-p-2 }
        require(total in 128..ICC_LIMIT) { "HDR ICC profile outside supported size" }
        for(c in chunks){
            require((c[p+1].toInt() and 255)==count) { "Inconsistent JPEG ICC fragment count" }
            val i=(c[p].toInt() and 255)-1
            require(i in ordered.indices&&ordered[i]==null) { "Invalid or duplicate JPEG ICC fragment index" }
            ordered[i]=c
        }
        val profile=ByteArray(total)
        var at=0
        for(chunk in ordered){
            val c=checkNotNull(chunk)
            c.copyInto(profile,at,p+2);at+=c.size-p-2
        }
        fun tag(offset:Int,s:String)=String(profile,offset,s.length,Charsets.US_ASCII)==s
        require(ByteBuffer.wrap(profile).int==profile.size&&tag(16,"RGB ")&&tag(36,"acsp")) {
            "HDR JPEG does not contain a complete RGB ICC profile"
        }
        return profile
    }

    fun normalizeEncodedPair(file:File):Layout = RandomAccessFile(file,"rw").use { f ->
        require(f.length() in 32L..Int.MAX_VALUE.toLong())
        require(f.readUnsignedShort()==0xffd8){"无效的 HDR JPEG 主图"}
        val indexes=ArrayList<Pair<Long,ByteArray>>(1)
        while(f.filePointer+4<=f.length()){
            require(f.readUnsignedByte()==0xff){"HDR JPEG 段标记无效"}
            var mark=f.readUnsignedByte()
            while(mark==0xff)mark=f.readUnsignedByte()
            if(mark==0xda || mark==0xd9) break
            require(mark in 0xc0..0xfe && mark !in 0xd0..0xd8)
            val len=f.readUnsignedShort()
            val start=f.filePointer
            val end=start+len-2
            require(len>=2&&end<=f.length())
            if(mark==0xe2&&len>=16){
                if(f.readUnsignedByte()==0x4d&&f.readUnsignedByte()==0x50&&f.readUnsignedByte()==0x46&&f.readUnsignedByte()==0) {
                    val base=f.filePointer
                    indexes.add(base to ByteArray((end-base).toInt()).also(f::readFully))
                }
            }
            f.seek(end)
        }
        val (at,bytes)=indexes.singleOrNull()?:error("HDR JPEG 没有唯一的 MPF 图像表")
        require(bytes.size in 12..65529)
        val order=when(String(bytes,0,2,Charsets.US_ASCII)){
            "II" -> ByteOrder.LITTLE_ENDIAN
            "MM" -> ByteOrder.BIG_ENDIAN
            else -> error("HDR MPF 字节序无效")
        }
        val t=ByteBuffer.wrap(bytes).order(order)
        fun short(i:Int)=t.getShort(i).toInt() and 0xffff
        fun uint(i:Int)=t.getInt(i).toLong() and 0xffffffffL
        require(short(2)==42)
        val off=uint(4).toInt()
        require(off in 8..bytes.size-2)
        val n=short(off)
        require(n in 1..32&&off+2+12*n<=bytes.size)
        fun entry(id:Int):Int {
            val matches=(0 until n).map{off+2+it*12}.filter { short(it)==id }
            return matches.single()
        }
        val count=entry(0xb001);val mp=entry(0xb002)
        require(short(count+2)==4&&uint(count+4)==1L&&uint(count+8)==2L)
        require(short(mp+2)==7&&uint(mp+4)==32L)
        val record=uint(mp+8).toInt()
        require(record in 8..bytes.size-32)
        val before=uint(record+4);val gainBytes=uint(record+20)
        require(before>100&&uint(record+8)==0L&&gainBytes>10)
        val second=at+uint(record+24)
        require(second in 100L..f.length()-gainBytes && second+gainBytes==f.length()){"HDR 图谱偏移与文件不符"}
        f.seek(second-2)
        require(f.readUnsignedShort()==0xffd9&&f.readUnsignedShort()==0xffd8){"HDR 主图与图谱未正确对接"}
        f.seek(second+gainBytes-2)
        require(f.readUnsignedShort()==0xffd9){"HDR 图谱未完整结束"}
        if(before!=second){
            t.putInt(record+4,second.toInt())
            f.seek(at+record+4)
            f.write(bytes,record+4,4)
        }
        Layout(second,second,gainBytes)
    }
}
