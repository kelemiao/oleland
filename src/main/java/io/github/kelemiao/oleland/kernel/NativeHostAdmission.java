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
    public enum Stage { CAPTURED, HELLO, ADMITTED, COMMITTED, DETACHED, RETIRED }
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
    public C admittedClient(){return binding.client();}
    public C admittedServer(){return binding.server();}
    private boolean exactPair(Binding<C> held,C client,C server,boolean physicalPeers){
        return physicalPeers&&client!=null&&server!=null&&client==held.client()&&server==held.server();
    }
    /** Publish independent local execution only after the actual native refresh fence,
     * while the exact original source and the admitted local pair are still valid. */
    public synchronized boolean commit(C client,C server,boolean physicalPeers,boolean exactSourceCurrent){
        var held=binding;
        if(held.stage()!=Stage.ADMITTED||!exactSourceCurrent||!exactPair(held,client,server,physicalPeers))return false;
        binding=new Binding<>(Stage.COMMITTED,client,server);return true;
    }
    /** An explicit onDisconnect of the exact original source can detach only the
     * already committed local pair. A warm/unfinished, replaced, dead local or
     * retired generation can never acquire offline owner authority. */
    public synchronized boolean detach(C client,C server,boolean physicalPeers,boolean exactOriginalLoss){
        var held=binding;
        if(held.stage()!=Stage.COMMITTED||!exactOriginalLoss||!exactPair(held,client,server,physicalPeers))return false;
        binding=new Binding<>(Stage.DETACHED,client,server);return true;
    }
    private boolean authorized(Binding<C> held,C client,C server,boolean physicalPeers,
                               boolean exactSourceCurrent,boolean exactOriginalLoss,boolean exactActiveDisplay){
        return switch(held.stage()){
            case CAPTURED,HELLO,ADMITTED -> exactSourceCurrent;
            case COMMITTED -> exactActiveDisplay&&exactSourceCurrent&&exactPair(held,client,server,physicalPeers);
            case DETACHED -> exactActiveDisplay&&!exactSourceCurrent&&exactOriginalLoss&&exactPair(held,client,server,physicalPeers);
            case RETIRED -> false;
        };
    }
    public boolean permissionsAllowed(C client,C server,boolean physicalPeers,boolean exactSourceCurrent,boolean exactOriginalLoss,boolean exactActiveDisplay){
        return authorized(binding,client,server,physicalPeers,exactSourceCurrent,exactOriginalLoss,exactActiveDisplay);
    }
    /** Actual accepted server wire and local native listener, not a bare UUID.
     * The same exact pair may continue after the original source is explicitly lost. */
    public boolean ownsHost(C client,C server,UUID id,String name,boolean physicalPeers,
                            boolean exactSourceCurrent,boolean exactOriginalLoss,boolean exactActiveDisplay){
        var held=binding;
        return server!=null&&exactPair(held,client,server,physicalPeers)&&matches(id,name)
                &&(held.stage()==Stage.ADMITTED||held.stage()==Stage.COMMITTED||held.stage()==Stage.DETACHED)
                &&authorized(held,client,server,physicalPeers,exactSourceCurrent,exactOriginalLoss,exactActiveDisplay);
    }
    public synchronized void retire(){binding=new Binding<>(Stage.RETIRED,null,null);}
}
