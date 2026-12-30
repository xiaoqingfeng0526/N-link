package org.nlink.portrait;
import java.util.Arrays;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Test;
import static org.junit.Assert.*;

public final class PortraitBalance186Test {
    private static byte[] fill(int n,int value){byte[] v=new byte[n];Arrays.fill(v,(byte)value);return v;}
    @Test public void noFaceOrCrossTicketOrGroupCannotActAsBodyReference(){
        var t=new PortraitBalance186.Ticket(1);
        var rgb=fill(600,119);var mask=fill(200,255);
        var ref=PortraitBalance186.reference(t,rgb,mask);
        assertTrue(PortraitBalance186.accepts(t,ref));
        assertFalse(PortraitBalance186.accepts(t,null));
        assertFalse(PortraitBalance186.accepts(new PortraitBalance186.Ticket(1),ref));
        assertNull(PortraitBalance186.reference(new PortraitBalance186.Ticket(2),rgb,mask));
        assertNull(PortraitBalance186.reference(t,rgb,new byte[200]));
        assertNull(PortraitBalance186.reference(t,fill(600,245),mask));
        assertNull(PortraitBalance186.reference(t,fill(600,11),mask));
        assertNull(PortraitHeads186.body(new PortraitBalance186.Ticket(1),ref,null,0,0,null,null,null,null,()->fail()));
        assertNull(PortraitBalance186.body(t,ref,rgb,mask,new byte[200],new float[600]));
        assertNull(PortraitBalance186.body(t,ref,fill(600,40),mask,mask,new float[600]));
        byte[] hole=mask.clone();hole[4]=0;
        assertThrows(IllegalArgumentException.class,()->PortraitBalance186.body(t,ref,rgb,hole,mask,new float[600]));
    }
    @Test public void pureColorCastRemovedBeforeQuantizationAndMaskProtected(){
        int n=384*384,w=24,h=32;
        var rgb=fill(w*h*3,112);var m=fill(w*h,255);m[2]=0;
        var bias=new float[3*n];Arrays.fill(bias,0,n,.03f);
        var q=PortraitHeads186.face(rgb,w,h,m,new float[n],bias,new float[n*9],()->{});
        assertArrayEquals(new short[q.length],q);
        for(int i=0;i<n;i++)bias[i]=(i%384<192?.06f:-.01f);
        q=PortraitHeads186.face(rgb,w,h,m,new float[n],bias,new float[n*9],()->{});
        assertTrue(q[0]>0);assertTrue(q[(w-1)*3]<0);assertEquals(0,q[6]);
        for(int j=0;j<w*h;j++){assertEquals(0,q[j*3+1]);assertEquals(0,q[j*3+2]);}
        assertArrayEquals(fill(w*h*3,112),rgb);
    }
    @Test public void onlyBoundedOpponentMovementAndNoMotionOutsideBody(){
        int n=512*512,w=24,h=32;
        var t=new PortraitBalance186.Ticket(1);byte[] m=fill(w*h,255);m[0]=0;
        byte[] source=fill(w*h*3,110),refRgb=source.clone();
        for(int i=0;i<w*h;i++)refRgb[i*3]=(byte)132;
        var ref=PortraitBalance186.reference(t,refRgb,m);
        var q=PortraitHeads186.body(t,ref,source,w,h,m,m,new float[n],new float[n*9],()->{});
        assertNotNull(q);assertTrue(q[3]>0);assertEquals(0,q[0]);assertEquals(0,q[1]);assertEquals(0,q[2]);
        for(short s:q)assertTrue(Math.abs(s)<=3*128);
        assertEquals(0,.299*q[3]+.587*q[4]+.114*q[5],.6);
        assertArrayEquals(fill(w*h*3,110),source);
    }
    @Test public void malformedAndCancelledHeadsNeverProducePartialFields(){
        int n=384*384,w=32,h=32;
        var rgb=fill(w*h*3,112);var m=fill(w*h,255);var mat=new float[n*9];var b=new float[n*3];var a=new float[n];
        mat[mat.length-1]=Float.NaN;
        assertThrows(IllegalArgumentException.class,()->PortraitHeads186.face(rgb,w,h,m,a,b,mat,()->{}));
        mat[mat.length-1]=0;
        assertThrows(IllegalArgumentException.class,()->PortraitHeads186.face(rgb,w,h,m,a,new float[1],mat,()->{}));
        assertThrows(IllegalArgumentException.class,()->PortraitHeads186.face(rgb,Integer.MAX_VALUE,h,m,a,b,mat,()->{}));
        AtomicInteger steps=new AtomicInteger();
        assertThrows(CancellationException.class,()->PortraitHeads186.face(rgb,w,h,m,a,b,mat,()->{
            if(steps.incrementAndGet()==8)throw new CancellationException();
        }));
        assertArrayEquals(fill(w*h*3,112),rgb);
    }
}
