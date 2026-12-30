package com.nikonlink.app.camera.gallery.studio.finish;
import java.nio.ByteBuffer;
final class Raw12NativeGuideStats {
    static final boolean available;
    static {
        boolean ok=false;
        try { System.loadLibrary("nlinkrawguide12");ok=true; }
        catch(UnsatisfiedLinkError ignored) { }
        available=ok;
    }
    static native boolean add(ByteBuffer canonicalARGB, int width, int height, int gridWidth,
         int gridHeight, int absoluteTop, int rows, ByteBuffer log, double[] contributions);
}
