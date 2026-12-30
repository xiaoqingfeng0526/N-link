package org.nlink.portrait;

import com.nikonlink.portrait.api.FrameKey;
import com.nikonlink.portrait.api.MappedRgb8;
import com.nikonlink.portrait.api.RectPx;
import com.nikonlink.portrait.api.Rgb8;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import org.junit.Test;
import static org.junit.Assert.*;

public final class Body46Test {
    private static final int S=256;
    private static final float[] FACE={128,45,18,.97f};
    private static final FrameKey KEY=new FrameKey(repeat('a'),256,256,1,"upright","sRGB");
    private static String repeat(char c) {char[] s=new char[64];Arrays.fill(s,c);return new String(s);}

    static void label(float[] s,int left,int top,int w,int h,int which) {
        for(int y=top;y<top+h;y++) for(int x=left;x<left+w;x++) {
            int i=(y*S+x)*6;
            Arrays.fill(s,i,i+6,0);
            s[i+which]=1;
        }
    }
    static float[] fixture() {
        float[] s=new float[S*S*6];
        label(s,0,0,S,S,0);
        label(s,56,36,144,210,4);
        label(s,104,27,48,45,3);
        label(s,108,72,38,32,2);
        label(s,70,146,47,20,2);
        return s;
    }
    static byte[] permit(float[] s)throws IOException{return BodySkin46.permitted(s,FACE,S,S);}
    @Test public void rejectScalpFalsePositiveHairClothesAndBackground()throws Exception {
        float[] s=fixture();
        label(s,105,10,45,17,2);
        label(s,119,80,5,5,1);
        byte[] mask=permit(s);
        assertNotNull(mask);
        assertTrue((mask[154*S+91]&255)>0);
        for(int i=0;i<mask.length;i++) if(mask[i]!=0) {
            assertEquals(s[i*6+2],1f,0);
            assertTrue(i/S>68);
        }
        assertEquals(mask[82*S+118],0);
    }
    @Test public void refuseOtherFaceOrDetachedSubject()throws Exception {
        float[] second=fixture();
        label(second,160,109,20,25,3);
        assertNull(permit(second));
        float[] other=fixture();
        label(other,215,100,18,20,2);
        assertNull(permit(other));
        float[] tiny=fixture();
        label(tiny,215,100,12,12,2);
        byte[] mask=permit(tiny);
        assertNotNull(mask);
        assertEquals(mask[106*S+221],0);
    }
    @Test public void rejectLowConfidenceAndNoBody()throws Exception {
        assertNull(BodySkin46.permitted(fixture(),new float[]{128,45,18,.88f},S,S));
        float[] empty=fixture();label(empty,0,72,256,184,4);
        assertNull(permit(empty));
        float[] noFace=fixture();label(noFace,0,0,256,70,4);
        assertNull(permit(noFace));
    }
    @Test public void invalidScoresAndNetworkValuesReject() {
        float[] s=fixture();s[0]=Float.NaN;
        assertThrows(IOException.class,()->permit(s));
        s[0]=0;
        assertThrows(IOException.class,()->permit(s));
        float[] input=new float[4*BodySkin46.D],out=new float[3*BodySkin46.D];
        out[4]=Float.POSITIVE_INFINITY;
        assertThrows(IOException.class,()->BodySkin46.delta(input,out));
    }
    static Body46.Prepared sample()throws Exception{
        byte[] support=permit(fixture());
        BodySkin46.Window w=new BodySkin46.Window(support,S,S);
        short[] q=new short[3*BodySkin46.D];
        Arrays.fill(q,(short)384);
        return new Body46.Prepared(KEY,Body46.State.READY,support,w,q);
    }
    private static MappedRgb8 band(byte[] out,int offset,int stride,RectPx rect){
        return new MappedRgb8(new Rgb8(out,rect.getWidth(),rect.getHeight(),stride,offset),rect);
    }
    @Test public void preserveOutsidePaddingAndTiledCoordinates()throws Exception {
        Body46.Prepared f=sample();
        int stride=3*S+27;
        byte[] full=new byte[stride*S+8], strips=full.clone();
        f.apply(KEY,band(full,8,stride,KEY.getBounds()),100,null);
        byte[] mask=f.supportCopy();
        for(int i=0;i<mask.length;i++){
            int p=8+(i/S)*stride+i%S*3;
            assertEquals(mask[i]==0?0:3,full[p]);
        }
        for(int y=0;y<S;y+=15) for(int x=0;x<S;x+=41) {
            RectPx r=new RectPx(x,y,Math.min(41,S-x),Math.min(15,S-y));
            if(f.intersects(r)) f.apply(KEY,band(strips,8+y*stride+x*3,stride,r),100,null);
        }
        assertArrayEquals(full,strips);
        for(int y=0;y<S;y++) for(int i=3*S;i<stride;i++) assertEquals(0,full[8+y*stride+i]);
    }
    @Test public void zeroNoChangeMismatchAndCancellation()throws Exception {
        Body46.Prepared f=sample();
        byte[] data=new byte[S*S*3];
        MappedRgb8 b=band(data,0,S*3,KEY.getBounds());
        f.apply(KEY,b,0,null);
        assertThrows(IllegalArgumentException.class,()->f.apply(new FrameKey(repeat('b'),S,S,1,"upright","sRGB"),b,100,null));
        assertThrows(IllegalArgumentException.class,()->f.apply(KEY,b,101,null));
        assertThrows(InterruptedException.class,()->f.apply(KEY,b,100,()->true));
        assertArrayEquals(new byte[data.length],data);
    }
    @Test public void conservativeIntersectionAndRejectSafety()throws Exception {
        Body46.Prepared f=sample();
        assertTrue(f.intersects(KEY.getBounds()));
        assertTrue(f.intersects(new RectPx(91,154,1,1)));
        assertFalse(f.intersects(new RectPx(0,0,4,4)));
        for(Body46.State reason:Body46.State.values()) if(reason!=Body46.State.READY) {
            Body46.Prepared reject=new Body46.Prepared(KEY,reason,null,null,null);
            assertFalse(reject.intersects(KEY.getBounds()));
            assertEquals(0,reject.payloadBytes());
        }
    }
    @Test public void missingPackFailsClosed()throws Exception {
        java.nio.file.Path tmp=Files.createTempDirectory("body46-junit");
        try{assertThrows(FileNotFoundException.class,()->Body46.verify(tmp.toFile()));}
        finally{Files.delete(tmp);}
    }

