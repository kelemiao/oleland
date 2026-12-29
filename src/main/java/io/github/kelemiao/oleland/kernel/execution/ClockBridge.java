package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

/**
 * Version 1. A clock-only peer uses fixed frames. Combined snapshots require a separate capability and a single reply.
 * No login credentials, paths, arbitrary commands, object streams or registrations travel on this socket.
 */
public final class ClockBridge {
    public static final String ENV = "OLELAND_TEST_CLOCK_V1";
    private static final int MAGIC = 0x4f4c434b;
    private static final int VERSION = 1;
    private static final int CLOCK = 1;
    private static final int SNAPSHOT = 2;
    private static final int BATCH = 4;
    // Earlier chunk peers would silently discard the pending event queue on import.
    private static final int BLOCK_EVENTS = 8;
    private static final int ACTIVE_ENTITIES = 16;
    private static final int PLAYER = 32;
    private static final int SESSION = 64;
    private static final int SIGNALS = 128;
    // Older peers advertised separate SESSION and SIGNALS yet rejected their
    // combination. This distinct capability prevents a false negotiation.
    private static final int SESSION_SIGNALS = 256;
    private static final int WORLD_CONTEXT = 512;
    // Strict, native player admission after external verification of actual saved state.
    // Distinct from old PLAYER observations, which alone accepted a player.
    private static final int PLAYER_ADMISSION = 1024;
    private static final int TERRAIN = SNAPSHOT | BLOCK_EVENTS | ACTIVE_ENTITIES;
    private static final int COMBINED = CLOCK | TERRAIN | BATCH | PLAYER | SESSION;
    private static final int SECRET_BYTES = 32;

    public record State(boolean accepted, long gameTime, boolean frozen, boolean stepping, float rate) {}

    /** Version 1 reserves 1 for success. Older peers report 0 for every rejection. */
    public enum Rejection {
        UNSPECIFIED(0), INSTALL(2), WORLD_START(3), TICKING_TIMEOUT(4), VERIFY(5);

        private final int code;
        Rejection(int code) { this.code = code; }

        private static Rejection decode(int status) throws IOException {
            for (var reason : values()) if (reason.code == status) return reason;
            throw new IOException("Invalid bridge startup status " + status);
        }
    }

    public static final class StartupRejected extends IOException {
        private final Rejection reason;

        private StartupRejected(Rejection reason) {
            super("Dedicated server rejected snapshot: " + reason);
            this.reason = reason;
        }

        public Rejection reason() { return reason; }
    }

    @FunctionalInterface public interface Handler {
        /** A null command requests an observation without changing the world. */
        State handle(TickCommand command) throws Exception;
    }

    private final long session;
    private final byte[] secret;
    private final boolean chunks;
    private final boolean batch;
    private long sequence;
    private UUID player;
    private boolean signals,worldContext,playerAdmission;
    private long signalGeneration;
    private List<SignalTrace.Point> signalPoints = List.of();

    private ClockBridge(long session, byte[] secret, boolean chunks, boolean batch) {
        if (batch && !chunks) throw new IllegalArgumentException("Missing snapshot support");
        this.batch = batch;
        this.chunks = chunks;
        this.session = session;
        this.secret = secret;
    }

    static ClockBridge fresh() { return fresh(false); }

    static ClockBridge fresh(boolean chunks) { return fresh(chunks, false); }

    static ClockBridge fresh(boolean chunks, boolean batch) {
        SecureRandom random = new SecureRandom();
        byte[] secret = new byte[SECRET_BYTES];
        random.nextBytes(secret);
        return new ClockBridge(random.nextLong(), secret, chunks, batch);
    }

    static ClockBridge forSignals() {
        var bridge = fresh();
        bridge.signals = true;
        return bridge;
    }

    static ClockBridge forPlayer(UUID id) {
        var bridge = fresh();
        bridge.player = java.util.Objects.requireNonNull(id);
        return bridge;
    }

    static ClockBridge forSavedPlayer(UUID id) {
        var bridge=forPlayer(id);
        bridge.playerAdmission=true;
        return bridge;
    }

    public boolean playerAdmission(){return playerAdmission;}

    static ClockBridge forSession(UUID id) {return forSession(id,false);}

    static ClockBridge forSession(UUID id,boolean worldContext) {
        var bridge = fresh(true, true);
        bridge.worldContext=worldContext;
        bridge.player = java.util.Objects.requireNonNull(id);
        return bridge;
    }

    static ClockBridge forSessionSignals(UUID id) {return forSessionSignals(id,false);}

