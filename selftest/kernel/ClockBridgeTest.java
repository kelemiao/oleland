package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.util.Base64;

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
        protocol.accept(hello(session, secret, 1, 3), out);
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

    public static void main(String[] args) throws Exception {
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
