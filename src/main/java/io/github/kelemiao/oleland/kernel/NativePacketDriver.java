package io.github.kelemiao.oleland.kernel;

import java.util.Objects;
import java.util.function.BiConsumer;

/** Two native origins can carry the same PLAY packet with entirely different meaning. Keep the
 * disposition table independent of game classes. Native side effects happen only after this decision.
 * A parked or delayed callback carries the exact original transport and protocol installation. */
public final class NativePacketDriver {
    private NativePacketDriver() {}
    public enum Kind { ORDINARY, FORBIDDEN_MOD, CHUNK_BATCH, COMMANDS, REFRESH, SETTLED, PROTOCOL, LOGIN,
        POSITION, RESPAWN, RECONFIGURE, CHUNK, MOD, WORLD_PREAMBLE, TRANSFER }
    public enum Local { DROP, NATIVE, COUNT_BATCH, READ_COMMANDS, REFRESH_FENCE, CONFIRM_LANDING,
        CONFIRM_POSITION, CROSSED, OMIT_WAITING_CHUNK, DELIVER_PARKED_MOD, HOLD,
        HOLD_BULK_MOD, HOLD_BULK_WORLD, DISPLAY, END_PROTOCOL }
    public enum Source { APPEND_REPLACEMENT, NATIVE, CAPTURE_AND_NATIVE, BEGIN_REPLACEMENT, DEFER_TRANSFER, SOURCE_EFFECTS }
    public enum Origin { SOURCE, SECONDARY }
    public static Local secondary(Kind k, boolean returning, boolean visible, boolean holding,
                                  boolean crossed,boolean bulk) {
        if(returning || k==Kind.FORBIDDEN_MOD)return Local.DROP;
        if(k==Kind.CHUNK_BATCH)return Local.COUNT_BATCH;
        if(k==Kind.COMMANDS)return Local.READ_COMMANDS;
        if(k==Kind.REFRESH)return Local.REFRESH_FENCE;
        if(k==Kind.PROTOCOL)return Local.NATIVE;
        if(!visible) {
            if(k==Kind.SETTLED)return Local.CONFIRM_LANDING;
            if(k==Kind.LOGIN)return Local.NATIVE;
            if(k==Kind.POSITION)return Local.CONFIRM_POSITION;
            if(k==Kind.RESPAWN)return Local.CROSSED;
            if(k==Kind.RECONFIGURE)return Local.END_PROTOCOL;
            if(k==Kind.CHUNK&&!crossed)return Local.OMIT_WAITING_CHUNK;
            if(!holding)return k==Kind.MOD?Local.DELIVER_PARKED_MOD:Local.DROP;
            return k==Kind.WORLD_PREAMBLE?Local.DROP:Local.HOLD;
        }
        if(k==Kind.LOGIN || k==Kind.RECONFIGURE || k==Kind.RESPAWN)return Local.END_PROTOCOL;
        if(k==Kind.SETTLED)return Local.NATIVE;
        if(bulk)return k==Kind.MOD?Local.HOLD_BULK_MOD:Local.HOLD_BULK_WORLD;
        return Local.DISPLAY;
    }
    public static Source source(Kind k,boolean successorPending,boolean visible,boolean capturing) {
        if(successorPending)return Source.APPEND_REPLACEMENT;
        if(!visible)return capturing?Source.CAPTURE_AND_NATIVE:Source.NATIVE;
        return switch(k) {
            case PROTOCOL,SETTLED,REFRESH -> Source.NATIVE; // local fence IDs have no special source meaning
            case LOGIN,RESPAWN,RECONFIGURE -> Source.BEGIN_REPLACEMENT;
            case TRANSFER -> Source.DEFER_TRANSFER;
            default -> Source.SOURCE_EFFECTS;
        };
    }
    /** Single-consumption capability, including when the invoked native handler throws or re-enters.
     * A stale capability is spent, not retained for a later protocol that happens to reuse an ID. */
    public static class Flight<C,L,P> {
        private final Origin origin; private final C wire;private final L listener;private final P packet;
        private Runnable nativeCall;
        public Flight(Origin origin,C wire,L listener,P packet,Runnable nativeCall) {
            this.origin=Objects.requireNonNull(origin);this.wire=Objects.requireNonNull(wire);
            this.listener=Objects.requireNonNull(listener);this.packet=Objects.requireNonNull(packet);
            this.nativeCall=Objects.requireNonNull(nativeCall);
        }
        public final P packet() { return packet; }
        public final boolean deliver(Origin role,C wire,L protocol,boolean connected,BiConsumer<P,Runnable> perform) {
            Runnable call;
            synchronized(this) {call=nativeCall;nativeCall=null;}
            if(call==null || role!=origin || this.wire!=wire || listener!=protocol || !connected)return false;
            perform.accept(packet,call); return true;
        }
    }
}
