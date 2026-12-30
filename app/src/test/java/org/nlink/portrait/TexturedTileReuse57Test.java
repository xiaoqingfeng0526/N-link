package org.nlink.portrait;

import java.util.Arrays;
import java.util.Random;
import org.junit.Test;
import static org.junit.Assert.*;

public final class TexturedTileReuse57Test {
    @Test public void reusedTileOverwritesAllPlanesAcrossFramesAndClippedEdges() {
        Random random = new Random(57);
        float[] scratch = new float[3 * 832 * 832];
        int[] pixels = new int[900 * 843];
        for (int[] c : new int[][]{{900,843,43,8},{770,11,-80,-80},{1,1,-832,-832},
                {17,53,22,54},{400,720,-845,0},{1,1,1<<23,0}}) {
            for (int i = 0; i < c[0]*c[1]; i++) pixels[i] = random.nextInt();
            Arrays.fill(scratch, Float.NaN);
            float[] expected = Faces.chw(pixels,c[0],c[1],c[2],c[3],832,832,832,false);
            assertSame(scratch, TexturedTile832.sample(pixels,c[0],c[1],c[2],c[3],scratch));
            assertTrue(Arrays.equals(expected, scratch));
        }
    }

    @Test public void independentCallsNeverShareTheirFirstTile() {
        int[] pixels = {0xff102030};
        float[] first = TexturedTile832.sample(pixels,1,1,0,0,null);
        pixels[0] = 0xff503090;
        assertNotSame(first, TexturedTile832.sample(pixels,1,1,0,0,null));
        assertEquals(16 / 255f, first[0], 0f);
    }

    @Test(expected=IllegalArgumentException.class)
    public void rejectWrongShape() {
        TexturedTile832.sample(new int[1],1,1,0,0,new float[3*512*512]);
    }
}
