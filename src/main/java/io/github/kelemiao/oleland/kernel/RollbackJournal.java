package io.github.kelemiao.oleland.kernel;

import java.util.*;
import java.util.function.*;

/** First-write rollback ownership, independent of game packet and world classes.
 * Only the view owner thread uses the journal. Missing and uncaptured are different
 * states. Handler failure cannot suppress unrelated restoration or permit a replay.
 */
public final class RollbackJournal<K,V,E> {
    private final LinkedHashMap<K,Optional<V>> original = new LinkedHashMap<>();
    private final LinkedHashSet<K> present = new LinkedHashSet<>();
    private final LinkedHashSet<E> owned = new LinkedHashSet<>();
    private int missing;
    private boolean closed;

    private void open() {
        if (closed) throw new IllegalStateException("Rollback already consumed");
    }
    public boolean observed(K key) { return original.containsKey(key); }

    /** Capture before mutation. A throwing capture does not register the key. */
    public void observe(K key, Supplier<V> capture) {
        open();
        Objects.requireNonNull(key); Objects.requireNonNull(capture);
        if (original.containsKey(key)) return;
        V value = capture.get();
        original.put(key, Optional.ofNullable(value));
        if (value == null) missing++;
        else present.add(key);
    }
    public boolean own(E key) { open(); return owned.add(Objects.requireNonNull(key)); }
    public int presentCount() { return present.size(); }
    public int missingCount() { return missing; }
    public int ownedCount() { return owned.size(); }
    public List<K> presentKeys() { return List.copyOf(present); }

    /** Restore in first-observed order, then independently remove owned resources. */
    public void restore(BiConsumer<K,Optional<V>> restoreOriginal, Consumer<List<E>> removeOwned) {
        open();
        Objects.requireNonNull(restoreOriginal); Objects.requireNonNull(removeOwned);
        closed = true;
        RuntimeException failure = null;
        for (var iterator = original.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            K key = entry.getKey();
            Optional<V> value = entry.getValue();
            iterator.remove(); // release each snapshot, even when an adapter fails
            try {
                restoreOriginal.accept(key, value);
            } catch (RuntimeException problem) {
                if (failure == null) failure = new IllegalStateException("Incomplete view rollback");
                failure.addSuppressed(problem);
            }
        }
        try {
            if (!owned.isEmpty()) removeOwned.accept(List.copyOf(owned));
        } catch (RuntimeException problem) {
            if (failure == null) failure = new IllegalStateException("Incomplete view rollback");
            failure.addSuppressed(problem);
        }
        if (failure != null) throw failure;
    }
}
