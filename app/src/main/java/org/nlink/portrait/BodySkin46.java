package org.nlink.portrait;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;

/** Coordinates are normalized to the full upright optical frame, never to a render band. */
final class BodySkin46 {
    static final int SIDE = 256, N = SIDE * SIDE;
    private BodySkin46() {}

    static float[] segmentInput(int[] argb, int w, int h) {
        return pack215(argb,w,h,null,0,0,1,1);
    }

    // The RGB coordinates and four source pixels are identical for all channels.
    // Preserve the original x/y rounding, float evaluation order and mask sampling.
    private static float[] pack215(int[] px,int w,int h,byte[] mask,double x0,double y0,double x1,double y1) {
        boolean nhwc=mask==null;
        int n=nhwc?SIDE:B;
        float[] out=new float[nhwc?3*N:4*D];
        int[] left=new int[n],right=new int[n],mx=nhwc?null:new int[n];
        float[] fx=new float[n];
        for(int j=0;j<n;j++){
            double u=x0+(j+.5)*(x1-x0)/n;
            double x=clamp(u*w-.5,w-1);
            left[j]=(int)x; right[j]=left[j]+(x<w-1?1:0); fx[j]=(float)(x-left[j]);
            if(!nhwc)mx[j]=(int)(u*SIDE);
        }
        for(int i=0;i<n;i++){
            double v=y0+(i+.5)*(y1-y0)/n;
            double y=clamp(v*h-.5,h-1);
            int top=(int)y*w, bottom=top+(y<h-1?w:0), my=(int)(v*SIDE)*SIDE;
            float fy=(float)(y-(int)y);
            for(int j=0;j<n;j++){
                int a=px[top+left[j]], b=px[top+right[j]], c=px[bottom+left[j]], d=px[bottom+right[j]];
                float f=fx[j];
                int k=i*n+j;
                for(int channel=0;channel<3;channel++){
                    int shift=16-8*channel;
                    float value=(((a>>>shift)&255)*(1-f)+((b>>>shift)&255)*f)*(1-fy)
                               +(((c>>>shift)&255)*(1-f)+((d>>>shift)&255)*f)*fy;
                    if(nhwc)out[3*k+channel]=value/127.5f-1f;
                    else out[channel*D+k]=value/255f;
                }
                if(!nhwc)out[3*D+k]=(mask[my+mx[j]]&255)/255f;
            }
        }
        return out;
    }

    private static float rgb(int[] px,int w,int h,double u,double v,int shift) {
        double x = clamp(u*w-.5,w-1), y = clamp(v*h-.5,h-1);
        int p = (int)y * w + (int)x, dx = x < w-1 ? 1 : 0, dy = y < h-1 ? w : 0;
        float fx = (float)(x-(int)x), fy = (float)(y-(int)y);
        return (((px[p]>>>shift)&255)*(1-fx) + ((px[p+dx]>>>shift)&255)*fx)*(1-fy)
             + (((px[p+dy]>>>shift)&255)*(1-fx) + ((px[p+dy+dx]>>>shift)&255)*fx)*fy;
    }

    private static double clamp(double d,int max) { return Math.max(0,Math.min(max,d)); }

