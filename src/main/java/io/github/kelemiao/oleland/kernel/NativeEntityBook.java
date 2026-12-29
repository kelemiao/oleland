package io.github.kelemiao.oleland.kernel;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * One native source world and its one disposable host. Numeric game IDs are a lookup
 * index, not ownership. Native entity objects and immutable IDs/UUIDs/types are checked
 * as one incarnation. No native add, lookup or discard runs under this monitor.
 */
public final class NativeEntityBook<S,H,W,T> {
    public record Source<S,W,T>(S entity,W world,int id,UUID uuid,T type) {
        public Source {Objects.requireNonNull(entity);Objects.requireNonNull(world);Objects.requireNonNull(uuid);Objects.requireNonNull(type);}
        boolean same(Source<S,W,T> other){return other!=null&&entity==other.entity&&world==other.world&&id==other.id&&uuid.equals(other.uuid)&&type==other.type;}
    }
    private enum Phase {CAPTURED,PREPARED,INSTALLING,INSTALLED,FAILED}
    public record HostIdentity<W,T>(W world,int id,UUID uuid,T type){}
    private final W sourceWorld;
    private final java.util.function.Function<H,HostIdentity<W,T>> identity;
    private final java.util.function.Function<H,Object> registration;
    private final Object authority=new Object();
    private W hostWorld;
    private final Map<Integer,Entry> current=new HashMap<>();
    private final IdentityHashMap<H,Entry> staging=new IdentityHashMap<>();
    private final class Entry {
        final Object owner=authority;
        final Source<S,W,T> source;
        H host;Object nativeRegistration;
        Phase phase=Phase.CAPTURED;
        boolean retired;
        Entry(Source<S,W,T> source){this.source=source;}
    }
    public final class Installation {
        private final Entry entry;private Installation(Entry entry){this.entry=entry;}
    }
    public final class Retired {
        private final Entry entry;private boolean consumed;
        private Retired(Entry entry){this.entry=entry;}
    }
    public NativeEntityBook(W sourceWorld,java.util.function.Function<H,HostIdentity<W,T>> identity,java.util.function.Function<H,Object> registration){
        this.sourceWorld=Objects.requireNonNull(sourceWorld);this.identity=Objects.requireNonNull(identity);
        this.registration=Objects.requireNonNull(registration);
    }
    public synchronized boolean capture(Source<S,W,T> source) {
        if(source.world()!=sourceWorld || current.containsKey(source.id()))return false;
        current.put(source.id(),new Entry(source));return true;
    }
    public synchronized boolean prepare(Source<S,W,T> source,H host,W world,int hostId,UUID hostUuid,T hostType) {
        Objects.requireNonNull(host);Objects.requireNonNull(world);
        Entry e=current.get(source.id());
        if(e==null||!e.source.same(source)||e.retired||e.phase!=Phase.CAPTURED||staging.containsKey(host)
                ||hostId!=source.id()||!source.uuid().equals(hostUuid)||source.type()!=hostType||world==sourceWorld
                ||hostWorld!=null&&hostWorld!=world)return false;
        if(hostWorld==null)hostWorld=world;
        e.host=host;e.phase=Phase.PREPARED;staging.put(host,e);return true;
    }
    public synchronized Installation claim(H host,W world) {
        Entry e=staging.get(host);
        if(e==null || world!=hostWorld || e.retired || current.get(e.source.id())!=e || e.phase!=Phase.PREPARED)return null;
        staging.remove(host);e.phase=Phase.INSTALLING;return new Installation(e);
    }
    /** Record what native add actually returned even if the source was revoked during that
     * callback. The old incarnation's cleanup token then owns that exact candidate only. */
    public boolean finish(Installation proof,boolean nativeAdded) {
        Entry e=proof.entry;
        synchronized(this){if(e.owner!=authority||e.phase!=Phase.INSTALLING)throw new IllegalStateException("Native entity installation already finished");}
        Object nativeToken=nativeAdded?registration.apply(e.host):null;
        synchronized(this){
            if(e.phase!=Phase.INSTALLING)throw new IllegalStateException("Native installation replayed");
            e.nativeRegistration=nativeToken;e.phase=nativeToken!=null?Phase.INSTALLED:Phase.FAILED;
            return e.phase==Phase.INSTALLED&&!e.retired&&current.get(e.source.id())==e;
        }
    }
    public synchronized boolean owns(Source<S,W,T> source){
        if(source==null)return false;Entry e=current.get(source.id());
        return e!=null&&!e.retired&&e.source.same(source);
    }
    public synchronized Retired revoke(Source<S,W,T> source) {
        Entry e=current.get(source.id());
        if(e==null||!e.source.same(source))return null;
        current.remove(source.id());e.retired=true;
        if(e.host!=null)staging.remove(e.host);
        return new Retired(e);
    }
    private H resolve(Entry e,W world,Predicate<H> physicalOwner){
        H candidate;
        synchronized(this){
            if(e==null || world!=hostWorld || e.retired || e.phase!=Phase.INSTALLED || current.get(e.source.id())!=e)return null;
            candidate=e.host;
        }
        if(!expected(e,candidate,world)||!physicalOwner.test(candidate))return null;
        synchronized(this){return !e.retired&&current.get(e.source.id())==e&&e.host==candidate?candidate:null;}
    }
    private boolean expected(Entry e,H candidate,W world){
        var actual=identity.apply(candidate);var source=e.source;
        return actual!=null&&actual.world()==world&&actual.id()==source.id()&&source.uuid().equals(actual.uuid())&&actual.type()==source.type()
                &&e.nativeRegistration!=null&&registration.apply(candidate)==e.nativeRegistration;
    }
    public H bySource(Source<S,W,T> source,W world,Predicate<H> physicalOwner){
        Entry e;
        synchronized(this){e=current.get(source.id());if(e==null||!e.source.same(source))return null;}
        return resolve(e,world,physicalOwner);
    }
    public H byId(int id,W world,Predicate<H> physicalOwner){
        Entry e;synchronized(this){e=current.get(id);}
        return resolve(e,world,physicalOwner);
    }
    /** If a revoked object still carries the old native registration yet cannot be
     * removed safely, the host must abandon entry rather than simulate a stray mirror. */
    public boolean retirementStillRegistered(Retired retired,W world){
        H candidate;Object registered;
        synchronized(this){
            if(retired==null||retired.entry.owner!=authority||world!=hostWorld||retired.entry.phase!=Phase.INSTALLED)return false;
            candidate=retired.entry.host;registered=retired.entry.nativeRegistration;
        }
        return registered!=null&&registration.apply(candidate)==registered;
    }
    /** Must run on the original native host executor after any already-started add.
     * Calling discard on an old native object when a different occupant owns its index
     * can delete the other occupant's native index too. Never do that. */
    public boolean discard(Retired retired,W world,Predicate<H> physicalOwner,Consumer<H> nativeDiscard){
        H candidate;
        synchronized(this){
            if(retired==null||retired.entry.owner!=authority||retired.consumed||world!=hostWorld)return false;
            retired.consumed=true;
            if(retired.entry.phase!=Phase.INSTALLED)return false;
            candidate=retired.entry.host;
        }
        if(!expected(retired.entry,candidate,world)||!physicalOwner.test(candidate))return false;
        nativeDiscard.accept(candidate);return true;
    }
}