    private static float[] pair() {
        float[] s=new float[S*S*6];
        label(s,0,0,S,S,0);
        for(int x:new int[]{64,192}) {
            label(s,x-44,24,88,215,4);
            label(s,x-20,28,40,42,3);
            label(s,x-16,70,32,40,2);
        }
        return s;
    }
    private static final java.util.List<float[]> PAIR=Arrays.asList(
        new float[]{64,45,18,.97f},new float[]{192,45,18,.97f});
    @Test public void isolatedPairCanTargetEitherPersonButNeverBoth()throws Exception {
        for(int selected=0;selected<2;selected++){
            float[] s=pair();
            assertTrue(BodySkin46.isolate(s,PAIR,selected,S,S));
            byte[] mask=BodySkin46.permitted(s,PAIR.get(selected),S,S);
            assertNotNull(mask);
            for(int i=0;i<mask.length;i++)if(mask[i]!=0)assertEquals(selected,i%S/128);
            assertEquals(255,mask[90*S+64+128*selected]&255);
        }
    }
    @Test public void touchingOrUnanchoredOrOccludedPeopleAreNotSeparated()throws Exception {
        float[] touching=pair();label(touching,105,130,50,1,4);
        assertFalse(BodySkin46.isolate(touching,PAIR,0,S,S));
        float[] missing=pair();label(missing,172,28,40,42,1);
        assertFalse(BodySkin46.isolate(missing,PAIR,0,S,S));
        float[] unknown=pair();label(unknown,119,24,18,40,3);
        assertFalse(BodySkin46.isolate(unknown,PAIR,1,S,S));
        float[] weak=pair();label(weak,109,145,38,15,4);
        assertFalse(BodySkin46.isolate(weak,PAIR,0,S,S));
        float[] bad=pair();bad[0]=Float.NaN;
        assertThrows(IOException.class,()->BodySkin46.isolate(bad,PAIR,0,S,S));
    }
    @Test public void geometryRequiresOneExactCatalogMatchIncludingProjection() {
        FrameKey key=new FrameKey(repeat('b'),512,512,1,"upright","sRGB");
        RectPx anchor=new RectPx(314,28,142,142);
        assertEquals(1,Body46.match(PAIR,key,S,S,anchor));
        assertEquals(-1,Body46.match(PAIR,key,S,S,new RectPx(315,28,142,142)));
        assertEquals(-1,Body46.match(Arrays.asList(PAIR.get(1),PAIR.get(1)),key,S,S,anchor));
    }
    @Test public void darkReferenceRemainsEffectiveButThinHairAndClothingStayUntouched()throws Exception {
        byte[] mask=permit(fixture());
        int[] px=new int[S*S];Arrays.fill(px,0xff493627);
        for(int i=73;i<103;i++)px[i*S+133]=0xff050505;
        byte[] ref=BodySkin46.reference(px,S,S,mask);
        short[] q=new short[3*BodySkin46.D];Arrays.fill(q,(short)512);
        Body46.Prepared field=new Body46.Prepared(KEY,Body46.State.READY,mask,new BodySkin46.Window(mask,S,S),q,ref);
        assertEquals(Body46.FIELD_BYTES,field.payloadBytes());
        byte[] line={73,54,39,5,5,5,73,54,100};
        field.apply(KEY,band(line,0,9,new RectPx(132,92,3,1)),100,null);
        assertArrayEquals(new byte[]{77,58,43,5,5,5,73,54,100},line);
    }
}
