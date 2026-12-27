package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.mixin.session.HopperAccessor;
import io.github.kelemiao.oleland.kernel.execution.TickCommand;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ComparatorBlockEntity;
import net.minecraft.world.level.block.entity.HopperBlockEntity;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.AABB;
import java.util.*;

/**
 * Session-local instrument. Mutable data stays on the sandbox's server thread. The UI reads one
 * immutable value per frame and never loads a chunk, sends a /tick command or rewinds the world.
 */
public final class SignalRecorder {
    public static final int LIMIT=240, CHANNELS=4;
    public enum Action { BIND, DROP, PLAY, ONE, TEN, HUNDRED, RESET, BASELINE, RATE, ARM, WATCH }
    public enum Stop { OFF, DIFFERENCE, FALL, RISE, CHANGE, EXTEND, TNT }
    public record Slot(Item item,int count) {}
    public record Sample(Block block,int power,List<Slot> slots,boolean locked,int cooldown,int tnt,int fuse) {
        static final Sample UNKNOWN=new Sample(Blocks.AIR,-1,List.of(),false,0,-1,-1);
        public boolean known() { return power>=0; }
    }
    public record Frame(int gt,long worldTime,List<Sample> samples) {
        public Sample at(int i) { return samples.get(i); }
    }
    public record Edge(int gt,int lane,int before,int after) {}
    public record State(Map<Integer,BlockPos> positions,List<Frame> history,List<Frame> reference,List<Edge> events,
                        boolean frozen,int speed,Stop stop,int lane,int stopped,boolean waiting) {
        public Frame at(int gt) { return find(history,gt); }
        public Frame baseline(int gt) { return find(reference,gt); }
        public int first() { return history.isEmpty()?0:history.getFirst().gt; }
        public int last() { return history.isEmpty()?0:history.getLast().gt; }
        public int difference(int lane) {
            for(var frame:history)if(differs(frame,baseline(frame.gt),lane))return frame.gt;
            return -1;
        }
    }
    private final Map<Integer,BlockPos> positions=new HashMap<>();
    private final Deque<Frame> history=new ArrayDeque<>();
    private final Deque<Edge> events=new ArrayDeque<>();
    // An edit between ticks can belong to the current frozen GT or to the next simulation GT.
    // Assign the timestamp only once the end-of-tick sample has resolved that choice.
    private final Deque<Edge> pending=new ArrayDeque<>();
    private final int[] values={-1,-1,-1,-1};
    private List<Frame> reference=List.of();
    private Stop stop=Stop.OFF;
    private int next, lane, stopped=-1;
    private boolean watching,dirty;
    private final Block[] blocks=new Block[CHANNELS];
    private final BitSet tntChanged=new BitSet(), extended=new BitSet();
    private long lastTime=Long.MIN_VALUE;
    private volatile State published=new State(Map.of(),List.of(),List.of(),List.of(),false,20,Stop.OFF,0,-1,false);
    public State read() { return published; }

    private static Frame find(List<Frame> list,int gt) {
        if(list.isEmpty())return null;
        int i=gt-list.getFirst().gt;
        return i<0||i>=list.size()?null:list.get(i);
    }
    private static boolean differs(Frame a,Frame b,int i) {
        return b!=null && a.at(i).known() && b.at(i).known() && a.at(i).power!=b.at(i).power;
    }

    /** GUI requests are bound to the session which accepted them, even across a disconnect. */
    public static void request(SandboxSession session,Action action,int index,BlockPos pos,Stop condition) {
        if(session==null || session!=SandboxSession.current() || session.server()==null)return;
        var server=session.server();
        server.execute(()->{
            if(session==SandboxSession.current() && session.server()==server && session.inCharge()
                    && SandboxSession.ofServer(server)==session)session.signals.command(session,action,index,pos,condition);
        });
    }

    private void reset(boolean clearReference) {
        next=0;
        lastTime=Long.MIN_VALUE;
        history.clear();
        events.clear();
        pending.clear();
        Arrays.fill(values,-1);
        Arrays.fill(blocks,null);
        tntChanged.clear();
        extended.clear();
        stopped=-1;
        stop=Stop.OFF;
        if(clearReference)reference=List.of();
    }
    private boolean waiting(SandboxSession s) {
        if(s.isSimulationFrozenForTakeIn()) return true;
        for(BlockPos pos:positions.values()) {
            for(int x=-1;x<=1;x++)for(int z=-1;z<=1;z++)
                if(s.waitingForChunk((pos.getX()>>4)+x,(pos.getZ()>>4)+z))return true;
        }
        return false;
    }

