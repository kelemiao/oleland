package io.github.kelemiao.oleland.kernel;

import java.util.*;
import java.util.function.*;

/**
 * Client-thread replay ledger. Domain ownership and supersession are supplied by the
 * protocol adapter, not inferred from packet classes. A replacement occupies its
 * actual arrival position; dependent operations can seal preceding state. Invalidation
 * is indexed by key/domain and drops payload references immediately. Incremental data
 * is never coalesced unless the adapter supplies a complete semantic merge.
 */
public final class ReturnJournal<P> {
    public record Key(Object scope, Object field) {
        public Key { Objects.requireNonNull(scope); Objects.requireNonNull(field); }
    }
    private static final class Entry<P> {
        final long id;
        final Key key;
        P value;
        Entry(long id,Key key,P value){this.id=id;this.key=key;this.value=value;}
    }
    private final LinkedHashMap<Long,Entry<P>> order=new LinkedHashMap<>();
    private Map<Key,Long> latest=new HashMap<>();
    private final Map<Key,Set<Long>> fields=new HashMap<>();
    private final Map<Object,Set<Long>> scopes=new HashMap<>();
    // Separate unsealed indexes: a busy piston may seal one chunk thousands of
    // times. Never rescan all previously retained event prerequisites each time.
    private Map<Key,Set<Long>> openFields=new HashMap<>();
    private Map<Object,Set<Long>> openScopes=new HashMap<>();
    private long sequence;
    private int peak;

    public int size(){return order.size();}
    public int peak(){return peak;}

    private void insert(Key key,P value,boolean replaceable){
        var e=new Entry<>(++sequence,key,Objects.requireNonNull(value));
        order.put(e.id,e);
        if(key!=null){
            fields.computeIfAbsent(key,k->new LinkedHashSet<>()).add(e.id);
            scopes.computeIfAbsent(key.scope(),k->new LinkedHashSet<>()).add(e.id);
            openFields.computeIfAbsent(key,k->new LinkedHashSet<>()).add(e.id);
            openScopes.computeIfAbsent(key.scope(),k->new LinkedHashSet<>()).add(e.id);
            if(replaceable)latest.put(key,e.id);
        }
        peak=Math.max(peak,order.size());
    }

    /** A packet with no safe supersession rule. */
    public void append(P value){insert(null,value,false);}
    /**
     * An operation with unknown read dependencies observes the entire preceding stream.
     * Rotate only the supersession indexes: recomputing them from all retained entries
     * would be quadratic for a run of opaque callbacks. A later genuine live retirement
     * can still address entries by their stable full scope and field indexes.
     */
    public void appendBarrier(P value){
        Objects.requireNonNull(value);
        if(!openFields.isEmpty()){
            latest=new HashMap<>();
            openFields=new HashMap<>();
            openScopes=new HashMap<>();
        }
        insert(null,value,false);
    }

    /** Scoped increment: can be invalidated but never arbitrarily overwritten. */
    public void append(Key key,P value){insert(Objects.requireNonNull(key),value,false);}
    /** Complete state, not a relative update. The old slot is removed, not mutated in place. */
    public void replace(Key key,P value){replace(key,value,(previous,next)->next);}
    /** A proven merge of partial state belonging to the same key. */
    public void replace(Key key,P value,BinaryOperator<P> merge){
        Objects.requireNonNull(key);Objects.requireNonNull(value);Objects.requireNonNull(merge);
        Long id=latest.get(key);
        if(id!=null){
            var previous=order.get(id);
            value=Objects.requireNonNull(merge.apply(previous.value,value));
            remove(id);
        }
        insert(key,value,true);
    }

    /** The next change may not travel backwards across this dependent operation. */
    public void seal(Key key){
        latest.remove(key);
        var ids=openFields.remove(key);
        if(ids!=null)for(long id:ids)unlink(openScopes,key.scope(),id);
    }
    public void sealScope(Object scope){
        var ids=openScopes.remove(scope);
        if(ids!=null)for(long id:ids){
            var e=order.get(id);
            latest.remove(e.key,id);
            unlink(openFields,e.key,id);
        }
    }

    /** A newer complete state may remove ordinary earlier state, not prerequisites
     * of an already-retained event that will be replayed before that newer state. */
    private void supersede(Set<Long> ids){
        if(ids!=null)for(long id:List.copyOf(ids))remove(id);
    }
    public void supersede(Key key){supersede(openFields.get(key));}
    public void supersedeScope(Object scope){supersede(openScopes.get(scope));}

    private static <K> void unlink(Map<K,Set<Long>> index,K key,long id){
        var ids=index.get(key);
        if(ids!=null && ids.remove(id) && ids.isEmpty())index.remove(key);
    }
    private void remove(long id){
        var e=order.remove(id);
        if(e==null || e.key==null)return;
        latest.remove(e.key,id);
        unlink(fields,e.key,id);
        unlink(scopes,e.key.scope(),id);
        unlink(openFields,e.key,id);
        unlink(openScopes,e.key.scope(),id);
    }

    /** Supersession by a new absolute value or scope removal. Includes previously sealed increments. */
    public void forget(Key key){
        var ids=fields.get(key);
        if(ids!=null)for(long id:List.copyOf(ids))remove(id);
    }
    public void forgetScope(Object scope){
        var ids=scopes.get(scope);
        if(ids!=null)for(long id:List.copyOf(ids))remove(id);
    }

    /** Rewrite a surviving value without changing its key; null means discard. */
    public void rewrite(UnaryOperator<P> operation){
        for(var entry:List.copyOf(order.values())){
            P next=operation.apply(entry.value);
            if(next==null)remove(entry.id);
            else entry.value=next;
        }
    }
    public int count(Predicate<P> filter){
        int result=0;
        for(var entry:order.values())if(filter.test(entry.value))result++;
        return result;
    }

    /** Publish once. Never retry an already applied side effect after a failing handler. */
    public void drain(Consumer<P> receiver){
        var values=new ArrayList<P>(order.size());
        for(var entry:order.values())values.add(entry.value);
        clear();
        values.forEach(receiver);
    }
    public void clear(){
        order.clear();latest.clear();fields.clear();scopes.clear();openFields.clear();openScopes.clear();
    }
}
