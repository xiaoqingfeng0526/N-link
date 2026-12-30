package org.nlink.portrait;

import java.util.Arrays;
import java.util.Random;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import static org.junit.Assert.*;

public class TileIsolation59Test {
    @Test public void cancelledSecondTileSupportScanDoesNotAffectNextPhoto() throws Exception {
        SmoothPlan49<String> cancelled = new SmoothPlan49<>(80,0);
        int[] visits = {0};
        try {
            cancelled.add("A",660,20,690,60,(x,y) -> {
                if (x >= 672) visits[0]++;
                return x < 672;
            },() -> visits[0] > 0);
            fail("Expected an interrupted scan of tile two");
        } catch (InterruptedException expected) {
            assertTrue(visits[0] > 0);
        }
        SmoothPlan49<String> next = new SmoothPlan49<>(80,0);
        next.add("B",660,20,690,60,(x,y) -> x >= 672,null);
        int count = 0;
        for (SmoothPlan49.Tile<String> tile : next.tiles()) {
            assertEquals(672,tile.x);
            assertEquals(1,tile.parts.size());
            assertEquals("B",tile.parts.get(0).target);
            count++;
        }
        assertEquals(1,count);
    }

    @Test public void twoOwnersPackDifferentSecondTilesConcurrently() throws Exception {
        CyclicBarrier phase = new CyclicBarrier(2);
        var workers = Executors.newFixedThreadPool(2);
        try {
            var left = workers.submit(() -> samplePair(phase,59));
            var right = workers.submit(() -> samplePair(phase,60));
            assertNotSame(left.get(30,TimeUnit.SECONDS),right.get(30,TimeUnit.SECONDS));
        } finally {
            workers.shutdownNow();
        }
    }

    private static float[] samplePair(CyclicBarrier phase,int seed) throws Exception {
        int[] data = new int[832 * 111];
        Random rng = new Random(seed);
        for (int i=0;i<data.length;i++) data[i] = rng.nextInt();
        float[] scratch = null;
        for (int x : new int[]{-80,592}) {
            phase.await(10,TimeUnit.SECONDS);
            float[] result = TexturedTile832.sample(data,832,111,x,-80,scratch);
            phase.await(10,TimeUnit.SECONDS);
            if (scratch != null) assertSame(scratch,result);
            assertTrue(Arrays.equals(Faces.chw(data,832,111,x,-80,832,832,832,false),result));
            scratch = result;
        }
        return scratch;
    }
}
