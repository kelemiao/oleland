package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** One player and an ordered set of overworld chunks sampled inside one frozen simulation task. */
public final class FrozenSession {
    private final PlayerSnapshot player;
    private final ChunkBatch chunks;
    private final WorldContext context;

    private FrozenSession(PlayerSnapshot player, ChunkBatch chunks,WorldContext context) throws IOException {
        this.player = player;
        this.chunks = chunks;
        this.context=context;
        if(context!=null&&context.gameTime()!=player.gameTime())throw new IOException("World context is not from the frozen player tick");
        if (player.gameTime() != chunks.gameTime() || !positions().contains(owner(player)))
            throw new IOException("Player and terrain do not share a frozen tick and landing chunk");
    }

    public PlayerSnapshot player() { return player; }
    public ChunkBatch chunks() { return chunks; }
    /** Null means an older contextless frame; never invent world context on read. */
    public WorldContext context(){return context;}
    public List<ChunkBatch.Position> positions() {
        return chunks.frames().stream().map(f -> new ChunkBatch.Position(f.x(), f.z())).toList();
    }

    private static ChunkBatch.Position owner(PlayerSnapshot player) {
        return new ChunkBatch.Position((int) Math.floor(player.x()) >> 4, (int) Math.floor(player.z()) >> 4);
    }

    @FunctionalInterface public interface Reader {
        ChunkSnapshot read(int x, int z) throws IOException;
    }

    /** Missing terrain invalidates the whole transfer. Bound retained bytes as each chunk arrives. */
    public static FrozenSession capture(PlayerSnapshot player, List<ChunkBatch.Position> requested, Reader reader)
            throws IOException {
        return capture(player,null,requested,reader);
    }

    public static FrozenSession capture(PlayerSnapshot player,WorldContext context,List<ChunkBatch.Position> requested,Reader reader)throws IOException{
        var positions = ChunkBatch.validateRequest(requested);
        if (!positions.contains(owner(player))) return null;
        var frames = new ArrayList<ChunkSnapshot>(positions.size());
        int remaining = ChunkBatch.MAX_BYTES;
        for (var pos : positions) {
            var frame = reader.read(pos.x(), pos.z());
            if (frame == null || frame.gameTime() != player.gameTime()
                    || frame.x() != pos.x() || frame.z() != pos.z() || frame.size() > remaining) return null;
            frames.add(frame);
            remaining -= frame.size();
        }
        return new FrozenSession(player, new ChunkBatch(frames),context);
    }

    void write(DataOutput out) throws IOException {
        write(out,false);
    }

    void write(DataOutput out,boolean withContext)throws IOException{
        if(withContext!=(context!=null))throw new IOException("World context does not match negotiated frame format");
        player.write(out);
        chunks.write(out);
        if(withContext)context.write(out);
    }

    static FrozenSession read(DataInput in, UUID expected) throws IOException {
        return read(in,expected,false);
    }

    static FrozenSession read(DataInput in,UUID expected,boolean withContext)throws IOException{
        var player=PlayerSnapshot.read(in,expected);
        var chunks=ChunkBatch.read(in);
        return new FrozenSession(player,chunks,withContext?WorldContext.read(in):null);
    }
}
