package io.github.kelemiao.oleland.kernel.nativeplay;

import java.io.IOException;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.*;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.ticks.*;

/** Vanilla terrain saves omit ScheduledTick.subTickOrder. In particular, reloading each
 * chunk separately assigns per-chunk negative suborders, losing the interleaving of a
 * machine spanning a boundary. Transfer only observed owner-thread order; never run
 * replacement redstone/fluid logic or set an unrelated world's ID/order allocator. */
public final class NativeScheduledPhase {
    private NativeScheduledPhase() {}
    public static final String KEY = "oleland:scheduled_phase_v1";
    private static final int MAX = 65536;
    private static final List<String> KINDS = List.of("block_ticks", "fluid_ticks");
    private record Key(BlockPos pos, String type) {}
    private record Row(String kind, Key key, int delay, int priority, Long order) {}
    private record Tie(String kind, int due, int priority) {}
    private static final Comparator<Row> BY_KEY = Comparator.comparingLong((Row r)->r.key.pos.asLong()).thenComparing(r->r.key.type);
    private static IOException fail(String why) { return new IOException("Native scheduled phase: " + why); }
    private static void require(boolean condition, String why) throws IOException { if (!condition) throw fail(why); }

    private static int integer(CompoundTag tag, String key) throws IOException {
        if (!(tag.get(key) instanceof IntTag n)) throw fail("missing integer " + key);
        return n.intValue();
    }
    private static Row row(String kind, CompoundTag tag, Long order) throws IOException {
        return new Row(kind, new Key(new BlockPos(integer(tag,"x"), integer(tag,"y"), integer(tag,"z")),
                tag.getString("i").orElseThrow(()->fail("missing tick type"))), integer(tag,"t"), integer(tag,"p"), order);
    }

    @SuppressWarnings("unchecked")
    private static <T> LevelChunkTicks<T> nativeQueue(TickContainerAccess<T> access) throws IOException {
        if (!(access instanceof LevelChunkTicks<?>)) throw fail("queue is not a native active LevelChunkTicks");
        return (LevelChunkTicks<T>) access;
    }

    public static void attach(ServerLevel level, LevelChunk chunk, CompoundTag frame) throws IOException {
        require(level.getServer().isSameThread() && !level.isHandlingTick(), "not at owning tick boundary");
        var metadata = new CompoundTag();
        capture(frame, metadata, "block_ticks", nativeQueue(chunk.getBlockTicks()), BuiltInRegistries.BLOCK, level.getGameTime());
        capture(frame, metadata, "fluid_ticks", nativeQueue(chunk.getFluidTicks()), BuiltInRegistries.FLUID, level.getGameTime());
        frame.put(KEY,metadata);
    }

    private static <T> void capture(CompoundTag frame, CompoundTag metadata, String kind, LevelChunkTicks<T> queue,
                                    Registry<T> registry, long now) throws IOException {
        var saved = frame.getList(kind).orElseThrow(()->fail("missing " + kind));
        require(saved.size() == queue.count() && saved.size() <= MAX, "unpacked and saved queue sizes differ");
        var remaining = new HashMap<Key,ScheduledTick<T>>();
        for(var it=queue.getAll().iterator(); it.hasNext();) {
            var tick=it.next();
            var id=registry.getKey(tick.type());
            require(id!=null && registry.getValue(id)==tick.type(), "unregistered tick type");
            require(remaining.put(new Key(tick.pos(), id.toString()),tick)==null, "duplicate native tick");
        }
        var entries = new ArrayList<Map.Entry<CompoundTag,ScheduledTick<T>>>(saved.size());
        for (var item:saved) {
            if(!(item instanceof CompoundTag tag)) throw fail("malformed saved tick");
            var r=row(kind,tag,null);
            var tick=remaining.remove(r.key);
            require(tick!=null && Math.subtractExact(tick.triggerTick(),now)==r.delay && tick.priority().getValue()==r.priority,
                    "native and saved tick disagree");
            entries.add(Map.entry(tag,tick));
        }
        require(remaining.isEmpty(),"unrepresented live queue");
        // pack() iterates a priority-queue heap, not dispatch order. Store a stable native order
        // alongside a same-length array; do not change vanilla entry fields or priority semantics.
        entries.sort((a,b)->ScheduledTick.DRAIN_ORDER.compare(a.getValue(),b.getValue()));
        var ordered = new ListTag();
        long[] orders = new long[entries.size()];
        for(int i=0;i<orders.length;i++){ordered.add(entries.get(i).getKey());orders[i]=entries.get(i).getValue().subTickOrder();}
        frame.put(kind,ordered);metadata.putLongArray(kind,orders);
    }

