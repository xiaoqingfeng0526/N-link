package com.nikonlink.app.camera.gallery.studio.finish;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.DirectoryStream;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/** Dedicated private full-size LibRaw P6 scratch, never original/source/journal or MediaStore.
 * Lock/recovery design adapted from the isolated RawGraphScratchOwner11 witness.
 */
final class RawP6ScratchOwner12 implements Closeable {
    static final String FOLDER = "nlink-p6-graph12";
    private static final String LOCK = "nlink-p6-graph12.lock";
    private static final String PREFIX = "full-p6-12-";
    private static final Pattern GENERATED = Pattern.compile("full-p6-12-[0-9]{1,32}\\.ppm");
    // Stock full native check: 2*rawPixels+9*activePixels+50MiB <=576MiB;
    // rawPixels >= activePixels. Full oriented P6 <=6*((526MiB)/11)+4096 bytes.
    static final long MAX_SPOOL = 320L << 20;
    static final long KEEP_FREE = 128L << 20;
    private final Path root;
    private final Path durable;
    private final LongSupplier diskBytes;
    private FileChannel channel;
    private FileLock live;
    private Path active;
    private boolean closed;
    private boolean releaseFault;

    RawP6ScratchOwner12(File cache, File noBackup) throws IOException {
        this(cache, noBackup, cache::getUsableSpace);
    }
    RawP6ScratchOwner12(File cache, File noBackup, LongSupplier diskBytes) throws IOException {
        root=cache.getCanonicalFile().toPath();
        durable=noBackup.getCanonicalFile().toPath();
        this.diskBytes=diskBytes;
    }

    static final class Sweep {
        final boolean busy;
        final int count;
        final long bytes;
        Sweep(boolean busy,int count,long bytes){this.busy=busy;this.count=count;this.bytes=bytes;}
    }

    /** Startup is an observer only: do not create/retain a writer lease if there is no graph. */
    synchronized Sweep recoverCold() throws IOException {
        requireOpen();
        if(live!=null)return new Sweep(true,0,0);
        final Path folder=root.resolve(FOLDER);
        if(!Files.exists(folder,LinkOption.NOFOLLOW_LINKS))return new Sweep(false,0,0);
        requirePrivateDirectories();
        try(FileChannel c=openSidecar();FileLock lk=tryExclusive(c)){
            if(lk==null)return new Sweep(true,0,0);
            return sweep(folder);
        }
    }

    // Waiting here is independent from acquiring GPU/monitor budget. Do not hold this 
    // monitor while invoking the caller's cancellation or source checkpoint.
    Sensor reserve(boolean waitForSlot,Runnable checkpoint) throws IOException,InterruptedException {
        for(;;){
            checkpoint.run();
            synchronized(this){
                if(releaseFault)throw new IOException("previous RAW temporary file could not be released; reopen and retry");
                if(active==null||!waitForSlot)return reserve();
                wait(40L);
            }
        }
    }

    synchronized Sensor reserve() throws IOException {
        requireOpen();
        if(active!=null)throw new IOException("RAW full P6 slot already in use");
        requirePrivateDirectories();
        final Path folder=root.resolve(FOLDER);
        if(live==null){
            final FileChannel c=openSidecar();
            FileLock lk=null;
            try{
                lk=tryExclusive(c);
                if(lk==null)throw new IOException("RAW full P6 live process owns the scratch");
                ensurePrivateFolder(folder);
                final Sweep recovered=sweep(folder);
                // Unknown filenames and links are always preserved. A failed owned removal must
                // not let this process build an unbounded queue of permanent orphan outputs.
                if(hasOwnedRegularFile(folder))throw new IOException("unreclaimed RAW full P6 scratch");
                channel=c; live=lk;
                lastWriterSweep=recovered;
            }finally{
                if(channel!=c){
                    try{if(lk!=null)lk.close();}finally{c.close();}
                }
            }
        }
        if(!live.isValid())throw new IOException("RAW full P6 private lease unavailable");
        // Idle private cache may be evicted by the OS; recreate only under the held sidecar.
        ensurePrivateFolder(folder);
        if(diskBytes.getAsLong()<MAX_SPOOL+KEEP_FREE)
            throw new IOException("insufficient disk headroom for original-size RAW");
        active=Files.createTempFile(folder,PREFIX,".ppm");
        return new Sensor(this,active);
    }

    private Sweep lastWriterSweep=new Sweep(false,0,0);
    synchronized Sweep takeWriterSweep(){
        final Sweep done=lastWriterSweep;
        lastWriterSweep=new Sweep(false,0,0);
        return done;
    }
    private void requireOpen() throws IOException {
        if(closed)throw new IOException("RAW full P6 scratch retired");
    }
    private void requirePrivateDirectories() throws IOException {
        if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS)||!Files.isDirectory(durable,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("RAW full P6 app-private directories unavailable");
    }
    private static void ensurePrivateFolder(Path folder)throws IOException{
        try{Files.createDirectory(folder);}catch(FileAlreadyExistsException ignored){}
        if(!Files.isDirectory(folder,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("RAW full P6 scratch folder is not a direct directory");
    }
    private FileChannel openSidecar() throws IOException {
        return FileChannel.open(durable.resolve(LOCK),StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
    }
    private static FileLock tryExclusive(FileChannel channel) throws IOException {
        try{return channel.tryLock();}
        catch(OverlappingFileLockException e){return null;}
    }
    private static boolean isOwnedRegular(Path folder,Path p){
        return folder.equals(p.getParent())&&GENERATED.matcher(p.getFileName().toString()).matches()&&
            Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS);
    }
    private static boolean hasOwnedRegularFile(Path folder)throws IOException{
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(folder)){
            for(Path p:entries)if(isOwnedRegular(folder,p))return true;
        }
        return false;
    }
    private static Sweep sweep(Path folder)throws IOException{
        if(!Files.isDirectory(folder,LinkOption.NOFOLLOW_LINKS))
            throw new IOException("RAW full P6 scratch folder is not a direct directory");
        int count=0;
        long bytes=0;
        try(DirectoryStream<Path> entries=Files.newDirectoryStream(folder)){
            for(Path p:entries)if(isOwnedRegular(folder,p)){
                final long length=Files.size(p);
                if(Files.deleteIfExists(p)){count++;bytes=Math.addExact(bytes,length);}
            }
        }
        return new Sweep(false,count,bytes);
    }

    static final class Sensor implements Closeable {
        private final RawP6ScratchOwner12 owner;
        private final Path path;
        private Sensor(RawP6ScratchOwner12 owner,Path path){this.owner=owner;this.path=path;}
        File file(){return path.toFile();}
        void checkClosedSize(long n)throws IOException{
            if(n<1||n>MAX_SPOOL||!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)||Files.size(path)!=n)
                throw new IOException("closed RAW full P6 length or quota changed");
        }
        @Override public void close()throws IOException{owner.drop(path);}
    }
    private synchronized void drop(Path p)throws IOException{
        if(!p.equals(active))return;
        // Fail closed: if removal failed, retain slot. Next unowned process can recover.
        try{
            Files.deleteIfExists(p);
            active=null;
        }catch(IOException e){releaseFault=true;throw e;}
        finally{notifyAll();}
    }
    // Android holds the writer lock at process lifetime; only controlled JVM tests explicitly retire it.
    @Override public synchronized void close() throws IOException {
        if(closed)return;
        if(active!=null)throw new IOException("cannot retire active RAW full P6 writer");
        closed=true;
        try{if(live!=null)live.close();}finally{if(channel!=null)channel.close();}
    }
}
