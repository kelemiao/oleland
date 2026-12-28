package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.util.Base64;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/** Independent v1 fixtures. Do not use the wire encoder to generate the expected header or replies. */
public final class ClockBridgeTest {
    private interface Attempt { void run() throws IOException; }

    private static void rejects(Attempt attempt) {
        try {
            attempt.run();
            throw new AssertionError("accepted a malformed frame");
        } catch (IOException expected) { }
    }

    private static DataInputStream hello(long session, byte[] secret, int version, int caps) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var frame = new DataOutputStream(bytes);
        frame.writeInt(0x4f4c434b);
        frame.writeInt(version);
        frame.writeLong(session);
        frame.write(secret);
        frame.writeInt(caps);
        return new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
    }

    private static DataInputStream reply(long session, long id, float rate) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var frame = new DataOutputStream(bytes);
        frame.writeLong(session);
        frame.writeLong(id);
        frame.writeBoolean(true);
        frame.writeLong(44);
        frame.writeBoolean(true);
        frame.writeBoolean(false);
        frame.writeFloat(rate);
        return new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
    }

    private static DataInputStream chunk(long session, long seq, int x, int length) throws IOException {
        var bytes = new ByteArrayOutputStream();
        var frame = new DataOutputStream(bytes);
        frame.writeLong(session);
        frame.writeLong(seq);
        frame.writeBoolean(true);
        frame.writeInt(x);
        frame.writeInt(42);
        frame.writeLong(33);
        frame.writeInt(length);
        frame.writeByte(10);
        return new DataInputStream(new ByteArrayInputStream(bytes.toByteArray()));
    }

    private static void snapshotExtension() throws IOException {
        var protocol = ClockBridge.fresh(true);
        String[] ticket = protocol.ticket(1).split(":");
        long session = Long.parseLong(ticket[1]);
        byte[] secret = Base64.getUrlDecoder().decode(ticket[2]);
        var out = new DataOutputStream(OutputStream.nullOutputStream());
        rejects(() -> protocol.accept(hello(session, secret, 1, 1), out));
        rejects(() -> protocol.accept(hello(session, secret, 1, 3), out));
        rejects(() -> protocol.accept(hello(session, secret, 1, 7), out));
        rejects(() -> protocol.accept(hello(session, secret, 1, 9), out));
        rejects(() -> protocol.accept(hello(session, secret, 1, 11), out));
        rejects(() -> protocol.accept(hello(session, secret, 1, 15), out));
        protocol.accept(hello(session, secret, 1, 27), out);
        rejects(() -> protocol.bootstrap(reply(session - 1, 0, 20), out, null));
        rejects(() -> protocol.capture(chunk(session, 1, -35, 0), out, -35, 42));
        rejects(() -> protocol.capture(chunk(session, 2, -35, 2), out, -35, 42));
        rejects(() -> protocol.capture(chunk(session, 3, -35, ChunkSnapshot.MAX_BYTES + 1), out, -35, 42));
        rejects(() -> protocol.capture(chunk(session, 4, 35, 1), out, -35, 42));
        rejects(() -> protocol.capture(chunk(session, 4, -35, 1), out, -35, 42));
        rejects(() -> protocol.capture(chunk(session - 1, 6, -35, 1), out, -35, 42));
        var accepted = protocol.capture(chunk(session, 7, -35, 1), out, -35, 42);
        byte[] bytes = accepted.nbt();
        bytes[0] = 0;
        if (accepted.nbt()[0] != 10 || accepted.gameTime() != 33) throw new AssertionError("mutable snapshot");
        if (ChunkSnapshot.valid(Integer.MIN_VALUE, 0) || ChunkSnapshot.valid(0, 1875000))
            throw new AssertionError("world bounds");
        System.out.println("PASS snapshot negotiation, scope, coordinates, length limit, truncation and immutability");
    }

    private static void batchFrames() throws IOException {
        var a = new ChunkSnapshot(-33, 42, 37, new byte[]{10, 20});
        var b = new ChunkSnapshot(-32, 42, 37, new byte[]{5});
        var c = new ChunkSnapshot(-32, 42, 38, new byte[]{5});
        var group = new ChunkBatch(List.of(a, b));
        for (var invalid : List.of(List.of(a, a), List.of(a, c), List.<ChunkSnapshot>of(), Collections.nCopies(65, a))) {
            try {
                new ChunkBatch(invalid);
                throw new AssertionError("accepted invalid batch");
            } catch (IllegalArgumentException expected) { }
        }
        var bytes = new ByteArrayOutputStream();
        group.write(new DataOutputStream(bytes));
        var received = ChunkBatch.read(input(bytes.toByteArray()));
        if (received.frames().getFirst().x() != -33 || received.frames().getLast().x() != -32
                || received.gameTime() != 37 || received.size() != 3) throw new AssertionError("batch order");
        for (int limit : new int[]{0, 2, 4, Integer.MAX_VALUE}) {
            byte[] frame = bytes.toByteArray();
            java.nio.ByteBuffer.wrap(frame).putInt(4, limit);
            rejects(() -> ChunkBatch.read(input(frame)));
        }
        for (int count : new int[]{-1, 0, 1, 3, 65}) {
            byte[] frame = bytes.toByteArray();
            java.nio.ByteBuffer.wrap(frame).putInt(0, count);
            rejects(() -> ChunkBatch.read(input(frame)));
        }
        for (int i = 0; i < bytes.size(); i++) {
            byte[] partial = Arrays.copyOf(bytes.toByteArray(), i);
            rejects(() -> ChunkBatch.read(input(partial)));
        }
        var peer = ClockBridge.fresh(true, true);
        var parts = peer.ticket(1).split(":");
        var session = Long.parseLong(parts[1]);
        byte[] secret = Base64.getUrlDecoder().decode(parts[2]);
        var discard = new DataOutputStream(OutputStream.nullOutputStream());
        rejects(() -> peer.accept(hello(session, secret, 1, 3), discard));
        rejects(() -> peer.accept(hello(session, secret, 1, 7), discard));
        rejects(() -> peer.accept(hello(session, secret, 1, 11), discard));
        rejects(() -> peer.accept(hello(session, secret, 1, 15), discard));
        rejects(() -> peer.accept(hello(session, secret, 1, 27), discard));
        peer.accept(hello(session, secret, 1, 31), discard);
        System.out.println("PASS group size, missing frames, mixed times, duplicate positions, order and capability");
    }

    private static DataInputStream input(byte[] bytes) {
        return new DataInputStream(new ByteArrayInputStream(bytes));
    }
    private static void startupReplies() throws IOException {
        var protocol = ClockBridge.fresh(true);
        long session = Long.parseLong(protocol.ticket(12345).split(":")[1]);
        var out = new DataOutputStream(OutputStream.nullOutputStream());
        String[] reasons = {"UNSPECIFIED", "OK", "INSTALL", "WORLD_START", "TICKING_TIMEOUT", "VERIFY"};
        for (int status = 0; status < reasons.length; status++) {
            var reply = java.nio.ByteBuffer.allocate(17).putLong(session).putLong(0).put((byte) status).array();
            try {
                protocol.bootstrap(input(reply), out, null);
                if (status != 1) throw new AssertionError("Accepted startup rejection");
            } catch (ClockBridge.StartupRejected failure) {
                if (!failure.reason().name().equals(reasons[status])) throw new AssertionError(failure);
            }
        }
        var unknown = java.nio.ByteBuffer.allocate(17).putLong(session).putLong(0).put((byte) 255).array();
        rejects(() -> protocol.bootstrap(input(unknown), out, null));
        rejects(() -> protocol.bootstrap(input(Arrays.copyOf(unknown, 16)), out, null));
        var stale = java.nio.ByteBuffer.allocate(17).putLong(session + 1).putLong(0).put((byte) 1).array();
        rejects(() -> protocol.bootstrap(input(stale), out, null));
        System.out.println("PASS bridge startup stages, legacy rejection, malformed and stale replies");
    }

    private static void playerFrames() throws IOException {
        var owner = new java.util.UUID(17, 19);
        var other = new java.util.UUID(17, 20);
        var protocol = ClockBridge.forPlayer(owner);
        var ticket = protocol.ticket(12345).split(":");
        long session = Long.parseLong(ticket[1]);
        var secret = Base64.getUrlDecoder().decode(ticket[2]);
        var out = new DataOutputStream(OutputStream.nullOutputStream());
        rejects(() -> protocol.accept(hello(session, secret, 1, 31), out));
        rejects(() -> protocol.accept(hello(session, secret, 1, 32), out));
        protocol.accept(hello(session, secret, 1, 33), out);
        var reply = java.nio.ByteBuffer.allocate(19).putLong(session).putLong(0).put((byte) 1).putShort((short) 0);
        rejects(() -> protocol.bootstrapPlayer(input(reply.array()), out, null));
        reply.putShort(17, (short) 54321);
        if (protocol.bootstrapPlayer(input(reply.array()), out, null) != 54321) throw new AssertionError("signed port");
        var payload = new byte[]{10, 0, 0, 0};
        var captured = new PlayerSnapshot(owner, 31, 5.5, -60, 2.25, 90, -20, 5, payload);
        payload[0] = 0;
        captured.inventory()[1] = 10;
        var bytes = new ByteArrayOutputStream();
        captured.write(new DataOutputStream(bytes));
        var wire = bytes.toByteArray();
        var frame = PlayerSnapshot.read(input(wire), owner);
        if (!Arrays.equals(frame.inventory(), new byte[]{10, 0, 0, 0}) || frame.selected() != 5
                || frame.yaw() != 90 || frame.gameTime() != 31) throw new AssertionError("mutated frame");
        rejects(() -> PlayerSnapshot.read(input(wire), other));
        rejects(() -> PlayerSnapshot.read(input(Arrays.copyOf(wire, wire.length - 1)), owner));
        for (int length : new int[]{0, -1, PlayerSnapshot.MAX_BYTES + 1}) {
            var forged = java.nio.ByteBuffer.wrap(wire.clone()).putInt(57, length);
            rejects(() -> PlayerSnapshot.read(input(forged.array()), owner));
        }
        for (var forged : List.of(java.nio.ByteBuffer.wrap(wire.clone()).putLong(16, -1),
                java.nio.ByteBuffer.wrap(wire.clone()).putDouble(24, Double.NaN),
                java.nio.ByteBuffer.wrap(wire.clone()).putDouble(32, 320),
                java.nio.ByteBuffer.wrap(wire.clone()).putDouble(40, -30000001),
                java.nio.ByteBuffer.wrap(wire.clone()).putFloat(48, Float.POSITIVE_INFINITY),
                java.nio.ByteBuffer.wrap(wire.clone()).putFloat(52, 91),
                java.nio.ByteBuffer.wrap(wire.clone()).put(56, (byte) 9)))
            rejects(() -> PlayerSnapshot.read(input(forged.array()), owner));
        var status = java.nio.ByteBuffer.allocate(17).putLong(session).putLong(1).put((byte) 0);
        if (protocol.observePlayer(input(status.array()), out).status() != PlayerSnapshot.Status.WAITING)
            throw new AssertionError("missing player became an empty inventory");
        rejects(() -> protocol.observePlayer(input(status.array()), out));
        status.putLong(8, 3).put(16, (byte) 42);
        rejects(() -> protocol.observePlayer(input(status.array()), out));
        status.putLong(0, session + 1).putLong(8, 4).put(16, (byte) 4);
        rejects(() -> protocol.observePlayer(input(status.array()), out));
        rejects(() -> ClockBridge.fresh(true).observePlayer(input(status.array()), out));
        rejects(() -> ClockBridge.forPlayer(other).bootstrapPlayer(input(reply.array()), out, captured));
        System.out.println("PASS player negotiation, port, identity, status, replay, bounds and immutable inventory");
    }

    public static void main(String[] args) throws Exception {
        playerFrames();
        startupReplies();
        batchFrames();
        snapshotExtension();
        var clock = ClockBridge.fresh();
        String[] ticket = clock.ticket(12345).split(":");
        long session = Long.parseLong(ticket[1]);
        byte[] key = Base64.getUrlDecoder().decode(ticket[2]);
        byte[] stale = key.clone();
        stale[1] ^= 1;
        var bytes = new ByteArrayOutputStream();
        var out = new DataOutputStream(bytes);
        rejects(() -> clock.accept(hello(session, key, 2, 1), out));
        rejects(() -> clock.accept(hello(session + 1, key, 1, 1), out));
        rejects(() -> clock.accept(hello(session, stale, 1, 1), out));
        rejects(() -> clock.accept(hello(session, key, 1, 0), out));
        if (bytes.size() != 0) throw new AssertionError("acknowledged invalid peer");
        clock.accept(hello(session, key, 1, 127), out);
        if (bytes.size() != 4 || bytes.toByteArray()[3] != 1) throw new AssertionError("capability intersection");
        var observed = clock.exchange(reply(session, 1, 20), out, TickCommand.PAUSE);
        if (!observed.frozen() || observed.gameTime() != 44) throw new AssertionError(observed);
        rejects(() -> clock.exchange(reply(session, 1, 20), out, null));
        rejects(() -> clock.exchange(reply(session + 1, 3, 20), out, null));
        rejects(() -> clock.exchange(reply(session, 4, Float.NaN), out, null));
        rejects(() -> clock.exchange(new DataInputStream(InputStream.nullInputStream()), out, null));
        System.out.println("PASS bridge version, session, credential, capabilities, duplicate and incomplete replies");
    }
}
