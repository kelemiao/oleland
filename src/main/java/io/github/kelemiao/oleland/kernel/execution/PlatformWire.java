package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;

/**
 * Authenticated loopback bridge for Paper's single simulation thread and Folia's
 * region scheduler. Unlike Fabric ClockBridge, the region peer cannot negotiate
 * a fictitious global clock. An observation is one point, not an atomic world frame.
 */
public final class PlatformWire {
    public static final String ENV = "OLELAND_PLATFORM_BRIDGE_V1";
    private static final int MAGIC = 0x4f4c5042, VERSION = 1, TERRAIN_VERSION=2, LANDING_VERSION=3, ACTIVE_VERSION=4, BACKPACK_VERSION=5, GAMEPLAY_VERSION=6, SECRET = 32;
    public enum Kind { PAPER, FOLIA, PURPUR, NEOFORGE;
        public boolean singleClock(){return this!=FOLIA;}
    }
    public record Clock(boolean accepted, long gameTime, boolean frozen, boolean stepping, float rate) {
        public Clock {
            if (gameTime < 0 || !Float.isFinite(rate) || rate < 1 || rate > 10000)
                throw new IllegalArgumentException("Invalid clock");
        }
    }
    public record Reading(SignalTrace.Point point, long observedGameTime, SignalTrace.Sample sample, boolean owned) {
        public Reading {
            if (point == null || sample == null || observedGameTime < -1
                    || (sample.loaded() && (!owned || observedGameTime < 0))
                    || (!sample.loaded() && observedGameTime != -1))
                throw new IllegalArgumentException("Invalid regional observation");
        }
        public static Reading unavailable(SignalTrace.Point point, boolean owned) {
            return new Reading(point, -1, SignalTrace.Sample.UNLOADED, owned);
        }
    }

    /** Actual owned read of one archived chunk, not a global/atomic phase. */
    public record TerrainReading(int x,int z,long gameTime,boolean owned,String sha256){
        public TerrainReading{
            if(!ChunkSnapshot.valid(x,z)||gameTime<0||!owned||sha256==null||!sha256.matches("[0-9a-f]{64}"))
                throw new IllegalArgumentException("Invalid native static terrain reading");
        }
    }

    public interface Handler {
        /** A heartbeat runs on the platform's owning global scheduler, not the socket's thread. */
        boolean ready() throws Exception;
        Clock clock(TickCommand command) throws Exception;
        Reading observe(SignalTrace.Point point) throws Exception;
        default TerrainReading terrain(int x,int z)throws Exception{throw new UnsupportedOperationException("No terrain capability");}
        default boolean configureLanding(StaticTerrainPlan.Landing landing)throws Exception{return false;}
        default boolean configureBackpack(PlatformBackpack pack)throws Exception{return false;}
        default boolean configureGameplay(PlatformGameplay value)throws Exception{return false;}
        default PlatformGameplay.Receipt gameplayReceipt()throws Exception{return new PlatformGameplay.Receipt(PlatformBackpack.State.FAILED,"");}
        default PlatformBackpack.State backpackState()throws Exception{return PlatformBackpack.State.FAILED;}
        default boolean confirmTerrain()throws Exception{return false;}
        default PaperActivePlan.Reading prepareActive(int x,int z,WorldContext context,java.util.List<PaperActivePlan.Event> events)throws Exception{throw new UnsupportedOperationException("No active Paper phase");}
        default boolean confirmActive()throws Exception{return false;}
        default PaperActivePlan.Reading readActive()throws Exception{throw new UnsupportedOperationException("No active Paper phase");}
    }

    private final Kind kind;
    private final boolean terrain, landing, active, backpack, gameplay;
    private final long session;
    private final byte[] secret;
    private long sequence;

    private PlatformWire(Kind kind,long session,byte[] secret,boolean terrain,boolean landing,boolean active,boolean backpack,boolean gameplay) {
        if(kind==Kind.NEOFORGE&&(terrain||landing||active||backpack||gameplay))throw new IllegalArgumentException("NeoForge native v1 fresh diagnostics only");
        if(landing&&!terrain)throw new IllegalArgumentException("Landing requires terrain");
        if(active&&(kind!=Kind.PAPER||terrain||landing))throw new IllegalArgumentException("Distinct Paper-only active phase");
        if(backpack&&!landing)throw new IllegalArgumentException("Backpack requires verified native landing");
        if(gameplay&&(!landing||backpack))throw new IllegalArgumentException("Separate gameplay version required");
        this.gameplay=gameplay;this.backpack=backpack;this.terrain=terrain;this.landing=landing;this.active=active;
        this.kind = kind;
        this.session = session;
        this.secret = secret.clone();
    }

