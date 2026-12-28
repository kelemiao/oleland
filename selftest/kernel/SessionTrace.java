import io.github.kelemiao.oleland.kernel.execution.*;
import java.io.*;
import java.util.*;
import java.nio.file.Path;
import java.util.concurrent.*;
import net.minecraft.nbt.*;

/** Compare the real receiver without a fixture mod. The oracle is the source JVM's subsequent ticks. */
final class SessionTrace {
    static final List<ChunkBatch.Position> AREA = List.of(new ChunkBatch.Position(-33, 42),
            new ChunkBatch.Position(-32, 42));
    private static final String ENTITIES = "oleland:active_entities";
    private static final String EVENTS = "oleland:pending_block_events";
    private final List<FrozenSession> reference;
    final boolean drift;

    SessionTrace() { this(new ArrayList<>(), false); }

    private SessionTrace(List<FrozenSession> frames, boolean drift) {
        reference = frames;
        this.drift = drift;
    }

    SessionTrace replay(int offset, boolean drift) {
        return new SessionTrace(List.copyOf(reference.subList(offset, offset + 11)), drift);
    }

    SessionTrace archived(Path path,String review)throws IOException{
        var original=initial();
        SessionArchive.writeNew(path,review,original);
        var restored=SessionArchive.read(path,review,original.player().id());
        if(!restored.positions().equals(original.positions())||restored.player().gameTime()!=original.player().gameTime()
                ||!Arrays.equals(restored.player().inventory(),original.player().inventory())||!Objects.equals(original.context(),restored.context()))
            throw new AssertionError("archive lost player or ordered chunks");
        for(int i=0;i<original.chunks().frames().size();i++)
            if(!Arrays.equals(original.chunks().frames().get(i).nbt(),restored.chunks().frames().get(i).nbt()))
                throw new AssertionError("archive lost native chunk NBT");
        // A contextless v1 archive keeps its older semantics; v2 contains exact native context.
        var oldPlayer=PlayerProcessTest.legacy(original.player());
        var oldSession=FrozenSession.capture(oldPlayer,original.positions(),(x,z)->original.chunks().frames().stream()
                .filter(f->f.x()==x&&f.z()==z).findFirst().orElse(null));
        var oldArchive=path.resolveSibling("legacy-inventory-session.oleland");
        SessionArchive.writeNew(oldArchive,review,oldSession);
        var oldRestored=SessionArchive.read(oldArchive,review,oldPlayer.id());
        if(oldRestored.context()!=null||!Arrays.equals(oldPlayer.inventory(),oldRestored.player().inventory())||!oldRestored.positions().equals(original.positions()))
            throw new AssertionError("Legacy inventory archive lost material");
        System.out.println("PASS older inventory-only native session archive remains readable");
        if(restored.context()==null)throw new AssertionError("New actual archive lost native world context");
        System.out.println("PASS actual v2 world context archived and reopened exactly, v1 remains explicitly absent");
        var frames=new ArrayList<>(reference);
        frames.set(0,restored);
        System.out.println("PASS archived and reopened actual frozen native player/chunk frame");
        return new SessionTrace(List.copyOf(frames),drift);
    }

    @FunctionalInterface interface PlayerCheck {
        void compare(PlayerSnapshot player, long time) throws IOException;
    }

    FrozenSession initial() { return reference.isEmpty() ? null : reference.getFirst(); }

    private static <T> T get(CompletionStage<T> stage) throws Exception {
        return stage.toCompletableFuture().get(8, TimeUnit.SECONDS);
    }

    private static void step(FabricProcessBackend.Link link, long time) throws Exception {
        if (!get(link.apply(TickCommand.step(1))).accepted()) throw new AssertionError("step denied");
        for (int i = 0; i < 100; i++) {
            Thread.sleep(25);
            var clock = get(link.readClock());
            if (clock.frozen() && !clock.stepping() && clock.gameTime() == time + 1) return;
        }
        throw new AssertionError("did not reach tick " + (time + 1));
    }

