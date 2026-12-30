package com.nikonlink.app.camera.gallery.studio.finish;

/** D4 composition for an exact user quarter-turn AFTER original EXIF-up normalization.
 * Only the input sampler uses the effective direction; original metadata stays original.
 */
public final class ExactExifQuarterTurn14 {
    private static final int[] CW={0,6,7,8,5,2,3,4,1};
    private ExactExifQuarterTurn14(){}
    public static int compose(int original, int clockwiseTurns) {
        if(original<1||original>8||clockwiseTurns<0||clockwiseTurns>3)
            throw new IllegalArgumentException("Invalid EXIF or manual quarter-turn");
        int o=original;
        for(int n=0;n<clockwiseTurns;n++)o=CW[o];
        return o;
    }
    public static boolean swaps(int o) {
        if(o<1||o>8)throw new IllegalArgumentException("EXIF orientation");
        return o>=5;
    }
}