    private void command(SandboxSession session,Action a,int idx,BlockPos pos,Stop condition) {
        watching=true;
        var manager=session.server().tickRateManager();
        if(idx<0||idx>=CHANNELS || session.isSimulationFrozenForTakeIn())return;
        switch(a) {
            case WATCH -> {}
            case BIND -> {
                if(pos==null||!session.server().sandboxLevel().hasChunkAt(pos))return;
                if(pos.equals(positions.get(idx)))positions.remove(idx);
                else {
                    positions.values().remove(pos);
                    positions.put(idx,pos.immutable());
                }
                reset(true);
            }
            case DROP -> {positions.remove(idx);reset(true);}
            case BASELINE -> {
                if(history.isEmpty())return;
                var aFrames=new ArrayList<Frame>();
                for(var f:history)aFrames.add(new Frame(aFrames.size(),f.worldTime,f.samples));
                reference=List.copyOf(aFrames);
                reset(false);
            }
            case RESET -> reset(false);
            case RATE -> session.server().control(TickCommand.rate(switch((int)manager.tickrate()){case 20->10;case 10->5;default->20;}));
            case PLAY -> {
                session.server().control(manager.isFrozen() ? TickCommand.RESUME : TickCommand.PAUSE);
                stopped=-1;
            }
            case ONE,TEN,HUNDRED -> {
                if(waiting(session) || !session.server().control(TickCommand.step(a==Action.ONE?1:a==Action.TEN?10:100)))return;
                stopped=-1;
            }
            case ARM -> {
                lane=idx;
                stop=condition;
                stopped=-1;
                if(stop!=Stop.OFF && !waiting(session) && positions.containsKey(idx)){
                    session.server().control(TickCommand.RESUME);
                }
            }
        }
        dirty=true;
        publish(session);
    }

    private static int power(ServerLevel level,BlockPos pos) {
        var state=level.getBlockState(pos);
        if(state.is(Blocks.COMPARATOR) && level.getBlockEntity(pos) instanceof ComparatorBlockEntity cmp)
            return cmp.getOutputSignal();
        if(state.hasProperty(BlockStateProperties.POWER))return state.getValue(BlockStateProperties.POWER);
        if(state.hasProperty(BlockStateProperties.POWERED))return state.getValue(BlockStateProperties.POWERED)?15:0;
        if(state.hasProperty(BlockStateProperties.EXTENDED))return state.getValue(BlockStateProperties.EXTENDED)?15:0;
        if(state.hasProperty(BlockStateProperties.LIT))return state.getValue(BlockStateProperties.LIT)?15:0;
        if(state.hasProperty(BlockStateProperties.ENABLED))return state.getValue(BlockStateProperties.ENABLED)?0:15;
        if(state.is(Blocks.REDSTONE_BLOCK))return 15;
        // getBestNeighborSignal may ask for a chunk at the far side of a chunk boundary.
        if(!level.hasChunksAt(pos.offset(-2,0,-2),pos.offset(2,0,2)))return -1;
        return level.getBestNeighborSignal(pos);
    }

    private static Sample inspect(ServerLevel level,BlockPos pos) {
        if(pos==null || !level.hasChunkAt(pos))return Sample.UNKNOWN;
        var state=level.getBlockState(pos);
        var block=state.getBlock();
        int value=power(level,pos);
        // Do not unpack a loot table just to display a hopper.
        if(state.is(Blocks.HOPPER)&&level.getBlockEntity(pos) instanceof HopperBlockEntity hopper && hopper.getLootTable()==null) {
            var slots=new ArrayList<Slot>(5);
            for(int n=0;n<5;n++){
                var stack=hopper.getItem(n);
                slots.add(new Slot(stack.getItem(),stack.getCount()));
            }
            return new Sample(block,value,List.copyOf(slots),value>0,Math.max(0,((HopperAccessor)hopper).oleland$cooldown()),-1,-1);
        }
        PrimedTnt nearest=null;
        for(var t:level.getEntitiesOfClass(PrimedTnt.class,new AABB(pos).inflate(5))) {
            if(nearest==null||t.distanceToSqr(pos.getCenter())<nearest.distanceToSqr(pos.getCenter()))nearest=t;
        }
        return new Sample(block,value,List.of(),false,0,nearest==null?-1:nearest.getId(),nearest==null?-1:nearest.getFuse());
    }

