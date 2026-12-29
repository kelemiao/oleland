package io.github.kelemiao.oleland.kernel;

import java.util.Objects;

/**
 * Native outgoing source authorization. No Minecraft packet, screen, command tree, or
 * secondary connection is touched here. The caller presents actual wire/listener evidence,
 * classifies a native packet, and executes exactly the resulting route.
 *
 * A source callback may grant only its current synchronous thread and original physical
 * wire/listener a real-response permit. It never publishes a shared bypass flag, cannot
 * override a successor protocol, and nested work/throws cannot unbalance global counters.
 */
public final class NativeOutboundDriver<C,L> {
    public enum Permit { NONE, SOURCE_CALLBACK, RETURN_TELEPORT, CANCELLED_REMOTE_INPUT }
    public enum Kind {
        OPAQUE_WIRE,PROTOCOL,MOVE,RAW_COMMAND,SUGGESTION,TELEPORT_ACK,SERVUX_QUERY,OTHER_PLAYER,UNCERTAIN_INTERACT,INPUT
    }
    public enum Route {
        WIRE,LOCAL_SCOPED,LOCAL,BUFFER,COMMAND,OTHER_PLAYER,DROP,DROP_INVALID_MOVE,DROP_RETURN_MOVE
    }
    /** Actual identity and published lifecycle evidence captured for a single outgoing send. */
    public record State(boolean sessionSource,boolean physicalSource,boolean displayCurrent,
                        boolean protocolFinished,boolean returning,boolean active,
                        boolean holding,boolean refreshing,boolean persistentSave,
                        boolean scopedLocal,boolean scopeAvailable,boolean localAvailable,
                        boolean justReturned,boolean bodyWord,boolean detachedLocal) {}
    private final C sourceWire;
    private final L sourceListener;
    private final InboundAuthority.Scope<Permit> permits=new InboundAuthority.Scope<>();
    public NativeOutboundDriver(C wire,L listener){
        sourceWire=Objects.requireNonNull(wire);sourceListener=Objects.requireNonNull(listener);
    }
    public boolean source(C wire,L physical){return wire==sourceWire&&physical==sourceListener;}
    public Permit permit(C wire,L physical){
        var current=permits.current();
        return current!=null&&source(wire,physical)?current:Permit.NONE;
    }
    /** False means native protocol identity was already retired. Never run its callback against a successor. */
    public boolean run(C wire,L physical,Permit permit,Runnable action){
        if(permit==null||permit==Permit.NONE)throw new IllegalArgumentException("explicit source permit required");
        if(!source(wire,physical))return false;
        permits.run(permit,action);return true;
    }
    public static Route decide(State s,Kind k,Permit permit,boolean finiteMove){
        if(k==Kind.MOVE){
            if((s.sessionSource||s.justReturned)&&!finiteMove)return Route.DROP_INVALID_MOVE;
            if(s.sessionSource&&s.returning&&!s.bodyWord&&permit!=Permit.RETURN_TELEPORT)return Route.DROP_RETURN_MOVE;
        }
        // Opaque NEB wrappers have already advanced this specific wire's native compression
        // stream. Neither ownership decisions nor protocol transitions may reroute them.
        if(k==Kind.OPAQUE_WIRE)return s.sessionSource&&s.detachedLocal?Route.DROP:Route.WIRE;
        // A direct Fabric response made by the exact secondary native endpoint stays there,
        // unless the synchronous original source explicitly owns this particular response.
        if(s.scopedLocal&&permit==Permit.NONE)return s.scopeAvailable?Route.LOCAL_SCOPED:Route.DROP;
        if(!s.sessionSource)return Route.WIRE;
        // Once the actual original source disconnected after the native fence, the
        // committed pair still owns local gameplay, never the dead wire. Protocol
        // replies, real Servux questions, body keepalives and stale source permits
        // must not be interpreted as local gameplay.
        if(s.detachedLocal){
            if(s.physicalSource||!s.displayCurrent||s.protocolFinished||s.returning||!s.active
                    ||s.holding||s.refreshing||!s.localAvailable||s.bodyWord||permit!=Permit.NONE)return Route.DROP;
            return switch(k){
                case PROTOCOL,SERVUX_QUERY,OPAQUE_WIRE,UNCERTAIN_INTERACT -> Route.DROP;
                case RAW_COMMAND -> Route.COMMAND;
                case OTHER_PLAYER -> Route.OTHER_PLAYER;
                case MOVE,INPUT,SUGGESTION,TELEPORT_ACK -> Route.LOCAL;
            };
        }
        if(!s.physicalSource||!s.displayCurrent||s.protocolFinished&&permit==Permit.NONE)
            return k==Kind.PROTOCOL?Route.WIRE:Route.DROP;
        // An integrated save's commands never escape as a raw original-server action,
        // including a mod callback that bypassed the normal native command listener.
        if(s.persistentSave&&k==Kind.RAW_COMMAND)return s.returning?Route.DROP:Route.COMMAND;
        if(permit!=Permit.NONE){
            if(k==Kind.MOVE&&s.active&&!s.bodyWord&&permit!=Permit.RETURN_TELEPORT)return Route.DROP;
            if(s.returning&&k==Kind.TELEPORT_ACK&&permit!=Permit.RETURN_TELEPORT)return Route.DROP;
            // A journalled user input is only authorized to return to the remote source
            // when it belongs to an explicitly cancelled multiplayer entry.
            if(permit==Permit.CANCELLED_REMOTE_INPUT&&s.persistentSave)return Route.DROP;
            return Route.WIRE;
        }
        if(k==Kind.PROTOCOL||s.bodyWord)return Route.WIRE;
        if(s.returning)return Route.DROP;
        if(k==Kind.SERVUX_QUERY)return Route.WIRE;
        if(!s.persistentSave&&k==Kind.SUGGESTION&&(s.active||s.holding))return Route.WIRE;
        if(!s.active||s.refreshing){
            if(!s.holding&&!s.refreshing)return Route.WIRE;
            if(k==Kind.TELEPORT_ACK)return s.refreshing?Route.DROP:Route.WIRE;
            if(k==Kind.MOVE||k==Kind.UNCERTAIN_INTERACT)return Route.DROP;
            return Route.BUFFER;
        }
        if(k==Kind.OTHER_PLAYER)return Route.OTHER_PLAYER;
        if(k==Kind.UNCERTAIN_INTERACT)return Route.DROP;
        return s.localAvailable?Route.LOCAL:Route.DROP;
    }
}