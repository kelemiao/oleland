package io.github.kelemiao.oleland.kernel;

import java.util.Objects;
import java.util.UUID;

/** Single-use admission for an independently owned native memory transport.
 * The local login profile is not the potentially unrelated original server profile.
 * Physical peer and exact current source checks are provided by the native ABI adapter.
 * No callback runs while the gate is locked. */
public final class NativeHostAdmission<C> {
    public record Profile(UUID id,String name) {
        public Profile {
            Objects.requireNonNull(id,"local login id");
            if(name==null||name.isBlank())throw new IllegalArgumentException("Missing local login name");
        }
    }
    public enum Stage { CAPTURED, HELLO, ADMITTED, RETIRED }
    private record Binding<C>(Stage stage,C client,C server) {}
    private final Profile profile;
    private volatile Binding<C> binding=new Binding<>(Stage.CAPTURED,null,null);
    public NativeHostAdmission(Profile profile){this.profile=Objects.requireNonNull(profile);}
    public Profile profile(){return profile;}
    public Stage stage(){return binding.stage();}
    public boolean matches(UUID id,String name){return profile.id().equals(id)&&profile.name().equals(name);}
    public boolean grantsOwner(UUID id,String name){return stage()!=Stage.RETIRED&&matches(id,name);}
    /** Authorization to enqueue the one real HELLO on the newly created client wire. */
    public synchronized boolean hello(C client,boolean exactSourceCurrent){
        if(client==null||!exactSourceCurrent||binding.stage()!=Stage.CAPTURED)return false;
        binding=new Binding<>(Stage.HELLO,client,null);return true;
    }
    /** First arrival confers nothing. Only the exact proven local HELLO's actual peer can
     * become the host, using the native profile that was captured on the client thread. */
    public synchronized boolean admit(C client,C server,UUID id,String name,boolean physicalPeers,boolean exactSourceCurrent){
        var held=binding;
        if(held.stage()!=Stage.HELLO||client==null||client!=held.client()||server==null||server==client
                ||!physicalPeers||!exactSourceCurrent||!matches(id,name))return false;
        binding=new Binding<>(Stage.ADMITTED,client,server);return true;
    }
    public C admittedServer(){return binding.server();}
    /** Actual accepted native server wire, plus exact UUID/name, remains the owner across
     * vanilla respawn of that player. Another object using their UUID is not sufficient. */
    public boolean ownsHost(C server,UUID id,String name,boolean exactSourceCurrent){
        var held=binding;
        return held.stage()==Stage.ADMITTED&&server!=null&&server==held.server()&&exactSourceCurrent&&matches(id,name);
    }
    public synchronized void retire(){binding=new Binding<>(Stage.RETIRED,null,null);}
}
