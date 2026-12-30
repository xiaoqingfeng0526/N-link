package org.nlink.portrait;

import java.util.Arrays;

/** Native-size textured input only. Keep RGB plane order and the CPU reference rounding. */
final class TexturedTile832 {
    private static final int EDGE = 832, PLANE = EDGE * EDGE;
    private static final float[] CODE = new float[256];
    static {
        for (int i = 0; i < CODE.length; i++) CODE[i] = i / 255f;
    }

    private TexturedTile832() {}

    static float[] sample(int[] argb, int width, int height, int x0, int y0) {
        return sample(argb, width, height, x0, y0, null);
    }

    /** Reuse only after the preceding synchronous inference and delta extraction finish. */
    static float[] sample(int[] argb, int width, int height, int x0, int y0, float[] reuse) {
        if (width <= 0 || height <= 0 || (long) width * height > argb.length ||
                (reuse != null && reuse.length != 3 * PLANE))
            throw new IllegalArgumentException("invalid tile buffer");
        // At extremely large coordinates float cannot represent all half-pixel centers.
        if (x0 < -EDGE || y0 < -EDGE || x0 > (1 << 23) - EDGE || y0 > (1 << 23) - EDGE) {
            float[] fallback = Faces.chw(argb, width, height, x0, y0, EDGE, EDGE, EDGE, false);
            if (reuse == null) return fallback;
            System.arraycopy(fallback, 0, reuse, 0, fallback.length);
            return reuse;
        }
        float[] rgb = reuse == null ? new float[3 * PLANE] : reuse;
        int previousRow = -1;
        int left = Math.max(0, -x0);
        int right = Faces.clip(width - x0, 0, EDGE);
        for (int y = 0; y < EDGE; y++) {
            int row = Faces.clip(y0 + y, 0, height - 1) * width;
            int dst = y * EDGE;
            if (row == previousRow) {
                // Clamped rows at a frame boundary have identical packed samples.
                for (int k = dst; k < 3 * PLANE; k += PLANE)
                    System.arraycopy(rgb, k - EDGE, rgb, k, EDGE);
                continue;
            }
            previousRow = row;
            if (left > 0) repeat(rgb, dst, dst + left, argb[row]);
            for (int x = left; x < right; x++) {
                int pixel = argb[row + (x0 + x)];
                int i = dst + x;
                rgb[i] = CODE[(pixel >>> 16) & 255];
                rgb[i + PLANE] = CODE[(pixel >>> 8) & 255];
                rgb[i + 2 * PLANE] = CODE[pixel & 255];
            }
            if (right < EDGE) repeat(rgb, dst + right, dst + EDGE, argb[row + width - 1]);
        }
        return rgb;
    }

    private static void repeat(float[] out, int from, int to, int pixel) {
        Arrays.fill(out, from, to, CODE[(pixel >>> 16) & 255]);
        Arrays.fill(out, from + PLANE, to + PLANE, CODE[(pixel >>> 8) & 255]);
        Arrays.fill(out, from + 2 * PLANE, to + 2 * PLANE, CODE[pixel & 255]);
    }
}
