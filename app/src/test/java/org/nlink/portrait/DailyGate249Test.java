package org.nlink.portrait;
import org.junit.Test;
import static org.junit.Assert.*;

public class DailyGate249Test {
    @Test public void foregroundDuringPrepareDoesNotWaitOrMix(){
        DailyGate249 g=new DailyGate249();
        DailyGate249.Lease warm=g.begin(0);
        assertTrue(warm.current());
        assertNull(g.begin(0));
        DailyGate249.Lease render=g.export(true);
        assertFalse(render.accelerated);
        assertFalse(warm.current());
        warm.status("ready");
        assertEquals("deferred",g.status());
        warm.close();
        assertNull(g.begin(0));
        assertFalse(render.accelerated);
        render.close();
        assertNotNull(g.begin(0));
    }
    @Test public void allTicketsMustCloseEvenCpuOnly(){
        DailyGate249 g=new DailyGate249();
        DailyGate249.Lease a=g.export(true),b=g.export(false);
        assertTrue(a.accelerated);assertFalse(b.accelerated);
        a.close();a.close();
        assertNull(g.begin(0));
        b.close();
        DailyGate249.Lease now=g.begin(0);
        assertNotNull(now);
        assertEquals("queued",g.status());
        now.status("ready");now.close();
        assertEquals("ready",g.status());
    }
    @Test public void revokedGenerationCannotReclaimWarmState(){
        DailyGate249 g=new DailyGate249();
        DailyGate249.Lease stale=g.begin(0);
        g.reset(1);
        stale.status("ready");
        assertFalse(stale.current());
        assertEquals("invalidated",g.status());
        assertNull(g.begin(1));
        stale.close();
        assertNull(g.begin(0));
        DailyGate249.Lease now=g.begin(1);
        stale.close();stale.status("ready");
        assertEquals("queued",g.status());
        assertTrue(now.current());
        now.status("failed");now.close();
        assertEquals("failed",g.status());
    }
    @Test public void cutoffAndPressureNeverManufactureCapacity(){
        long gib=1L<<30;
        assertEquals(0,HtpPool122.limit(true,false,4*gib,gib,0));
        assertEquals(1,HtpPool122.limit(true,false,4*gib+1,gib,1));
        assertEquals(0,HtpPool122.limit(true,true,10*gib,gib,0));
        assertEquals(0,HtpPool122.limit(true,false,10*gib,gib,2));
        assertEquals(0,HtpPool122.limit(true,false,10*gib,gib,-1));
    }
}
