package org.nlink.portrait;

import static org.junit.Assert.*;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.io.IOException;
import org.junit.Test;

public class BodyFront125Test {
    @Test public void exclusiveAndSingleOwner()throws Exception {
        final Thread here=Thread.currentThread();
        try(BodyFront125<Integer> a=BodyFront125.start(stop->{
            assertNotSame(here,Thread.currentThread());
            Faces.check(stop);return 9;
        })){
            assertNotNull(a);
            assertNull(BodyFront125.start(stop->4));
            AtomicReference<Throwable> foreign=new AtomicReference<>();
            Thread thief=new Thread(()->{
                try{a.take(null,null);}catch(Throwable ex){foreign.set(ex);}
            });
            thief.start();thief.join();
            assertTrue(foreign.get() instanceof IllegalStateException);
            assertEquals(9,(int)a.take(null,null));
            try{a.take(null,null);fail();}catch(IllegalStateException expected){}
            a.close();
        }
        try(BodyFront125<Integer> b=BodyFront125.start(stop->5)){
            assertEquals(5,(int)b.take(null,null));
        }
    }
    @Test public void ownerCancellationDrainsWorkerAndDoesNotMarkSpuriousInterrupt()throws Exception {
        CountDownLatch started=new CountDownLatch(1),done=new CountDownLatch(1);
        try(BodyFront125<Integer> job=BodyFront125.start(stop->{
            started.countDown();
            try {while(!stop.stop())Thread.sleep(1);return 3;}finally{done.countDown();}
        })){
            assertTrue(started.await(5,TimeUnit.SECONDS));
            try{job.take(()->true,null);fail();}catch(InterruptedException expected){}
            assertEquals(0,done.getCount());
            assertFalse(Thread.currentThread().isInterrupted());
        }
    }
    @Test public void workerFailureEscapesAndReleases()throws Exception {
        IOException reason=new IOException("injected");
        try(BodyFront125<Integer> job=BodyFront125.start(stop->{throw reason;})){
            try{job.take(null,null);fail();}catch(IOException e){assertSame(reason,e);}
        }
        try(BodyFront125<Integer> job=BodyFront125.start(stop->123)){
            assertEquals(123,(int)job.take(null,null));
        }
    }
    @Test public void realInterruptIsPreservedUntilDrained()throws Exception {
        CountDownLatch started=new CountDownLatch(1),done=new CountDownLatch(1);
        try(BodyFront125<Integer> job=BodyFront125.start(stop->{
            started.countDown();
            try{while(!stop.stop())Thread.sleep(1);return 0;}finally{done.countDown();}
        })){
            assertTrue(started.await(5,TimeUnit.SECONDS));
            Thread.currentThread().interrupt();
            try{job.take(null,null);fail();}catch(InterruptedException expected){}
            assertEquals(0,done.getCount());
            assertTrue(Thread.interrupted());
        }finally{Thread.interrupted();}
    }
}
