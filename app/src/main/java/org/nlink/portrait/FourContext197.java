package org.nlink.portrait;

import ai.onnxruntime.*;
import android.content.Context;
import android.os.Build;
import android.system.Os;
import android.system.StructStat;
import com.nikonlink.app.BuildConfig;
import java.io.*;
import java.nio.file.*;
import java.util.*;

/** One sealed EPContext per fixed model. No images, bound tensors,
 * user file names or sessions in this cache. Everything runs under Htp14's existing gate. */
final class FourContext197 {
    static final long MAX = 48L << 20;
    static final long MIN_FREE = (512L << 20) + MAX;
    static final String NAME = QnnContext107.NAME;
    private static final String[] LIBS={"libonnxruntime.so","libonnxruntime4j_jni.so","libQnnHtp.so",
        "libQnnSystem.so","libQnnHtpPrepare.so"};
    // Discover the actual installed pairs, not an SoC-to-DSP table. Vxx DSP-only
    // libraries are deliberately excluded. A lone stub/skel is not executable.
    private static final java.util.regex.Pattern PAIR255=
        java.util.regex.Pattern.compile("libQnnHtpV([1-9][0-9]*)(Stub|Skel)[.]so");
    static List<String> files255(String[] names){
        if(names==null)return Collections.emptyList();
        Set<String> found=new HashSet<>(Arrays.asList(names));
        if(!found.containsAll(Arrays.asList(LIBS)))return Collections.emptyList();
        TreeSet<String> pairs=new TreeSet<>();
        for(String name:found){
            if(name==null)continue;
            java.util.regex.Matcher match=PAIR255.matcher(name);
            if(!match.matches())continue;
            String base="libQnnHtpV"+match.group(1);
            if(!found.contains(base+"Stub.so") || !found.contains(base+"Skel.so"))
                return Collections.emptyList();
            pairs.add(name);
        }
        if(pairs.isEmpty())return Collections.emptyList();
        List<String> ordered=new ArrayList<>(Arrays.asList(LIBS));
        ordered.addAll(pairs);
        return ordered;
    }
    static String[] installed255(File lib){
        return lib.list((dir,name)->{
            if(!PAIR255.matcher(name).matches() && !Arrays.asList(LIBS).contains(name))return false;
            File f=new File(dir,name);
            return f.isFile() && f.length()>0 && !Files.isSymbolicLink(f.toPath());
        });
    }
    private static String platform255(){
        StringBuilder s=new StringBuilder("OS=").append(Build.VERSION.SDK_INT)
            .append(" security=").append(Build.VERSION.SECURITY_PATCH)
            .append(" kernel=").append(System.getProperty("os.version","")).append('\n');
        // System/vendor OTAs or a change of FastRPC implementation invalidate
        // the graph even when the marketing name and application are unchanged.
        SortedMap<String,String> partitions=new TreeMap<>();
        for(Build.Partition p:Build.getFingerprintedPartitions())
            partitions.put(p.getName(),p.getFingerprint()+"@"+p.getBuildTimeMillis());
        for(Map.Entry<String,String> item:partitions.entrySet())
            s.append(item.getKey()).append('=').append(item.getValue()).append('\n');
        for(String rpc:RPC255){
            File f=new File(rpc);
            String stamp="unavailable";
            try{
                if(f.isFile() && f.canRead()){
                    String v=version(f);
                    String hash=OrtOps.hash(f);
                    if(!v.equals(version(f)))throw new IllegalStateException("driver replaced");
                    stamp=hash;
                }
            }catch(IOException|android.system.ErrnoException|SecurityException unreadable){
                // Some vendor partitions hide binaries from applications. Partition
                // fingerprints above still identify the OS/vendor installation.
            }catch(Exception e){throw new IllegalStateException("driver identity",e);}
            s.append(rpc).append('=').append(stamp).append('\n');
        }
        return s.toString();
    }
    private static final String[] RPC255={"/vendor/lib64/libcdsprpc.so","/vendor/lib64/libadsprpc.so"};
    static boolean transport255(String vendor,String hardware,boolean rpc){
        String name=vendor==null?"":vendor.trim().toLowerCase(Locale.ROOT);
        return rpc || name.startsWith("qualcomm") || "qti".equals(name) ||
            "qcom".equals(name) || "qcom".equalsIgnoreCase(hardware);
    }
    static boolean platformEligible255(){
        if(Build.VERSION.SDK_INT<29 || !android.os.Process.is64Bit() ||
                !Arrays.asList(Build.SUPPORTED_64_BIT_ABIS).contains("arm64-v8a"))return false;
        boolean rpc=false;
        for(String name:RPC255)if(new File(name).isFile()){rpc=true;break;}
        return transport255(Build.VERSION.SDK_INT>=31?Build.SOC_MANUFACTURER:null,Build.HARDWARE,rpc);
    }
    final String id, key, stamp;
    final File root, model, home, entry, stage;
    private String pinned;
    static boolean blemish(String id) { return "blemish_multihead".equals(id); }
    static String output(String id) throws IOException {
        require(target(id));
        return blemish(id) ? "repair_and_masks" : "rgb";
    }
    static int channels(String id) throws IOException {
        require(target(id));
        return blemish(id) ? 6 : 3;
    }
    static boolean target(String id) {
        return blemish(id)||"wrinkles_v2".equals(id)||"body_skin_unify".equals(id);
    }
    static void require(boolean ok) throws IOException { if(!ok)throw new IOException("context197 refused"); }
    static File child(File dir,String name) throws IOException {
        File f=new File(dir,name);
        require(!Files.isSymbolicLink(f.toPath()) && f.getCanonicalFile().equals(f) && dir.equals(f.getParentFile()));
        return f;
    }
    private static String version(File f)throws Exception{
        StructStat s=Os.lstat(f.getAbsolutePath());
        return s.st_dev+":"+s.st_ino+":"+s.st_size+":"+s.st_ctim.tv_sec+":"+s.st_ctim.tv_nsec;
    }
    private String version() throws Exception {return version(root)+"/"+version(model);}
    static String[] identities216(Context c) throws Exception {
        require(BuildConfig.NLINK_RGB_HTP190 && platformEligible255());
        String soc=Build.VERSION.SDK_INT>=31?Build.SOC_MODEL:Build.BOARD;
        String vendor=Build.VERSION.SDK_INT>=31?Build.SOC_MANUFACTURER:Build.HARDWARE;
        OrtEnvironment env=OrtEnvironment.getEnvironment();
        require(OrtEnvironment.getAvailableProviders().contains(OrtProvider.QNN) && "1.24.3".equals(env.getVersion()));
        File lib=new File(c.getApplicationInfo().nativeLibraryDir).getCanonicalFile();
        List<String> names=files255(installed255(lib));
        require(!names.isEmpty());
        StringBuilder b=new StringBuilder("four197-v2\n").append(platform255()).append(QnnContext107.CONTRACT)
            .append("QNNExecutionProvider 1x4x512x512 rgb_mask:float -> 1x3x512x512 rgb:float\n")
            .append("ORT=").append(env.getVersion()).append(" HTP=auto ").append(vendor)
            .append('/').append(soc).append(' ').append(Build.HARDWARE).append(' ').append(Build.MODEL)
            .append(' ').append(Build.FINGERPRINT).append(' ').append(c.getPackageName()).append(' ')
            .append(c.getPackageManager().getPackageInfo(c.getPackageName(),0).getLongVersionCode())
            .append(' ').append(version(new File(c.getApplicationInfo().sourceDir))).append('\n');
        for(String n:names){
            File binary=child(lib,n);
            String stamp=version(binary);
            b.append(n).append('=').append(OrtOps.hash(binary)).append('\n');
            require(stamp.equals(version(binary)));
        }
        require(names.equals(files255(installed255(lib))));
        // Both contracts share one snapshot of the device, package and runtime.
        String system=b.toString();
        return new String[]{QnnContext107.sha(system),QnnContext107.sha(system.replace(
            "1x3x512x512 rgb:float","1x6x512x512 repair_and_masks:float"))};
    }
    FourContext197(Context ctx,String id,String runtime,boolean prepare)throws Exception{
        this(ctx.getNoBackupFilesDir().getCanonicalFile(),id,runtime,prepare);
    }
    FourContext197(File base,String id,String runtime,boolean prepare)throws Exception{
        require(target(id) && runtime.matches("[0-9a-f]{64}"));
        this.id=id;
        home=child(base,"portrait-ep197");
        require(home.isDirectory() || (prepare && home.mkdir()));
        root=child(base,"portrait-models-v01");
        model=child(root,id+".onnx");
        entry=child(home,id+"-ready");
        stage=child(home,id+"-work");
        stamp=version();
        verifySource();
        key=QnnContext107.sha(runtime+"\n"+root+"\n"+id+"\n"+OrtOps.HASH[OrtOps.id(id)]+"\n"+stamp);
        if(!prepare)pinned=read(entry);
    }
    void verifySource()throws Exception{
        require(child(root,id+".onnx").isFile() && stamp.equals(version()));
        OrtOps.verify(root,id);
        require(stamp.equals(version()));
    }
    private String read(File dir)throws Exception{
        require(child(home,dir.getName()).isDirectory());
        File f=child(dir,NAME);
        require(f.isFile()&&f.length()>0&&f.length()<=MAX);
        String prior=version(f);
        String saved=QnnContext107.read(child(dir,"seal"));
        require(saved.equals("NLink107\n"+key+"\n"+f.length()+"\n"+OrtOps.hash(f)+"\n"));
        QnnContext107.Info info=QnnContext107.inspect(f);
        require(info.nodes==1 && info.sdk.equals("v2.42.0.251225135753_193295") && prior.equals(version(f)));
        return saved;
    }
    File open()throws Exception{
        verifySource();
        require(pinned!=null && pinned.equals(read(entry)));
        return child(entry,NAME);
    }
    // Only exact files inside the explicitly owned model slots. Do not traverse unknown paths.
    private static void clear(File dir)throws Exception{
        if(!dir.exists())return;
        require(child(dir.getParentFile(),dir.getName()).isDirectory());
        File[] children=dir.listFiles();
        require(children!=null);
        for(File f:children)require((NAME.equals(f.getName())||"seal".equals(f.getName()))&&
            child(dir,f.getName()).isFile());
        for(File f:children)require(f.delete());
        require(dir.delete());
    }
    File begin()throws Exception{
        clear(stage);
        require(home.getUsableSpace()>=MIN_FREE && stage.mkdir());
        return child(stage,NAME);
    }
    void commit(Check check)throws Exception{
        File f=child(stage,NAME);
        require(f.isFile() && f.length()>0 && f.length()<=MAX);
        try(RandomAccessFile file=new RandomAccessFile(f,"rw")){file.getFD().sync();}
        QnnContext107.save(child(stage,"seal"),"NLink107\n"+key+"\n"+f.length()+"\n"+OrtOps.hash(f)+"\n");
        String saved=read(stage);
        verifySource();
        check.verify();
        clear(entry);
        Files.move(stage.toPath(),entry.toPath(),StandardCopyOption.ATOMIC_MOVE);
        try{
            check.verify();require(stamp.equals(version()));
            pinned=saved;
        }catch(Exception|Error bad){clear(entry);throw bad;}
    }
    void abandon()throws Exception{clear(stage);}
    interface Check {void verify()throws Exception;}
}