    static ClockBridge forSessionSignals(UUID id,boolean worldContext) {
        var bridge=forSession(id,worldContext);
        bridge.signals=true;
        return bridge;
    }

    String ticket(int port) {
        return port + ":" + session + ":" + Base64.getUrlEncoder().encodeToString(secret);
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("Clock bridge handshake or message mismatch");
    }

    private void hello(DataOutputStream out) throws IOException {
        out.writeInt(MAGIC);
        out.writeInt(VERSION);
        out.writeLong(session);
        out.write(secret);
        out.writeInt(COMBINED | SIGNALS | SESSION_SIGNALS | WORLD_CONTEXT | PLAYER_ADMISSION);
        out.flush();
    }

    void accept(DataInputStream in, DataOutputStream out) throws IOException {
        require(in.readInt() == MAGIC && in.readInt() == VERSION && in.readLong() == session);
        byte[] received = new byte[SECRET_BYTES];
        in.readFully(received);
        require(MessageDigest.isEqual(secret, received));
        int required = CLOCK | (chunks ? TERRAIN : 0) | (batch ? BATCH : 0) | (player != null ? PLAYER : 0);
        if (chunks && player != null) required = COMBINED;
        if (signals) {
            required |= SIGNALS;
            if(chunks&&player!=null)required|=SESSION_SIGNALS;
        }
        if(worldContext){require(chunks&&player!=null);required|=WORLD_CONTEXT;}
        if(playerAdmission){require(player!=null&&!chunks&&!signals&&!worldContext);required|=PLAYER_ADMISSION;}
        int common = in.readInt() & required;
        require(common == required);
        out.writeInt(common);
        out.flush();
    }

    private static int opcode(TickCommand command) {
        if (command == null) return 0;
        return switch (command.kind()) {
            case PAUSE -> 1;
            case RESUME -> 2;
            case STEP -> 3;
            case RATE -> 4;
        };
    }

    private static TickCommand decode(int code, int value) throws IOException {
        if (code == 0 && value == 0) return null;
        var kind = switch (code) {
            case 1 -> TickCommand.Kind.PAUSE;
            case 2 -> TickCommand.Kind.RESUME;
            case 3 -> TickCommand.Kind.STEP;
            case 4 -> TickCommand.Kind.RATE;
            default -> throw new IOException("Unknown clock operation");
        };
        try {
            return new TickCommand(kind, value);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid clock parameter", invalid);
        }
    }

    State exchange(DataInputStream in, DataOutputStream out, TickCommand command) throws IOException {
        out.writeLong(session);
        out.writeLong(++sequence);
        out.writeByte(opcode(command));
        out.writeInt(command == null ? 0 : command.value());
        out.flush();
        require(in.readLong() == session && in.readLong() == sequence);
        State result = new State(in.readBoolean(), in.readLong(), in.readBoolean(), in.readBoolean(), in.readFloat());
        require(Float.isFinite(result.rate()) && result.rate() > 0);
        return result;
    }

    void bootstrap(DataInputStream in, DataOutputStream out, ChunkBatch initial) throws IOException {
        require(player == null);
        if (!chunks) return;
        out.writeLong(session);
        out.writeLong(0);
        out.writeBoolean(initial != null);
        if (initial != null) {
            if (batch) initial.write(out);
            else {
                require(initial.frames().size() == 1);
                initial.frames().getFirst().write(out);
            }
        }
        out.flush();
        require(in.readLong() == session && in.readLong() == 0);
        int status = in.readUnsignedByte();
        if (status != 1) throw new StartupRejected(Rejection.decode(status));
    }

    int bootstrapPlayer(DataInputStream in, DataOutputStream out, PlayerSnapshot initial) throws IOException {
        return bootstrapPlayer(in, out, initial, null);
    }

    int bootstrapPlayer(DataInputStream in, DataOutputStream out, PlayerSnapshot initial, ChunkBatch terrain)
            throws IOException {
        return bootstrapPlayer(in,out,initial,terrain,null);
    }

