package org.nlink.portrait;

import org.junit.Test;
import static org.junit.Assert.*;

/** Deterministic gate tests. This does not run ORT/QNN or establish device performance. */
public final class HtpGate190AuditTest {
    @Test public void acceptedGeometryIsExplicit() {
        String[] names={"textured","neutral_gray","face_skin_unify","face_skin_affine187",
            "wrinkles_v2","body_skin_unify","blemish_multihead","segformer_b0","yunet_2023mar",
            "TEXTURED","neutral_gray ","","other","textured.onnx"};
        for (String name:names)
            for(int n:new int[]{-1,0,256,511,512,513,831,832,833,1024,Integer.MAX_VALUE})
                for(int ch:new int[]{-1,0,1,2,3,4,6,Integer.MAX_VALUE}) {
                    boolean expected=ch==3 && ((n==832 && (name.equals("textured")||name.equals("neutral_gray"))) ||
                            (n==512&&name.equals("face_skin_unify")));
                    assertEquals(name+" "+n+" "+ch,expected,HtpGate190.accepts(name,n,ch));
                }
    }
    @Test public void coldOrUnavailableIsCpuOnly() {
        assertEquals("Config",HtpGate190.denial(false,1,0,0,0,false));
        for (int n:new int[]{-1,0,3,100,Integer.MAX_VALUE})
            assertEquals("Pressure",HtpGate190.denial(true,n,0,0,0,false));
        for (int n:new int[]{1,2}) {
            for (int heat:new int[]{-1,3,4,5,6,7,Integer.MAX_VALUE})
                assertEquals("Thermal",HtpGate190.denial(true,n,heat,0,0,false));
            for(int heat=0;heat<3;heat++)assertNull(HtpGate190.denial(true,n,heat,9,9,false));
        }
    }
    @Test public void cancelAndEpochNeverBecomeTransientPressure() {
        for(boolean configured:new boolean[]{false,true})
            for(int available:new int[]{0,1,2})
                for(int heat:new int[]{0,2,3})
                    for(long end:new long[]{0L,2L,1L+(1L<<32),Long.MIN_VALUE,Long.MAX_VALUE}) {
                        assertEquals("Cancelled",HtpGate190.denial(configured,available,heat,1,end,true));
                        assertEquals("Epoch",HtpGate190.denial(configured,available,heat,1,end,false));
                    }
        assertEquals("Cancelled",HtpGate190.denial(true,2,0,0,0,true));
        assertEquals("Config",HtpGate190.denial(false,0,3,1,1,false));
        assertEquals("Pressure",HtpGate190.denial(true,0,3,1,1,false));
    }
}
