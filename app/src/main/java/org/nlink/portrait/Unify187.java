package org.nlink.portrait;

import ai.onnxruntime.*;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.util.*;

/** 768² signed input. Unlike the 512² RGB model these are three affine heads.
 * Materialize one Q7 delta field per selected face, then sample it in all bands. */
final class Unify187 {
    static final String MODEL="face_skin_affine187";
    static final String SHA="a17883887ecff5ba995b09fae672acd534ef82da1d28cd8f610992bf43a21c9f";
    private Unify187(){}
    private static class Cancelled187 extends RuntimeException {}
    private static float[] head(OrtSession.Result out,String name,int channels,Faces.Stop stop)throws Exception {
        Faces.check(stop);
        OnnxValue v=out.get(name).orElse(null);
        if(!(v instanceof OnnxTensor))throw new IOException("Missing affine head "+name);
        OnnxTensor t=(OnnxTensor)v;
        if(t.getInfo().type!=OnnxJavaType.FLOAT ||
            !Arrays.equals(t.getInfo().getShape(),new long[]{1,channels,384,384}))
            throw new IOException("Invalid affine tensor "+name);
        FloatBuffer from=t.getFloatBuffer();
        if(from==null||from.remaining()!=channels*384*384)throw new IOException("Invalid affine buffer");
        if(from.hasArray()&&from.arrayOffset()==0&&from.position()==0&&from.array().length==from.remaining())
            return from.array();
        float[] h=new float[from.remaining()];
        from.get(h);
        return h;
    }
    private static short[] infer(OrtOps o,int[] px,int width,int height,Faces.Region reg,Faces.Stop stop)throws Exception {
        Faces.check(stop);
        int left=reg.rect.left,top=reg.rect.top,w=reg.rect.width(),h=reg.rect.height();
        if(left<0||top<0||w<=0||h<=0||(long)left+w>width||(long)top+h>height||
            (long)w*h>1024L*1024||reg.alpha.length!=w*h)
            throw new IllegalArgumentException("Invalid affine skin region");
        byte[] rgb=new byte[w*h*3];
        for(int y=0,k=0;y<h;y++){
            if((y&15)==0)Faces.check(stop);
            for(int x=0;x<w;x++){
                int c=px[(y+top)*width+left+x];
                rgb[k++]=(byte)(c>>16);rgb[k++]=(byte)(c>>8);rgb[k++]=(byte)c;
            }
        }
        float[] x=Faces.pack49(px,width,height,left,top,w,h,768,false,3,stop);
        for(int i=0;i<x.length;i++)x[i]=2*x[i]-1;
        Faces.check(stop);
        OrtSession session=o.session(MODEL);
        Faces.check(stop);
        float[] alpha,bias,matrix;
        try(OnnxTensor in=OnnxTensor.createTensor(OrtEnvironment.getEnvironment(),FloatBuffer.wrap(x),new long[]{1,3,768,768});
            OrtSession.Result out=o.runModel(MODEL,session,Collections.singletonMap("input",in))){
            if(out.size()!=3)throw new IOException("Invalid affine heads");
            alpha=head(out,"alpha_raw",1,stop);
            bias=head(out,"B",3,stop);
            matrix=head(out,"A",9,stop);
        }
        try{
            short[] q=PortraitHeads186.face(rgb,w,h,reg.alpha,alpha,bias,matrix,
                ()->{if(stop!=null&&stop.stop())throw new Cancelled187();});
            if(q==null)throw new IllegalArgumentException("Insufficient skin support");
            return q;
        }catch(Cancelled187 e){throw new InterruptedException();}
    }
    static PortraitCore.Field prepare(OrtOps o,int[] px,int width,int height,List<Faces.Region> regions,Faces.Stop stop)throws Exception {
        Faces.check(stop);
        PortraitCore.Field field=new PortraitCore.Field(width,height);
        for(Faces.Region reg:regions)
            field.patches.add(new PortraitCore.Patch(reg,infer(o,px,width,height,reg,stop)));
        Faces.check(stop);
        return field;
    }
}