    void check(FabricProcessBackend.Link link, long time, PlayerCheck player) throws Exception {
        boolean receiver = initial() != null;
        if (get(link.captureSession(List.of(AREA.getLast()))).isPresent()
                || get(link.captureSession(List.of(AREA.getFirst(), new ChunkBatch.Position(500, 500)))).isPresent()
                || (receiver && get(link.captureSession(List.of(AREA.getFirst()))).isPresent())
                || get(link.apply(TickCommand.RESUME)).accepted() || get(link.apply(TickCommand.step(1))).accepted())
            throw new AssertionError("partial handoff released clock");
        if (!receiver) {
            player.compare(get(link.captureSession(AREA)).orElseThrow().player(), time);
            step(link, time++);
            step(link, time++);
        } else if (time != initial().player().gameTime()) throw new AssertionError("wrong restored world time");
        if (drift) {
            if (get(link.captureSession(AREA)).isPresent()
                    || get(link.observePlayer()).status() != PlayerSnapshot.Status.REJECTED
                    || get(link.apply(TickCommand.step(1))).accepted() || get(link.apply(TickCommand.RESUME)).accepted()
                    || get(link.readClock()).gameTime() != time)
                throw new AssertionError("released a machine modified during login");
            System.out.println("PASS rejected native context or container drift during frozen login, no step or resume");
            return;
        }
        for (int tick = 0; tick <= (receiver ? 10 : 11); tick++) {
            if (tick != 0) step(link, time++);
            var frame = get(link.captureSession(AREA)).orElseThrow();
            player.compare(frame.player(), time);
            if (receiver) {
                var expected = reference.get(tick);
                if(!Objects.equals(expected.context(),frame.context()))throw new AssertionError("Native world context diverged at +"+tick+": "+expected.context()+" vs "+frame.context());
                for (int i = 0; i < AREA.size(); i++) {
                    var before = values(expected.chunks().frames().get(i));
                    var after = values(frame.chunks().frames().get(i));
                    for (var key : before.keySet())
                        if (!before.get(key).equals(after.get(key)))
                            throw new AssertionError("diverged at +" + tick + " " + AREA.get(i) + " " + key
                                    + ": " + before.get(key) + " vs " + after.get(key));
                }
            } else {
                if (tick == 0 || tick == 5) checkActivity(frame, tick);
                checkWorldContext(frame,tick==0?null:reference.getLast());
                reference.add(frame);
            }
            System.out.println("SESSION " + (receiver ? "verified" : "source") + " +" + tick + " gameTime=" + time);
        }
        if(receiver)System.out.println("PASS native context (day, difficulty/lock, weather flags/counters/levels, bounded vanilla rules and stationary border) source/receiver exact at same tick and next 10");
        if (receiver) System.out.println("PASS same frozen tick and next ten ticks: player, terrain, containers, "
                + "scheduled ticks, piston events, item motion, falling sand and TNT across regions");
    }

    private static int rule(WorldContext context,String id){
        return context.rules().stream().filter(r->r.id().equals("minecraft:"+id)).findFirst().orElseThrow().value();
    }

    private static void checkWorldContext(FrozenSession frame,FrozenSession previous){
        var c=frame.context();
        if(c==null||c.gameTime()!=frame.player().gameTime()||c.difficulty()!=3||!c.difficultyLocked()||c.hardcore()
                ||!c.weather().raining()||!c.weather().thundering()
                ||rule(c,"random_tick_speed")!=7||rule(c,"spawn_mobs")!=0||rule(c,"mob_griefing")!=0
                ||rule(c,"keep_inventory")!=1||rule(c,"players_sleeping_percentage")!=37
                ||c.border().centerX()!=-500||c.border().centerZ()!=670||c.border().size()!=4096
                ||c.border().damagePerBlock()!=.75||c.border().safeZone()!=3.5
                ||c.border().warningBlocks()!=9||c.border().warningTime()!=31)
            throw new AssertionError("Native source context fixture did not reach capture: "+c);
        if(previous!=null){
            var p=previous.context();
            if(c.dayTime()!=p.dayTime()+1||c.weather().rainTime()!=p.weather().rainTime()-1
                    ||c.weather().thunderTime()!=p.weather().thunderTime()-1)
                throw new AssertionError("Native source context did not advance one world tick: "+p+" -> "+c);
        }
        System.out.println("CONTEXT actual source GT="+c.gameTime()+" day="+c.dayTime()+" weather="+c.weather()
                +" rules="+c.rules().size()+" randomTickSpeed="+rule(c,"random_tick_speed")+" border="+c.border());
    }