    int bootstrapPlayer(DataInputStream in,DataOutputStream out,PlayerSnapshot initial,ChunkBatch terrain,WorldContext context)throws IOException{
        require(player != null && (initial == null || initial.id().equals(player)));
        require(initial==null?context==null:worldContext==(context!=null));
        if(context!=null)require(context.gameTime()==initial.gameTime()&&terrain!=null&&terrain.gameTime()==context.gameTime());
        require(chunks ? (initial == null) == (terrain == null) : terrain == null);
        out.writeLong(session);
        out.writeLong(0);
        out.writeLong(player.getMostSignificantBits());
        out.writeLong(player.getLeastSignificantBits());
        out.writeBoolean(initial != null);
        if (initial != null) initial.write(out);
        if (terrain != null) terrain.write(out);
        if(context!=null)context.write(out);
        out.flush();
        require(in.readLong() == session && in.readLong() == 0);
        int status = in.readUnsignedByte();
        if (status != 1) throw new StartupRejected(Rejection.decode(status));
        int port = in.readUnsignedShort();
        require(port != 0);
        return port;
    }

    PlayerSnapshot.Observation observePlayer(DataInputStream in, DataOutputStream out) throws IOException {
        require(player != null);
        out.writeLong(session);
        out.writeLong(++sequence);
        out.writeByte(6);
        out.writeInt(0);
        out.flush();
        require(in.readLong() == session && in.readLong() == sequence);
        return PlayerSnapshot.Observation.read(in, player);
    }

    State approvePlayer(DataInputStream in,DataOutputStream out,byte[] receipt)throws IOException{
        require(playerAdmission&&receipt.length==32);
        out.writeLong(session);out.writeLong(++sequence);out.writeByte(10);out.writeInt(32);out.write(receipt);out.flush();
        require(in.readLong()==session&&in.readLong()==sequence);
        State state=new State(in.readBoolean(),in.readLong(),in.readBoolean(),in.readBoolean(),in.readFloat());
        require(Float.isFinite(state.rate())&&state.rate()>0);
        return state;
    }

    FrozenSession captureSession(DataInputStream in, DataOutputStream out, List<ChunkBatch.Position> positions)
            throws IOException {
        require(chunks && player != null);
        out.writeLong(session);
        out.writeLong(++sequence);
        out.writeByte(7);
        out.writeInt(positions.size());
        for (var pos : positions) {
            out.writeInt(pos.x());
            out.writeInt(pos.z());
        }
        out.flush();
        require(in.readLong() == session && in.readLong() == sequence);
        int code = in.readUnsignedByte();
        if (code == 0) return null;
        require(code == 1);
        var frame = FrozenSession.read(in, player,worldContext);
        require(frame.positions().equals(positions));
        return frame;
    }

    @FunctionalInterface public interface SessionReader {
        FrozenSession capture(List<ChunkBatch.Position> positions) throws Exception;
    }

    @FunctionalInterface public interface PlayerAdmission {
        State approve(byte[] digest)throws Exception;
    }

    @FunctionalInterface public interface PlayerReader {
        PlayerSnapshot.Observation observe() throws Exception;
    }

    ChunkSnapshot capture(DataInputStream in, DataOutputStream out, int x, int z) throws IOException {
        require(chunks && player == null && ChunkSnapshot.valid(x, z));
        out.writeLong(session);
        out.writeLong(++sequence);
        out.writeByte(5);
        out.writeInt(x);
        out.writeInt(z);
        out.flush();
        require(in.readLong() == session && in.readLong() == sequence);
        int code = in.readUnsignedByte();
        if (code == 0) return null;
        require(code == 1);
        var frame = ChunkSnapshot.read(in);
        require(frame.x() == x && frame.z() == z);
        return frame;
    }

    SignalTrace configureSignals(DataInputStream in, DataOutputStream out, List<SignalTrace.Point> requested)
            throws IOException {
        require(signals);
        var points = SignalTrace.validatePoints(requested);
        out.writeLong(session);
        out.writeLong(++sequence);
        out.writeByte(8);
        out.writeInt(points.size());
        for (var point : points) point.write(out);
        out.flush();
        require(in.readLong() == session && in.readLong() == sequence);
        var trace = SignalTrace.read(in);
        require(trace.generation() == signalGeneration + 1 && trace.points().equals(points)
                && trace.frames().size() == (points.isEmpty() ? 0 : 1));
        signalGeneration = trace.generation();
        signalPoints = points;
        return trace;
    }

    SignalTrace readSignals(DataInputStream in, DataOutputStream out) throws IOException {
        require(signals);
        out.writeLong(session);
        out.writeLong(++sequence);
        out.writeByte(9);
        out.writeInt(0);
        out.flush();
        require(in.readLong() == session && in.readLong() == sequence);
        var trace = SignalTrace.read(in);
        require(trace.generation() == signalGeneration && trace.points().equals(signalPoints));
        return trace;
    }

