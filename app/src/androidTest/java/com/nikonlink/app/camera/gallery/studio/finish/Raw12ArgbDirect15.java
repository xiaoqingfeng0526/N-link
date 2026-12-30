package com.nikonlink.app.camera.gallery.studio.finish;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class Raw12ArgbDirect15 {
    static { System.loadLibrary("nlinkrawargb15"); }
    private Raw12ArgbDirect15() {}
    private static native int convertNative(ByteBuffer src,int width,int rows,int stride,ByteBuffer dst,
                                             ByteBuffer matrix,ByteBuffer gains,ByteBuffer gamma);
    static int convert(ByteBuffer src,int width,int rows,int stride,ByteBuffer dst,
            ByteBuffer matrix,ByteBuffer gains,ByteBuffer gamma){
        if(src==null||dst==null||gains==null||gamma==null||dst.isReadOnly()||
                !src.isDirect()||!dst.isDirect()||!gains.isDirect()||!gamma.isDirect()||
                (matrix!=null&&!matrix.isDirect()))return -3;
        if(src.position()!=0||dst.position()!=0||gains.position()!=0||gamma.position()!=0||
                (matrix!=null&&matrix.position()!=0)||dst.order()!=ByteOrder.nativeOrder()||
                gains.order()!=ByteOrder.nativeOrder()||gamma.order()!=ByteOrder.nativeOrder()||
                (matrix!=null&&matrix.order()!=ByteOrder.nativeOrder()))return -3;
        // A slice at the validated limit makes JNI capacity match the caller's requested view.
        return convertNative(src.slice(),width,rows,stride,dst.slice(),matrix==null?null:matrix.slice(),
                gains.slice(),gamma.slice());
    }
}