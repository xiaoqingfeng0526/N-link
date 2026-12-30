package com.nikonlink.app.camera.gallery.studio.finish;

import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.util.zip.CRC32;
import java.util.zip.Deflater;

/**
 * Single-owner streaming SDR sRGB, RGB8. Input is display-oriented, composited
 * 0xAARRGGBB, like the existing JPEG band writer. Alpha is intentionally omitted.
 * Caller supplies its own empty private staging file and optional sanitized TIFF
 * (no Exif APP1 identifier). Only a normal return from finish() permits publish.
 * Caller discards the private file in its own finally on any failure/cancellation.
 */
public final class PngBandSink97 implements ExportBandSink {
    private static final int IHDR=0x49484452, SRGB=0x73524742, EXIF=0x65584966;
    private static final int IDAT=0x49444154, IEND=0x49454e44;
    private static final int CHUNK=128*1024, MAX_EXIF=1024*1024;
    private final int width,height;
    private final byte[] row,block;
    private final Runnable check;
    private final CRC32 crc=new CRC32();
    private final DataOutputStream stream;
    private final FileChannel channel;
    private final Deflater deflater;
    private final PngPlan134.Report report134;
    private PngPlan134 auto;
    private int written,used;
    private boolean closed,failed;

    public PngBandSink97(File target,int width,int height,byte[] exifTiff,Runnable check) throws IOException {
        this(target,width,height,exifTiff,check,false);
    }

    PngBandSink97(File target,int width,int height,byte[] exifTiff,Runnable check,boolean huffmanOnly) throws IOException {
        this(target,null,width,height,exifTiff,check,huffmanOnly,null);
    }

    PngBandSink97(File target,int width,int height,byte[] exifTiff,Runnable check,
                  boolean huffmanOnly,PngPlan134.Report report) throws IOException {
        this(target,null,width,height,exifTiff,check,huffmanOnly,report);
    }

    // Test seam for short writes and late I/O failures, no public stream ownership ambiguity.
    static PngBandSink97 testStream(OutputStream out,int w,int h,byte[] tiff,Runnable check) throws IOException {
        return new PngBandSink97(null,out,w,h,tiff,check,false,null);
    }