    /** A catalog match alone is not ownership. Require separate foreground components with
     * disjoint horizontal extents, each carrying exactly one face, and a clear background gutter.
     * Work on the private softmax buffer. A merged arm, uncertain strip or missed face vetoes it. */
    static boolean isolate(float[] p, List<float[]> eyes, int chosen, int w, int h) throws IOException {
        if (p.length!=6*N || chosen<0 || chosen>=eyes.size() || eyes.size()>=16) return false;
        byte[] map=new byte[N];
        int[] seeds=new int[eyes.size()], hits=new int[eyes.size()];
        for (float[] eye: eyes) if (!validEye(eye,w,h)) return false;
        for (int i=0;i<N;i++) {
            int k=i*6;
            validate(p,k);
            if (p[k]<.80f) map[i]=1;
            if (p[k+3]<=.55f) continue;
            int owner=-1;
            for (int j=0;j<eyes.size();j++) {
                float[] eye=eyes.get(j);
                float x=((i%SIDE+.5f)*w/SIDE-eye[0])/eye[2];
                float y=((i/SIDE+.5f)*h/SIDE-eye[1])/eye[2];
                if (Math.abs(x)>1.95f || y< -2.25f || y>2.6f) continue;
                if (owner!=-1) return false;
                owner=j;
                if (Math.abs(x)<1.1f && Math.abs(y)<1f) {hits[j]++;seeds[j]=i;}
            }
            if (owner==-1) return false;
        }
        int[] stack=new int[N];
        byte[] keep=new byte[N];
        int left=SIDE,right=-1;
        for(int n=0;n<eyes.size();n++) {
            int j=(chosen+n)%eyes.size();
            if (hits[j]<24 || map[seeds[j]]!=1) return false;
            int count=flood(map,seeds[j],stack);
            int l=SIDE,r=-1;
            for (int k=0;k<count;k++) {
                int i=stack[k];
                l=Math.min(l,i%SIDE);r=Math.max(r,i%SIDE);
                if (n==0) keep[i]=1;
            }
            if (n==0) { left=l;right=r; }
            else if (l<=right+3 && r>=left-3) return false;
        }
        for (int i=0;i<N;i++) {
            if (map[i]==1 && flood(map,i,stack)>=180) return false;
            if (keep[i]==0) {
                Arrays.fill(p,i*6,i*6+6,0);
                p[i*6]=1;
            }
        }
        return true;
    }


    /** Strict per-person ownership for the reference-conditioned model. Validate the
     * selected component independently. Two other people touching away from it must
     * neither veto this person nor become evidence that either is separately safe. */
    static boolean isolate257(float[] p,List<float[]> eyes,int chosen,int w,int h,int[] range)throws IOException{
        if(p.length!=6*N || chosen<0 || chosen>=eyes.size() || eyes.size()>=16)return false;
        for(float[] eye:eyes)if(!validEye(eye,w,h))return false;
        float[] eye=eyes.get(chosen);
        byte[] fg=new byte[N];
        int seed=-1;
        for(int i=0;i<N;i++){
            int k=i*6;
            validate(p,k);
            if(p[k]<.80f)fg[i]=1;
            if(p[k+3]>.55f && Math.abs((i%SIDE+.5)*w/SIDE-eye[0])<1.1*eye[2]
                    && Math.abs((i/SIDE+.5)*h/SIDE-eye[1])<eye[2])seed=i;
        }
        if(seed<0||fg[seed]!=1)return false;
        int[] stack=new int[N];
        int size=flood(fg,seed,stack),left=SIDE,right=-1,hits=0;
        for(int j=0;j<size;j++){
            int i=stack[j];
            left=Math.min(left,i%SIDE);right=Math.max(right,i%SIDE);
            if(p[i*6+3]<=.55f)continue;
            double sx=(i%SIDE+.5)*w/SIDE,sy=(i/SIDE+.5)*h/SIDE;
            double x=(sx-eye[0])/eye[2],y=(sy-eye[1])/eye[2];
            // An ambiguous or unaccounted-for face on this component vetoes all its skin.
            if(Math.abs(x)>1.95 || y< -2.25 || y>2.6)return false;
            for(int k=0;k<eyes.size();k++)if(k!=chosen){
                float[] g=eyes.get(k);
                double dx=(sx-g[0])/g[2],dy=(sy-g[1])/g[2];
                if(Math.abs(dx)<=1.95 && dy>=-2.25 && dy<=2.6)return false;
            }
            if(Math.abs(x)<1.1 && Math.abs(y)<1)hits++;
        }
        if(hits<24)return false;
        // All raw eyes veto, even if their own face has no reliable skin or was
        // excluded by the user. Demand a real background gutter, never split by distance.
        for(int k=0;k<eyes.size();k++)if(k!=chosen){
            float[] g=eyes.get(k);
            if((g[0]+1.1*g[2])*SIDE/w>=left-3 && (g[0]-1.1*g[2])*SIDE/w<right+4)return false;
        }
        for(int i=0;i<N;i++)if(fg[i]==1){
            int x=i%SIDE;
            if(x>=left-3&&x<=right+3)return false;
        }
        for(int i=0;i<N;i++)if(fg[i]!=2){
            Arrays.fill(p,6*i,6*i+6,0f);p[6*i]=1f;
        }
        range[0]=left;range[1]=right+1;
        return true;
    }

