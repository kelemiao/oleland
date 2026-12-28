package io.github.kelemiao.oleland.kernel;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Only an owned disposable world may be retired. The durable ownership record and its exclusive
 * OS lock live outside the world, so the world can be removed on Windows while the lease is held.
 * A stale record is recoverable after a crash; an unknown/legacy directory is never guessed from
 * its prefix. Native session.lock is a second, independent refusal gate.
 */
public final class DisposableWorldStore {
    public static final String OWNER_DIRECTORY = ".oleland-worlds-v1";
    private static final String SIGNATURE = "oleland-disposable-world-v1\n";
    private static final String NAME = "sandbox-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    private DisposableWorldStore() {}

    public record Sweep(int removed, int busy, int invalid, List<String> errors) {
        public Sweep { errors = List.copyOf(errors); }
    }

    public static final class Lease implements AutoCloseable {
        private final Path root, owners, world, marker;
        private final FileChannel channel;
        private final FileLock lock;
        private boolean closed;

        private Lease(Path root, Path owners, Path world, Path marker, FileChannel channel, FileLock lock) {
            this.root = root; this.owners = owners; this.world = world; this.marker = marker;
            this.channel = channel; this.lock = lock;
        }
        public Path path() { return world; }

        /** Server and storage handles must already be retired. Retain the record if any proof fails. */
        public synchronized void retire() throws IOException {
            if (closed) throw new IllegalStateException("Disposable world ownership was released");
            boolean retired = false;
            try {
                if (!lock.isValid() || !validRecord(channel, world.getFileName().toString()))
                    throw new IOException("Disposable world ownership changed");
                verifyDirectory(owners);
                verifyRecordPath(owners, marker);
                verifyDirectChild(root, world);
                if (Files.exists(world, LinkOption.NOFOLLOW_LINKS)) {
                    if (!nativeUnlocked(world)) throw new IOException("Native world session is still locked: " + world);
                    erase(world);
                }
                retired = true;
            } finally {
                try { close(); }
                finally { if (retired) forgetMarker(owners, marker); }
            }
        }

        /** Release the control lock without deleting a world whose native retirement is uncertain. */
        @Override public synchronized void close() throws IOException {
            if (closed) return;
            closed = true;
            try { lock.release(); }
            finally { channel.close(); }
        }
    }

    public static Lease create(Path configuredRoot) throws IOException {
        Path root = Files.createDirectories(configuredRoot.toAbsolutePath().normalize()).toRealPath();
        Path owners = root.resolve(OWNER_DIRECTORY);
        Files.createDirectories(owners);
        verifyDirectory(owners);
        String name = "sandbox-" + UUID.randomUUID();
        Path world = root.resolve(name), marker = owners.resolve(name + ".lease");
        verifyDirectChild(root, world);
        FileChannel channel = FileChannel.open(marker, StandardOpenOption.CREATE_NEW,
                StandardOpenOption.READ, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        FileLock lock = null;
        boolean ready = false;
        try {
            lock = channel.tryLock();
            if (lock == null) throw new IOException("Cannot acquire new disposable world record");
            ByteBuffer bytes = ByteBuffer.wrap(record(name));
            while (bytes.hasRemaining()) channel.write(bytes);
            channel.force(true);
            // Never adopt an existing path, even one with the same randomly generated identifier.
            Files.createDirectory(world);
            ready = true;
            return new Lease(root, owners, world, marker, channel, lock);
        } finally {
            if (!ready) {
                try { if (lock != null) lock.release(); }
                finally {
                    try { channel.close(); }
                    finally { forgetMarker(owners, marker); }
                }
            }
        }
    }

    public static Sweep sweep(Path configuredRoot) throws IOException {
        if (!Files.isDirectory(configuredRoot)) return new Sweep(0,0,0,List.of());
        Path root = configuredRoot.toRealPath(), owners = root.resolve(OWNER_DIRECTORY);
        if (!Files.exists(owners, LinkOption.NOFOLLOW_LINKS)) return new Sweep(0,0,0,List.of());
        verifyDirectory(owners);
        int removed=0, busy=0, invalid=0;
        List<String> errors=new ArrayList<>();
        try (var entries = Files.newDirectoryStream(owners, "*.lease")) {
            for (Path marker : entries) {
                String file = marker.getFileName().toString();
                String name = file.substring(0,file.length()-".lease".length());
                if (!name.matches(NAME) || !Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS)) {
                    invalid++;
                    continue;
                }
                boolean retired=false;
                try {
                    verifyRecordPath(owners,marker);
                    try (FileChannel channel = FileChannel.open(marker, StandardOpenOption.READ,
                            StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS)) {
                        FileLock lock;
                        try { lock=channel.tryLock(); }
                        catch (OverlappingFileLockException otherOwner) { busy++; continue; }
                        if (lock==null) { busy++; continue; }
                        try (lock) {
                            if (!validRecord(channel,name)) { invalid++; continue; }
                            Path world=root.resolve(name);
                            verifyDirectChild(root,world);
                            if (Files.exists(world,LinkOption.NOFOLLOW_LINKS)) {
                                if (!nativeUnlocked(world)) { busy++; continue; }
                                erase(world);
                                removed++;
                            }
                            retired=true;
                        }
                    }
                } catch (IOException | RuntimeException problem) {
                    errors.add(file + ": " + problem.getMessage());
                } finally {
                    if (retired) forgetMarker(owners,marker);
                }
            }
        }
        return new Sweep(removed,busy,invalid,errors);
    }