    private PngBandSink97(File target,OutputStream sink,int w,int h,byte[] tiff,Runnable checkpoint,boolean huffmanOnly,PngPlan134.Report report) throws IOException {
        if(w<1 || h<1 || (long)w*h>100_000_000L || w>1_048_576)
            throw new IllegalArgumentException("PNG geometry");
        if(tiff!=null) validateExif(tiff);
        width=w;
        height=h;
        row=new byte[1+w*3];
        row[0]=1; // Sub, bpp=3. Left predictor restarts on each output row.
        block=new byte[CHUNK];
        check=checkpoint;
        poll();
        report134=huffmanOnly ? null : report;
        deflater=new Deflater(Deflater.BEST_SPEED);
        FileChannel opened=null;
        try {
            if(report134!=null)auto=new PngPlan134();
            if(huffmanOnly) {
                // Install the strategy before the first input and retain any emitted zlib header.
                deflater.setStrategy(Deflater.HUFFMAN_ONLY);
                used=deflater.deflate(block);
            }
            if(target!=null) {
                if(Files.isSymbolicLink(target.toPath())) throw new IOException("Not a private PNG temp file");
                opened=FileChannel.open(target.toPath(),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                if(opened.size()!=0L) throw new IOException("PNG staging file must be empty");
                sink=Channels.newOutputStream(opened);
            }
            if(sink==null) throw new NullPointerException("PNG output");
            channel=opened;
            stream=new DataOutputStream(sink);
            stream.writeLong(0x89504e470d0a1a0aL);
            byte[] header=ByteBuffer.allocate(13).putInt(w).putInt(h).put((byte)8).put((byte)2).array();
            chunk(IHDR,header,header.length);
            chunk(SRGB,new byte[]{0},1); // sRGB, perceptual rendering intent.
            if(tiff!=null) chunk(EXIF,tiff,tiff.length);
        } catch(IOException|RuntimeException|Error e) {
            try { deflater.end(); } catch(Throwable extra){ add(e,extra); }
            if(auto!=null)try{auto.close();}catch(Throwable extra){ add(e,extra); }
            try {
                if(opened!=null) opened.close();
                else if(sink!=null) sink.close();
            } catch(Throwable extra){ add(e,extra); }
            throw e;
        }
    }

    private static void add(Throwable e,Throwable extra) { if(extra!=e) e.addSuppressed(extra); }

    // Check the outer shape and normalized orientation. All EXIF fields (including
    // nested tags, if present) must already have gone through the export allowlist.
    private static void validateExif(byte[] bytes) {
        if(bytes.length<14 || bytes.length>MAX_EXIF || bytes[0]!=bytes[1] ||
                (bytes[0]!='I' && bytes[0]!='M')) throw new IllegalArgumentException("PNG needs bare TIFF");
        ByteBuffer b=ByteBuffer.wrap(bytes).order(bytes[0]=='I'?ByteOrder.LITTLE_ENDIAN:ByteOrder.BIG_ENDIAN);
        int off=b.getInt(4);
        if(b.getShort(2)!=42 || off<8 || off>bytes.length-6) throw new IllegalArgumentException("TIFF IFD0");
        int n=b.getShort(off)&65535;
        if(n>(bytes.length-off-6)/12 || b.getInt(off+2+12*n)!=0)
            throw new IllegalArgumentException("Truncated TIFF or nonempty next IFD");
        boolean oriented=false;
        for(int i=0;i<n;i++) {
            int pos=off+2+12*i;
            int tag=b.getShort(pos)&65535;
            if(tag==0x8825 || tag==0x927c || tag==0x0201 || tag==0x0202)
                throw new IllegalArgumentException("Unsafe root EXIF tag");
            if(tag==0x0112) {
                if(oriented || b.getShort(pos+2)!=3 || b.getInt(pos+4)!=1 || b.getShort(pos+8)!=1)
                    throw new IllegalArgumentException("PNG pixels must be orientation 1");
                oriented=true;
            }
        }
    }

    private void poll(){ if(check!=null) check.run(); }
    private void active() {
        if(closed || failed) throw new IllegalStateException("PNG writer is closed or failed");
    }
    private void chunk(int type,byte[] bytes,int len) throws IOException {
        crc.reset();
        crc.update(type>>>24); crc.update(type>>>16); crc.update(type>>>8); crc.update(type);
        if(len>0) crc.update(bytes,0,len);
        stream.writeInt(len);
        stream.writeInt(type);
        if(len>0) stream.write(bytes,0,len);
        stream.writeInt((int)crc.getValue());
    }
    private void drain(boolean finishing) throws IOException {
        while(finishing ? !deflater.finished() : !deflater.needsInput()) {
            int n=deflater.deflate(block,used,block.length-used);
            if(n==0 && (finishing ? !deflater.finished() : !deflater.needsInput()))
                throw new IOException("PNG deflater made no progress");
            used+=n;
            if(used==block.length) {
                poll();
                chunk(IDAT,block,used);
                used=0;
            }
        }
    }

    private void choose() throws IOException {
        if(auto.used==0)return;
        poll();
        boolean next=auto.decide(row.length);
        poll();
        if(next!=auto.huffman){
            // Finish the prior Deflate block before changing strategy. No second
            // zlib stream, no fragment of the next input can slip into this block.
            if(auto.tested>1){
                int guard=0;
                while(true){
                    poll();
                    if(++guard>8)throw new IOException("PNG strategy flush stalled");
                    if(block.length-used<16){chunk(IDAT,block,used);used=0;}
                    int room=block.length-used;
                    int n=deflater.deflate(block,used,room,Deflater.SYNC_FLUSH);
                    used+=n;
                    if(used==block.length){chunk(IDAT,block,used);used=0;}
                    if(n<room)break;
                }
            }
            if(block.length-used<16){chunk(IDAT,block,used);used=0;}
            deflater.setStrategy(next?Deflater.HUFFMAN_ONLY:Deflater.DEFAULT_STRATEGY);
            used+=deflater.deflate(block,used,block.length-used);
            if(used==block.length){chunk(IDAT,block,used);used=0;}
            auto.huffman=next;auto.switches++;
        }
        deflater.setInput(auto.plain,0,auto.used);
        drain(false);
        auto.used=0;
    }
    private void stage(byte[] target) throws IOException {
        int pos=0;
        while(pos<target.length){
            int take=Math.min(auto.plain.length-auto.used,target.length-pos);
            System.arraycopy(target,pos,auto.plain,auto.used,take);
            pos+=take;auto.used+=take;
            if(auto.used==auto.plain.length)choose();
        }
    }

    @Override public void write(int[] pixels,int rows) {
        active();
        failed=true;
        if(rows<=0 || rows>height-written || pixels==null || pixels.length<(long)width*rows)
            throw new IllegalArgumentException("Invalid PNG band");
        try {
            poll();
            int src=0;
            final byte[] target=row;
            for(int y=0;y<rows;y++) {
                if(y!=0 && (y&15)==0) poll();
                int past=0;
                for(int p=1;p<target.length;p+=3) {
                    int argb=pixels[src++];
                    target[p]=(byte)((argb>>>16)-(past>>>16));
                    target[p+1]=(byte)((argb>>>8)-(past>>>8));
                    target[p+2]=(byte)(argb-past);
                    past=argb;
                }
                if(auto==null){
                    deflater.setInput(target);
                    drain(false);
                }else stage(target);
                written++;
            }
            failed=false;
        } catch(IOException e){throw new UncheckedIOException(e);}
    }

    @Override public void finish() {
        active();
        failed=true;
        if(written!=height) throw new IllegalStateException("PNG row count mismatch");
        try {
            poll();
            if(auto!=null)choose();
            deflater.finish();
            drain(true);
            if(used>0) chunk(IDAT,block,used);
            poll();
            chunk(IEND,block,0);
            stream.flush();
        } catch(IOException e){throw new UncheckedIOException(e);}
        // A late close failure must escape before the caller can reserve a media row.
        try { release(false); } catch(IOException e){throw new UncheckedIOException(e);}
        if(report134!=null)report134.finished(auto);
        failed=false;
    }

    private void release(boolean abort) throws IOException {
        closed=true;
        // Always close the output even if native cleanup or truncation fails.
        try (DataOutputStream out=stream) {
            try { deflater.end(); }
            finally {
                try { if(auto!=null)auto.close(); }
                finally { if(abort && channel!=null) channel.truncate(0L); }
            }
        }
    }

    @Override public void close() throws IOException {
        if(!closed) release(true);
    }
}