    /** Static terrain must be truly idle. A bounded single-chunk native save can carry the
     * order implicitly ONLY if vanilla's single-container list already orders every competing
     * set as observed. Do not peel off an unaudited sidecar or guess missing legacy ties. */
    public static void prepareSingleNativeSave(CompoundTag tag, boolean staticOnly) throws IOException {
        var p=new Plan();p.add(tag);var groups=p.groups();
        require(!staticOnly || p.rows.isEmpty(),"static terrain has pending scheduled work");
        for(var group:groups.values()) {
            // NativePaperPhase disallows negative delays. Vanilla assigns monotonically
            // increasing within-chunk ranks in list order on reload.
            if(group.size()>1)for(int i=1;i<group.size();i++)
                require(group.get(i-1).order<group.get(i).order,"single-chunk save would reorder tied native ticks");
        }
        tag.remove(KEY);
    }

    /** Plan all chunks together before changing any queue. Old snapshots retain unambiguous
     * ticks, but a due/priority tie with no native order cannot be promoted to an exact restore. */
    public static final class Plan {
        private final ArrayList<Row> rows=new ArrayList<>();
        private final Set<ChunkPos> owners=new LinkedHashSet<>();
        public void add(CompoundTag tag) throws IOException {
            var owner=new ChunkPos(integer(tag,"xPos"),integer(tag,"zPos"));
            require(owners.add(owner),"duplicate phase owner");
            boolean stamped=tag.contains(KEY);
            var meta=stamped?tag.getCompound(KEY).orElseThrow(()->fail("malformed phase metadata")):null;
            if(stamped)require(meta.keySet().equals(Set.copyOf(KINDS)),"invalid metadata fields");
            for(var kind:KINDS){
                var ticks=tag.getList(kind).orElseThrow(()->fail("missing tick list"));
                require(rows.size()+ticks.size()<=MAX,"phase exceeds budget");
                long[] ranks=stamped?meta.getLongArray(kind).orElseThrow(()->fail("missing native order array")):null;
                require(!stamped||ticks.size()==ranks.length,"order count differs");
                var seen=new HashSet<Key>();
                for(int i=0;i<ticks.size();i++){
                    if(!(ticks.get(i) instanceof CompoundTag entry))throw fail("invalid tick entry");
                    var r=row(kind,entry,stamped?Long.valueOf(ranks[i]):null);
                    require(new ChunkPos(r.key.pos).equals(owner)&&r.priority>=-3&&r.priority<=3&&seen.add(r.key),
                            "invalid owner, priority or duplicate");
                    rows.add(r);
                }
            }
        }

        private Map<Tie,List<Row>> groups() throws IOException {
            var groups=new HashMap<Tie,List<Row>>();
            for(var r:rows)groups.computeIfAbsent(new Tie(r.kind,Math.max(1,r.delay),r.priority),k->new ArrayList<>()).add(r);
            for(var group:groups.values())if(group.size()>1){
                var ranks=new HashSet<Long>();
                for(var r:group)require(r.order!=null&&ranks.add(r.order),"ambiguous equal-priority tick order");
            }
            return groups;
        }
        public void validate() throws IOException { groups(); }

