package org.nlink.portrait;

/** Experimental SDR-only pre-Q7 correction. One token per neutral source, orientation,
 * model generation and face. Callers must never deserialize or re-use a token.
 * Operates on upright ROI samples. No color, model inputs, or bitmap are retained. */
final class PortraitBalance186 {
    private PortraitBalance186() {}
    static final class Ticket {
        private final int faceCount;
        Ticket(int count) { if(count<1||count>16) throw new IllegalArgumentException();faceCount=count; }
    }
    static final class FaceMean {
        private final Ticket ticket;
        private final double r,g,b;
        private FaceMean(Ticket t,double r,double g,double b){ticket=t;this.r=r;this.g=g;this.b=b;}
    }
    static final class Offset {
        final float r,g,b;
        private Offset(double[] v){r=(float)v[0];g=(float)v[1];b=(float)v[2];}
    }
    // unsigned RGB and signed delta are in [0,255] code units; alpha is the final
    // spatial permission, before the user's strength. Return null on insufficient evidence.
    private static double[] mean(byte[] src,byte[] alpha,float[] delta,int min) {
        if(src==null||alpha==null||alpha.length>4*1024*1024||
                src.length!=alpha.length*3||delta!=null&&delta.length!=src.length) throw new IllegalArgumentException();
        double[] sums=new double[6]; double weight=0;
        for(int i=0;i<alpha.length;i++){
            int a=alpha[i]&255;if(a==0)continue;
            weight+=a;
            for(int c=0;c<3;c++){
                int j=i*3+c;
                sums[c]+=(src[j]&255)*a;
                if(delta!=null){
                    float d=delta[j];if(!Float.isFinite(d)||Math.abs(d)>255f)throw new IllegalArgumentException();
                    sums[3+c]+=d*a;
                }
            }
        }
        if(weight<255.0*min)return null;
        for(int c=0;c<6;c++)sums[c]/=weight;
        return sums;
    }
    static FaceMean reference(Ticket t,byte[] src,byte[] support) {
        if(t==null||t.faceCount!=1)return null;
        double[] s=mean(src,support,null,128);
        if(s==null)return null;
        double y=luma(s[0],s[1],s[2]);
        if(y<24||y>236)return null;
        return new FaceMean(t,s[0],s[1],s[2]);
    }
    static boolean accepts(Ticket t,FaceMean ref){return t!=null&&ref!=null&&ref.ticket==t&&t.faceCount==1;}
    private static double luma(double r,double g,double b){return .299*r+.587*g+.114*b;}
    static Offset face(byte[] src,byte[] support,float[] delta) {
        double[] s=mean(src,support,delta,128); if(s==null)return null;
        return new Offset(new double[]{-s[3],-s[4],-s[5]});
    }
    // Explicit pairing only. Neck support is a subset of the permitted body pixels.
    // The correction projects a small component toward the face in opponent color;
    // it cannot whiten the body or borrow an arbitrary neighboring face.
    static Offset body(Ticket t,FaceMean ref,byte[] src,byte[] permitted,byte[] neck,float[] delta) {
        if(!accepts(t,ref))return null;
        if(permitted.length!=neck.length)throw new IllegalArgumentException();
        for(int i=0;i<neck.length;i++)if((neck[i]&255)>(permitted[i]&255))throw new IllegalArgumentException();
        double[] s=mean(src,neck,delta,48);if(s==null)return null;
        double y=luma(s[0],s[1],s[2]),yf=luma(ref.r,ref.g,ref.b);
        if(y<24||y>236||Math.abs(y-yf)>64)return null;
        double[] v={ref.r-s[0]-(yf-y),ref.g-s[1]-(yf-y),ref.b-s[2]-(yf-y)};
        double max=Math.max(Math.abs(v[0]),Math.max(Math.abs(v[1]),Math.abs(v[2])));
        if(max>36)return null;
        double step=Math.min(.2,3.0/Math.max(1e-6,max));
        for(int i=0;i<3;i++)v[i]=v[i]*step-s[3+i];
        return new Offset(v);
    }
}
