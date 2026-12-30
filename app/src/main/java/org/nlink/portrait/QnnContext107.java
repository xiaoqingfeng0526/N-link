package org.nlink.portrait;

import android.content.Context;
import android.os.Build;
import ai.onnxruntime.*;
import com.nikonlink.app.BuildConfig;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Instrumentation only. No source pictures, prepared fields, active sessions, or application model files here. */
public final class QnnContext107 {
    static final String NAME="model_ctx.onnx";
    static final long MAX=192L*1024*1024;
    static final String CONTRACT="context107-v1\nQNN EP libQnnHtp.so 2.42.0\nFP16=1 offload_graph_io_quantization=0 disable_cpu_ep_fallback=1 intra=2 inter=1 arena=0 memoryPattern=0 embed=1\n";
    static final class Miss extends IOException {
        Miss(Exception cause){super("context refused: "+cause.getMessage(),cause);}
    }
    private final File home;
    private final String id,mode;
    private final LinkedHashMap<String,String> report=new LinkedHashMap<>();
    private File staging,entry,profile;
    private String key;
    private boolean attempted;
    private static String runtime;
    private static final String[] LIBS={"libonnxruntime.so","libonnxruntime4j_jni.so","libQnnHtp.so","libQnnSystem.so","libQnnHtpPrepare.so","libQnnHtpV81Skel.so","libQnnHtpV81Stub.so"};
    private static void require(boolean x,String reason)throws IOException{if(!x)throw new IOException(reason);}
    private static byte[] utf(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static String hex(byte[] bytes){
        StringBuilder b=new StringBuilder(2*bytes.length);
        for(byte x:bytes)b.append(Character.forDigit((x>>>4)&15,16)).append(Character.forDigit(x&15,16));
        return b.toString();
    }
    static String sha(String s)throws IOException{
        try{return hex(MessageDigest.getInstance("SHA-256").digest(utf(s)));}
        catch(NoSuchAlgorithmException e){throw new IOException(e);}
    }
    private static synchronized String runtime(Context base)throws Exception {
        if(runtime!=null)return runtime;
        require(Build.VERSION.SDK_INT>=31,"SoC identity unavailable");
        String soc=Build.SOC_MODEL;
        require(soc!=null&&soc.toUpperCase(Locale.ROOT).contains("SM8850"),"unqualified DSP: "+soc);
        StringBuilder b=new StringBuilder(CONTRACT).append("ORT=").append(OrtEnvironment.getEnvironment().getVersion())
           .append("\nSOC=").append(Build.SOC_MANUFACTURER).append('/').append(soc)
           .append(" DSP=V81 ").append(Build.HARDWARE).append(' ').append(Build.MODEL)
           .append("\nbuild=").append(Build.FINGERPRINT).append('\n');
        File libs=new File(base.getApplicationInfo().nativeLibraryDir);
        for(String n:LIBS)b.append(n).append('=').append(OrtOps.hash(new File(libs,n))).append('\n');
        runtime=b.toString();return runtime;
    }
    private static File child(File dir,String name)throws IOException{
        File f=new File(dir,name);
        require(!Files.isSymbolicLink(f.toPath())&&f.getCanonicalFile().equals(f)&&dir.equals(f.getParentFile()),"unexpected private path");
        return f;
    }
    static void save(File f,String s)throws IOException{
        require(f.createNewFile(),"sidecar already exists");
        try(FileOutputStream out=new FileOutputStream(f)){out.write(utf(s));out.getFD().sync();}
    }
    static String read(File f)throws IOException{
        require(f.isFile()&&f.length()>0&&f.length()<=4096,"sidecar missing or wrong size");
        try(DataInputStream input=new DataInputStream(new FileInputStream(f))){
            byte[] b=new byte[(int)f.length()];input.readFully(b);require(input.read()==-1,"changed sidecar");
            return new String(b,StandardCharsets.UTF_8);
        }
    }
    static File folder(File base,String token,boolean create)throws IOException{
        require(token!=null&&token.matches("[a-f0-9]{20}"),"token");
        File host=base.getCanonicalFile();
        require(host.isDirectory(),"noBackupFilesDir absent");
        File d=child(host,"qnn107-"+token);
        if(!d.exists()){
            if(!create)return d;
            require(d.mkdir(),"experiment directory busy");save(child(d,"owner"),"NLink107 "+token);
        }
        require(d.isDirectory()&&read(child(d,"owner")).equals("NLink107 "+token),"not an owned experiment");
        return d;
    }
    private static File home(Context base,String token,boolean create)throws IOException{
        require(BuildConfig.DEBUG&&BuildConfig.NLINK_HTP14,"disabled");
        File root=base.getNoBackupFilesDir().getCanonicalFile();
        require(root.equals(new File(base.getDataDir().getCanonicalFile(),"no_backup")),"real no_backup required");
        return folder(root,token,create);
    }
    // Delete only the exact experimental token subtree, rejecting symlinks at every step.
    static void clean(File dir,int depth)throws IOException{
        require(depth<=3,"unexpected directory depth");
        File[] list=dir.listFiles();require(list!=null,"private directory");
        for(File f:list){
            if(depth==0&&f.getName().equals("owner"))continue;
            child(dir,f.getName());
            if(f.isDirectory())clean(f,depth+1);
            else require(f.isFile()&&f.delete(),"file cleanup failed");
        }
        if(depth==0)require(child(dir,"owner").delete(),"owner cleanup failed");
        require(dir.delete(),"directory cleanup failed");
    }
    public static void purge(Context base,String token)throws IOException{
        synchronized(Htp14.contextLock107()){
            File dir=home(base,token,false);if(dir.exists())clean(dir,0);
            require(!dir.exists(),"experiment remains");
        }
    }
    QnnContext107(Context base,String id,String mode,String token)throws Exception{
        require(Arrays.asList("build","load","profile","damage","absent").contains(mode),"mode");
        require(Arrays.asList("wrinkles_v2","body_skin_unify","blemish_multihead").contains(id),"model");
        this.id=id;this.mode=mode;
        home=home(base,token,mode.equals("build")||mode.equals("profile"));
        long t=System.nanoTime();
        String identity=runtime(base)+"model="+id+" "+OrtOps.HASH[OrtOps.id(id)]+"\nrgb_mask=1x4x512x512 FP32\n"+
             (id.equals("blemish_multihead")?"repair_and_masks=1x6x512x512":"rgb=1x3x512x512")+" FP32";
        key=sha(identity);
        report.put("identityNs",""+(System.nanoTime()-t));report.put("identity",identity);report.put("key",key);report.put("mode",mode);
        entry=child(home,"ready-"+id);
    }
    Map<String,String> details(){return new LinkedHashMap<>(report);}
    static void regular(File f)throws IOException{
        require(f.isFile()&&f.length()>0&&f.length()<=MAX,"missing context or size");
    }
    private static String seal(File f,String id)throws Exception {
        regular(f);return "NLink107\n"+id+"\n"+f.length()+"\n"+OrtOps.hash(f)+"\n";
    }
    static File verified(File entry,String key)throws Exception{
        require(entry.isDirectory(),"cache absent");
        File model=child(entry,NAME);
        String side=read(child(entry,"seal"));
        require(side.startsWith("NLink107\n"+key+"\n"),"identity mismatch");
        require(side.equals(seal(model,key)),"context SHA mismatch");
        return model;
    }
    static void damage(File entry,String key)throws Exception{
        File model=verified(entry,key);
        // Replace with a new inode of identical length, never edit an existing target in place.
        File copy=child(entry,"damaged.tmp");
        Files.copy(model.toPath(),copy.toPath());
        try(RandomAccessFile changed=new RandomAccessFile(copy,"rw")){
            long mid=changed.length()/2;changed.seek(mid);int x=changed.readUnsignedByte();
            changed.seek(mid);changed.writeByte(x^1);changed.getFD().sync();
        }
        Files.move(copy.toPath(),model.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
    }
    File configure(OrtSession.SessionOptions opts,Map<String,String> q,File original)throws Exception{
        require(!attempted,"one cold attempt per probe");attempted=true;
        long t=System.nanoTime();
        try{
            if(mode.equals("profile")){
                profile=child(home,"profile-"+id);require(profile.mkdir(),"existing profile");
                opts.enableProfiling(child(profile,"ort").getPath());
                q.put("profiling_level","detailed");
                q.put("profiling_file_path",child(profile,"htp.csv").getPath());
                return original;
            }
            if(mode.equals("build")){
                require(!entry.exists(),"do not overwrite prior context");
                staging=child(home,"pending-"+id);
                require(staging.mkdir(),"existing partial build");
                opts.addConfigEntry("ep.context_enable","1");
                opts.addConfigEntry("ep.context_file_path",child(staging,NAME).getPath());
                opts.addConfigEntry("ep.context_embed_mode","1");
                return original;
            }
            if(mode.equals("damage")){damage(entry,key);report.put("injection","same-length bit flip");}
            if(mode.equals("absent")){
                File target=child(entry,NAME);
                require(target.isFile()&&target.delete(),"missing delete fixture");
                report.put("injection","deleted");
            }
            opts.addConfigEntry("ep.context_enable","0");
            try{
                File result=verified(entry,key);
                require(mode.equals("load"),"fault was not rejected");
                describe(result);
                report.put("validated","true");
                return result;
            }catch(Exception e){report.put("refused",e.toString());throw new Miss(e);}
        }finally{report.put("cacheBeforeNs",""+(System.nanoTime()-t));}
    }
    void profile(OrtSession ses)throws Exception{
        if(profile!=null){
            File ort=new File(ses.endProfiling()).getCanonicalFile();
            require(ort.getParentFile().equals(profile)&&ort.isFile(),"missing ORT profile");
            report.put("ortProfile",profile.getName()+"/"+ort.getName());report.put("ortProfileBytes",""+ort.length());
            File csv=child(profile,"htp.csv");report.put("htpCsvBytes",""+csv.length());
        }
    }
    private void describe(File f)throws Exception{
        report.put("contextBytes",""+f.length());
        String[] parts=read(child(f.getParentFile(),"seal")).split("\n");
        report.put("contextSHA256",parts[3]);
        Info info=inspect(f);
        report.put("epSdk",info.sdk);report.put("binaries",""+info.binaries);
        report.put("qnnNodes",""+info.nodes);report.put("binaryBytes",""+info.bytes);
    }
    void complete()throws Exception{
        if(staging==null)return;
        long t=System.nanoTime();
        File model=child(staging,NAME);
        save(child(staging,"seal"),seal(model,key));
        describe(model);
        require(!entry.exists(),"existing entry");
        Files.move(staging.toPath(),entry.toPath(),StandardCopyOption.ATOMIC_MOVE);
        report.put("cacheCommitNs",""+(System.nanoTime()-t));report.put("published","true");
    }
    // Inspect the embedded QNN EPContext evidence without making another copy of the context binary.
    static final class Info{long bytes;int binaries,nodes;String sdk="";}
    static Info inspect(File f)throws IOException{
        regular(f);
        Info i=new Info();
        try(RandomAccessFile r=new RandomAccessFile(f,"r")){
            new Proto(r,i).scan(0,r.length());
        }
        require(i.nodes>0&&i.binaries==1&&i.bytes>0,"missing embedded QNN context");
        return i;
    }
    private static final class Proto{
        final RandomAccessFile in;final Info info;int remaining=20000;
        Proto(RandomAccessFile f,Info v){in=f;info=v;}
        long num()throws IOException{
            long result=0;
            for(int sh=0;sh<=63;sh+=7){int b=in.readUnsignedByte();result|=((long)(b&127))<<sh;if(b<128)return result;}
            throw new IOException("varint overflow");
        }
        String text(long n)throws IOException{
            require(n>=0&&n<=512,"long metadata");byte[] b=new byte[(int)n];in.readFully(b);return new String(b,StandardCharsets.UTF_8);
        }
        void scan(int depth,long end)throws IOException{
            String name="",s="",op="",domain="",source="";
            long payload=0,integer=-1,embed=-1;
            while(in.getFilePointer()<end){
                require(--remaining>=0,"too many fields");
                long tag=num();int field=(int)(tag>>>3),wire=(int)(tag&7);
                require(field>0,"invalid tag");
                if(wire==0){long value=num();if(depth==3&&field==3)integer=value;continue;}
                long len=wire==2?num():wire==1?8:wire==5?4:-1;
                long at=in.getFilePointer();require(len>=0&&len<=end-at,"invalid field");
                if(wire==2){
                    if(depth==0&&field==7 || depth==1&&field==1)scan(depth+1,at+len);
                    else if(depth==2){
                        if(field==4)op=text(len);
                        if(field==7)domain=text(len);
                        if(field==5){
                            attrName="";attrText="";attrNum=-1;attrSize=0;
                            scan(3,at+len);
                            if(attrName.equals("source"))source=attrText;
                            if(attrName.equals("embed_mode"))embed=attrNum;
                            if(attrName.equals("ep_sdk_version"))info.sdk=attrText;
                            if(attrName.equals("ep_cache_context")){info.bytes+=attrSize;info.binaries++;}
                        }
                    }else if(depth==3){
                        if(field==1)name=text(len);
                        if(field==4){payload=len;if(len<=512)s=text(len);}
                    }
                }
                in.seek(at+len);
            }
            require(in.getFilePointer()==end,"invalid message bounds");
            if(depth==3){attrName=name;attrText=s;attrNum=integer;attrSize=payload;}
            if(depth==2){
                require(op.equals("EPContext")&&domain.equals("com.microsoft")&&embed==1&&
                    (source.equals("QNNExecutionProvider")||source.equals("Qnn")),"unexpected non-QNN or external node "+op+" "+source);
                info.nodes++;
            }
        }
        String attrName="",attrText="";long attrNum,attrSize;
    }
}
