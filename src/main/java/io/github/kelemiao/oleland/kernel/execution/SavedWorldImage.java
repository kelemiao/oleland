package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.util.*;

/** A private, bounded image of vanilla 1.21.11 saved world DATA. Not a recursive
 * backup: no mods, datapacks, player directories of other users, commands/launch
 * settings, resource packs, old revisions or executable files are admitted. */
public final class SavedWorldImage {
    public static final int MAX_FILES=2048;
    public static final long MAX_BYTES=512L<<20;
    private static final long MAX_FILE=128L<<20;
    public record FileEntry(String relative,long size,String sha256){}
    private final Path copy;
    private final List<FileEntry> entries;
    private final UUID profile;
    private SavedWorldImage(Path copy,List<FileEntry> entries,UUID profile){
        this.copy=copy;this.entries=List.copyOf(entries);this.profile=profile;
    }
    public Path copy(){return copy;}
    public List<FileEntry> entries(){return entries;}
    public UUID profile(){return profile;}
    private static boolean link(Path p)throws IOException{
        var a=Files.readAttributes(p,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        return a.isSymbolicLink()||a.isOther();
    }
    private static void checkDirectory(Path p)throws IOException{
        if(!Files.isDirectory(p,LinkOption.NOFOLLOW_LINKS)||link(p))throw new IOException("Linked or missing snapshot directory");
    }
    private static void safeParents(Path p)throws IOException{
        for(var x=p.toAbsolutePath().normalize();x!=null;x=x.getParent())checkDirectory(x);
    }
    /** Never create a descendant first and only then discover its parent was a junction. */
    public static Path checkedDirectory(Path path)throws IOException{
        var dir=path.toAbsolutePath().normalize();
        if(dir.getParent()!=null)checkedDirectory(dir.getParent());
        if(!Files.exists(dir,LinkOption.NOFOLLOW_LINKS))try{Files.createDirectory(dir);}catch(FileAlreadyExistsException ignored){}
        checkDirectory(dir);return dir;
    }
    static long budget(String relative,long size,long total,int count)throws IOException{
        if(size<0||size==0&&!relative.endsWith(".mca")||size>MAX_FILE||total<0||total>MAX_BYTES-size||count>=MAX_FILES)
            throw new IOException("World exceeds saved-fork size bounds");
        return total+size;
    }
    private static boolean include(String path,UUID owner)throws IOException{
        if(path.equals("level.dat"))return true;
        if(Set.of("level.dat_old","session.lock","icon.png").contains(path))return false;
        if(path.equals("playerdata/"+owner+".dat_old"))return false;
        if(path.equals("playerdata/"+owner+".dat")||path.equals("advancements/"+owner+".json")
                ||path.equals("stats/"+owner+".json"))return true;
        var p=path.startsWith("DIM1/")?path.substring(5):path.startsWith("DIM-1/")?path.substring(6):path;
        if(p.matches("(?:region|entities|poi)/(?:r\\.-?[0-9]{1,7}\\.-?[0-9]{1,7}\\.mca)"))return true;
        if(p.matches("data/(?:chunks|raids|raids_end|random_sequences|scoreboard|stopwatches|world_border|idcounts|map_[0-9]+|forcedchunks|command_storage_minecraft|persistent_particles)\\.dat"))return true;
        throw new IOException("Unsupported file in source world; nothing executed: "+path);
    }
    private static boolean allowedDir(String p){
        if(Set.of("region","entities","poi","data","playerdata","advancements","stats","DIM-1","DIM1","datapacks","scripts").contains(p))return true;
        return p.matches("(DIM-1|DIM1)/(region|entities|poi|data)");
    }
    private static SortedMap<String,Path> inventory(Path source,UUID owner)throws IOException{
        var items=new TreeMap<String,Path>();
        long total=0;int seen=0;
        try(var walk=Files.walk(source)){
            var it=walk.iterator();
            while(it.hasNext()){
                var f=it.next();if(f.equals(source))continue;
                if(++seen>MAX_FILES+96||link(f))throw new IOException("Too many paths, link, or special file in world");
                String p=source.relativize(f).toString().replace('\\','/');
                if(Files.isDirectory(f,LinkOption.NOFOLLOW_LINKS)){
                    if(!allowedDir(p))throw new IOException("Unsupported world directory: "+p);
                    continue;
                }
                if(!Files.isRegularFile(f,LinkOption.NOFOLLOW_LINKS))throw new IOException("Not a regular native world file");
                if(!include(p,owner))continue;
                long size=Files.size(f);
                total=budget(p,size,total,items.size());
                if(items.put(p,f)!=null)throw new IOException("Duplicate native world file");
            }
        }catch(UncheckedIOException e){throw e.getCause();}
        if(!items.containsKey("level.dat")||!items.containsKey("playerdata/"+owner+".dat"))throw new IOException("Missing original level or native matching player file");
        return items;
    }
    private static MessageDigest digest(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}}
    private static FileEntry copy(String relative,Path source,Path destination,java.util.function.BooleanSupplier cancelled)throws IOException{
        long allowed=Files.size(source),count=0;var hash=digest();var buffer=new byte[65536];
        if((allowed==0&&!relative.endsWith(".mca"))||allowed>MAX_FILE)throw new IOException("Unexpected source size");
        try(var input=Files.newInputStream(source,LinkOption.NOFOLLOW_LINKS);var output=destination==null?OutputStream.nullOutputStream():
                Files.newOutputStream(destination,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)){
            for(int read;(read=input.read(buffer))!=-1;){
                if(cancelled.getAsBoolean())throw new InterruptedIOException("Saved fork cancelled");
                if((count+=read)>allowed)throw new IOException("World file grew during capture");
                output.write(buffer,0,read);hash.update(buffer,0,read);
            }
        }
        if(count!=allowed)throw new IOException("World file changed during capture");
        return new FileEntry(relative,count,HexFormat.of().formatHex(hash.digest()));
    }
    /** Source must be a direct child of this game's normal saves, never a supplied arbitrary file path. */
    public static SavedWorldImage capture(Path saves,Path world,Path pool,UUID profile,java.util.function.BooleanSupplier cancelled)throws IOException{
        Objects.requireNonNull(profile);
        var source=world.toAbsolutePath().normalize();var root=saves.toAbsolutePath().normalize();
        if(!Objects.equals(source.getParent(),root))throw new IOException("Not an unshared local save");
        safeParents(source);if(!source.toRealPath().getParent().equals(root.toRealPath()))throw new IOException("Unexpected save directory");
        var target=pool.toAbsolutePath().normalize();
        if(target.startsWith(root)||root.startsWith(target))throw new IOException("Saved image must be outside game saves");
        checkedDirectory(target);
        var initial=inventory(source,profile);
        var output=Files.createTempDirectory(target,"saved-");var records=new ArrayList<FileEntry>();
        try{
            for(var field:initial.entrySet()){
                var dest=output.resolve(field.getKey());Files.createDirectories(dest.getParent());
                records.add(copy(field.getKey(),field.getValue(),dest,cancelled));
            }
            var finalFiles=inventory(source,profile);
            if(!finalFiles.keySet().equals(initial.keySet()))throw new IOException("World file list changed before publication");
            for(var row:records)if(!row.equals(copy(row.relative(),finalFiles.get(row.relative()),null,cancelled)))
                throw new IOException("Native file changed before publication: "+row.relative());
            return new SavedWorldImage(output,records,profile);
        }catch(IOException|RuntimeException failed){
            try{discard(output,target);}catch(IOException cleanup){failed.addSuppressed(cleanup);}throw failed;
        }
    }
    /** Install only byte-verified manifest members. Caller is a fresh reviewed server stage. */
    Map<String,FileEntry> install(Path world)throws IOException{
        if(Files.exists(world,LinkOption.NOFOLLOW_LINKS))throw new IOException("Never replace a target world");
        safeParents(copy);safeParents(world.getParent());Files.createDirectory(world);
        try{
        var found=inventory(copy,profile);
        if(found.size()!=entries.size())throw new IOException("Saved image members changed");
        var output=new LinkedHashMap<String,FileEntry>();
        for(var expected:entries){
            var src=found.get(expected.relative());if(src==null)throw new IOException("Missing saved world file");
            var dest=world.resolve(expected.relative());Files.createDirectories(dest.getParent());
            if(!expected.equals(copy(expected.relative(),src,dest,()->false)))throw new IOException("Saved world changed after review");
            output.put("world/"+expected.relative(),expected);
        }
        return Map.copyOf(output);
        }catch(IOException|RuntimeException e){try{deleteNewTree(world,world.getParent());}catch(IOException err){e.addSuppressed(err);}throw e;}
    }
    static void deleteNewTree(Path path,Path parent)throws IOException{
        var actual=path.toAbsolutePath().normalize();var scope=parent.toAbsolutePath().normalize();
        if(!Objects.equals(actual.getParent(),scope))throw new IOException("Refusing unrelated path cleanup");
        safeParents(scope);
        if(!Files.exists(actual,LinkOption.NOFOLLOW_LINKS))return;
        if(!link(actual)&&Files.isDirectory(actual,LinkOption.NOFOLLOW_LINKS)){
            try(var kids=Files.newDirectoryStream(actual)){for(var kid:kids)deleteNewTree(kid,actual);}
        }
        Files.delete(actual); // junction/symlink is unlinked, never traversed
    }
    public void discard()throws IOException{discard(copy,copy.getParent());}
    private static void discard(Path dir,Path parent)throws IOException{
        var resolved=dir.toAbsolutePath().normalize();
        if(!Objects.equals(resolved.getParent(),parent.toAbsolutePath().normalize())||!resolved.getFileName().toString().startsWith("saved-"))
            throw new IOException("Refusing to remove an unrelated directory");
        if(!Files.exists(resolved,LinkOption.NOFOLLOW_LINKS))return;
        deleteNewTree(resolved,parent);
    }
}