    private static byte[] record(String name) {
        return (SIGNATURE + name + "\n").getBytes(StandardCharsets.UTF_8);
    }
    private static boolean validRecord(FileChannel channel, String name) throws IOException {
        byte[] expected=record(name);
        if (!name.matches(NAME) || channel.size()!=expected.length) return false;
        ByteBuffer actual=ByteBuffer.allocate(expected.length);
        channel.position(0);
        while (actual.hasRemaining()) {
            if (channel.read(actual)<0) return false;
        }
        return java.util.Arrays.equals(actual.array(),expected);
    }

    private static void verifyDirectory(Path directory) throws IOException {
        if (!Files.isDirectory(directory,LinkOption.NOFOLLOW_LINKS) || !directory.toRealPath().equals(directory))
            throw new IOException("Refusing redirected disposable world directory: " + directory);
    }
    private static void verifyDirectChild(Path root,Path child) throws IOException {
        verifyDirectory(root);
        if (!root.equals(child.getParent()) || !child.getFileName().toString().matches(NAME))
            throw new IOException("Not a direct disposable world child: " + child);
        if (Files.exists(child,LinkOption.NOFOLLOW_LINKS)) verifyDirectory(child);
    }
    private static void verifyRecordPath(Path owners,Path marker) throws IOException {
        verifyDirectory(owners);
        if (!owners.equals(marker.getParent()) || !Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS)
                || !marker.toRealPath().equals(marker))
            throw new IOException("Refusing redirected disposable world record: " + marker);
    }
    private static void forgetMarker(Path owners,Path marker) {
        // Another recovery process may have opened the already-retired record. In that case leave
        // the marker for a later sweep instead of trying to remove someone else's open handle.
        try {
            if (Files.exists(marker,LinkOption.NOFOLLOW_LINKS)) {
                verifyRecordPath(owners,marker);
                Files.deleteIfExists(marker);
            }
        } catch (IOException ignored) { }
    }

    private static boolean nativeUnlocked(Path world) throws IOException {
        verifyDirectory(world);
        Path session=world.resolve("session.lock");
        if (!Files.exists(session,LinkOption.NOFOLLOW_LINKS)) return true;
        if (!Files.isRegularFile(session,LinkOption.NOFOLLOW_LINKS) || !session.toRealPath().equals(session))
            throw new IOException("Refusing redirected native session lock: " + session);
        try (FileChannel channel=FileChannel.open(session,StandardOpenOption.READ,
                StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS)) {
            FileLock lock;
            try { lock=channel.tryLock(); }
            catch (OverlappingFileLockException active) { return false; }
            if (lock==null) return false;
            try (lock) { return true; }
        } catch (AccessDeniedException active) {
            return false;
        }
    }

    /** Validate the entire tree before deleting any entry. No symlink or junction traversal. */
    private static void erase(Path world) throws IOException {
        verifyDirectory(world);
        List<Path> entries=new ArrayList<>();
        Files.walkFileTree(world,new SimpleFileVisitor<>() {
            @Override public FileVisitResult preVisitDirectory(Path directory, BasicFileAttributes attrs) throws IOException {
                if (!directory.startsWith(world)) throw new IOException("Directory escaped disposable world");
                verifyDirectory(directory);
                entries.add(directory);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult visitFile(Path file,BasicFileAttributes attrs) throws IOException {
                if (!attrs.isRegularFile() || !file.startsWith(world) || !file.toRealPath().equals(file))
                    throw new IOException("Refusing redirected or special disposable file: " + file);
                entries.add(file);
                return FileVisitResult.CONTINUE;
            }
        });
        Collections.reverse(entries);
        for (Path path : entries) {
            if (!path.toRealPath().equals(path)) throw new IOException("Disposable path changed: " + path);
            Files.delete(path);
        }
    }
}
