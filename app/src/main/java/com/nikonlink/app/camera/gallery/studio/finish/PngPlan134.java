package com.nikonlink.app.camera.gallery.studio.finish;

import java.util.zip.Deflater;

/** Optional per-image policy. The caller supplies the actual RGB8 Sub stream,
 * with one filter byte per physical raster row. Never inspect any source file. */
final class PngPlan134 implements AutoCloseable {
    static final int CHUNK=131072;
    final byte[] plain=new byte[CHUNK];
    private final byte[] pilot=new byte[8192], drain=new byte[8192];
    // 160 KiB Java arrays plus native zlib state (~256 KiB at typical defaults).
    // Conservative per-sink charge includes alignment/slack, not measured PSS.
    static final long BUDGET=1L<<20;
    interface Report { void finished(PngPlan134 plan); }
    static boolean eligible(int w,int h,long spare) {
        return w>=85 && w<=10922 && h>0 && (3L*w+1)*h>=3L*CHUNK && spare>=BUDGET;
    }
    int used;
    boolean huffman;
    int tested, skipped, switches, high, low;
    long sampled, nanos;
    int streak, repetitive;
    private final int[] repeated=new int[4096];
    private final Deflater probe=new Deflater(Deflater.BEST_SPEED);
    private static int four(byte[] b,int i){
        return (b[i]<<24)|((b[i+1]&255)<<16)|((b[i+2]&255)<<8)|(b[i+3]&255);
    }
    // Detect nonlocal LZ-friendly motifs. The deterministic jitter avoids selecting
    // only one phase of a regularly repeated stamp; these are false-positive-safe
    // (they only choose D), not a mathematical guarantee about Deflate length.
    private boolean hasMotif(byte[] data,int n){
        java.util.Arrays.fill(repeated,0);
        int hits=0, seed=0x13476ab1;
        for(int base=0;base+44<=n;base+=32){
            seed=1664525*seed+1013904223;
            int p=base+(seed>>>27);
            int hash=(four(data,p)*95542717+four(data,p+4))*95542717+four(data,p+8);
            hash^=hash>>>16;
            if(hash==0)return true;
            int index=hash&4095;
            if(repeated[index]==hash && ++hits>=Math.max(1,n/32768))return true;
            repeated[index]=hash;
        }
        return false;
    }
    // Cheap veto using the whole block, including gaps between the four windows.
    // A 37-byte stride moves across channels and avoids synchronizing with 8-pixel Bayer/bitmap patterns.
    private static boolean hasLongRuns(byte[] data,int n) {
        int limit=n/(37*24), hits=0;
        if(limit<1)return true;
        for(int p=7;p+7<n;p+=37){
            if(data[p]==data[p+4]&&data[p+1]==data[p+5]&&data[p+2]==data[p+6]&&data[p+3]==data[p+7])
                if(++hits>=limit)return true;
        }
        return false;
    }

    private int compress(int strategy) {
        probe.reset();
        probe.setStrategy(strategy);
        int n=probe.deflate(drain); // consume any strategy transition before input
        probe.setInput(pilot);
        probe.finish();
        while(!probe.finished()){
            int pushed=probe.deflate(drain);
            if(pushed==0&&!probe.finished())throw new IllegalStateException("probe did not progress");
            n+=pushed;
        }
        return n;
    }
    boolean decide(int stride) {
        long t=System.nanoTime();
        try {
            if (used<CHUNK) { skipped++; return huffman && !hasLongRuns(plain,used) && !hasMotif(plain,used); }
            // 4 x 2 KiB at deterministic row-aligned intervals. Slide the column
            // per block. Repeated rows are an important negative control.
            int rows=CHUNK/stride;
            if(rows<4 || stride<256){skipped++;return false;}
            if(hasLongRuns(plain,used)){
                streak=0;tested++;low++;repetitive++;return false;
            }
            final int section=pilot.length/4;
            int maxOffset=Math.max(0,Math.min(CHUNK/4-section,stride-section));
            int offset=(int)((tested*2417L)%(maxOffset+1));
            for(int k=0;k<4;k++){
                int firstRow=(k*rows)/4;
                int start=firstRow*stride+offset;
                System.arraycopy(plain,start,pilot,k*section,section);
            }
            int d=compress(Deflater.DEFAULT_STRATEGY), h=compress(Deflater.HUFFMAN_ONLY);
            tested++;sampled+=pilot.length;
            // Require savings to enter; stay on if equal to avoid gratuitous flushes.
            boolean candidate=h*100L<=d*96L;
            if((candidate||huffman)&&hasMotif(plain,used)){
                repetitive++;low++;streak=0;return false;
            }
            if(candidate) streak++; else streak=0;
            boolean next=huffman ? h<=d : streak>=3;
            if(next)high++;else low++;
            return next;
        } finally {nanos+=System.nanoTime()-t;}
    }
    @Override public void close(){probe.end();}
}
