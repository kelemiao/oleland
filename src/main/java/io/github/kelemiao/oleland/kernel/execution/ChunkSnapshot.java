package io.github.kelemiao.oleland.kernel.execution;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.IOException;

/** One frozen 1.21.11 overworld chunk, uncompressed vanilla chunk NBT plus bridge event and entity metadata. */
public final class ChunkSnapshot {
    public static final int MAX_BYTES = 4 * 1024 * 1024;
    private final int x, z;
    private final long gameTime;
    private final byte[] nbt;

    public ChunkSnapshot(int x, int z, long gameTime, byte[] nbt) {
        this(x, z, gameTime, nbt, true);
    }

    private ChunkSnapshot(int x, int z, long gameTime, byte[] nbt, boolean copy) {
        if (!valid(x, z) || gameTime < 0 || nbt.length == 0 || nbt.length > MAX_BYTES)
            throw new IllegalArgumentException("Invalid snapshot envelope");
        this.x = x;
        this.z = z;
        this.gameTime = gameTime;
        this.nbt = copy ? nbt.clone() : nbt;
    }

    public static boolean valid(int x, int z) {
        return x >= -1875000 && x < 1875000 && z >= -1875000 && z < 1875000;
    }

    public int x() { return x; }
    public int z() { return z; }
    public long gameTime() { return gameTime; }
    public int size() { return nbt.length; }
    public byte[] nbt() { return nbt.clone(); }

    void write(DataOutput out) throws IOException {
        out.writeInt(x);
        out.writeInt(z);
        out.writeLong(gameTime);
        out.writeInt(nbt.length);
        out.write(nbt);
    }

    static ChunkSnapshot read(DataInput in) throws IOException { return read(in, MAX_BYTES); }

    static ChunkSnapshot read(DataInput in, int budget) throws IOException {
        int x = in.readInt(), z = in.readInt();
        long time = in.readLong();
        int size = in.readInt();
        if (!valid(x, z) || time < 0 || size < 1 || size > MAX_BYTES || size > budget) throw new IOException("Invalid chunk header");
        byte[] nbt = new byte[size];
        in.readFully(nbt);
        return new ChunkSnapshot(x, z, time, nbt, false);
    }
}
