package org.nlink.portrait;

import java.security.MessageDigest;

/** Test-only, exact 832 -> 512 geometry for the one pinned textured graph at fixed phase. */
public final class Textured512Probe12 {
    static final int STOCK=832, SMALL=512, CONTEXT=80, LAST=STOCK-SMALL;
    public static final String PROOF_FORMAT="textured512-device-proof-v2";
    static final String MODEL="7c733510531cabed1a449d02618cb62b8de10a15426a17c23bdb226703a05ff8";
    private static final Object PROCESS=new Object();
    // Constructor private; no public parser, serializer or import. Scope remains one instrumented process.
    public static final class ApprovedProof {
        private final Object process;
        private final String format, key, source, scope, model;
        private final long generation, expected, checked, inputDiff, floatDiff, q7Diff;
        private final int stock,small;
        private final boolean succeeded;
        private ApprovedProof(String key,String source,String scope,long generation,long count) {
            this.process=PROCESS;this.format=PROOF_FORMAT;this.key=key;this.source=source;
            this.scope=scope;this.model=MODEL;this.generation=generation;
            this.expected=count;this.checked=count;this.stock=STOCK;this.small=SMALL;
            this.succeeded=true;this.inputDiff=0;this.floatDiff=0;this.q7Diff=0;
        }
    }
    static boolean goodId(String hex){return hex!=null&&hex.matches("[a-f0-9]{64}")&&!hex.matches("0{64}");}
    static boolean bound(String source,String scope,long generation){return goodId(source)&&goodId(scope)&&generation>=0;}
    static ApprovedProof observed(String key,String source,String scope,long generation,
                                  int stock,int small,long expected,long checked,long idiff,long fdiff,long qdiff) {
        if(!bound(source,scope,generation)||!goodId(key)||stock!=STOCK||small!=SMALL||
            expected<=0||expected!=checked||idiff!=0||fdiff!=0||qdiff!=0)return null;
        return new ApprovedProof(key,source,scope,generation,checked);
    }
    static boolean admits(ApprovedProof p,String key,String source,String scope,long generation,
                          int stock,int small,long expected) {
        return p!=null&&p.process==PROCESS&&p.succeeded&&PROOF_FORMAT.equals(p.format)&&MODEL.equals(p.model)&&
            bound(source,scope,generation)&&goodId(key)&&p.key.equals(key)&&p.source.equals(source)&&p.scope.equals(scope)&&
            p.generation==generation&&p.stock==stock&&p.small==small&&expected>0&&
            p.expected==expected&&p.checked==expected&&p.inputDiff==0&&p.floatDiff==0&&p.q7Diff==0;
    }
    static final class Window {
        final int x,y,live;
        Window(int x,int y,int live){this.x=x;this.y=y;this.live=live;}
    }
    private static int axis(int lo,int hi) {
        int best=-1,bestBias=Integer.MAX_VALUE;
        for(int start=0;start<=LAST;start+=16){
            // The traced conv/average-pool/half-pixel graph matches recursively here.
            int safeLo=start==0?0:start+126;
            int safeHi=start==LAST?STOCK-1:start+385;
            if(lo<safeLo||hi>safeHi)continue;
            int bias=Math.abs(2*start+SMALL-1-lo-hi);
            if(bias<bestBias){best=start;bestBias=bias;}
        }
        return best;
    }
    static Window choose(byte[] alpha,int rw,int rh,int l,int t,int r,int b,int tileX,int tileY) {
        if(rw<=0||rh<=0||alpha.length!=(long)rw*rh||l<0||t<0||l>=r||t>=b||r>rw||b>rh)return null;
        int x0=STOCK,y0=STOCK,x1=-1,y1=-1,n=0;
        for(int y=t;y<b;y++)for(int x=l;x<r;x++)if(alpha[y*rw+x]!=0){
            int sx=x+tileX,sy=y+tileY;
            if(sx<0||sx>=STOCK||sy<0||sy>=STOCK)return null;
            x0=Math.min(x0,sx);y0=Math.min(y0,sy);x1=Math.max(x1,sx);y1=Math.max(y1,sy);n++;
        }
        if(n==0)return null;
        int x=axis(x0,x1),y=axis(y0,y1);
        return x<0||y<0?null:new Window(x,y,n);
    }
    static String snapshot(String scope,String source,long generation,int[] rgba,int w,int h,byte[] alpha,int[] geometry,Window cropped)throws Exception{
        if(rgba.length!=(long)w*h)throw new IllegalArgumentException("neutral raster");
        MessageDigest d=MessageDigest.getInstance("SHA-256");
        d.update(PROOF_FORMAT.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        d.update(MODEL.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        d.update(scope.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        d.update(source.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        ints(d,new int[]{(int)generation,(int)(generation>>>32),STOCK,SMALL});
        ints(d,new int[]{w,h,cropped.x,cropped.y,cropped.live});ints(d,geometry);
        byte[] rgb=new byte[128*3];int at=0;
        for(int q:rgba){
            rgb[at++]=(byte)(q>>>16);rgb[at++]=(byte)(q>>>8);rgb[at++]=(byte)q;
            if(at==rgb.length){d.update(rgb);at=0;}
        }
        d.update(rgb,0,at);d.update(alpha);
        return hex(d.digest());
    }
    static void ints(MessageDigest d,int[] q) {
        for(int x:q) for(int i=0;i<4;i++)d.update((byte)(x>>>(8*i)));
    }
    static String hex(byte[] b){
        char[] a=new char[b.length*2];String d="0123456789abcdef";
        for(int i=0;i<b.length;i++){int z=b[i]&255;a[2*i]=d.charAt(z>>>4);a[2*i+1]=d.charAt(z&15);}
        return new String(a);
    }
}
