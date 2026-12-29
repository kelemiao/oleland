package io.github.kelemiao.oleland.kernel;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/**
 * Origin-identity pool of immutable, published registry packs. Only the loader and background
 * retirement workers enter this lock; no game tick or network callback performs disk I/O here.
 * The underlying disposable store's durable record + OS lock protects the folder even from a
 * different client JVM. Unmarked old caches are never inspected, adopted or deleted.
 */
public final class NativeRegistryPool {
    private static final String POOL="registry-packs-owned-v1";
    private final int idleBudget;
    private final List<Entry> entries=new ArrayList<>();
    private final Set<Path> swept=new HashSet<>();
    private long access;
    public NativeRegistryPool(int idleBudget) {
        if(idleBudget<0)throw new IllegalArgumentException("negative idle budget"); this.idleBudget=idleBudget;
    }
    @FunctionalInterface public interface Exporter { void write(Path directory)throws IOException; }
    /** Capture only a stable native tag generation. A failed native update poisons that source
     * generation: do not silently reuse a half-mutated registry. Reconnecting has a new epoch. */
    public static final class Epoch {
        private volatile Object stable=new Object();
        private int nested; private boolean broken;
        public Object capture(){
            Object s=stable;if(s==null)throw new IllegalStateException("Source registry update in progress or failed");
            return s;
        }
        public boolean current(Object token){return token!=null && stable==token;}
        public void update(Runnable nativeUpdate) {
            synchronized(this){nested++;stable=null;}
            boolean complete=false;
            try{nativeUpdate.run();complete=true;}
            finally {synchronized(this){if(!complete)broken=true;if(--nested==0&&!broken)stable=new Object();}}
        }
    }
    private static final class Entry {
        final Path root; final WeakReference<Object> source,registry,generation;
        final DisposableWorldStore.Lease asset;
        int readers;long used;boolean quarantine;
        Entry(Path root,Object source,Object registry,Object generation,DisposableWorldStore.Lease asset){
            this.root=root;this.source=new WeakReference<>(source);this.registry=new WeakReference<>(registry);
            this.generation=new WeakReference<>(generation);this.asset=asset;
        }
    }
    public final class Use implements AutoCloseable {
        private Entry entry; private final Path path;
        private Use(Entry e){entry=e;path=e.asset.path();}
        public Path path(){return path;}
        @Override public void close()throws IOException{release(false);}
        /** Keep the OS lease, and deny reuse, if native file handles may still be live. */
        public void uncertain()throws IOException{release(true);}
        private void release(boolean uncertain)throws IOException{
            synchronized(NativeRegistryPool.this) {
                var e=entry;if(e==null)return;entry=null;
                if(uncertain)e.quarantine=true;
                e.readers--;e.used=++access;prune();
            }
        }
    }
    public synchronized Use acquire(Path sandboxRoot,Object source,Object registry,Object generation,Exporter exporter)throws IOException {
        Objects.requireNonNull(source);Objects.requireNonNull(registry);Objects.requireNonNull(generation);Objects.requireNonNull(exporter);
        Path base=sandboxRoot.toAbsolutePath().normalize();
        directory(base);Path root=base.resolve(POOL);childDirectory(root);
        if(!swept.contains(root)){DisposableWorldStore.sweep(root);swept.add(root);}
        for(var e:entries){
            if(!e.quarantine && e.root.equals(root) && e.source.get()==source && e.registry.get()==registry && e.generation.get()==generation){
                Path pack=e.asset.path().resolve("oleland-real-registries");
                try{directory(e.asset.path());directory(pack);requireFile(pack.resolve("pack.mcmeta"));}
                catch(IOException uncertain){e.quarantine=true;continue;}
                e.readers++;e.used=++access;return new Use(e);
            }
        }
        var lease=DisposableWorldStore.create(root);
        try{
            exporter.write(lease.path());
            var pack=lease.path().resolve("oleland-real-registries");directory(pack);requireFile(pack.resolve("pack.mcmeta"));
            // Evict old idle work before publishing the new lease; a failing cleanup may not publish a partial entry.
            prune();
            var e=new Entry(root,source,registry,generation,lease);e.readers=1;e.used=++access;entries.add(e);
            return new Use(e);
        } catch(IOException|RuntimeException|Error failure) {
            try{lease.retire();}catch(IOException cleanup){failure.addSuppressed(cleanup);}
            throw failure;
        }
    }
    /** Called on a background worker; do not wait for this on a render or network thread. */
    public synchronized void releaseIdle()throws IOException {
        trim(true);
    }
    private void prune()throws IOException{trim(false);}
    private void trim(boolean all)throws IOException{
        var idle=entries.stream().filter(e->!e.quarantine&&e.readers==0)
                .sorted(Comparator.comparingLong((Entry e)->e.used).reversed()).toList();
        int kept=0;
        for(var e:idle) {
            if(!all && e.source.get()!=null && e.registry.get()!=null && e.generation.get()!=null && kept<idleBudget){kept++;continue;}
            // Retire verifies marker contents, exclusive lock and the entire tree before removing anything.
            entries.remove(e);e.asset.retire();
        }
    }
    private static void directory(Path p)throws IOException{
        BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!a.isDirectory()||a.isSymbolicLink()||a.isOther()||!p.toRealPath().equals(p))
            throw new IOException("Refusing redirected registry directory: "+p);
    }
    private static void childDirectory(Path p)throws IOException{
        if(!Files.exists(p,NOFOLLOW_LINKS))
            try{Files.createDirectory(p);}catch(FileAlreadyExistsException exists){/* prove exact directory below */}
        directory(p);
    }
    private static void requireFile(Path p)throws IOException {
        BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
        if(!a.isRegularFile()||a.isSymbolicLink()||a.isOther()||!p.toRealPath().equals(p))
            throw new IOException("Refusing redirected or incomplete registry file: "+p);
    }
    private static final java.util.regex.Pattern SEGMENT=java.util.regex.Pattern.compile("[a-z0-9_.-]+");
    private static final java.util.regex.Pattern DOS_DEVICE=java.util.regex.Pattern.compile("(?:con|aux|nul|prn|com[0-9]|lpt[0-9])(?:[.].*)?");
    private static void segment(String name) {
        if(name==null || name.length()>255 || !SEGMENT.matcher(name).matches() || name.endsWith(".")
                || DOS_DEVICE.matcher(name).matches())
            throw new IllegalArgumentException("Non-portable native resource component");
    }
    private static String[] parts(String id) {
        if(id==null)throw new IllegalArgumentException("Missing native resource path");
        String[] parts=id.split("/",-1);
        for(String part:parts)segment(part);
        return parts;
    }
    /** Stricter than Identifier: the string must also be an ordinary nested path on Windows. */
    public static void requireResourceKey(String namespace,String resource) {
        segment(namespace);parts(resource);
    }
    /** Validate every identifier before resolving a Path or making a directory. A resource is
     * scoped to this specific registry, not just to the owned world or the pack as a whole. */
    public static Path jsonFile(Path pack,String namespace,String registry,String resource,boolean tag) {
        segment(namespace);String[] kind=parts(registry),items=parts(resource);
        if(items[items.length-1].length()>250)throw new IllegalArgumentException("Resource filename too long");
        Path scope=pack.toAbsolutePath().normalize().resolve("data").resolve(namespace);
        if(tag)scope=scope.resolve("tags");
        for(String part:kind)scope=scope.resolve(part);
        Path file=scope;
        for(int i=0;i<items.length-1;i++)file=file.resolve(items[i]);
        return assetPath(scope,file.resolve(items[items.length-1]+".json"));
    }

    /** Registry identifiers are data, not authority for an arbitrary filesystem destination. */
    public static Path assetPath(Path ownedPack,Path candidate) {
        Path base=ownedPack.toAbsolutePath().normalize(),result=candidate.toAbsolutePath().normalize();
        if(!result.startsWith(base)||result.equals(base)||!result.equals(candidate.toAbsolutePath()))
            throw new IllegalArgumentException("Registry entry is not an ordinary child of its pack");
        return result;
    }
    public static void writeUtf8(Path ownedPack,Path candidate,String text)throws IOException {
        Path file=assetPath(ownedPack,candidate),base=ownedPack.toAbsolutePath().normalize();
        Path current=file.getParent();
        ArrayDeque<Path> missing=new ArrayDeque<>();
        while(!Files.exists(current,NOFOLLOW_LINKS)) {
            if(!current.startsWith(base))throw new IOException("Missing registry pack owner");
            missing.addFirst(current);current=current.getParent();
        }
        // Canonical comparison checks all ancestors of the deepest existing directory, including junctions.
        directory(current);for(var dir:missing)childDirectory(dir);
        try {
            Files.writeString(file,text,java.nio.charset.StandardCharsets.UTF_8,CREATE_NEW,WRITE,NOFOLLOW_LINKS);
            return;
        } catch(FileAlreadyExistsException existing) {requireFile(file);}
        // Never truncate an existing inode (it may also have a name outside this cache).
        // Replace this owned directory entry; an incomplete temporary stays inside the unpublished lease.
        Path temp=Files.createTempFile(file.getParent(),".oleland-pack-",".tmp");
        Files.writeString(temp,text,java.nio.charset.StandardCharsets.UTF_8,WRITE,NOFOLLOW_LINKS);
        try{Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
        catch(AtomicMoveNotSupportedException unavailable){Files.move(temp,file,StandardCopyOption.REPLACE_EXISTING);}
    }
}