    static PlatformWire fresh(Kind kind){return fresh(kind,false);}
    static PlatformWire fresh(Kind kind,boolean terrain){return fresh(kind,terrain,false);}
    static PlatformWire fresh(Kind kind,boolean terrain,boolean landing) {
        var random = new SecureRandom();
        byte[] secret = new byte[SECRET]; random.nextBytes(secret);
        return new PlatformWire(kind, random.nextLong(), secret,terrain,landing,false,false,false);
    }

    static PlatformWire freshActivePaper(){
        var random=new SecureRandom();byte[] secret=new byte[SECRET];random.nextBytes(secret);
        return new PlatformWire(Kind.PAPER,random.nextLong(),secret,false,false,true,false,false);
    }

    static PlatformWire freshBackpack(Kind kind){
        var random=new SecureRandom();byte[] secret=new byte[SECRET];random.nextBytes(secret);
        return new PlatformWire(kind,random.nextLong(),secret,true,true,false,true,false);
    }
    static PlatformWire freshGameplay(Kind kind){
        var random=new SecureRandom();byte[] secret=new byte[SECRET];random.nextBytes(secret);
        return new PlatformWire(kind,random.nextLong(),secret,true,true,false,false,true);
    }
    private int version(){return gameplay?GAMEPLAY_VERSION:backpack?BACKPACK_VERSION:active?ACTIVE_VERSION:landing?LANDING_VERSION:terrain?TERRAIN_VERSION:VERSION;}
    String ticket(int port) {
        return port + ":" + session + ":" + Base64.getUrlEncoder().withoutPadding().encodeToString(secret)+(gameplay?":gameplay6":backpack?":backpack5":active?":paperphase4":landing?":terrain3":terrain?":terrain2":"");
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) throw new IOException("Platform bridge protocol/identity mismatch");
    }

    void accept(DataInputStream in, DataOutputStream out) throws IOException {
        require(in.readInt()==MAGIC && in.readInt()==version() && in.readLong()==session);
        byte[] supplied = new byte[SECRET];
        in.readFully(supplied);
        require(MessageDigest.isEqual(secret, supplied) && in.readUnsignedByte()==kind.ordinal());
        out.writeBoolean(true);
        out.flush();
    }

    private void header(DataOutputStream out, int opcode) throws IOException {
        out.writeLong(session); out.writeLong(++sequence); out.writeByte(opcode);
    }

    private void reply(DataInputStream in) throws IOException {
        require(in.readLong()==session && in.readLong()==sequence);
    }

    boolean heartbeat(DataInputStream in, DataOutputStream out) throws IOException {
        header(out, 0); out.flush(); reply(in); return in.readBoolean();
    }

    Clock clock(DataInputStream in, DataOutputStream out, TickCommand command) throws IOException {
        require(kind.singleClock());
        header(out, 1);
        out.writeByte(command==null ? 0 : command.kind().ordinal()+1);
        out.writeInt(command==null ? 0 : command.value());
        out.flush(); reply(in);
        try {
            return new Clock(in.readBoolean(), in.readLong(), in.readBoolean(), in.readBoolean(), in.readFloat());
        } catch (IllegalArgumentException invalid) { throw new IOException("Malformed Paper clock", invalid); }
    }

    Reading observe(DataInputStream in, DataOutputStream out, SignalTrace.Point point) throws IOException {
        header(out, 2); point.write(out); out.flush(); reply(in);
        try {
            var observed = SignalTrace.Point.read(in);
            require(point.equals(observed));
            return new Reading(observed, in.readLong(), SignalTrace.Sample.read(in), in.readBoolean());
        } catch (IllegalArgumentException invalid) { throw new IOException("Malformed regional sample", invalid); }
    }

    TerrainReading verifyTerrain(DataInputStream in,DataOutputStream out,StaticTerrainPlan.ChunkProof expected)throws IOException{
        require(terrain);header(out,3);out.writeInt(expected.x());out.writeInt(expected.z());out.flush();reply(in);
        try{
            var reading=new TerrainReading(in.readInt(),in.readInt(),in.readLong(),in.readBoolean(),in.readUTF());
            require(reading.x()==expected.x()&&reading.z()==expected.z());
            return reading;
        }catch(IllegalArgumentException invalid){throw new IOException("Malformed native terrain readback",invalid);}
    }

    boolean configureLanding(DataInputStream in,DataOutputStream out,StaticTerrainPlan.Landing point)throws IOException{
        require(landing);header(out,5);out.writeInt(point.x());out.writeInt(point.y());out.writeInt(point.z());out.flush();reply(in);
        boolean accepted=in.readBoolean();require(in.readInt()==point.x()&&in.readInt()==point.y()&&in.readInt()==point.z());
        return accepted;
    }

    boolean configureBackpack(DataInputStream in,DataOutputStream out,PlatformBackpack value)throws IOException{
        require(backpack);header(out,9);value.write(out);out.flush();reply(in);return in.readBoolean();
    }
    PlatformBackpack.State backpackState(DataInputStream in,DataOutputStream out)throws IOException{
        require(backpack);header(out,10);out.flush();reply(in);int status=in.readUnsignedByte();
        require(status<PlatformBackpack.State.values().length);return PlatformBackpack.State.values()[status];
    }
    boolean configureGameplay(DataInputStream in,DataOutputStream out,PlatformGameplay value)throws IOException{
        require(gameplay);header(out,11);value.write(out);out.flush();reply(in);return in.readBoolean();
    }
    PlatformGameplay.Receipt gameplayReceipt(DataInputStream in,DataOutputStream out)throws IOException{
        require(gameplay);header(out,12);out.flush();reply(in);return PlatformGameplay.Receipt.read(in);
    }
    boolean confirmTerrain(DataInputStream in,DataOutputStream out)throws IOException{
        require(terrain);header(out,4);out.flush();reply(in);return in.readBoolean();
    }

    PaperActivePlan.Reading prepareActive(DataInputStream in,DataOutputStream out,PaperActivePlan plan)throws IOException{
        require(active);header(out,6);var proof=plan.initial().proof();
        out.writeInt(proof.x());out.writeInt(proof.z());plan.initial().context().write(out);
        out.writeByte(plan.events().size());for(var event:plan.events())event.write(out);
        out.flush();reply(in);return PaperActivePlan.Reading.read(in);
    }
    boolean confirmActive(DataInputStream in,DataOutputStream out)throws IOException{
        require(active);header(out,7);out.flush();reply(in);return in.readBoolean();
    }
    PaperActivePlan.Reading readActive(DataInputStream in,DataOutputStream out)throws IOException{
        require(active);header(out,8);out.flush();reply(in);return PaperActivePlan.Reading.read(in);
    }

    private static TickCommand decode(int operation, int value) throws IOException {
        if (operation==0 && value==0) return null;
        require(operation>0 && operation<=TickCommand.Kind.values().length);
        try { return new TickCommand(TickCommand.Kind.values()[operation-1], value); }
        catch (IllegalArgumentException invalid) { throw new IOException("Invalid Paper clock command", invalid); }
    }

    public static Peer connect(String ticket, Kind kind) throws IOException {
        String[] parts=ticket.split(":", -1);
        require(parts.length==3||(parts.length==4&&(parts[3].equals("terrain2")||parts[3].equals("terrain3")||parts[3].equals("paperphase4")||parts[3].equals("backpack5")||parts[3].equals("gameplay6"))));
        boolean active=parts.length==4&&parts[3].equals("paperphase4"),terrain=parts.length==4&&!active,backpack=terrain&&parts[3].equals("backpack5"),gameplay=terrain&&parts[3].equals("gameplay6"),landing=terrain&&(parts[3].equals("terrain3")||backpack||gameplay);
        require(!active||kind==Kind.PAPER);
        byte[] secret=Base64.getUrlDecoder().decode(parts[2]); require(secret.length==SECRET);
        var wire=new PlatformWire(kind, Long.parseLong(parts[1]), secret,terrain,landing,active,backpack,gameplay);
        var socket=new Socket();
        try {
            socket.connect(new InetSocketAddress("127.0.0.1", Integer.parseInt(parts[0])), 5000);
            socket.setTcpNoDelay(true); socket.setSoTimeout(15000);
            var peer=new Peer(wire, socket);
            peer.out.writeInt(MAGIC); peer.out.writeInt(wire.version()); peer.out.writeLong(wire.session);
            peer.out.write(wire.secret); peer.out.writeByte(kind.ordinal()); peer.out.flush();
            require(peer.in.readBoolean());
            return peer;
        } catch (IOException | RuntimeException failure) {
            socket.close(); throw failure;
        }
    }

    public static final class Peer implements AutoCloseable {
        private final PlatformWire wire;
        private final Socket socket;
        private final DataInputStream in;
        private final DataOutputStream out;
        Peer(PlatformWire wire, Socket socket) throws IOException {
            this.wire=wire; this.socket=socket;
            in=new DataInputStream(socket.getInputStream());
            out=new DataOutputStream(new BufferedOutputStream(socket.getOutputStream()));
        }
        public void serve(Handler handler) throws Exception {
            var verifiedChunks=new java.util.HashSet<String>();boolean terrainConfirmed=false,landingConfigured=false,backpackConfigured=false,activePrepared=false,activeConfirmed=false;
            while (true) {
                require(in.readLong()==wire.session && in.readLong()==++wire.sequence);
                int opcode=in.readUnsignedByte();
                out.writeLong(wire.session); out.writeLong(wire.sequence);
                switch(opcode) {
                    case 0 -> out.writeBoolean(handler.ready());
                    case 1 -> {
                        require(wire.kind.singleClock()&&(!wire.active||activeConfirmed)); // Never present a region peer with a global tick command.
                        var clock=handler.clock(decode(in.readUnsignedByte(), in.readInt()));
                        out.writeBoolean(clock.accepted()); out.writeLong(clock.gameTime());
                        out.writeBoolean(clock.frozen()); out.writeBoolean(clock.stepping()); out.writeFloat(clock.rate());
                    }
                    case 2 -> {
                        require(!wire.active||activeConfirmed);
                        var point=SignalTrace.Point.read(in);
                        var reading=handler.observe(point);
                        require(reading.point().equals(point));
                        point.write(out); out.writeLong(reading.observedGameTime());
                        reading.sample().write(out); out.writeBoolean(reading.owned());
                    }
                    case 3 -> {
                        require(wire.terrain&&!terrainConfirmed&&verifiedChunks.size()<StaticTerrainPlan.MAX_CHUNKS);
                        int x=in.readInt(),z=in.readInt();require(ChunkSnapshot.valid(x,z)&&verifiedChunks.add(x+","+z));
                        var reading=handler.terrain(x,z);require(reading.x()==x&&reading.z()==z&&reading.owned());
                        out.writeInt(x);out.writeInt(z);out.writeLong(reading.gameTime());out.writeBoolean(true);out.writeUTF(reading.sha256());
                    }
                    case 4 -> {
                        require(wire.terrain&&!terrainConfirmed&&!verifiedChunks.isEmpty()&&(!wire.landing||landingConfigured)&&(!(wire.backpack||wire.gameplay)||backpackConfigured));
                        terrainConfirmed=handler.confirmTerrain();out.writeBoolean(terrainConfirmed);
                    }
                    case 5 -> {
                        require(wire.landing&&!terrainConfirmed&&!landingConfigured);
                        var point=new StaticTerrainPlan.Landing(in.readInt(),in.readInt(),in.readInt());
                        require(verifiedChunks.contains((point.x()>>4)+","+(point.z()>>4)));
                        landingConfigured=handler.configureLanding(point);out.writeBoolean(landingConfigured);
                        out.writeInt(point.x());out.writeInt(point.y());out.writeInt(point.z());
                    }
                    case 6 -> {
                        require(wire.active&&!activePrepared&&!activeConfirmed);
                        int x=in.readInt(),z=in.readInt();require(PaperActivePlan.remoteChunk(x,z));
                        var context=WorldContext.read(in);require(PaperActivePlan.deterministicContext(context));
                        int n=in.readUnsignedByte();require(n<=PaperActivePlan.MAX_EVENTS);
                        var events=new java.util.ArrayList<PaperActivePlan.Event>(n);
                        for(int i=0;i<n;i++){var event=PaperActivePlan.Event.read(in);require(event.x()>>4==x&&event.z()>>4==z);events.add(event);}
                        var reading=handler.prepareActive(x,z,context,java.util.List.copyOf(events));
                        require(reading.proof().x()==x&&reading.proof().z()==z);reading.write(out);activePrepared=true;
                    }
                    case 7 -> {
                        require(wire.active&&activePrepared&&!activeConfirmed);
                        activeConfirmed=handler.confirmActive();out.writeBoolean(activeConfirmed);
                    }
                    case 8 -> {
                        require(wire.active&&activeConfirmed);handler.readActive().write(out);
                    }
                    case 9 -> {
                        require(wire.backpack&&landingConfigured&&!terrainConfirmed&&!backpackConfigured);
                        backpackConfigured=handler.configureBackpack(PlatformBackpack.read(in));out.writeBoolean(backpackConfigured);
                    }
                    case 10 -> {
                        require(wire.backpack&&terrainConfirmed&&backpackConfigured);out.writeByte(handler.backpackState().ordinal());
                    }
                    case 11 -> {
                        require(wire.gameplay&&landingConfigured&&!terrainConfirmed&&!backpackConfigured);
                        backpackConfigured=handler.configureGameplay(PlatformGameplay.read(in));out.writeBoolean(backpackConfigured);
                    }
                    case 12 -> {
                        require(wire.gameplay&&terrainConfirmed&&backpackConfigured);handler.gameplayReceipt().write(out);
                    }
                    default -> throw new IOException("Unsupported platform operation");
                }
                out.flush();
            }
        }
        public void close() throws IOException { socket.close(); }
    }
}
