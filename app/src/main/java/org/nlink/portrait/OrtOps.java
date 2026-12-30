package org.nlink.portrait;
import ai.onnxruntime.*;import java.io.*;import java.util.*;import java.nio.*;import java.security.*;
public final class OrtOps implements AutoCloseable {
 public static final String[] IDS={"textured","neutral_gray","face_skin_unify","body_skin_unify","blemish_multihead","wrinkles_v2","segformer_b0",YuNet185.OLD,YuNet185.NEW,Unify187.MODEL,Blemish231.ID,Textured257.ID,Wrinkles257.ID,Body257.ID};
 public static final String[] HASH={"7c733510531cabed1a449d02618cb62b8de10a15426a17c23bdb226703a05ff8","eb3a6170e17da6e64700a752e80cc25e597c1c4324d7c7e9642d343e07e82a5e","d79a3686c607d62144c213b8a066e0f97bcc1a4780a70bd1b6f61641a3af770f","01bb095fef4bdb82c7892bcee9d11b23f23794d7ac0c7de12c3b77321e40d661","7e9de14fe2a3009acf8706b58ddc90a6bf36c5b05d2d13a0ffdff4322867118e","4c04ca134d07574fea2ce291acf58c2424329a5b0bac776bc8aea479fa43e801","4054872cbc2e7a3c3c7249ecc5339ea3ee0781df20bf6a9210ba2cd26d42c04a",YuNet185.SHA_OLD,YuNet185.SHA_NEW,Unify187.SHA,Blemish231.SHA,Textured257.SHA,Wrinkles257.SHA,Body257.SHA};
 public static String hash(File f)throws Exception{
   ModelCheck123 scope=ModelCheck123.active();
   Portrait195 meter195=Portrait195.current();long start=scope==null&&meter195==null?0:System.nanoTime(),bytes=0;
   MessageDigest md=MessageDigest.getInstance("SHA-256");
   byte[] b=new byte[65536];
   try(InputStream in=new FileInputStream(f)){
     for(int n;(n=in.read(b))>0;){md.update(b,0,n);bytes+=n;}
   }
   StringBuilder s=new StringBuilder(64);
   for(byte x:md.digest())s.append(Character.forDigit((x>>>4)&15,16)).append(Character.forDigit(x&15,16));
   if(scope!=null)scope.record(f,bytes,System.nanoTime()-start);
   Portrait195.hash(meter195,f,bytes,start);
   return s.toString();
 }
 private final OrtEnvironment env=OrtEnvironment.getEnvironment();private final Map<String,OrtSession> sessions=new HashMap<>(); private final File dir;
 private final boolean boundAlpha;
 private final PortraitMetrics12 metrics;
 private Set<OrtSession> wider195;
 private int width195(String id,boolean body){
   int normal=body?body108.threads:"blemish_multihead".equals(id)?cpuThreads35:2;
   return normal==2&&metrics instanceof Portrait195&&((Portrait195)metrics).permit(id)?4:normal;
 }
 private FixedSegFormerAlpha12 seg;
 private Htp14 htp14;
 private final String detectorId185;
 String detectorId185(){return detectorId185;}
 private long detectorEpoch;
 private boolean detectorReady;
 private String detectorRoot;
 // Owner-thread only. Join before a rejected HTP request can open a second CPU session.
 public interface CpuGate31 { void await() throws Exception; }
 private CpuGate31 cpu31;
 private Body46.Call108 body108;
 void body108(Body46.Call108 call){body108=call;}
 public void cpuBarrier31(CpuGate31 task){cpu31=task;}
 public OrtOps(File dir){this(dir,false,null);}
 private final int cpuThreads35;
 public OrtOps(File dir,boolean boundAlpha,PortraitMetrics12 metrics){this(dir,boundAlpha,metrics,2);}
 public OrtOps(File dir,boolean boundAlpha,PortraitMetrics12 metrics,int threads){
   if(threads!=2 && threads!=4)throw new IllegalArgumentException("unexpected inference width");
   this.dir=dir;this.detectorId185=YuNet185.preferred(dir);this.boundAlpha=boundAlpha;this.metrics=metrics==null?Portrait195.current():metrics;cpuThreads35=threads;
 }
 PortraitMetrics12 proof12(){return metrics;}
 void counter(String name,long value){if(metrics!=null)metrics.add(name,value);}
 void measure(String name,long since){if(metrics!=null)metrics.time(name,System.nanoTime()-since);}
 long start(){return metrics==null?0:System.nanoTime();}
 OrtSession.Result runModel257(String id,OrtSession ses,Map<String,OnnxTensor> inputs,Map<String,OnnxTensor> outputs)throws OrtException{
   long now=start();counter(id+"InferenceAttempt",1);
   try{OrtSession.Result result=ses.run(inputs,outputs);
       counter(id+"InferenceSuccess",1);return result;}
   finally{measure(id+"InferenceWall",now);}
 }
 OrtSession.Result runModel(String id,OrtSession ses,Map<String,OnnxTensor> inputs)throws OrtException{
  long now=start();counter(id+"InferenceAttempt",1);
  if(detectorId185.equals(id))detectorReady=false;
  try{OrtSession.Result result=ses.run(inputs);
      if(detectorId185.equals(id))detectorReady=true;
      counter(id+"InferenceSuccess",1);return result;}
  finally{measure(id+"InferenceWall",now);}
 }
 byte[] segmentationAlpha(float[] nchw,Faces.Stop halt)throws Exception {
  Faces.check(halt);
  if(!boundAlpha){
   float[] heap=forward("segformer_b0",nchw,512,3,halt);
   if(heap.length!=19*512*512)throw new IOException("unexpected parsing shape");
   long now=start();try{return SegAlphaLease12.skinAlpha74(heap,512*512,()->halt!=null&&halt.stop());}
   finally{measure("segformer_b0MaskCpu",now);}
  }
  if(seg==null){long now=start();try{
   seg=new FixedSegFormerAlpha12(env,session("segformer_b0"),this);
   counter("segformer_b0BoundScratchBytes",seg.directBytes());
   }finally{measure("segformer_b0BindWall",now);}}
  return seg.alpha(nchw,()->halt!=null&&halt.stop());
 }
 public static int id(String name){int i=Arrays.asList(IDS).indexOf(name);if(i<0)throw new IllegalArgumentException(name);return i;}
 OrtEnvironment environment257(){return env;}
 void barrier257() throws Exception {if(cpu31!=null)cpu31.await();}
 private static boolean bound257(String id){
   return Blemish231.ID.equals(id)||Textured257.ID.equals(id)||Wrinkles257.ID.equals(id)||Body257.ID.equals(id);
 }
 private static byte[] checked257(File dir,String id,boolean load)throws Exception{
   if(Textured257.ID.equals(id))return Textured257.checked(dir,load);
   if(Wrinkles257.ID.equals(id))return Wrinkles257.checked(dir,load);
   if(Body257.ID.equals(id))return Body257.checked(dir,load);
   if(Blemish231.ID.equals(id))return Blemish231.checked(dir,load);
   throw new IllegalArgumentException(id);
 }
 public static void verify(File d,String name)throws Exception{if(bound257(name)){checked257(d,name,false);return;}if(YuNet185.supports(name)){YuNet185.snapshot(d,name);return;}int i=id(name);File f=new File(d,name+".onnx");if(!f.isFile())throw new FileNotFoundException(name);if(!HASH[i].equals(hash(f)))throw new IOException("MODEL_CORRUPT "+name);}
 OrtSession session(String model)throws Exception{
   boolean detector=YuNet185.supports(model);
   byte[] graph=null;
   if(detector){
     if(!detectorId185.equals(model)||!model.equals(YuNet185.preferred(dir)))
       throw new IOException("detector changed, retry");
     graph=YuNet185.snapshot(dir,model);
   }
   OrtSession s=sessions.get(model);
   if(s!=null){if(bound257(model))verify(dir,model);return s;}
   if(detector){
     detectorReady=false;
     detectorEpoch=DetectorIdleP1.epoch();
     detectorRoot=dir.getCanonicalPath()+"\u0000"+YuNet185.expected(model);
   }
   // A warm session must never bypass the on-disk model integrity check.
   if(bound257(model))graph=checked257(dir,model,true);
   else if(!detector)verify(dir,model);
   if(detector){
     s=DetectorIdleP1.take(detectorRoot,detectorEpoch);
     if(s!=null){
       sessions.put(model,s);
       counter(model+"SessionReusedP1",1);
       return s;
     }
   }
   try(OrtSession.SessionOptions op=new OrtSession.SessionOptions()){boolean body=body108!=null&&Body46.EFFECT.equals(model);
     int width=width195(model,body);
     op.setIntraOpNumThreads(width);
     op.setInterOpNumThreads(1);op.setCPUArenaAllocator(body&&body108.arena);op.setMemoryPatternOptimization(false);long now=start();try{s=graph!=null?env.createSession(graph,op):env.createSession(new File(dir,model+".onnx").getAbsolutePath(),op);counter(model+"SessionOpened",1);
       if(metrics instanceof Portrait195&&width==4){
         if(wider195==null)wider195=Collections.newSetFromMap(new IdentityHashMap<>());
         wider195.add(s);
       }}finally{measure(model+"SessionOpenWall",now);}}sessions.put(model,s);return s;}
 public float[] forward(String id,float[] chw,int side,int ch)throws Exception {
   return forward(id,chw,side,ch,null);
 }
 OrtSession.Result run108(String id,OrtSession s,Map<String,OnnxTensor> input,Faces.Stop stop)throws Exception {
   if(body108==null||!body108.interruptible||!Body46.EFFECT.equals(id))return runModel(id,s,input);
   long now=start();counter(id+"InferenceAttempt",1);
   try{OrtSession.Result result=BodyRun108.run(s,input,stop);counter(id+"InferenceSuccess",1);return result;}
   finally{measure(id+"InferenceWall",now);}
 }
 float[] forward(String id,float[] chw,int side,int ch,Faces.Stop stop)throws Exception {
   Faces.check(stop);
   if(Blemish231.ID.equals(id)){
       if(side!=512 || ch!=4 || chw.length!=4*512*512)throw new IOException("Invalid rgb_mask");
       return cpu107(id,chw,side,ch,stop);
   }
   if(com.nikonlink.app.BuildConfig.NLINK_RGB_HTP190 && Htp14.accepts197(id))
       return Htp14.load197(this,dir,id,chw,side,ch,stop);
   if(com.nikonlink.app.BuildConfig.DEBUG && com.nikonlink.app.BuildConfig.NLINK_HTP14 && ch==4){
     Htp14.Probe104 test104=Htp14.selected104(id);
     if(test104!=null){
       try{return test104.run(this,env,dir,id,chw,side,ch,stop);}
       catch(QnnContext107.Miss refused){
         Faces.check(stop);
         long begin=System.nanoTime();
         float[] recovered=cpu107(id,chw,side,ch,stop);
         Faces.check(stop);test104.recovered107(id,begin);return recovered;
       }
     }
   }
   if(chw.length!=side*side*ch)throw new IllegalArgumentException("shape");
   if(((com.nikonlink.app.BuildConfig.DEBUG&&com.nikonlink.app.BuildConfig.NLINK_HTP14)||Htp14.strictActive190())&&HtpGate190.accepts(id,side,ch)){
   if(htp14==null)htp14=new Htp14(this);
   float[] out=htp14.tryForward(env,dir,id,chw,stop);
   Faces.check(stop);
   if(out!=null)return out;
 }
 return cpu107(id,chw,side,ch,stop);
 }
 private float[] cpu107(String id,float[] chw,int side,int ch,Faces.Stop stop)throws Exception{
 if(cpu31!=null){counter("ParallelCpuBarrier31",1);long t=start();try{cpu31.await();}finally{measure("ParallelFallbackWait31",t);}}
 Faces.check(stop);
 OrtSession s=session(id);
 if(wider195!=null&&wider195.contains(s)&&!((Portrait195)metrics).permit(id)){
   // A monitor or pressure state may have changed while ORT built the graph.
   releasePortraitModel(id);counter(id+"RevertedToTwo",1);
   Faces.check(stop); s=session(id);
 }
 Faces.check(stop); // a cancel during graph loading must not launch an expensive run
 if(Blemish231.ID.equals(id)&&!s.getInputNames().equals(Collections.singleton("rgb_mask")))throw new IOException("Invalid graph input");
 long create195=metrics instanceof Portrait195?start():0;
 try(OnnxTensor t=OnnxTensor.createTensor(env,FloatBuffer.wrap(chw),new long[]{1,ch,side,side})){
 if(metrics instanceof Portrait195){
   measure(id+"Tensor",create195);
   counter(id+(wider195!=null&&wider195.contains(s)?"Run4":"Run2"),1);
 }
 try(OrtSession.Result r=run108(id,s,Collections.singletonMap(s.getInputNames().iterator().next(),t),stop)){long now=start();try{
   Faces.check(stop); // discard the native result before allocating its heap copy
   if(Blemish231.ID.equals(id))Blemish231.output(r);
   FloatBuffer f=((OnnxTensor)r.get(0)).getFloatBuffer();
   if(f==null)throw new IOException("expected FP32 output: "+id);
   // ORT getFloatBuffer returns a detached copy. Transfer its entire heap array
   // only when the view spans it exactly. Never expose sliced or native storage.
   boolean whole=f.hasArray() && f.arrayOffset()==0 && f.position()==0 && f.remaining()==f.array().length;
   float[] out=takeOutput49(f);
   if(Blemish231.ID.equals(id))Blemish231.finite(out,stop);
   counter(id+(whole?"HeapCopiedFloatCountOnce":"HeapCopiedFloatCountTwice"),out.length*(whole?1L:2L));
   return out;
 }finally{measure(id+"HeapOutputWall",now);}}}}
 static float[] takeOutput49(FloatBuffer f){
   if(f.hasArray() && f.arrayOffset()==0 && f.position()==0 && f.remaining()==f.array().length)return f.array();
   float[] out=new float[f.remaining()];f.get(out);return out;
 }
 float[] forwardTextureProbe12(float[] chw,int side)throws Exception {
   if((side!=832&&side!=512)||chw.length!=3*side*side)
       throw new IOException("textured experiment input shape");
   final String id="textured";
   if(!Textured512Probe12.MODEL.equals(HASH[id(id)]))throw new IOException("textured experiment graph changed");
   OrtSession s=session(id); // normal session opening performs actual model digest verification
   try(OnnxTensor t=OnnxTensor.createTensor(env,FloatBuffer.wrap(chw),new long[]{1,3,side,side});
       OrtSession.Result r=runModel(id,s,Collections.singletonMap(s.getInputNames().iterator().next(),t))) {
     long now=start();
     try {
       if(r.size()!=1||!(r.get(0) instanceof OnnxTensor))throw new IOException("textured experiment expected one tensor");
       OnnxTensor value=(OnnxTensor)r.get(0);
       TensorInfo info=(TensorInfo)value.getInfo();
       if(info.type!=OnnxJavaType.FLOAT||!Arrays.equals(info.getShape(),new long[]{1,3,side,side}))
           throw new IOException("textured experiment output shape or dtype");
       FloatBuffer f=value.getFloatBuffer();
       if(f.remaining()!=chw.length)throw new IOException("textured experiment output size");
       float[] data=new float[f.remaining()];f.get(data);
       counter(id+"HeapCopiedFloatCountTwice",data.length*2L);
       return data;
     } finally{measure(id+"HeapOutputWall",now);}
   }
 }
 /** End a one-shot detection phase before opening a retouch graph. Only the
  * detached byte masks cross this boundary. Close bound tensors before ORT. */
 public void releaseGeometry49() throws OrtException {
   if(seg!=null){seg.close();seg=null;}
   for(String id:new String[]{"segformer_b0",detectorId185}){
     OrtSession session=sessions.remove(id);
     if(session!=null){session.close();counter(id+"ReleasedBeforeRetouch49",1);}
   }
 }
 /** Sparse fields keep no ORT tensors. Avoid retaining several CPU graphs in a stack. */
 public void releasePortraitModel(String id) throws OrtException {
   if (id.equals("segformer_b0") || YuNet185.supports(id)) throw new IllegalArgumentException(id);
   OrtSession s=sessions.remove(id);
   if(wider195!=null)wider195.remove(s);
   if(s!=null)s.close();
 }
 public void close(){
   long now=start();try{
     try{if(htp14!=null){htp14.close();htp14=null;}if(seg!=null){seg.close();seg=null;}}finally{
       // releaseGeometry49 still closes both graphs immediately, before heavy retouch.
       OrtSession detector=sessions.remove(detectorId185);
       if(detector!=null){
         boolean handedOff=false;
         try{
           handedOff=detectorReady && DetectorIdleP1.offer(detector,detectorRoot,detectorEpoch);
         }finally{
           if(!handedOff)try{detector.close();}catch(Exception ignored){}
         }
       }
       for(OrtSession s:sessions.values())try{s.close();}catch(Exception ignored){}
       sessions.clear();}
   }finally{measure("ProviderCloseWall",now);}
 }
}