    private static boolean validEye(float[] eye,int w,int h) {
        return eye.length==4 && Float.isFinite(eye[0]+eye[1]+eye[2]+eye[3])
                && eye[0]>=0 && eye[1]>=0 && eye[0]<w && eye[1]<h
                && eye[2]>=8 && eye[2]<=.5*Math.min(w,h) && eye[3]>=.9f && eye[3]<=1f;
    }

    private static void validate(float[] p,int k) throws IOException {
        float total=0;
        for (int c=0;c<6;c++) {
            float score=p[k+c];
            if (!(score>=0 && score<=1)) throw new IOException("invalid class confidence");
            total+=score;
        }
        if (Math.abs(total-1f)>.001f) throw new IOException("invalid class sum");
    }

    /** Local reference, never a fixed skin-tone range. Median rejects narrow occlusions
     * inside a coarse semantic cell without penalizing a uniformly dark or backlit subject. */
    static byte[] reference(int[] px,int w,int h,byte[] support) {
        byte[] ref=new byte[3*N];
        int[] samples=new int[9];
        for (int i=0;i<N;i++) if (support[i]!=0) {
            for(int c=0;c<3;c++) {
                int n=0;
                for(int y=-1;y<=1;y++) for(int x=-1;x<=1;x++) {
                    int j=i+y*SIDE+x;
                    if (j<0 || j>=N || support[j]==0) continue;
                    double u=(j%SIDE+.5)/SIDE,v=(j/SIDE+.5)/SIDE;
                    samples[n++]=Math.round(rgb(px,w,h,u,v,16-8*c));
                }
                Arrays.sort(samples,0,n);
                ref[i*3+c]=(byte)samples[n/2];
            }
        }
        return ref;
    }

    static float confidence(byte[] ref,int i,byte[] data,int z) {
        int dr=(data[z]&255)-(ref[3*i]&255);
        int dg=(data[z+1]&255)-(ref[3*i+1]&255);
        int db=(data[z+2]&255)-(ref[3*i+2]&255);
        int light=Math.abs((dr+2*dg+db)/4);
        int chroma=Math.max(Math.abs(dr-dg),Math.abs(db-dg));
        return Math.max(0f,Math.min(1f,Math.min((48-light)/24f,(32-chroma)/16f)));
    }

