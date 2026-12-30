package org.nlink.portrait;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtSession;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;

/** Optional CPU experiment. Poll the checkpoint on the owner only, since it can
 * access the ticket state. Never close an input, result or session under a run. */
final class BodyRun108 {
    private BodyRun108(){}
    private static OrtSession.Result get(FutureTask<OrtSession.Result> task)throws Exception{
        try{return task.get();}
        catch(ExecutionException e){
            Throwable cause=e.getCause();
            if(cause instanceof Error)throw (Error)cause;
            if(cause instanceof Exception)throw (Exception)cause;
            throw e;
        }
    }
    static OrtSession.Result run(OrtSession session,Map<String,OnnxTensor> input,Faces.Stop stop)throws Exception{
        Faces.check(stop);
        try(OrtSession.RunOptions opt=new OrtSession.RunOptions()){
            FutureTask<OrtSession.Result> task=new FutureTask<>(()->session.run(input,opt));
            Thread thread=new Thread(task,"nlink-body108-cpu");
            thread.start();
            try{
                while(thread.isAlive()){thread.join(25);Faces.check(stop);}
                // get() only after join, ensuring no stale callback touches a new ticket.
                return get(task);
            }catch(Throwable failure){
                if(thread.isAlive())try{opt.setTerminate(true);}catch(Exception t){failure.addSuppressed(t);}
                boolean interrupted=false;
                while(thread.isAlive())try{thread.join();}catch(InterruptedException e){interrupted=true;}
                try{task.get().close();}catch(ExecutionException e){if(e.getCause()!=failure)failure.addSuppressed(e);}
                catch(Exception e){failure.addSuppressed(e);}
                if(interrupted)Thread.currentThread().interrupt();
                throw failure;
            }
        }
    }
}
