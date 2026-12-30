package org.nlink.portrait;
import android.graphics.*;import android.os.SystemClock;import java.io.*;import java.security.*;import java.util.*;import java.util.zip.*;import org.json.*;
/** EXIF-upright original-resolution region source. CPU/RGB and output memory bounded by tile/strip; prepared deltas sparse in face ROIs. */
public final class NativePhoto {
 public interface Source{int width();int height();Bitmap read(Rect q)throws Exception;}
 /** A short or rescaled read invalidates both neutral sampling and guard coordinates. */
 static Bitmap exactRegion52(Bitmap image,Rect requested)throws IOException{
    if(image==null)throw new IOException("missing original region");
    if(image.getWidth()!=requested.width()||image.getHeight()!=requested.height()){
        image.recycle();
        throw new IOException("original region extent mismatch");
    }
    return image;
 }
 public static final class Jpeg implements Source,Closeable{final BitmapRegionDecoder jpeg; public Jpeg(InputStream in)throws IOException{jpeg=BitmapRegionDecoder.newInstance(in,false);if(jpeg==null)throw new IOException("no region decoder");}public int width(){return jpeg.getWidth();}public int height(){return jpeg.getHeight();}public Bitmap read(Rect r)throws IOException{BitmapFactory.Options o=new BitmapFactory.Options();o.inPreferredConfig=Bitmap.Config.ARGB_8888;o.inPreferredColorSpace=ColorSpace.get(ColorSpace.Named.SRGB);return exactRegion52(jpeg.decodeRegion(r,o),r);}public void close(){jpeg.recycle();}}
 /** Integer pixel mapping, unlike editing a re-encoded proxy. Values 0/missing are accepted as the Android no-orientation case. */
 public static final class Upright implements Source{final Source raw;final int orientation,w,h;public Upright(Source r,int o){raw=r;orientation=o==0?1:o;if(orientation<1||orientation>8)throw new IllegalArgumentException("invalid orientation "+o);w=r.width();h=r.height();}public int width(){return orientation<5?w:h;}public int height(){return orientation<5?h:w;}
 int rx(int x,int y){switch(orientation){case 2:case 3:return w-1-x;case 5:case 6:return y;case 7:case 8:return w-1-y;default:return x;}}int ry(int x,int y){switch(orientation){case 3:case 4:return h-1-y;case 5:case 8:return x;case 6:case 7:return h-1-x;default:return y;}}
 public Bitmap read(Rect u)throws Exception{if(orientation==1)return exactRegion52(raw.read(u),u);int x1=rx(u.left,u.top),y1=ry(u.left,u.top),x2=rx(u.right-1,u.bottom-1),y2=ry(u.right-1,u.bottom-1);Rect r=new Rect(Math.min(x1,x2),Math.min(y1,y2),Math.max(x1,x2)+1,Math.max(y1,y2)+1);Bitmap b=exactRegion52(raw.read(r),r);int[] a;try{a=Faces.pixels(b);}finally{b.recycle();}int[] d=new int[u.width()*u.height()];for(int y=u.top;y<u.bottom;y++)for(int x=u.left;x<u.right;x++)d[(y-u.top)*u.width()+x-u.left]=a[(ry(x,y)-r.top)*r.width()+rx(x,y)-r.left];return Bitmap.createBitmap(d,u.width(),u.height(),Bitmap.Config.ARGB_8888);}}
 public static final class Slice{Rect r;short[] d;int id;Slice(Rect rect,short[] delta,int face){r=rect;d=delta;id=face;}}
 public static final class Field{final ArrayList<Slice> pieces=new ArrayList<>();public int calls,core=672,halo=80; public long ms,bytes;}
 static float mask(Faces.Region f,int x,int y,int w,int h,int dw,int dh){float fx=(x+.5f)*dw/w-.5f,fy=(y+.5f)*dh/h-.5f;Rect r=f.rect;if(fx<r.left||fx>r.right-1||fy<r.top||fy>r.bottom-1)return 0f;int ix=(int)fx,iy=(int)fy;float u=fx-ix,v=fy-iy;int a=(iy-r.top)*r.width()+ix-r.left,b=ix+1<r.right?a+1:a,k=iy+1<r.bottom?r.width():0;return(((f.alpha[a]&255)*(1-u)+(f.alpha[b]&255)*u)*(1-v)+((f.alpha[a+k]&255)*(1-u)+(f.alpha[b+k]&255)*u)*v)/255f;}
 static Rect up(Rect r,int w,int h,int dw,int dh){return new Rect(Math.max(0,(int)Math.floor((double)r.left*w/dw)),Math.max(0,(int)Math.floor((double)r.top*h/dh)),Math.min(w,(int)Math.ceil((double)r.right*w/dw)),Math.min(h,(int)Math.ceil((double)r.bottom*h/dh)));}
 public static Field prepare(Source src,int dw,int dh,List<Faces.Region> faces,OrtOps o,String alg,int shift,Faces.Stop stop)throws Exception{return prepare(src,dw,dh,faces,o,alg,shift,80,stop);}
 public static Field prepare(Source src,int dw,int dh,List<Faces.Region> faces,OrtOps o,String alg,int shift,int halo,Faces.Stop stop)throws Exception{
 if(halo<16||halo>240||halo%16!=0)throw new IllegalArgumentException("unaligned halo");if(!alg.equals("textured")&&!alg.equals("neutral_gray"))throw new IllegalArgumentException("native tile accepts smoother models");final int W=src.width(),H=src.height(),edge=832,core=edge-2*halo,S=edge*edge;long start=SystemClock.elapsedRealtime();Field f=new Field();f.core=core;f.halo=halo;
 SmoothPlan49<Faces.Region> plan=new SmoothPlan49<>(halo,shift);
 for(Faces.Region face:faces){
    Rect rr=up(face.rect,W,H,dw,dh);
    plan.add(face,rr.left,rr.top,rr.right,rr.bottom,(x,y)->mask(face,x,y,W,H,dw,dh)>0,stop);
 }
 o.counter(alg+"NativeSharedTileSavings49",plan.savedRuns());
 float[] tileInput=null;
 for(SmoothPlan49.Tile<Faces.Region> tile:plan.tiles()){
    Faces.check(stop);
    int ox=tile.x-halo,oy=tile.y-halo;
    Rect read=new Rect(Math.max(0,ox),Math.max(0,oy),Math.min(W,ox+edge),Math.min(H,oy+edge));
    Bitmap bm=exactRegion52(src.read(read),read);
    float[] in;
    try{
        Faces.check(stop);
        in=tileInput=TexturedTile832.sample(Faces.pixels(bm),read.width(),read.height(),ox-read.left,oy-read.top,tileInput);
    }finally{bm.recycle();}
    Faces.check(stop);
    float[] out=o.forward(alg,in,edge,3,stop);
    f.calls++;
    Faces.check(stop);
    if(out.length!=3*S)throw new IOException("bad model shape");
    // Parts on a tile retain face order for equal-magnitude ties. Cores never overlap.
    for(SmoothPlan49.Part<Faces.Region> part:tile.parts){
        Faces.Region face=part.target;
        Rect q=new Rect(part.left,part.top,part.right,part.bottom);
        short[] d=new short[q.width()*q.height()*3];
        for(int yy=q.top;yy<q.bottom;yy++){
            if(((yy-q.top)&15)==0)Faces.check(stop);
            for(int xx=q.left;xx<q.right;xx++){
                float a=mask(face,xx,yy,W,H,dw,dh);
                if(a==0)continue;
                int dst=((yy-q.top)*q.width()+xx-q.left)*3,p=(yy-oy)*edge+xx-ox;
                for(int c=0;c<3;c++)
                    d[dst+c]=PortraitCore.quant((Math.max(0,Math.min(1,out[p+c*S]))-in[p+c*S])*255*a);
            }
        }
        f.pieces.add(new Slice(q,d,face.id));
        f.bytes+=2L*d.length;
    }
 }
 Faces.check(stop);
 f.ms=SystemClock.elapsedRealtime()-start;return f;}
 public static boolean intersectsRows49(Field f,int top,int bottom){
    for(Slice a:f.pieces)if(a.r.top<bottom&&top<a.r.bottom)return true;
    return false;
 }
 public static void render(int[] pixels,Rect plane,Field f,float pct){
    render(pixels,plane,f,pct,null);
 }
 /** Opaque original SDR bands. Merge equal-magnitude ties in original face order.
  * At most six scratch bytes per column, independent of band height. */
 public static void render(int[] pixels,Rect plane,Field f,float pct,Runnable checkpoint){
    if(pct==0)return;
    int width=plane.width();
    if(width<=0||plane.height()<=0||(long)width*plane.height()!=pixels.length)
        throw new IllegalArgumentException("original band extent");
    short[] row=null;
    for(int y=plane.top;y<plane.bottom;y++){
        if(checkpoint!=null&&((y-plane.top)&15)==0)checkpoint.run();
        int l=plane.right,r=plane.left;
        for(Slice a:f.pieces){
            Rect box=a.r;
            if(y<box.top||y>=box.bottom)continue;
            int left=Math.max(plane.left,box.left),right=Math.min(plane.right,box.right);
            if(left>=right)continue;
            if(row==null)row=new short[width*3];
            l=Math.min(l,left);r=Math.max(r,right);
            int src=((y-box.top)*box.width()+left-box.left)*3;
            int dst=(left-plane.left)*3;
            for(int end=dst+3*(right-left);dst<end;dst++,src++)
                if(Math.abs(a.d[src])>Math.abs(row[dst]))row[dst]=a.d[src];
        }
        if(l>=r)continue;
        for(int x=l;x<r;x++){
            int k=3*(x-plane.left);
            if((row[k]|row[k+1]|row[k+2])==0)continue;
            int i=(y-plane.top)*width+x-plane.left,pi=pixels[i],v=0xff000000;
            for(int c=0;c<3;c++){
                int sh=16-c*8;
                v|=Faces.clip(Math.round(((pi>>sh)&255)+row[k+c]*pct/12800f),0,255)<<sh;
            }
            pixels[i]=v;
        }
        Arrays.fill(row,3*(l-plane.left),3*(r-plane.left),(short)0);
    }
    if(checkpoint!=null)checkpoint.run();
 }
 public static JSONObject seam(Source src,Field a,Field b,Faces.Stop stop)throws Exception{long[] count=new long[2],sum=new long[2],diff=new long[2];int[] max=new int[2];int w=src.width(),h=src.height();for(int top=0;top<h;top+=64){Faces.check(stop);Rect q=new Rect(0,top,w,Math.min(h,top+64));Bitmap img=src.read(q);int[] org=Faces.pixels(img);img.recycle();int[] pa=org.clone(),pb=org.clone();render(pa,q,a,100);render(pb,q,b,100);for(int i=0;i<pa.length;i++){if(pa[i]==org[i]&&pb[i]==org[i])continue;int x=i%w,y=top+i/w,rx=x%a.core,ry=y%a.core;int ix=(rx<8||rx>=a.core-8||ry<8||ry>=a.core-8)?1:0;int err=0;for(int c=0;c<3;c++){int z=Math.abs((pa[i]>>(8*c)&255)-(pb[i]>>(8*c)&255));sum[ix]+=z;err=Math.max(err,z);}count[ix]++;if(err>0)diff[ix]++;max[ix]=Math.max(max[ix],err);}}
 return new JSONObject().put("gridShift",96).put("radiusAroundBaseGridPixels",8).put("population","union of pixels changed by either correction").put("interiorPixels",count[0]).put("interiorDifferent",diff[0]).put("interiorMax",max[0]).put("interiorMAE",count[0]>0?sum[0]/(3.0*count[0]):0).put("seamPixels",count[1]).put("seamDifferent",diff[1]).put("seamMax",max[1]).put("seamMAE",count[1]>0?sum[1]/(3.0*count[1]):0);}
 static String hex(byte[] x){StringBuilder s=new StringBuilder();for(byte v:x)s.append(String.format(Locale.US,"%02x",v&255));return s.toString();}
 static void chunk(DataOutputStream f,String kind,byte[] b,int len)throws IOException{byte[] k=kind.getBytes("US-ASCII");CRC32 crc=new CRC32();crc.update(k);crc.update(b,0,len);f.writeInt(len);f.write(k);f.write(b,0,len);f.writeInt((int)crc.getValue());}
 static class Png implements Closeable{final DataOutputStream f;final Deflater z=new Deflater(2);final byte[] buf=new byte[65536];Png(File p,int w,int h)throws IOException{f=new DataOutputStream(new BufferedOutputStream(new FileOutputStream(p)));f.writeLong(0x89504e470d0a1a0aL);ByteArrayOutputStream b=new ByteArrayOutputStream();DataOutputStream v=new DataOutputStream(b);v.writeInt(w);v.writeInt(h);v.write(new byte[]{8,2,0,0,0});chunk(f,"IHDR",b.toByteArray(),13);chunk(f,"sRGB",new byte[]{0},1);}void row(byte[] b)throws IOException{z.setInput(b);while(!z.needsInput()){int n=z.deflate(buf);if(n>0)chunk(f,"IDAT",buf,n);}} public void close()throws IOException{try{z.finish();while(!z.finished()){int n=z.deflate(buf);if(n>0)chunk(f,"IDAT",buf,n);}chunk(f,"IEND",buf,0);}finally{z.end();f.close();}}}
 public static JSONObject export(Source src,Field f,int pct,int band,File dest,Faces.Stop stop)throws Exception{int w=src.width(),h=src.height();long start=SystemClock.elapsedRealtime(),changed=0;int max=0;MessageDigest orig=MessageDigest.getInstance("SHA-256"),edit=MessageDigest.getInstance("SHA-256");Png enc=dest==null?null:new Png(dest,w,h);byte[] a=new byte[1+3*w],b=new byte[1+3*w];try{for(int y=0;y<h;y+=band){Faces.check(stop);Rect r=new Rect(0,y,w,Math.min(y+band,h));Bitmap bm=src.read(r);int[] input=Faces.pixels(bm);bm.recycle();int[] output=input.clone();render(output,r,f,pct);for(int j=0;j<r.height();j++){for(int x=0;x<w;x++){int k=j*w+x,pi=input[k],po=output[k];if(pi!=po)changed++;for(int c=0;c<3;c++){int sh=16-c*8,vi=pi>>sh&255,vo=po>>sh&255;a[x*3+c+1]=(byte)vi;b[x*3+c+1]=(byte)vo;max=Math.max(max,Math.abs(vo-vi));}}orig.update(a,1,3*w);edit.update(b,1,3*w);if(enc!=null)enc.row(b);}}}finally{if(enc!=null)enc.close();}return new JSONObject().put("width",w).put("height",h).put("rowBand",band).put("inputRgbSha",hex(orig.digest())).put("outputRgbSha",hex(edit.digest())).put("changedPixels",changed).put("maxChannel",max).put("exportMs",SystemClock.elapsedRealtime()-start);}
}