    FrozenSession withoutContext()throws IOException{
        var original=initial();
        return FrozenSession.capture(original.player(),original.positions(),(x,z)->original.chunks().frames().stream()
                .filter(f->f.x()==x&&f.z()==z).findFirst().orElse(null));
    }

    private static CompoundTag tag(ChunkSnapshot frame) throws IOException {
        return NbtIo.read(new DataInputStream(new ByteArrayInputStream(frame.nbt())), NbtAccounter.create(16L << 20));
    }

    private static void checkActivity(FrozenSession frame, int tick) throws IOException {
        int tnt = -1, shard = -1, sand = -1, entities = 0, events = 0, blocks = 0, fluids = 0;
        for (int i = 0; i < AREA.size(); i++) {
            var chunk = tag(frame.chunks().frames().get(i));
            blocks += chunk.getListOrEmpty("block_ticks").size();
            fluids += chunk.getListOrEmpty("fluid_ticks").size();
            events += chunk.getCompoundOrEmpty(EVENTS).getListOrEmpty("entries").size();
            for (var value : chunk.getCompoundOrEmpty(ENTITIES).getListOrEmpty("entries")) {
                entities++;
                var data = ((CompoundTag) value).getCompoundOrEmpty("data");
                if ("minecraft:tnt".equals(data.getStringOr("id", "")) && data.getShort("fuse").orElseThrow() == 71 - tick)
                    tnt = i;
                if ("minecraft:falling_block".equals(data.getStringOr("id","")) && data.getInt("Time").orElseThrow() == 2+tick)
                    sand = i;
                if ("minecraft:amethyst_shard".equals(data.getCompoundOrEmpty("Item").getStringOr("id", "")))
                    shard = i;
            }
        }
        if (entities != 4 || tnt != (tick == 0 ? 1 : 0) || shard != 1 - tnt || sand != (tick == 0 ? 0 : 1)
                || (tick == 0 && (events != 3 || blocks == 0 || fluids == 0)))
            throw new AssertionError("missing moving entities, scheduled ticks or piston events");
    }

    private static Map<String, Object> values(ChunkSnapshot frame) throws IOException {
        var data = tag(frame);
        var values = new LinkedHashMap<String, Object>();
        for (var key : List.of("LastUpdate", "xPos", "zPos", "block_ticks", "fluid_ticks"))
            values.put(key, Objects.requireNonNull(data.get(key)));
        // Epochs are local to each capture process. Entry order and all payload fields remain significant.
        for (var key : List.of(ENTITIES, EVENTS))
            values.put(key, data.getCompoundOrEmpty(key).getList("entries").orElseThrow());
        var sections = new TreeMap<Byte, List<Tag>>();
        for (var value : data.getListOrEmpty("sections")) {
            var section = (CompoundTag) value;
            if (section.contains("block_states")) sections.put(section.getByte("Y").orElseThrow(),
                    List.of(section.get("block_states"), section.get("biomes")));
        }
        values.put("sections", sections);
        var containers = new HashMap<List<Tag>, Tag>();
        for (var value : data.getListOrEmpty("block_entities")) {
            var entity = (CompoundTag) value;
            if (containers.put(List.of(entity.get("x"), entity.get("y"), entity.get("z")), entity) != null)
                throw new AssertionError("duplicate block entity");
        }
        values.put("block_entities", containers);
        return values;
    }
}
