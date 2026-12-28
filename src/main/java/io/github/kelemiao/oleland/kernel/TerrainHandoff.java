package io.github.kelemiao.oleland.kernel;

import java.util.HashSet;
import java.util.Set;

/** One sandbox's native terrain admission and landing decisions. No world,
 * packets, futures, or Minecraft execution are retained here. Actual native
 * snapshot availability and readiness are provided by the owning adapters.
 * A fresh teleport invalidates all outstanding landing/publication permits.
 */
public final class TerrainHandoff {
    public record Window(long serial,int x,int z,long since) {}
    public static final class Permit {
        private final TerrainHandoff owner;
        private final long serial;
        private final int x,z;
        private Permit(TerrainHandoff owner,long serial,int x,int z){this.owner=owner;this.serial=serial;this.x=x;this.z=z;}
        public long serial(){return serial;} public int x(){return x;} public int z(){return z;}
    }
    public enum Action { STALE, WAIT_TERRAIN, WAIT_DATA, FOLLOW_READY, FOLLOW_MISSING_TERRAIN, FOLLOW_MISSING_DATA }
    public record Decision(Action action,boolean centrePresent,boolean neighboursPresent,
                           boolean terrainReady,boolean dataReady,long terrainWaitNanos) {
        public boolean follows(){return action==Action.FOLLOW_READY||action==Action.FOLLOW_MISSING_TERRAIN
                ||action==Action.FOLLOW_MISSING_DATA;}
    }
    private final int radius;
    private final long windowNs,terrainNs,dataNs;
    private final Set<Long> added=new HashSet<>();
    private Window current;
    private long serial,lastNew,readyAt,followedAt;
    private boolean readySeen,followed,retired;
    private int baseline,total;
    private Decision last;
    public TerrainHandoff(int radius,long windowNanos,long terrainWait,long dataWait){
        if(radius<1||radius>256||windowNanos<=0||terrainWait<=0||dataWait<=0
                ||windowNanos>Long.MAX_VALUE/4||terrainWait>Long.MAX_VALUE/4||dataWait>Long.MAX_VALUE/4)
            throw new IllegalArgumentException("Invalid terrain limits");
        this.radius=radius;windowNs=windowNanos;terrainNs=terrainWait;dataNs=dataWait;
    }
    public static long key(int x,int z){return ((long)z<<32)|Integer.toUnsignedLong(x);}
    public synchronized Window open(int x,int z,long now){
        if(retired)throw new IllegalStateException("Terrain handoff retired");
        current=new Window(++serial,x,z,now);lastNew=now;baseline=total;
        readySeen=false;followed=false;last=null;return current;
    }
    public synchronized Window activeWindow(long now){
        return !retired&&current!=null&&now-lastNew<=windowNs?current:null;
    }
    public synchronized Permit admit(int x,int z,long now){
        var w=activeWindow(now);
        if(w==null||Math.abs((long)x-w.x())>radius||Math.abs((long)z-w.z())>radius
                ||added.contains(key(x,z)))return null;
        return new Permit(this,w.serial(),x,z);
    }
    public synchronized boolean owns(long expected){return !retired&&current!=null&&current.serial()==expected;}
    public synchronized long serial(){return current==null?0:current.serial();}
    public synchronized boolean owns(Permit permit){
        return permit!=null&&permit.owner==this&&owns(permit.serial())&&Math.abs((long)permit.x()-current.x())<=radius
                &&Math.abs((long)permit.z()-current.z())<=radius&&!added.contains(key(permit.x(),permit.z()));
    }
    /** Called only after the native adapter publishes a previously absent
     * complete chunk. Duplicates and stale permits never extend the window. */
    public synchronized boolean publish(Permit permit,long now){
        if(!owns(permit)||!added.add(key(permit.x(),permit.z())))return false;
        total++;lastNew=now;return true;
    }
    public synchronized int count(){return total;}
    public synchronized boolean added(long key){return !retired&&added.contains(key);}
    /** Once a teleport opened the view, old native snapshot chunks may also
     * be re-sent after the remote streaming window expires. */
    public synchronized boolean opened(){return !retired&&current!=null;}

    public synchronized Decision consider(long expected,long now,boolean centre,boolean neighbours,boolean data){
        if(!owns(expected)||followed)return new Decision(Action.STALE,centre,neighbours,false,data,-1L);
        boolean surrounding=total==baseline||neighbours;
        boolean terrain=centre&&surrounding;
        if(terrain&&!readySeen){readySeen=true;readyAt=now;}
        long readyElapsed=readySeen?readyAt-current.since():-1L;
        Action result;
        if(!terrain)result=now-current.since()<terrainNs?Action.WAIT_TERRAIN:Action.FOLLOW_MISSING_TERRAIN;
        else if(!data)result=now-readyAt<dataNs?Action.WAIT_DATA:Action.FOLLOW_MISSING_DATA;
        else result=Action.FOLLOW_READY;
        var decision=new Decision(result,centre,surrounding,terrain,data,readyElapsed);
        if(decision.follows()){followed=true;followedAt=now;last=decision;}
        return decision;
    }
    public synchronized boolean followedWhenReady(){return last!=null&&last.action()==Action.FOLLOW_READY;}
    public synchronized long followDelayNanos(){return followed&&readySeen?followedAt-readyAt:-1L;}
    public synchronized void close(){retired=true;current=null;added.clear();}
}
