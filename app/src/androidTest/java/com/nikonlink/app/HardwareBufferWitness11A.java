package com.nikonlink.app;
import android.hardware.HardwareBuffer;
import java.nio.ByteBuffer;
/** Public NDK-only buffer operations, loaded only by the isolated 11A lab. */
final class HardwareBufferWitness11A {
    static { System.loadLibrary("nlink11a_ahw"); }
    static native HardwareBuffer nativeAllocate(int w,int h,int packedKind,int usageVariant,long[] metadata);
    static native int nativeImport(ByteBuffer exactReadOnlyFrame,HardwareBuffer sameBuffer,
                                   int packedKind,long exactBytes,long[] metadata);
    static native int nativeVerifyP010(ByteBuffer source,HardwareBuffer buffer,long exactBytes,long[] proof);
    private HardwareBufferWitness11A() {}
}
