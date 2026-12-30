package com.nikonlink.app.camera.gallery.studio.finish;
import java.nio.ByteBuffer;
final class Raw12ExactNative {
    static final boolean available;
    static {
        boolean ok=false;
        try {
            System.loadLibrary("nlinkaesguard12");
            ok=true;
        } catch(UnsatisfiedLinkError e) {
            // Narrow fallback for ordinary builds or non-ARM ABIs; no native result consumed.
        }
        available=ok;
    }
    static native int repair(float[] params, int knots, int dx, int dy, int dz,
          ByteBuffer source, ByteBuffer indices, ByteBuffer destination, int count,
          int left, int top, int width, int rows, int fullWidth, int fullHeight, float strength, float local);
    static native int repair86(float[] params, int knots, int dx, int dy, int dz,
          ByteBuffer source, ByteBuffer indices, ByteBuffer destination, int count,
          int left, int top, int width, int rows, int fullWidth, int fullHeight, float strength, float local);
    static native int repair94(float[] params, int knots, int dx, int dy, int dz,
          ByteBuffer source, ByteBuffer indices, ByteBuffer destination, int count,
          int left, int top, int width, int rows, int fullWidth, int fullHeight, float strength, float local);
    static native int repair94Scalar(float[] params, int knots, int dx, int dy, int dz,
          ByteBuffer source, ByteBuffer indices, ByteBuffer destination, int count,
          int left, int top, int width, int rows, int fullWidth, int fullHeight, float strength, float local);
    static native int repair106(ByteBuffer ticket, float[] init, int knots,
          ByteBuffer source, ByteBuffer indices, ByteBuffer destination, int count,
          int left, int top, int width, int rows, int fullWidth, int fullHeight, float strength, float local);
    static native int repair124(ByteBuffer ticket, float[] init, int knots,
          ByteBuffer source, ByteBuffer indices, ByteBuffer destination, int count,
          int left, int top, int width, int rows, int fullWidth, int fullHeight, float strength, float local);
    static native int version79();
    static native int repair79(float[] params, int knots, int dx, int dy, int dz,
          ByteBuffer source, ByteBuffer indices, ByteBuffer destination, int count,
          int left, int top, int width, int rows, int fullWidth, int fullHeight, float strength, float local);
}