    public interface SignalReader {
        SignalTrace configure(List<SignalTrace.Point> points) throws Exception;
        SignalTrace read() throws Exception;
    }

    @FunctionalInterface public interface Reader {
        /** Unloaded chunks and running worlds are unavailable. Never generate terrain for a read. */
        ChunkSnapshot capture(int x, int z) throws Exception;
    }

    /** The one bootstrap frame is consumed before the server starts loading its world. */
    public static Peer connect(String ticket) throws IOException {
        String[] parts = ticket.split(":", -1);
        require(parts.length == 3);
        ClockBridge bridge = new ClockBridge(Long.parseLong(parts[1]), Base64.getUrlDecoder().decode(parts[2]), true, true);
        require(bridge.secret.length == SECRET_BYTES);
        var socket = new Socket();
        try {
            socket.connect(new InetSocketAddress("127.0.0.1", Integer.parseInt(parts[0])), 5000);
            socket.setSoTimeout(10000);
            socket.setTcpNoDelay(true);
            return new Peer(bridge, socket);
        } catch (IOException | RuntimeException failure) {
            socket.close();
            throw failure;
        }
    }

    public static final class Peer implements AutoCloseable {
        private final Socket socket;
        private final DataInputStream in;
        private final DataOutputStream out;
        private final ClockBridge bridge;
        private final boolean chunks;
        private ChunkBatch initial;
        private PlayerSnapshot initialPlayer;
        private WorldContext initialContext;
        private boolean replied, booted;

        private Peer(ClockBridge bridge, Socket socket) throws IOException {
            this.socket = socket;
            this.bridge = bridge;
            in = new DataInputStream(socket.getInputStream());
            out = new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
            bridge.hello(out);
            int requested = in.readInt();
            bridge.signals = (requested & SIGNALS) != 0;
            bridge.worldContext=(requested&WORLD_CONTEXT)!=0;
            bridge.playerAdmission=(requested&PLAYER_ADMISSION)!=0;
            int capabilities = requested & ~(SIGNALS|SESSION_SIGNALS|WORLD_CONTEXT|PLAYER_ADMISSION);
            require(!bridge.playerAdmission||(capabilities==(CLOCK|PLAYER)&&!bridge.signals&&!bridge.worldContext));
            require(!bridge.worldContext||capabilities==COMBINED);
            // A combined recorder must explicitly negotiate the new bit. Legacy
            // clock/session/recorder-only peers keep their original semantics.
            boolean combinedRecorder=bridge.signals&&capabilities==COMBINED;
            require(((requested&SESSION_SIGNALS)!=0)==combinedRecorder);
            require(!bridge.signals || capabilities == CLOCK || combinedRecorder);
            require(capabilities == CLOCK || capabilities == (CLOCK | PLAYER) || capabilities == (CLOCK | TERRAIN)
                    || capabilities == (CLOCK | TERRAIN | BATCH) || capabilities == COMBINED);
            chunks = (capabilities & SNAPSHOT) != 0;
            if ((capabilities & PLAYER) != 0) {
                require(in.readLong() == bridge.session && in.readLong() == 0);
                bridge.player = new UUID(in.readLong(), in.readLong());
                if (in.readBoolean()) {
                    require(!bridge.playerAdmission);
                    if (chunks) {
                        var frame = FrozenSession.read(in, bridge.player,bridge.worldContext);
                        initialContext=frame.context();
                        initialPlayer = frame.player();
                        initial = frame.chunks();
                    } else initialPlayer = PlayerSnapshot.read(in, bridge.player);
                }
            } else if (chunks) {
                require(in.readLong() == bridge.session && in.readLong() == 0);
                if (in.readBoolean()) {
                    initial = (capabilities & BATCH) != 0 ? ChunkBatch.read(in)
                            : new ChunkBatch(java.util.List.of(ChunkSnapshot.read(in)));
                }
            }
        }

        public boolean playerAdmission(){return bridge.playerAdmission;}
        public boolean combined() { return chunks && bridge.player != null; }
        public boolean signals() { return bridge.signals; }
        public boolean worldContext(){return bridge.worldContext;}
        public WorldContext initialContext(){return initialContext;}
        public UUID playerId() { return bridge.player; }
        public PlayerSnapshot initialPlayer() { return initialPlayer; }
        public ChunkBatch initial() { return initial; }

        private void header() throws IOException {
            out.writeLong(bridge.session);
            out.writeLong(bridge.sequence);
        }

        public void acknowledge(boolean success) throws IOException {
            finishBootstrap(success ? 1 : Rejection.UNSPECIFIED.code, 0);
        }

