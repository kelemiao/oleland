package io.github.kelemiao.oleland.kernel.execution;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.*;

/** Explicit ORIGINAL 1.21.11 console-only independent backend. No bridge, player
 * snapshot, active-machine phase or mod API. The sole pinned native world clock
 * must reply before any command is reported as complete. */
public final class VanillaProcessBackend implements ExecutionBackend<VanillaProcessBackend.Link>{
    private static final Profile PROFILE=new Profile("vanilla-native-console",Deployment.PROCESS,Scheduling.SINGLE,
            Set.of(Capability.GLOBAL_CLOCK));
    static final Pattern LINE=Pattern.compile("^\\[\\d{2}:\\d{2}:\\d{2}] \\[Server thread/INFO]: (.+)$");
    static final Pattern TIME=Pattern.compile("^The time is ([0-9]{1,10})$");
    static final Pattern RATE=Pattern.compile("^Set the target tick rate to ([0-9]+(?:\\.[0-9]+)?) per second$");
    static final Pattern STEP=Pattern.compile("^Stepping (1|10|100) tick\\(s\\)$");
    static final String FROZEN="The game is frozen",RUNNING="The game is running normally",LAG="The game is running, but can't keep up with the target tick rate";
    private final DedicatedBackend process;
    private final ArrayBlockingQueue<String> replies=new ArrayBlockingQueue<>(24);
    private volatile boolean overflow;
    private Link link;
    public VanillaProcessBackend(ServerInstallation.Stage stage,Consumer<String> log){
        if(stage.profile().kind()!=ServerInstallation.Kind.VANILLA)throw new IllegalArgumentException("Expected official Vanilla stage");
        this.process=new DedicatedBackend(stage,line->{accept(line);log.accept(line);});
    }

    private void accept(String entire){
        Matcher m=LINE.matcher(entire);if(!m.matches())return;String line=m.group(1);
        if(TIME.matcher(line).matches()||RATE.matcher(line).matches()||STEP.matcher(line).matches()
                ||line.equals(FROZEN)||line.equals(RUNNING)||line.equals(LAG)){
            if(!replies.offer(line))overflow=true;
        }
    }
    @Override public Profile profile(){return PROFILE;}
    @Override public void prepare()throws IOException{process.prepare();}
    @Override public Link launch()throws IOException{return launchOwned(new ProcessLaunchGate());}
    @Override public Link launchOwned(ProcessLaunchGate gate)throws IOException{
        var child=process.launchOwned(gate);
        try { link=new Link(child);link.bootstrap();return link; }
        catch(RuntimeException|Error failure){
            child.requestStop();
            try{child.termination().toCompletableFuture().join();}
            catch(CompletionException retirement){failure.addSuppressed(retirement);}
            throw failure;
        }
    }
    @Override public void dispose()throws IOException{if(link!=null)link.requestStop();process.dispose();}
    public final class Link implements Host{
        private final DedicatedBackend.ConsoleHost child;
        private final AtomicBoolean busy=new AtomicBoolean();
        private volatile boolean ready;
        private volatile Throwable failure;
        private volatile ClockBridge.State state;
        Link(DedicatedBackend.ConsoleHost child){this.child=child;}
        public Throwable failure(){return failure;}
        public ClockBridge.State last(){return state;}
        public boolean working(){return busy.get();}
        private void bootstrap(){
            Thread.ofVirtual().name("Oleland original Vanilla console").start(()->{
                try{
                    long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(125);
                    while(!child.readyForLogin()){
                        if(child.termination().toCompletableFuture().isDone()||System.nanoTime()-deadline>=0)throw new IOException("Original Vanilla did not start");
                        Thread.sleep(50);
                    }
                    state=new ClockBridge.State(true,time(),false,false,20);
                    ready=true;
                }catch(Exception e){failure=e;requestStop();}
            });
        }
        @Override public boolean readyForLogin(){return ready&&failure==null&&child.readyForLogin();}
        @Override public CompletionStage<?> termination(){return child.termination();}
        @Override public void requestStop(){ready=false;child.requestStop();}
        private void require(boolean value,String why)throws IOException{if(!value||overflow)throw new IOException(why);}
        private String next()throws Exception{
            require(child.readyForLogin(),"Original console closed");
            var line=replies.poll(5,TimeUnit.SECONDS);require(line!=null,"Missing original console reply");
            return line;
        }
        private long time()throws Exception{
            require(child.queryGameTime(),"Original time query refused");
            var m=TIME.matcher(next());
            require(m.matches(),"Unexpected reply to original time query");
            long t=Long.parseLong(m.group(1));
            require(t<Integer.MAX_VALUE,"Vanilla gametime query exceeded bounded range");
            return t;
        }
        private void freeze()throws Exception{
            require(child.control(TickCommand.PAUSE),"Original freeze command refused");
            require(FROZEN.equals(next()),"Original freeze response differed");
        }
        private long settled()throws Exception{
            long a=time();Thread.sleep(225);long b=time();
            require(a==b,"Original frozen game time changed");return b;
        }
        private ClockBridge.State perform(TickCommand command)throws Exception{
            require(replies.isEmpty(),"Unexpected pending original console response");
            float rate=state.rate();long gt;boolean frozen=state.frozen();
            switch(command.kind()){
                case PAUSE->{freeze();gt=settled();frozen=true;}
                case STEP->{
                    freeze();long from=settled();
                    require(child.control(command),"Original step refused");
                    require(FROZEN.equals(next()),"Original step did not first freeze");
                    var m=STEP.matcher(next());require(m.matches()&&Integer.parseInt(m.group(1))==command.value(),"Original step count differs");
                    long target=from+command.value(),end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30);
                    do{gt=time();require(gt<=target&&gt>=from&&System.nanoTime()-end<0,"Original step missed exact endpoint");
                        if(gt<target)Thread.sleep(60);}while(gt<target);
                    require(settled()==target,"Original step changed past endpoint");frozen=true;
                }
                case RESUME->{
                    long prior=time();require(child.control(command),"Original resume refused");
                    var answer=next();require(RUNNING.equals(answer)||LAG.equals(answer),"Original resume reply differed");
                    long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
                    do{Thread.sleep(100);gt=time();require(gt>=prior&&System.nanoTime()-end<0,"Original world did not resume");}while(gt==prior);
                    frozen=false;
                }
                case RATE->{
                    require(child.control(command),"Original tick-rate refused");
                    var m=RATE.matcher(next());require(m.matches()&&Float.parseFloat(m.group(1))==command.value(),"Original rate reply differed");
                    rate=command.value();gt=time();
                }
                default->throw new AssertionError(command);
            }
            return new ClockBridge.State(true,gt,frozen,false,rate);
        }
        public CompletionStage<ClockBridge.State> apply(TickCommand command){
            var result=new CompletableFuture<ClockBridge.State>();
            if(!readyForLogin()||!busy.compareAndSet(false,true)){
                result.completeExceptionally(new RejectedExecutionException("Original console unavailable or busy"));return result;
            }
            Thread.ofVirtual().name("Oleland Vanilla fixed clock request").start(()->{
                try{state=perform(Objects.requireNonNull(command));result.complete(state);}
                catch(Exception e){failure=e;result.completeExceptionally(e);requestStop();}
                finally{busy.set(false);}
            });
            return result;
        }
        @Override public boolean control(TickCommand command){
            if(!readyForLogin()||busy.get())return false;
            return !apply(command).toCompletableFuture().isCompletedExceptionally();
        }
    }
}
