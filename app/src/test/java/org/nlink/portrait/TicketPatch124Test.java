package org.nlink.portrait;

import android.graphics.Rect;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

@RunWith(RobolectricTestRunner.class)
@Config(manifest=Config.NONE,sdk={34},application=android.app.Application.class)
public final class TicketPatch124Test {
    private static PortraitCore.Patch source(int w,int h,int id){
        byte[] alpha=new byte[w*h];
        new Random(124L).nextBytes(alpha);
        Faces.Region face=new Faces.Region(new Rect(9,12,9+w,12+h),alpha,.96f,id);
        face.lostWrinkleSupport53=true;
        PortraitCore.Patch p=new PortraitCore.Patch(face,new short[3*w*h]);
        p.blemishHeads=new byte[p.delta.length];
        new Random(125L).nextBytes(p.blemishHeads);
        return p;
    }

    @Test public void zeroOutsideSupportAndFractionalEdgesRemainExact(){
        for(int where:new int[]{-1,0,9,77,143,322}){
            PortraitCore.Patch a=source(19,17,where+7);
            if(where>=0){
                a.delta[3*where]=Short.MIN_VALUE;
                a.delta[3*where+1]=323;
                a.delta[3*where+2]=Short.MAX_VALUE;
            }
            TicketPatch124 plan=TicketPatch124.plan(a);
            assertNotNull(plan);
            PortraitCore.Patch b=plan.materialize();
            assertNotSame(a,b);
            assertEquals(a.face.id,b.face.id);
            assertEquals(a.face.conf,b.face.conf,0);
            assertTrue(b.face.lostWrinkleSupport53());
            assertEquals(10L*b.face.alpha.length+256,plan.bytes());
            assertTrue(b.face.alpha.length<10);
            for(int y=0;y<b.face.rect.height();y++)for(int x=0;x<b.face.rect.width();x++){
                int dst=y*b.face.rect.width()+x;
                int src=(y+b.face.rect.top-12)*19+x+b.face.rect.left-9;
                assertEquals(a.face.alpha[src],b.face.alpha[dst]);
                for(int c=0;c<3;c++){
                    assertEquals(a.delta[3*src+c],b.delta[3*dst+c]);
                    assertEquals(a.blemishHeads[3*src+c],b.blemishHeads[3*dst+c]);
                }
            }
            for(int y=88;y<244;y++)for(int x=64;x<240;x++)for(int c=0;c<3;c++){
                float u=x/8f,v=y/8f;
                assertEquals(PortraitCore.dx(a,u,v,c),PortraitCore.dx(b,u,v,c),0f);
            }
        }
    }

    @Test public void preserveBoundsOnOppositeCornersAndRejectInvalidShape(){
        PortraitCore.Patch a=source(101,99,1);
        a.delta[0]=1; a.delta[a.delta.length-1]=-3;
        assertSame(a,TicketPatch124.plan(a).materialize());
        a.blemishHeads=new byte[7];
        assertNull(TicketPatch124.plan(a));
        a.blemishHeads=null;
        assertSame(a,TicketPatch124.plan(a).materialize());
        assertNull(TicketPatch124.plan(new PortraitCore.Patch(a.face,new short[42])));
        Thread.currentThread().interrupt();
        try{assertNull(TicketPatch124.plan(a));}finally{Thread.interrupted();}
    }
}