        public void acknowledgePlayer(int port) throws IOException {
            require(bridge.player != null && port > 0 && port <= 65535);
            finishBootstrap(1, port);
        }

        /** Keep exception text, file names and private mod information in the child's log. */
        public void reject(Rejection reason) throws IOException {
            finishBootstrap(reason.code, 0);
        }

        private void finishBootstrap(int status, int port) throws IOException {
            require(!replied && (bridge.player == null || status != 1 || port != 0));
            replied = true;
            booted = status == 1;
            initial = null;
            initialPlayer = null;
            initialContext=null;
            if (!chunks && bridge.player == null) return;
            header();
            out.writeByte(status);
            if (port != 0) out.writeShort(port);
            out.flush();
        }

        public void serve(Handler handler, Reader reader) throws Exception {
            serve(handler, reader, null);
        }

        public void serve(Handler handler, Reader reader, PlayerReader players) throws Exception {
            serve(handler, reader, players, null);
        }

        public void serve(Handler handler, Reader reader, PlayerReader players, SessionReader sessions) throws Exception {
            serve(handler, reader, players, sessions, null);
        }

        public void serve(Handler handler, Reader reader, PlayerReader players, SessionReader sessions,
                          SignalReader signalReader) throws Exception {
            serve(handler,reader,players,sessions,signalReader,null);
        }

        public void serve(Handler handler,Reader reader,PlayerReader players,SessionReader sessions,
                          SignalReader signalReader,PlayerAdmission admission)throws Exception {
            require((admission!=null)==bridge.playerAdmission);
            require(booted && (players != null) == (bridge.player != null) && combined() == (sessions != null)
                    && (signalReader != null) == bridge.signals);
            while (true) {
                require(in.readLong() == bridge.session && in.readLong() == ++bridge.sequence);
                int opcode = in.readUnsignedByte();
                int value = in.readInt();
                if(opcode==10){
                    require(bridge.playerAdmission&&admission!=null&&value==32);
                    var digest=new byte[32];in.readFully(digest);
                    State reply=admission.approve(digest);
                    header();out.writeBoolean(reply.accepted());out.writeLong(reply.gameTime());
                    out.writeBoolean(reply.frozen());out.writeBoolean(reply.stepping());out.writeFloat(reply.rate());
                } else if (opcode == 8) {
                    require(bridge.signals && value >= 0 && value <= SignalTrace.CHANNELS);
                    try {
                        var points = new java.util.ArrayList<SignalTrace.Point>(value);
                        for (int i=0; i<value; i++) points.add(SignalTrace.Point.read(in));
                        var result = signalReader.configure(SignalTrace.validatePoints(points));
                        header();
                        result.write(out);
                    } catch (IllegalArgumentException invalid) {
                        throw new IOException("Invalid signal configuration", invalid);
                    }
                } else if (opcode == 9) {
                    require(bridge.signals && value == 0);
                    var result = signalReader.read();
                    header();
                    result.write(out);
                } else if (opcode == 7) {
                    require(combined() && value > 0 && value <= ChunkBatch.MAX_CHUNKS);
                    var requested = new java.util.ArrayList<ChunkBatch.Position>(value);
                    try {
                        for (int i = 0; i < value; i++)
                            requested.add(new ChunkBatch.Position(in.readInt(), in.readInt()));
                        var result = sessions.capture(ChunkBatch.validateRequest(requested));
                        header();
                        out.writeBoolean(result != null);
                        if (result != null) result.write(out,bridge.worldContext);
                    } catch (IllegalArgumentException invalid) {
                        throw new IOException("Invalid session request", invalid);
                    }
                } else if (opcode == 6) {
                    require(players != null && value == 0);
                    var result = players.observe();
                    header();
                    result.write(out);
                } else if (opcode == 5) {
                    int z = in.readInt();
                    require(chunks && !combined() && ChunkSnapshot.valid(value, z));
                    var snapshot = reader.capture(value, z);
                    header();
                    out.writeBoolean(snapshot != null);
                    if (snapshot != null) snapshot.write(out);
                } else {
                    State reply = handler.handle(decode(opcode, value));
                    header();
                    out.writeBoolean(reply.accepted());
                    out.writeLong(reply.gameTime());
                    out.writeBoolean(reply.frozen());
                    out.writeBoolean(reply.stepping());
                    out.writeFloat(reply.rate());
                }
                out.flush();
            }
        }

        @Override public void close() throws IOException { socket.close(); }
    }
}
