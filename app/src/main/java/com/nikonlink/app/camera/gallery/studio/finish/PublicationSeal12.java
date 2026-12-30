package com.nikonlink.app.camera.gallery.studio.finish;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.*;
import java.util.Objects;

/** Ticket-local content receipt written before MediaStore makes the destination visible.
 * Only immutable bytes are retained here, never an image, model, or external credential. */
final class PublicationSeal12 {
    private static final String MAGIC="NLPUB12-1";
    private static final long MAX_BYTES=1_073_741_824L;

    static final class Entry {
        final String ticketSha,owner,volume,track,folder,name,sha;
        final long id,bytes;
        final int w,h;
        Entry(String ticketSha,String owner,String volume,String track,long id,
                String folder,String name,long bytes,int w,int h,String sha) {
            if(!hex(ticketSha)||!hex(sha)||!limited(owner,120)||!strictVolume(volume)||
                    (!"images".equals(track)&&!"downloads".equals(track))||id<=0||
                    (!"Pictures/NLinkStudio/".equals(folder)&&!"Download/NLinkStudio/".equals(folder))||
                    !limited(name,260)||name.contains("/")||name.contains("\\")||(!name.endsWith(".jpg")&&!name.endsWith(".png"))||
                    bytes<16||bytes>MAX_BYTES||w<=0||h<=0||w>65500||h>65500||(long)w*h>128_000_000L)
                throw new IllegalArgumentException("invalid publication receipt");
            if(("images".equals(track))!=folder.startsWith("Pictures/"))throw new IllegalArgumentException("output volume path");
            this.ticketSha=ticketSha;this.owner=owner;this.volume=volume;this.track=track;this.id=id;
            this.folder=folder;this.name=name;this.bytes=bytes;this.w=w;this.h=h;this.sha=sha;
        }
        boolean matches(Entry b) {
            return b!=null&&id==b.id&&bytes==b.bytes&&w==b.w&&h==b.h&&ticketSha.equals(b.ticketSha)&&
                owner.equals(b.owner)&&volume.equals(b.volume)&&track.equals(b.track)&&folder.equals(b.folder)&&
                name.equals(b.name)&&sha.equals(b.sha);
        }
    }

