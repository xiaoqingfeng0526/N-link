package org.nlink.portrait;

import org.junit.Test;
import static org.junit.Assert.*;

public class DailyBudget251Test {
    private static final long GIB=1L<<30, THRESHOLD=512L<<20;
    private static int slots(long spare){return HtpCapacity24.limit(false,THRESHOLD+spare,THRESHOLD,false);}
    @Test public void noThirdSlotOnTwoSlotWarmup(){
        // Controlled pressure. These are not measured device figures.
        long before=3*GIB+1, during=5*GIB/2;
        assertEquals(1,HtpPool122.limit(true,false,THRESHOLD+before,THRESHOLD,0));
        assertEquals(0,HtpPool122.limit(true,false,THRESHOLD+during,THRESHOLD,0));
        assertEquals(2,slots(during));
        for(int held=0;held<=2;held++)assertTrue(DailyGate249.budget251(slots(during),0,held));
        assertFalse(DailyGate249.budget251(slots(during),0,3));
    }
    @Test public void retainTwoSlotThermalMemoryAndUnknownRejections(){
        assertFalse(DailyGate249.budget251(slots(2*GIB),0,0));
        assertTrue(DailyGate249.budget251(slots(2*GIB+1),1,1));
        for(int temp:new int[]{-1,2,4})assertFalse(DailyGate249.budget251(2,temp,1));
        assertFalse(DailyGate249.budget251(HtpCapacity24.limit(true,8*GIB,THRESHOLD,false),0,1));
        assertFalse(DailyGate249.budget251(HtpCapacity24.limit(false,8*GIB,THRESHOLD,true),0,1));
        assertFalse(DailyGate249.budget251(HtpCapacity24.limit(false,8*GIB,-1,false),0,1));
    }
}
