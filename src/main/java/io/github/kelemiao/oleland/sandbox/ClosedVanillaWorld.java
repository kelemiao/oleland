package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.kernel.execution.SavedWorldImage;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.*;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import java.util.function.BooleanSupplier;
import com.sun.nio.file.ExtendedOpenOption;

/** A user explicitly names one already-closed native pure-vanilla save in
 * this game's own saves directory. Not a scanner, converter or source launch. */
final class ClosedVanillaWorld {
    private static final byte[] LOCK_MARKER={(byte)0xe2,(byte)0x98,(byte)0x83};
    private ClosedVanillaWorld(){}
    static boolean validFolder(String value){
        return value!=null&&value.matches("[\\p{L}\\p{N}_ .-]{1,80}")&&!value.contains("..")&&!value.startsWith(".")
                &&!value.startsWith(" ")&&!value.endsWith(".")&&!value.endsWith(" ")
                &&!value.matches("(?i)^(CON|PRN|AUX|NUL|COM[1-9]|LPT[1-9])(?:\\..*)?$");
    }
    private record Identity(Object key,java.nio.file.attribute.FileTime creation,
                            java.nio.file.attribute.FileTime modified,long size){}
    private static Identity attributes(Path path,boolean directory)throws IOException{
        var a=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(a.isOther()||a.isSymbolicLink()||(directory?!a.isDirectory():!a.isRegularFile()))
            throw new IOException("Not an identifiable native closed save path");
        return new Identity(a.fileKey(),a.creationTime(),a.lastModifiedTime(),a.size());
    }
    private static void safeAncestors(Path p)throws IOException{
        for(var q=p;q!=null;q=q.getParent())attributes(q,true);
    }
    private static FileChannel openSingleLock(Path file,Identity directory,Identity lock)throws IOException{
        if(file.getFileSystem()!=FileSystems.getDefault()||!"file".equals(file.getFileSystem().provider().getScheme()))
            throw new IOException("Unverified source lock provider");
        var options=new HashSet<OpenOption>(List.of(StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS));
        if(System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows")){
            // The Windows default provider explicitly exposes deny-delete. It
            // protects the native lock pathname while this one handle is live.
            // No second channel: FileLock documents that closing a second
            // channel can release this JVM's native locks on some platforms.
            options.add(ExtendedOpenOption.NOSHARE_DELETE);
            if(!file.toString().matches("^[A-Za-z]:\\\\.*"))throw new IOException("Requires a local Windows drive for the native source lock");
        }else if(!Files.getFileStore(file).supportsFileAttributeView("posix")||lock.key()==null||directory.key()==null){
            throw new IOException("Unverified native source file identity/lock provider");
        }
        try{return FileChannel.open(file,options);}
        catch(UnsupportedOperationException unsupported){throw new IOException("Native source lock protection unavailable",unsupported);}
    }
    private static void marker(FileChannel lock)throws IOException{
        if(lock.size()!=LOCK_MARKER.length)throw new IOException("Expected existing native session.lock marker");
        var bytes=ByteBuffer.allocate(LOCK_MARKER.length);lock.position(0);
        while(bytes.hasRemaining()){if(lock.read(bytes)<0)throw new IOException("Incomplete native session.lock marker");}
        if(!Arrays.equals(bytes.array(),LOCK_MARKER))throw new IOException("Invalid existing native session.lock marker");
    }
    /** Narrow package-local witness for the independent process lock test.
     * Production always supplies null and opens exactly one lock channel. */
    @FunctionalInterface interface LockWitness {void checked(boolean begin)throws IOException;}
    /** Native exclusive lock prevents a normal concurrent Minecraft open. No
     * CREATE, TRUNCATE, force() or write; the original lock marker is unchanged.
     * External uncooperative edits are checked by real source identities and
     * the existing bounded full manifest's two passes. */
    static SavedWorldImage capture(Path game,String folder,Path independent,UUID owner,BooleanSupplier cancelled)throws IOException{
        return capture(game,folder,independent,owner,cancelled,null);
    }
    static SavedWorldImage capture(Path game,String folder,Path independent,UUID owner,BooleanSupplier cancelled,LockWitness witness)throws IOException{
        if(!validFolder(folder))throw new IOException("选择单一、明确、本地 saves 存档目录名");
        var saves=game.toAbsolutePath().normalize().resolve("saves");var world=saves.resolve(folder);
        if(!world.getParent().equals(saves)||!world.toRealPath().equals(world)||!world.getFileName().toString().equals(folder))
            throw new IOException("Selected save is not an exact direct native directory");
        safeAncestors(world);var beforeWorld=attributes(world,true);
        var file=world.resolve("session.lock");var beforeLock=attributes(file,false);
        if(cancelled.getAsBoolean())throw new IOException("Cancelled before opening native lock");
        try(var handle=openSingleLock(file,beforeWorld,beforeLock)){
            final FileLock lock;
            try{lock=handle.tryLock();}catch(OverlappingFileLockException busy){throw new IOException("Native source save is currently open",busy);}
            if(lock==null)throw new IOException("Native source save is currently in use by another process");
            try(lock){
                if(lock.isShared()||!lock.isValid())throw new IOException("Exclusive native save lock unavailable");
                marker(handle);
                if(!beforeWorld.equals(attributes(world,true))||!beforeLock.equals(attributes(file,false)))
                    throw new IOException("Native source directory or lock changed before capture");
                SavedWorldImage image=null;
                try{
                    if(witness!=null)witness.checked(true);
                    try{
                        image=SavedWorldImage.capture(saves,world,independent.resolve("pending-pure-vanilla"),owner,cancelled);
                        NativeSavedWorld.verifyClosed(image);
                        marker(handle);safeAncestors(world);
                        if(!lock.isValid()||!beforeWorld.equals(attributes(world,true))||!beforeLock.equals(attributes(file,false))
                                ||cancelled.getAsBoolean())throw new IOException("Native closed source changed during proof or was cancelled");
                        return image;
                    }finally{if(witness!=null)witness.checked(false);}
                }catch(IOException|RuntimeException|Error error){
                    if(image!=null)try{image.discard();}catch(IOException cleanup){error.addSuppressed(cleanup);}
                    throw error;
                }
            }
        }
    }
}
