package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.util.HashSet;
import java.util.List;

/** A bounded, ordered transfer from one frozen host. Only the protocol or a capture can assemble it. */
public final class ChunkBatch {
    public static final int MAX_CHUNKS = 64;
    public static final int MAX_BYTES = 32 * 1024 * 1024;

    public record Position(int x, int z) {
        public Position {
            if (!ChunkSnapshot.valid(x, z)) throw new IllegalArgumentException("Chunk outside world");
        }
    }

    private final List<ChunkSnapshot> frames;
    private final int size;

    ChunkBatch(List<ChunkSnapshot> frames) {
        checkCount(frames.size());
        this.frames = List.copyOf(frames);
        var seen = new HashSet<Position>();
        long time = gameTime();
        int total = 0;
        for (var frame : this.frames) {
            if (frame.gameTime() != time) throw new IllegalArgumentException("Mixed world times");
            if (!seen.add(new Position(frame.x(), frame.z()))) throw new IllegalArgumentException("Duplicate chunk");
            total += frame.size();
            if (total > MAX_BYTES) throw new IllegalArgumentException("Chunk batch exceeds budget");
        }
        this.size = total;
    }

    private static void checkCount(int count) {
        if (count <= 0 || count > MAX_CHUNKS) throw new IllegalArgumentException("Invalid chunk count");
    }

    static List<Position> validateRequest(List<Position> requested) {
        checkCount(requested.size());
        var positions = List.copyOf(requested);
        if (new HashSet<>(positions).size() != positions.size()) throw new IllegalArgumentException("Duplicate position");
        return positions;
    }

    public List<ChunkSnapshot> frames() { return frames; }
    public long gameTime() { return frames.getFirst().gameTime(); }
    public int size() { return size; }

    void write(DataOutput out) throws IOException {
        out.writeInt(frames.size());
        out.writeInt(size);
        for (var chunk : frames) chunk.write(out);
    }

    static ChunkBatch read(DataInput in) throws IOException {
        int count = in.readInt(), remaining = in.readInt();
        try {
            checkCount(count);
            if (remaining < count || remaining > MAX_BYTES) throw new IOException("Invalid batch size");
            var received = new java.util.ArrayList<ChunkSnapshot>(count);
            for (int i = 0; i < count; i++) {
                var frame = ChunkSnapshot.read(in, remaining);
                received.add(frame);
                remaining -= frame.size();
            }
            if (remaining != 0) throw new IOException("Incomplete chunk batch");
            return new ChunkBatch(received);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Malformed chunk batch", invalid);
        }
    }
}