    private static final Object LOCAL_WRITER=new Object();
    private final Path root;
    PublicationSeal12(Path noBackup) throws IOException {
        final Path base=noBackup.toRealPath();
        root=base.resolve("nlink-visible-seals12");
        if(!Files.exists(root,LinkOption.NOFOLLOW_LINKS)){
            try{Files.createDirectory(root);}catch(FileAlreadyExistsException ignored){}
        }
        if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS)||!root.toRealPath().equals(root))
            throw new IOException("publication receipt directory alias");
    }
    private Path exactLeaf(String ticketSha){
        if(!hex(ticketSha))throw new IllegalArgumentException("invalid ticket pin");
        return root.resolve(ticketSha+".receipt");
    }
    Entry read(String ticketSha) throws IOException {
        final Path p=exactLeaf(ticketSha);
        if(!Files.exists(p,LinkOption.NOFOLLOW_LINKS))return null;
        if(!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.size(p)>4096L)throw new IOException("invalid receipt file");
        try(DataInputStream in=new DataInputStream(new BufferedInputStream(Files.newInputStream(p, LinkOption.NOFOLLOW_LINKS)))){
            if(!MAGIC.equals(in.readUTF()))throw new IOException("invalid receipt version");
            Entry e=new Entry(in.readUTF(),in.readUTF(),in.readUTF(),in.readUTF(),in.readLong(),in.readUTF(),
                in.readUTF(),in.readLong(),in.readInt(),in.readInt(),in.readUTF());
            if(!ticketSha.equals(e.ticketSha)||in.read()!=-1)throw new IOException("invalid receipt ticket or trailer");
            return e;
        }catch(IllegalArgumentException malformed){throw new IOException("invalid receipt shape",malformed);}
    }
    /** Serialize with the ticket's single publication owner. Replacement if a prior pending row
     * is proven absent/not visible is explicit at call site; an old visible receipt is immutable. */
    void persist(Entry e,Entry provenMissingPending) throws IOException {
        synchronized(LOCAL_WRITER) {
            // Lock a separate sidecar, never the receipt being atomically replaced.
            final Path lease=root.resolve(".receipt-commit.lock");
            try(FileChannel channel=FileChannel.open(lease,StandardOpenOption.CREATE,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                java.nio.channels.FileLock ignored=channel.lock()){
                persistLocked(e,provenMissingPending);
            }
        }
    }
    private void persistLocked(Entry e,Entry provenMissingPending) throws IOException {
        final Path p=exactLeaf(e.ticketSha);
        final Entry old=read(e.ticketSha);
        if(old!=null&&old.matches(e))return;
        if(old!=null&&!old.matches(provenMissingPending))throw new IOException("existing receipt is not replaceable");
        final Path tmp=Files.createTempFile(root,".new-"+e.ticketSha.substring(0,12)+"-", ".tmp");
        try{
            try(FileChannel ch=FileChannel.open(tmp,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
                DataOutputStream out=new DataOutputStream(new BufferedOutputStream(java.nio.channels.Channels.newOutputStream(ch)))){
                out.writeUTF(MAGIC);out.writeUTF(e.ticketSha);out.writeUTF(e.owner);out.writeUTF(e.volume);
                out.writeUTF(e.track);out.writeLong(e.id);out.writeUTF(e.folder);out.writeUTF(e.name);
                out.writeLong(e.bytes);out.writeInt(e.w);out.writeInt(e.h);out.writeUTF(e.sha);
                out.flush();ch.force(true);
            }
            // Only the ticket owner may have a pending output. Refuse stale concurrent state.
            final Entry current=read(e.ticketSha);
            if(old==null?current!=null:!old.matches(current))throw new IOException("publication receipt changed");
            Files.move(tmp,p,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    // These receipts seal only PngBandSink97's RGB8 sRGB + normalized eXIf stream.
    // Do not decode or allocate the full image, and never treat a JPEG as a PNG by name.
    static final class PngShape {
        final int width,height;
        PngShape(int w,int h){width=w;height=h;}
    }
    static PngShape pngHeader(InputStream source) throws IOException {
        DataInputStream in=new DataInputStream(source);
        if(in.readLong()!=0x89504e470d0a1a0aL || in.readInt()!=13)
            throw new IOException("PNG signature / header");
        byte[] b=new byte[17]; in.readFully(b);
        java.util.zip.CRC32 crc=new java.util.zip.CRC32(); crc.update(b);
        java.nio.ByteBuffer bb=java.nio.ByteBuffer.wrap(b);
        if(bb.getInt()!=0x49484452 || in.readInt()!=(int)crc.getValue())
            throw new IOException("PNG IHDR");
        int w=bb.getInt(), h=bb.getInt();
        if(w<=0 || h<=0 || w>65500 || h>65500 || (long)w*h>100_000_000L ||
                bb.getInt()!=0x08020000 || bb.get()!=0) throw new IOException("PNG RGB8 dimensions");
        return new PngShape(w,h);
    }

    /** Verify the published bytes in one pass. Only for an already trusted encoder result.
     * CRCs and the sealed digest detect truncation or substitution; not a general PNG decoder. */
    static boolean pngMatches(InputStream source,long bytes,int w,int h,String sha,Runnable checkpoint)
            throws IOException {
        MessageDigest digest=sha256();
        try(DataInputStream in=new DataInputStream(new DigestInputStream(
                new BufferedInputStream(Objects.requireNonNull(source),65536),digest))) {
            if(bytes<57 || bytes>MAX_BYTES || !hex(sha))return false;
            checkpoint.run();
            PngShape shape=pngHeader(in);
            if(shape.width!=w||shape.height!=h)return false;
            java.util.zip.CRC32 crc=new java.util.zip.CRC32();
            byte[] buf=new byte[65536];
            long remaining=bytes-33;
            boolean srgb=false,exif=false,data=false;
            while(remaining>=12) {
                checkpoint.run();
                int n=in.readInt(),type=in.readInt();
                if(n<0 || n>remaining-12)return false;
                remaining-=n+12L;
                switch(type) {
                    case 0x73524742: if(srgb||n!=1)return false; srgb=true; break; // sRGB
                    case 0x65584966: if(!srgb||exif||n<14||n>1048576)return false; exif=true; break; // eXIf
                    case 0x49444154: if(!exif||n==0||n>131072)return false; data=true;break; // IDAT
                    case 0x49454e44: if(!data||n!=0||remaining!=0)return false; break; // IEND
                    default:return false;
                }
                crc.reset();crc.update(type>>>24);crc.update(type>>>16);crc.update(type>>>8);crc.update(type);
                for(int left=n;left>0;){
                    checkpoint.run();
                    int count=Math.min(left,buf.length);in.readFully(buf,0,count);
                    if(type==0x73524742&&buf[0]!=0)return false;
                    crc.update(buf,0,count);
                    left-=count;
                }
                if((int)crc.getValue()!=in.readInt())return false;
                if(type==0x49454e44)return in.read()==-1&&sha.equals(toHex(digest.digest()));
            }
            return false;
        } catch(EOFException truncated) {
            return false;
        }
    }

    static boolean contentMatches(Entry pin,InputStream source,Runnable checkpoint) throws IOException {
        Objects.requireNonNull(pin);Objects.requireNonNull(checkpoint);
        if(pin.name.endsWith(".png"))return pngMatches(source,pin.bytes,pin.w,pin.h,pin.sha,checkpoint);
        return bytesMatch(source,pin.bytes,pin.sha,checkpoint);
    }
    static boolean bytesMatch(InputStream source,long bytes,String sha,Runnable checkpoint) throws IOException {
        try(InputStream in=Objects.requireNonNull(source)){
            final MessageDigest digest=sha256(); final byte[] buf=new byte[65536];
            long total=0L;
            for(;;){
                checkpoint.run();
                int n=in.read(buf);
                if(n==-1)break;
                if(n==0||total>bytes-n)return false;
                digest.update(buf,0,n);total+=n;
            }
            return total==bytes&&sha.equals(toHex(digest.digest()));
        }
    }
    static MessageDigest sha256(){
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException missing){throw new AssertionError(missing);}
    }
    static String toHex(byte[] data){
        final StringBuilder b=new StringBuilder(data.length*2);
        for(byte value:data){b.append(Character.forDigit((value>>>4)&15,16));b.append(Character.forDigit(value&15,16));}
        return b.toString();
    }
    private static boolean hex(String s){return s!=null&&s.matches("[a-f0-9]{64}");}
    private static boolean strictVolume(String v){return v!=null&&!v.equals("external")&&v.matches("[A-Za-z0-9_-]{2,50}");}
    private static boolean limited(String s,int max){
        if(s==null||s.isEmpty()||s.length()>max)return false;
        for(int i=0;i<s.length();i++)if(Character.isISOControl(s.charAt(i)))return false;
        return true;
    }
}