    private void record(int i,int value,Block block) {
        int before=values[i];
        if(blocks[i]!=null && (blocks[i]==Blocks.TNT)!=(block==Blocks.TNT))tntChanged.set(i);
        if((block==Blocks.PISTON||block==Blocks.STICKY_PISTON) && before==0 && value==15)extended.set(i);
        blocks[i]=value>=0?block:null;
        if(before>=0 && value>=0 && value!=before) {
            if(pending.size()>=LIMIT*2)pending.removeFirst();
            pending.addLast(new Edge(-1,i,before,value));
        }
        values[i]=value;
    }

    /** Captures transient edges on a successful write, even if they settle before end of tick. */
    public void change(ServerLevel level,BlockPos pos) {
        if(positions.isEmpty() || !positions.containsValue(pos))return;
        if(!(level.getServer() instanceof SandboxServer server) || server.sandboxLevel()!=level)return;
        for(int i=0;i<CHANNELS;i++)if(pos.equals(positions.get(i))){
            record(i,power(level,pos),level.getBlockState(pos).getBlock());
            dirty=true;
        }
    }

    void tick(SandboxSession s) {
        if(!watching)return;
        var manager=s.server().tickRateManager();
        var level=s.server().sandboxLevel();
        long time=level.getGameTime();
        boolean advance=lastTime!=time && (manager.runsNormally() || history.isEmpty());
        if(positions.isEmpty() || (!advance && !dirty)) {
            if(dirty||published.frozen!=manager.isFrozen()||published.waiting!=waiting(s))publish(s);
            return;
        }
        if(!advance && !history.isEmpty()) {
            history.removeLast();
            next--;
        }
        lastTime=time;
        var samples=new ArrayList<Sample>(CHANNELS);
        for(int i=0;i<CHANNELS;i++){
            BlockPos pos=positions.get(i);
            var sample=pos!=null && !s.waitingForChunk(pos.getX()>>4,pos.getZ()>>4)?inspect(level,pos):Sample.UNKNOWN;
            samples.add(sample);
            record(i,sample.power,sample.block);
        }
        var frame=new Frame(next,time,List.copyOf(samples));
        if(history.size()==LIMIT)history.removeFirst();
        history.addLast(frame);
        while(!events.isEmpty() && events.getFirst().gt<history.getFirst().gt)events.removeFirst();
        if(stop!=Stop.OFF && !waiting(s) && hit(frame)){
            s.server().control(TickCommand.PAUSE);
            stopped=next;
            stop=Stop.OFF;
        }
        while(!pending.isEmpty()){
            var edge=pending.removeFirst();
            if(events.size()>=LIMIT*2)events.removeFirst();
            events.addLast(new Edge(next,edge.lane,edge.before,edge.after));
        }
        tntChanged.clear();
        extended.clear();
        next++;
        publish(s);
    }

    private boolean hit(Frame frame) {
        if(stop==Stop.TNT)return tntChanged.get(lane);
        if(stop==Stop.EXTEND)return extended.get(lane);
        if(stop==Stop.DIFFERENCE)return differs(frame,find(reference,next),lane);
        for(Edge edge:pending){
            if(edge.lane==lane && (stop==Stop.CHANGE || stop==Stop.RISE && edge.before<edge.after
                    || stop==Stop.FALL && edge.before>edge.after))return true;
        }
        return false;
    }

    private void publish(SandboxSession session) {
        var manager=session.server().tickRateManager();
        published=new State(Map.copyOf(positions),List.copyOf(history),reference,List.copyOf(events),
                manager.isFrozen(),Math.round(manager.tickrate()),stop,lane,stopped,waiting(session));
        dirty=false;
    }
}
