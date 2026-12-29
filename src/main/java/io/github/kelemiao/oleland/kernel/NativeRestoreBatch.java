package io.github.kelemiao.oleland.kernel;

/** Collect a bounded set of causes for a native restoration pass. The outer session
 * must report incomplete restoration, but only after all independent work was attempted. */
public final class NativeRestoreBatch {
    private NativeRestoreBatch() { }
    public static final class Failures {
        private IllegalStateException first;
        private int count;
        public void add(String part, int sourceId, RuntimeException cause) {
            count++;
            if (count > 8) return;
            var item = new IllegalStateException(part + " at source id " + sourceId, cause);
            if (first == null) first = item;
            else first.addSuppressed(item);
        }
        public void throwIfAny() {
            if (first != null) throw new IllegalStateException("Incomplete native entity restoration: " + count + " failure(s)", first);
        }
    }
}