        /** Compare ordered effects, not literal process-local sequence numbers. */
        public void equivalent(Plan other) throws IOException {
            require(owners.equals(other.owners),"owners changed");
            var a=groups();var b=other.groups();
            require(a.keySet().equals(b.keySet()),"due/priority queues changed");
            var cmp=Comparator.comparing(Row::order,Comparator.nullsFirst(Comparator.naturalOrder())).thenComparing(BY_KEY);
            for(var key:a.keySet()){
                var aa=a.get(key);var bb=b.get(key);aa.sort(cmp);bb.sort(cmp);
                require(aa.size()==bb.size(),"queue length changed");
                for(int i=0;i<aa.size();i++){
                    var first=aa.get(i);var second=bb.get(i);
                    require(first.key.equals(second.key)&&first.delay==second.delay,"queue membership or native order changed");
                }
            }
        }

        public void restore(ServerLevel level) throws IOException {
            var clock=level.getServer().tickRateManager();
            require(level.getServer().isSameThread()&&!level.isHandlingTick()&&clock.isFrozen()&&!clock.isSteppingForward(),
                    "unsafe scheduler activation");
            validate();
            var chunks=new LinkedHashMap<ChunkPos,LevelChunk>();
            for(var owner:owners){
                var chunk=level.getChunkSource().getChunkNow(owner.x,owner.z);
                require(chunk!=null&&level.getChunkSource().isPositionTicking(owner.toLong()),"target not active");
                chunks.put(owner,chunk);
            }
            // Rank-compress into the negative prefix. All future native level.nextSubTickCount()
            // allocations remain untouched and follow these imported jobs. Equal native numbers
            // are valid only for jobs in non-competing dispatch groups (validated above).
            var ranks=new TreeMap<Long,Long>();
            for(var r:rows)if(r.order!=null)ranks.put(r.order,0L);
            long n=-(long)ranks.size();for(var entry:ranks.entrySet())entry.setValue(n++);
            for(var chunk:chunks.values()){
                clear(nativeQueue(chunk.getBlockTicks()));clear(nativeQueue(chunk.getFluidTicks()));
            }
            var now=level.getGameTime();
            for(var r:rows){
                var when=Math.addExact(now,r.delay);var priority=TickPriority.byValue(r.priority);var key=Identifier.parse(r.key.type);
                long order=r.order==null?Long.MIN_VALUE:ranks.get(r.order);
                if(r.kind.equals("block_ticks"))level.getBlockTicks().schedule(new ScheduledTick<>(BuiltInRegistries.BLOCK.getValue(key),r.key.pos,when,priority,order));
                else level.getFluidTicks().schedule(new ScheduledTick<>(BuiltInRegistries.FLUID.getValue(key),r.key.pos,when,priority,order));
            }
            var observed=new Plan();
            for(var e:chunks.entrySet()){
                observed.owners.add(e.getKey());
                observed.readNative("block_ticks",e.getKey(),nativeQueue(e.getValue().getBlockTicks()),BuiltInRegistries.BLOCK,now);
                observed.readNative("fluid_ticks",e.getKey(),nativeQueue(e.getValue().getFluidTicks()),BuiltInRegistries.FLUID,now);
            }
            equivalent(observed);
            System.out.println("VERIFIED actual native scheduled phase: owners="+owners.size()+" ordered block/fluid jobs="+rows.size());
        }
        private <T> void readNative(String kind, ChunkPos owner, LevelChunkTicks<T> queue, Registry<T> registry,long now) throws IOException {
            for(var it=queue.getAll().iterator();it.hasNext();){
                var tick=it.next();var id=registry.getKey(tick.type());var pos=tick.pos();
                require(rows.size()<MAX&&id!=null&&registry.getValue(id)==tick.type()&&new ChunkPos(pos).equals(owner),
                        "unexpected live tick on activation");
                rows.add(new Row(kind,new Key(pos,id.toString()),Math.toIntExact(Math.subtractExact(tick.triggerTick(),now)),
                        tick.priority().getValue(),tick.subTickOrder()));
            }
        }
        private static <T> void clear(LevelChunkTicks<T> ticks){ticks.removeIf(t->true);}
    }
}
