package com.nikonlink.app.camera.gallery.studio.finish;

import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Validate only the app-private, closed, owned LibRaw P6 spool, not general arbitrary Netpbm.
 * This check admits NO larger RAW decoder; native memory admission is a different contract.
 * Every downstream reader gets the same oriented dimensions, payload offset and exact file size.
 * Int dimensions are never used for multiplication. No Bitmap/byte[] proportional to the raster.
 */
public final class RawSpool09 {
    private RawSpool09() {}
    private static final int MAX_HEADER = 4096;
    public static final class Layout {
        public final int width, height; public final long payload, bytes;
        private Layout(int w,int h,long p,long b){width=w;height=h;payload=p;bytes=b;}
        public long rowOffset(int y) throws IOException {
            if (y<0||y>=height) throw bad("row range");
            return payload+6L*width*y;
        }
    }
    private static IOException bad(String msg){ return new IOException("RAW_SPOOL_INVALID: "+msg); }
    private static boolean ws(int c){return c==9||c==10||c==11||c==12||c==13||c==32;}
    private static final class Head {
        final RandomAccessFile f; int readCount, delim;
        Head(RandomAccessFile f){this.f=f;}
        int next() throws IOException {
            if(++readCount>MAX_HEADER)throw bad("header exceeds budget");
            int c=f.read();if(c<0)throw new EOFException("RAW_SPOOL_INCOMPLETE: header");return c;
        }
        String token() throws IOException {
            int c=next();
            for(;;) {
                if(ws(c)){c=next();continue;}
                if(c=='#'){do{c=next();}while(c!='\n'&&c!='\r');c=next();continue;}
                break;
            }
            StringBuilder s=new StringBuilder(10);
            while(!ws(c)){
                if(c<33||c>126||s.length()>=20)throw bad("bad header token");
                s.append((char)c);c=next();
            }
            delim=c;return s.toString();
        }
        long decimal() throws IOException {
            String t=token();long n=0;
            for(int j=0;j<t.length();j++){
                int d=t.charAt(j)-'0';
                if(d<0||d>9||n>(Long.MAX_VALUE-d)/10)throw bad("bad unsigned geometry");
                n=10*n+d;
            }
            return n;
        }
    }
    // Pass only decoder-derived UPRIGHT dimensions. An EXIF 6 source is not flipped twice.
    public static Layout verify(File closedFile,int expectedW,int expectedH,long maxSourcePixels) throws IOException {
        if(expectedW<=0||expectedH<=0||maxSourcePixels<=0)throw bad("bad decoder expectations");
        try(RandomAccessFile f=new RandomAccessFile(closedFile,"r")){
            Head h=new Head(f);
            if(!"P6".equals(h.token()))throw bad("not P6");
            long w=h.decimal(),hh=h.decimal(),max=h.decimal();
            if(w!=expectedW||hh!=expectedH)throw bad("geometry differs from oriented decoder result");
            if(max!=65535)throw bad("not 16-bit RGB");
            // LibRaw writes newline after maxval. Do not eat arbitrary whitespace: the
            // first HIGH byte of actual pixels may itself equal space, LF, CR, or '#'.
            if(h.delim=='\r' && h.next()!='\n')throw bad("invalid private spool CRLF");
            long payload=f.getFilePointer(),expected=exactLength(w,hh,payload,maxSourcePixels),actual=f.length();
            if(actual<expected)throw new EOFException("RAW_SPOOL_INCOMPLETE: expected "+expected+" bytes, found "+actual);
            if(actual>expected)throw bad("trailing bytes: expected "+expected+", found "+actual);
            return new Layout((int)w,(int)hh,payload,actual);
        }
    }
    public static long exactLength(long w,long h,long header,long maxPixels)throws IOException {
        if(w<=0||h<=0||header<=0||header>MAX_HEADER||maxPixels<=0)throw bad("geometry outside limits");
        if(w>maxPixels/h)throw bad("pixel count exceeds policy");
        long pixels=w*h; // previous comparison proves product fits signed Long
        if(pixels>(Long.MAX_VALUE-header)/6)throw bad("RGB16 payload overflows Long");
        return header+pixels*6;
    }
}