    /** Fail closed on a second face island, detached subject, missing face support or tiny target.
     * A low-confidence gap never becomes permission through interpolation. */
    static byte[] permitted(float[] p, float[] eye, int w, int h) throws IOException {
        if (p.length != 6*N) throw new IOException("unexpected six-class output");
        if (!validEye(eye,w,h)) return null;
        byte[] subject = new byte[N], permitted = new byte[N];
        int faceHits = 0, primary = -1;
        for (int i = 0; i < N; i++) {
            int k = i*6;
            validate(p,k);
            float x = ((i%SIDE+.5f)*w/SIDE-eye[0])/eye[2];
            float y = ((i/SIDE+.5f)*h/SIDE-eye[1])/eye[2];
            if (p[k]<.25f) subject[i]=1;
            if (p[k+3]>.55f) {
                if (Math.abs(x)>1.95f || y < -2.25f || y>2.6f) return null;
                if (Math.abs(x)<1.1f && Math.abs(y)<1f && subject[i]!=0) {
                    faceHits++;
                    primary=i;
                }
            }
            // Even when the segmenter mislabels a bald scalp, nothing above this line can pass.
            if (y>1.28f && p[k+2]>.90f && p[k+3]<.025f && p[k+1]<.04f
                    && p[k]<.04f && p[k+4]<.06f && p[k+5]<.04f) permitted[i]=1;
        }
        if (primary<0 || faceHits<24) return null;
        int[] stack = new int[N];
        flood(subject,primary,stack);
        // Two-pixel erosion in model coordinates. Afterwards distance affects only the model input.
        for (int i = 0; i < N; i++) if (subject[i]!=2) permitted[i]=0;
        for (int i=0;i<N;i++) if (subject[i]==1 && flood(subject,i,stack)>=180) return null;
        byte[] alpha = new byte[N];
        for (int y=2;y<SIDE-2;y++) for (int x=2;x<SIDE-2;x++) {
            int i=y*SIDE+x;
            if (permitted[i]==0) continue;
            int d=5;
            for(int dy=-4;dy<=4;dy++) for(int dx=-4;dx<=4;dx++) {
                if (x+dx<0 || x+dx>=SIDE || y+dy<0 || y+dy>=SIDE || permitted[i+dy*SIDE+dx]==0)
                    d=Math.min(d,Math.max(Math.abs(dx),Math.abs(dy)));
            }
            if (d>2) alpha[i]=(byte)Math.round(p[i*6+2]*(d-2)*85);
        }
        for (int i=0;i<N;i++) permitted[i]=(byte)(alpha[i]!=0 ? 1:0);
        int accepted=0;
        for (int i=0;i<N;i++) if (permitted[i]==1) {
            int count=flood(permitted,i,stack);
            if (count<24) for (int j=0;j<count;j++) alpha[stack[j]]=0;
            else accepted+=count;
        }
        return accepted>=64 ? alpha : null;
    }

    private static int flood(byte[] map, int first, int[] q) {
        q[0]=first; map[first]=2; int n=1;
        for(int pos=0;pos<n;pos++) {
            int i=q[pos], x=i%SIDE;
            if (x>0 && map[i-1]==1) {q[n++]=i-1;map[i-1]=2;}
            if (x<SIDE-1 && map[i+1]==1) {q[n++]=i+1;map[i+1]=2;}
            if (i>=SIDE && map[i-SIDE]==1) {q[n++]=i-SIDE;map[i-SIDE]=2;}
            if (i<N-SIDE && map[i+SIDE]==1) {q[n++]=i+SIDE;map[i+SIDE]=2;}
        }
        return n;
    }

    static final class Window {
        final double x0,y0,x1,y1;
        Window(byte[] mask,int w,int h) {
            int l=SIDE,t=SIDE,r=0,b=0;
            for(int i=0;i<N;i++) if(mask[i]!=0) {
                l=Math.min(l,i%SIDE);r=Math.max(r,i%SIDE+1);
                t=Math.min(t,i/SIDE);b=Math.max(b,i/SIDE+1);
            }
            if(r<=l || b<=t) throw new IllegalArgumentException("empty body");
            double side=1.12*Math.max((r-l)*w,(b-t)*h);
            x0=Math.max(0,((r+l)-side/w)/(2*SIDE));x1=Math.min(1,((r+l)+side/w)/(2*SIDE));
            y0=Math.max(0,((b+t)-side/h)/(2*SIDE));y1=Math.min(1,((b+t)+side/h)/(2*SIDE));
        }

        float[] input(int[] argb,int w,int h,byte[] mask) {
            return pack215(argb,w,h,mask,x0,y0,x1,y1);
        }
    }

    static final int B=512,D=B*B;
    static short[] delta(float[] input,float[] output) throws IOException {
        if (input.length!=4*D || output.length!=3*D) throw new IOException("body output shape");
        short[] q=new short[3*D];
        for (int i=0;i<q.length;i++) {
            float v=output[i]-input[i];
            if(!Float.isFinite(v)) throw new IOException("body nonfinite");
            if(input[3*D+(i%D)]>0) q[i]=(short)Math.round(Math.max(-1f,Math.min(1f,v))*32640);
        }
        return q;
    }
}

