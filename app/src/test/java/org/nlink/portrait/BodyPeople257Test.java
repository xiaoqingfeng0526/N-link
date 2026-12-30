package org.nlink.portrait;

import com.nikonlink.portrait.api.FrameKey;
import com.nikonlink.portrait.api.MappedRgb8;
import com.nikonlink.portrait.api.RectPx;
import com.nikonlink.portrait.api.Rgb8;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public final class BodyPeople257Test {
    private static final int S=256;
    private static final FrameKey KEY=new FrameKey("0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
            S,S,1,"off","neutral");
    private static List<float[]> eyes(){
        return Arrays.asList(new float[]{41,50,12,.96f},new float[]{116,50,12,.99f},new float[]{201,50,12,.98f});
    }
    private static void fill(float[] p,int x,int y,int w,int h,int c){
        for(int j=y;j<y+h;j++)for(int i=x;i<x+w;i++){
            int q=6*(j*S+i);
            Arrays.fill(p,q,q+6,0f);
            p[q+c]=1f;
        }
    }
    private static float[] fixture(boolean bridge){
        float[] p=new float[6*S*S];
        fill(p,0,0,S,S,0);
        for(float[] eye:eyes()){
            int x=(int)eye[0];
            fill(p,x-25,36,50,185,4);
            fill(p,x-12,38,24,27,3);
            fill(p,x-11,66,22,20,2);
        }
        if(bridge)fill(p,62,110,40,8,4);
        return p;
    }

    @Test public void connectedPairRejectedWithoutBlockingSeparateThird() throws Exception{
        for(int c=0;c<3;c++){
            int[] bounds=new int[2];
            float[] p=fixture(true);
            assertEquals(c==2,BodySkin46.isolate257(p,eyes(),c,S,S,bounds));
            if(c!=2)continue;
            assertArrayEquals(new int[]{176,226},bounds);
            assertEquals(1f,p[6*(50*S+41)],0f);
            assertEquals(1f,p[6*(50*S+116)],0f);
            assertEquals(1f,p[6*(50*S+201)+3],0f);
            byte[] mask=BodySkin46.permitted(p,eyes().get(c),S,S);
            assertNotNull(mask);
            assertNotEquals(0,mask[75*S+201]);
            assertEquals(0,mask[75*S+41]);
        }
        // The original all-isolated test is still conservative for historic recipes.
        assertFalse(BodySkin46.isolate(fixture(true),eyes(),2,S,S));
    }

    @Test public void nonSelectedEyesAndBackgroundAreNeverFallbackReferences()throws Exception{
        float[] p=fixture(false);
        int[] bounds=new int[2];
        assertTrue(BodySkin46.isolate257(p,eyes(),1,S,S,bounds));
        int[] src=new int[S*S],isolated=new int[S*S];
        Arrays.fill(src,0xff223344);
        Body257.context257(src,isolated,S,S,bounds);
        assertEquals(0xff808080,isolated[50*S+41]);
        assertEquals(0xff223344,isolated[50*S+116]);
        assertEquals(0xff808080,isolated[50*S+201]);
        byte[] support=BodySkin46.permitted(p,eyes().get(1),S,S);
        assertNotNull(support);
        byte[] face=Body257.face(p,support,eyes().get(1),S,S);
        assertNotNull(face);assertEquals(0,face[50*S+41]);assertEquals(0,face[50*S+201]);
        assertNotEquals(0,face[50*S+116]);
        List<float[]> hidden=eyes();
        hidden.set(2,new float[]{115,45,9,.96f});
        assertFalse(BodySkin46.isolate257(fixture(false),hidden,1,S,S,new int[2]));
        // Undetected second face on selected foreground must veto that body.
        p=fixture(false);fill(p,110,134,14,13,3);
        assertFalse(BodySkin46.isolate257(p,eyes(),1,S,S,new int[2]));
    }

    @Test public void noReassignmentOnMissingDuplicateOrUntrustedAnchor(){
        RectPx a=new RectPx(18,30,47,47),c=new RectPx(178,30,47,47);
        assertArrayEquals(new int[]{2,0},Body46.subjects257(eyes(),KEY,S,S,new RectPx[]{c,a}));
        assertNull(Body46.subjects257(eyes(),KEY,S,S,new RectPx[]{a,a}));
        assertNull(Body46.subjects257(eyes(),KEY,S,S,new RectPx[]{a,null}));
        assertNull(Body46.subjects257(eyes(),KEY,S,S,new RectPx[]{new RectPx(17,30,47,47)}));
        assertNull(Body46.subjects257(eyes(),KEY,S,S,new RectPx[0]));
        List<float[]> dup=eyes();dup.set(1,dup.get(0).clone());
        assertNull(Body46.subjects257(dup,KEY,S,S,new RectPx[]{a}));
    }

    private static Body46.Prepared field(int x,short value){
        byte[] support=new byte[S*S];
        for(int y=83;y<=104;y++)Arrays.fill(support,S*y+x,S*y+x+20,(byte)255);
        short[] q=new short[BodySkin46.D*3];
        Arrays.fill(q,value);
        return new Body46.Prepared(KEY,Body46.State.READY,support,new BodySkin46.Window(support,S,S),q);
    }
    @Test public void mergedFieldRejectsOverlapCountsBudgetAndKeepsGapsUntouched()throws Exception{
        Body46.Prepared a=field(30,(short)128),b=field(171,(short)256);
        assertEquals(0,Body46.Prepared.join257(KEY,new Body46.Prepared[]{a,field(49,(short)128)}).people257());
        Body46.Prepared both=Body46.Prepared.join257(KEY,new Body46.Prepared[]{a,b});
        assertEquals(2,both.people257());assertEquals(a.payloadBytes()+b.payloadBytes(),both.payloadBytes());
        assertEquals(new RectPx(30,83,161,22),both.supportInBand121(KEY.getBounds()));
        assertFalse(both.intersects(new RectPx(85,90,12,3)));
        byte[] data=new byte[3*S*S];
        both.apply(KEY,new MappedRgb8(new Rgb8(data,S,S,S*3,0),KEY.getBounds()),100,null);
        for(int y=0;y<S;y++)for(int x=0;x<S;x++){
            int expected=y<83||y>104?0:x>=30&&x<50?1:x>=171&&x<191?2:0;
            assertEquals(expected,data[(y*S+x)*3]);
        }
    }
}
