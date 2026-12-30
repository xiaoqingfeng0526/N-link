package org.nlink.portrait;

/** Decode face_skin_unify a1788388 and body_skin_unify 05fa0b44 only.
 * Inputs are the neutral upright SDR ROI, RGB8 interleaved, final permission in
 * [0,255], and the original planar FP32 output heads. No model is selected here.
 * Do not pass a full-size image or re-estimate the correction inside export bands.
 * Compute and release the head tensors once. Use the returned interleaved Q7 field
 * with the original permission guard when sampling the field at full resolution.
 */
final class PortraitHeads186 {
    private PortraitHeads186() {}
    private static final int MAX_CELLS=1024*1024;
    private static void verify(float[] a,int n,Runnable check) {
        if(a==null||a.length!=n)throw new IllegalArgumentException("wrong head");
        for(int i=0;i<n;i++){
            if((i&0x7fff)==0)check.run();
            if(!Float.isFinite(a[i]))throw new IllegalArgumentException("bad head");
        }
    }
    static short[] face(byte[] rgb,int w,int h,byte[] permission,float[] alphaRaw,
                        float[] biasB,float[] matrixA,Runnable check){
        return decode(rgb,w,h,permission,null,null,null,alphaRaw,biasB,matrixA,check);
    }
    // The caller must also check accepts(token,reference) BEFORE running the model.
    // A null field signals an unavailable adjustment, not a successful render.
    static short[] body(PortraitBalance186.Ticket token,PortraitBalance186.FaceMean reference,
                        byte[] rgb,int w,int h,byte[] permission,byte[] neck,
                        float[] alphaRaw,float[] affine9,Runnable check) {
        if(!PortraitBalance186.accepts(token,reference)||neck==null)return null;
        return decode(rgb,w,h,permission,neck,token,reference,alphaRaw,null,affine9,check);
    }
    private static float range(float x,float m){return Math.min(m,Math.max(x,0f));}
    private static float sample(float[] p,int i,int k,float u,float v,boolean alpha) {
        float a=p[i],b=p[i+1],c=p[i+k],d=p[i+k+1];
        if(alpha){
            a=range((a+1)*.5f,1);b=range((b+1)*.5f,1);
            c=range((c+1)*.5f,1);d=range((d+1)*.5f,1);
        }
        return (a*(1-u)+b*u)*(1-v)+(c*(1-u)+d*u)*v;
    }
    private static short[] decode(byte[] rgb,int w,int h,byte[] mask,byte[] neck,
                                  PortraitBalance186.Ticket token,PortraitBalance186.FaceMean ref,
                                  float[] alpha,float[] bias,float[] matrix,Runnable check) {
        check.run();
        if(w<=0||h<=0||(long)w*h>MAX_CELLS||rgb.length!=w*h*3||mask.length!=w*h||
                neck!=null&&neck.length!=mask.length)throw new IllegalArgumentException("ROI");
        final boolean face=neck==null;
        final int n=face?384:512,p=n*n;
        verify(alpha,p,check);verify(matrix,p*9,check);
        if(face)verify(bias,p*3,check);
        float[] delta=new float[rgb.length];
        for(int y=0;y<h;y++){
            if((y&15)==0)check.run();
            float fy=range((y+.5f)*n/h-.5f,n-1);
            int iy=Math.min(n-2,(int)fy);
            for(int x=0;x<w;x++){
                int j=y*w+x;
                if(mask[j]==0)continue;
                float fx=range((x+.5f)*n/w-.5f,n-1);
                int ix=Math.min(n-2,(int)fx),i=iy*n+ix;
                float u=fx-ix,v=fy-iy;
                float a=sample(alpha,i,n,u,v,true);
                if(a<=0)continue;
                int z=j*3;
                for(int c=0;c<3;c++){
                    int q=i+3*c*p;
                    float residual=sample(matrix,q,n,u,v,false)*(rgb[z]&255)
                        +sample(matrix,q+p,n,u,v,false)*(rgb[z+1]&255)
                        +sample(matrix,q+2*p,n,u,v,false)*(rgb[z+2]&255);
                    if(face)residual+=sample(bias,i+c*p,n,u,v,false)*255;
                    float orig=rgb[z+c]&255,value=orig+a*residual;
                    if(!Float.isFinite(value))throw new IllegalArgumentException("bad pixel");
                    if(face){
                        float knee=Math.max(orig,240),r=value-knee,s=255-knee;
                        if(r>0)value=knee+s*r/(s+r);
                    }
                    delta[z+c]=range(value,255)-orig;
                }
            }
        }
        check.run();
        PortraitBalance186.Offset offset=face?PortraitBalance186.face(rgb,mask,delta):
                PortraitBalance186.body(token,ref,rgb,mask,neck,delta);
        if(offset==null)return null;
        float[] offset3={offset.r,offset.g,offset.b};
        short[] q=new short[delta.length];
        for(int i=0;i<mask.length;i++){
            if((i&8191)==0)check.run();
            if(mask[i]==0)continue;
            float a=(mask[i]&255)*(128f/255f);
            for(int k=0;k<3;k++){
                int z=i*3+k;
                q[z]=(short)Math.max(-32640,Math.min(32640,Math.round((delta[z]+offset3[k])*a)));
            }
        }
        check.run();
        return q;
    }
}
