package io.github.kelemiao.oleland.kernel.execution;

import java.io.*;
import java.lang.reflect.Constructor;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Standalone actual JDK/native-child lifecycle controls. No Minecraft,
 * account, template or user save is opened. Explicit simulations are labelled. */
public final class LifecycleRetirementTest {
    private static void require(boolean value,String reason){if(!value)throw new AssertionError(reason);}
    private static void await(CountDownLatch latch)throws InterruptedException{
        require(latch.await(5,TimeUnit.SECONDS),"physical latch timeout");
    }
    private static void waitDone(java.util.function.BooleanSupplier condition)throws InterruptedException{
        long limit=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(!condition.getAsBoolean()&&System.nanoTime()-limit<0)Thread.sleep(5);
        require(condition.getAsBoolean(),"condition timeout");
    }
    private static void physicalPreparation()throws Exception{
        try(var worker=Executors.newVirtualThreadPerTaskExecutor()){
            var entered=new CountDownLatch(1);var release=new CountDownLatch(1);var actual=new CountDownLatch(1);
            var disposing=new CountDownLatch(1);var disposeRelease=new CountDownLatch(1);
            var count=new AtomicInteger();
            var task=new PhysicalPreparation<Integer>(worker,stop->{
                entered.countDown();await(release);require(stop.requested(),"real cancellation request missing");
                actual.countDown();return 7;
            },value->{require(value==7&&actual.getCount()==0,"cleanup preceded physical producer");
                count.incrementAndGet();disposing.countDown();await(disposeRelease);});
            await(entered);
            var a=task.retireUnused().toCompletableFuture();var b=task.retireUnused().toCompletableFuture();
            require(!a.isDone()&&!b.isDone()&&!task.isDone()&&count.get()==0,"logical cancellation released actual producer");
            try{task.transfer(x->x);throw new AssertionError("cancelled transfer admitted");}
            catch(IllegalStateException expected){}
            release.countDown();await(disposing);
            require(task.isDone()&&!a.isDone()&&!b.isDone(),"retirement published before physical cleanup");
            disposeRelease.countDown();a.get(5,TimeUnit.SECONDS);b.get(5,TimeUnit.SECONDS);
            require(count.get()==1,"duplicate cleanup");
            var good=new PhysicalPreparation<Integer>(worker,stop->11,value->{throw new AssertionError("transferred stage disposed");});
            waitDone(good::isDone);require(good.transfer(x->x)==11,"actual transfer");
            try{good.retireUnused();throw new AssertionError("transferred stage retired");}catch(IllegalStateException expected){}
            var failedTransfer=new PhysicalPreparation<Integer>(worker,stop->12,value->count.incrementAndGet());
            waitDone(failedTransfer::isDone);
            try{failedTransfer.transfer(value->{require(failedTransfer.transferred(),"receiver side effect before ownership transfer");throw new IOException("synthetic partial receiver refusal");});throw new AssertionError("receiver failure not observed");}
            catch(IOException expected){}
            require(failedTransfer.transferred(),"receiver side effects preceded ownership transfer");
            try{failedTransfer.retireUnused();throw new AssertionError("failed transferred value treated as unowned");}
            catch(IllegalStateException expected){}
            require(count.get()==1,"partially transferred value was disposed");
            var failure=new PhysicalPreparation<Integer>(worker,stop->{throw new IOException("actual producer failure");},value->{throw new AssertionError("unknown value cleanup");});
            try{failure.retireUnused().toCompletableFuture().get(5,TimeUnit.SECONDS);throw new AssertionError("producer diagnostic lost");}
            catch(ExecutionException expected){require(expected.getCause() instanceof IOException,"wrong physical failure");}
        }
        System.out.println("PASS physical prepare, repeated cancellation, cleanup gate, transfer, first failure");
    }
    private static void backendPreparation()throws Exception{
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var launch=new AtomicInteger();var disposed=new AtomicInteger();var prepares=new AtomicInteger();
        try(var worker=Executors.newVirtualThreadPerTaskExecutor()){
            ExecutionBackend<ExecutionBackend.Host> backend=new ExecutionBackend<>(){
                public Profile profile(){return new Profile("synthetic-cancel",Deployment.PROCESS,Scheduling.SINGLE,Set.of());}
                public void prepare()throws Exception{prepares.incrementAndGet();entered.countDown();await(release);}
                public Host launch(){launch.incrementAndGet();throw new AssertionError("late process launch");}
                public void dispose(){disposed.incrementAndGet();}
            };
            var run=BackendRun.start(backend,worker);
            await(entered);run.close();run.close();
            require(!run.isRetired()&&disposed.get()==0,"retired before native prepare finished");
            release.countDown();require(run.awaitRetired(5000),"actual backend retirement");
            require(launch.get()==0&&disposed.get()==1&&prepares.get()==1,"cancelled unlaunched backend ownership");
            var allocated=BackendRun.allocate(backend,worker);
            allocated.close();allocated.begin(); // cancellation before any producer work
            require(allocated.awaitRetired(5000)&&launch.get()==0&&prepares.get()==1&&disposed.get()==2,
                    "allocated cancelled owner did not retire, or began late");
        }
        System.out.println("PASS BackendRun actual prepare completion, no launch, exactly one backend disposal");
    }
    public static final class Dummy {
        public static void main(String[] args)throws Exception{
            boolean graceful=args.length==1&&args[0].equals("graceful");
            if(!graceful)Runtime.getRuntime().addShutdownHook(new Thread(()->{
                try{Thread.sleep(60000);}catch(InterruptedException ignored){}
            }));
            System.out.println("OWNED_DUMMY_READY "+ProcessHandle.current().pid());System.out.flush();
            if(graceful)new BufferedReader(new InputStreamReader(System.in)).readLine();
            else Thread.sleep(60000);
        }
    }
    private static Path javaExe(){
        return Path.of(System.getProperty("java.home"),"bin",System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows")?"java.exe":"java");
    }
    private static ProcessBuilder dummyBuilder(String mode)throws Exception{
        String cp=Path.of(LifecycleRetirementTest.class.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
        var builder=new ProcessBuilder(javaExe().toString(),"-Xmx64m","-cp",cp,Dummy.class.getName(),mode).redirectErrorStream(true);
        var env=builder.environment();env.keySet().removeIf(key->!Set.of("SYSTEMROOT","WINDIR","OS","TEMP","TMP","TMPDIR","LANG","LC_ALL","TZ").contains(key.toUpperCase(Locale.ROOT)));
        return builder;
    }
    private static void ready(Process process)throws Exception{
        var line=new CompletableFuture<String>();
        Thread.ofVirtual().start(()->{
            try{
                var input=process.getInputStream();var out=new ByteArrayOutputStream();
                for(int ch;(ch=input.read())!=-1&&ch!='\n';){if(ch!='\r')out.write(ch);if(out.size()>256)throw new IOException("unexpected dummy output");}
                line.complete(out.toString(java.nio.charset.StandardCharsets.UTF_8));
            }catch(IOException failure){line.completeExceptionally(failure);}
        });
        require(line.get(5,TimeUnit.SECONDS).equals("OWNED_DUMMY_READY "+process.pid()),"not actual dummy");
    }
    private static Process spawn(ProcessLaunchGate gate,String mode)throws Exception{
        var builder=dummyBuilder(mode);
        gate.claim();
        Process p;
        try{p=builder.start();}catch(IOException|RuntimeException|Error failure){gate.noProcess();throw failure;}
        gate.register(p);return p;
    }
    private static void sendStop(Process child){
        try{var writer=child.outputWriter();writer.write("stop\n");writer.flush();}
        catch(IOException failure){throw new UncheckedIOException(failure);}
    }
    private static void nativeStop()throws Exception{
        var builder=dummyBuilder("stubborn");
        var refused=new ProcessLaunchGate();
        require(refused.cancel()&&!refused.cancel(),"cancel idempotence before launch claim");
        try{refused.claim();throw new AssertionError("cancel-before-claim admitted a child");}
        catch(CancellationException expected){}
        var failed=new ProcessLaunchGate();failed.claim();failed.noProcess();
        waitDone(()->Thread.getAllStackTraces().keySet().stream().noneMatch(t->t.getName().equals("Oleland native process ownership")));
        var gate=new ProcessLaunchGate();gate.claim();
        // Deterministically cancel after start won the atomic claim but before
        // OS spawn/registration. The exact child must receive its pending stop.
        require(gate.cancel()&&!gate.cancel(),"claimed cancellation not idempotent");
        Process process;
        try{process=builder.start();}
        catch(IOException|RuntimeException|Error error){gate.noProcess();throw error;}
        gate.register(process);
        try{
            ready(process);
            @SuppressWarnings("unchecked")
            Constructor<DedicatedBackend.ConsoleHost> ctor=DedicatedBackend.ConsoleHost.class.getDeclaredConstructor(Process.class,Consumer.class,boolean.class,ProcessLaunchGate.class);
            ctor.setAccessible(true); // selftest-only, actual production console and native owner
            var host=ctor.newInstance(process,(Consumer<String>)System.out::println,false,gate);
            for(int i=0;i<4;i++){require(!gate.cancel(),"duplicate gate cancellation");host.requestStop();}
            require(process.isAlive()&&!host.termination().toCompletableFuture().isDone(),"dummy retired before real escalation");
            Object result=host.termination().toCompletableFuture().get(DedicatedBackend.SHUTDOWN_WAIT_MILLIS,TimeUnit.MILLISECONDS);
            require(result==process&&!process.isAlive()&&!process.toHandle().isAlive()&&!gate.successfulExit(),"not actual escalated owned Process exit");
            if(!System.getProperty("os.name","").toLowerCase(Locale.ROOT).startsWith("windows"))
                require(process.exitValue()==137,"POSIX stubborn JVM did not require native force");
            waitDone(()->Thread.getAllStackTraces().keySet().stream().noneMatch(t->t.getName().equals("Oleland native process ownership")));
            System.out.println("PASS native owned dummy pid="+process.pid()+" exit="+process.exitValue()+" actual retirement, watchdog gone");
        }finally{if(process.isAlive()){process.destroyForcibly();require(process.waitFor(5,TimeUnit.SECONDS),"own failing dummy still live");}}
    }
    private static void registrationWithoutHost()throws Exception{
        var gate=new ProcessLaunchGate(300,150,150);
        Process p=spawn(gate,"stubborn");
        try{
            ready(p);gate.cancel(); // never make or attach any ConsoleHost
            require(gate.termination().toCompletableFuture().get(5000,TimeUnit.MILLISECONDS)==p&&!p.isAlive()&&!p.toHandle().isAlive()&&!gate.successfulExit(),
                    "registration-only native child not independently retired");
            waitDone(()->Thread.getAllStackTraces().keySet().stream().noneMatch(t->t.getName().equals("Oleland native process ownership")));
            System.out.println("PASS actual registered child without ConsoleHost PID="+p.pid()+" exit="+p.exitValue());
        }finally{if(p.isAlive()){p.destroyForcibly();require(p.waitFor(5,TimeUnit.SECONDS),"own registration-only dummy alive");}}
    }
    private static final class SimulatedProcess extends Process {
        final boolean zeroOnTerm,waitThrows;
        final AtomicInteger waitFailures=new AtomicInteger();
        final CountDownLatch died=new CountDownLatch(1),forceAttempt=new CountDownLatch(1);
        volatile int exit;
        SimulatedProcess(boolean zeroOnTerm){this(zeroOnTerm,false);}
        SimulatedProcess(boolean zeroOnTerm,boolean waitThrows){this.zeroOnTerm=zeroOnTerm;this.waitThrows=waitThrows;}
        void finish(int code){exit=code;died.countDown();}
        public OutputStream getOutputStream(){return OutputStream.nullOutputStream();}
        public InputStream getInputStream(){return InputStream.nullInputStream();}
        public InputStream getErrorStream(){return InputStream.nullInputStream();}
        public int waitFor()throws InterruptedException{died.await();return exit;}
        public boolean waitFor(long time,TimeUnit unit)throws InterruptedException{
            if(waitThrows&&isAlive())throw new IllegalStateException("SIMULATED wait failure "+waitFailures.incrementAndGet());
            return died.await(time,unit);
        }
        public boolean isAlive(){return died.getCount()!=0;}
        public int exitValue(){if(isAlive())throw new IllegalThreadStateException();return exit;}
        public long pid(){return -1;} // explicitly not a real operating system PID
        public void destroy(){if(zeroOnTerm)finish(0);}
        public Process destroyForcibly(){forceAttempt.countDown();throw new UnsupportedOperationException("SIMULATED force refusal");}
    }
    private static void simulatedFailure()throws Exception{
        var zero=new SimulatedProcess(true);var g=new ProcessLaunchGate(30,20,20);g.claim();g.register(zero);g.cancel();
        require(g.termination().toCompletableFuture().get(5,TimeUnit.SECONDS)==zero&&!g.successfulExit(),"zero after escalation misclassified as clean");
        var refusing=new SimulatedProcess(false);var h=new ProcessLaunchGate(30,20,20);h.claim();h.register(refusing);h.cancel();
        try{
            await(refusing.forceAttempt);require(refusing.isAlive()&&!h.termination().toCompletableFuture().isDone(),"force refusal falsely released live owner");
            refusing.finish(0); // synthetic external exit proof, not an OS process
            try{h.termination().toCompletableFuture().get(5,TimeUnit.SECONDS);throw new AssertionError("force failure diagnostic lost");}
            catch(ExecutionException expected){require(!refusing.isAlive()&&h.stopFailure()!=null&&!h.successfulExit(),"simulated failure misclassified");}
        }finally{if(refusing.isAlive())refusing.finish(137);}
        waitDone(()->Thread.getAllStackTraces().keySet().stream().noneMatch(t->t.getName().equals("Oleland native process ownership")));
        System.out.println("PASS SIMULATED zero-exit escalation and force refusal (not native OS failure evidence)");
    }
    private static void earlyNativePublication()throws Exception{
        var ready=new CountDownLatch(1);var publish=new CountDownLatch(1);
        var child=new AtomicReference<Process>();var stops=new AtomicInteger();var disposed=new AtomicInteger();
        try(var worker=Executors.newVirtualThreadPerTaskExecutor()){
            ExecutionBackend<ExecutionBackend.Host> backend=new ExecutionBackend<>(){
                public Profile profile(){return new Profile("synthetic-publication",Deployment.PROCESS,Scheduling.SINGLE,Set.of());}
                public void prepare(){}
                public Host launch(){throw new AssertionError("missing gate");}
                public Host launchOwned(ProcessLaunchGate gate)throws Exception{
                    Process p=spawn(gate,"graceful");child.set(p);ready(p);
                    gate.attachStop(()->sendStop(p));gate.cancel();ready.countDown();await(publish);
                    return new Host(){
                        public boolean readyForLogin(){return false;}
                        public CompletionStage<?> termination(){return gate.termination();}
                        public void requestStop(){stops.incrementAndGet();gate.cancel();}
                        public boolean control(TickCommand ignored){return false;}
                    };
                }
                public void dispose(){disposed.incrementAndGet();}
            };
            var run=BackendRun.start(backend,worker);
            await(ready);require(child.get().waitFor(5,TimeUnit.SECONDS),"actual child immediate exit");
            require(!run.isDone()&&!run.isRetired()&&!run.awaitRetired(25),"retired before physical host publisher");
            run.close();run.close();publish.countDown();
            require(run.awaitRetired(5000)&&disposed.get()==1&&!child.get().isAlive(),"actual owner retirement");
            waitDone(()->stops.get()==1);
            require(stops.get()==1,"outer close skipped after internal cancel");
            System.out.println("PASS actual early-exit/close-before-publication + independent outer wrapper cancellation");
        }finally{publish.countDown();Process p=child.get();if(p!=null&&p.isAlive()){p.destroyForcibly();p.waitFor(5,TimeUnit.SECONDS);}}
    }
    private static void exactPublisherGap()throws Exception{
        var inSourceCallback=new CountDownLatch(1);var allowPublish=new CountDownLatch(1);var disposed=new AtomicInteger();
        try(var worker=Executors.newVirtualThreadPerTaskExecutor()){
            // This is a labelled pure Java completion-stage interleaving simulation.
            var completed=new CompletableFuture<Void>(){
                @Override public CompletableFuture<Void> whenComplete(BiConsumer<? super Void,? super Throwable> action){
                    var result=super.whenComplete(action);
                    inSourceCallback.countDown();
                    try{await(allowPublish);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new CompletionException(e);}
                    return result;
                }
            };
            completed.complete(null);
            ExecutionBackend<ExecutionBackend.Host> backend=new ExecutionBackend<>(){
                public Profile profile(){return new Profile("synthetic-publisher-gap",Deployment.EMBEDDED,Scheduling.SINGLE,Set.of());}
                public void prepare(){}
                public Host launch(){return new Host(){
                    public boolean readyForLogin(){return false;}
                    public CompletionStage<?> termination(){return completed;}
                    public void requestStop(){}
                    public boolean control(TickCommand ignored){return false;}
                };}
                public void dispose(){disposed.incrementAndGet();}
            };
            var run=BackendRun.start(backend,worker);
            await(inSourceCallback);waitDone(()->disposed.get()==1);
            require(!run.isDone()&&!run.isRetired()&&!run.awaitRetired(25),"cleanup completion hid pending launch publisher");
            run.close();allowPublish.countDown();require(run.awaitRetired(5000),"physical publisher did not finish");
            System.out.println("PASS SIMULATED exact CompletableFuture callback-before-publication barrier");
        }finally{allowPublish.countDown();}
    }
    private static void partialWrapperFailure()throws Exception{
        for(boolean missingTermination:new boolean[]{false,true}){
            var stopEntered=new CountDownLatch(1);var allowStop=new CountDownLatch(1);
            var child=new AtomicReference<Process>();var disposed=new AtomicInteger();var successorLaunch=new AtomicInteger();
            try(var worker=Executors.newVirtualThreadPerTaskExecutor()){
                ExecutionBackend<ExecutionBackend.Host> backend=new ExecutionBackend<>(){
                    public Profile profile(){return new Profile("synthetic-native-wrapper-failure",Deployment.PROCESS,Scheduling.SINGLE,Set.of());}
                    public void prepare(){}
                    public Host launch(){throw new AssertionError("missing native gate");}
                    public Host launchOwned(ProcessLaunchGate gate)throws Exception{
                        var p=spawn(gate,"graceful");child.set(p);ready(p);
                        gate.attachStop(()->{stopEntered.countDown();try{await(allowStop);}catch(InterruptedException e){Thread.currentThread().interrupt();throw new CompletionException(e);}sendStop(p);});
                        if(!missingTermination)throw new IOException("synthetic partial wrapper construction");
                        return new Host(){
                            public boolean readyForLogin(){return false;}
                            public CompletionStage<?> termination(){throw new IllegalStateException("synthetic missing wrapper termination");}
                            public void requestStop(){gate.cancel();}
                            public boolean control(TickCommand ignored){return false;}
                        };
                    }
                    public void dispose(){disposed.incrementAndGet();}
                };
                var failed=BackendRun.start(backend,worker);
                await(stopEntered);require(child.get().isAlive()&&!failed.isRetired(),"failed wrapper released living native child");
                var successor=BackendRun.start(new ExecutionBackend<ExecutionBackend.Host>(){
                    public Profile profile(){return new Profile("synthetic-successor",Deployment.EMBEDDED,Scheduling.SINGLE,Set.of());}
                    public void prepare(){}
                    public Host launch(){
                        require(!child.get().isAlive(),"successor entered lane while prior registered child lived");
                        successorLaunch.incrementAndGet();
                        return new Host(){
                            public boolean readyForLogin(){return false;}
                            public CompletionStage<?> termination(){return CompletableFuture.completedFuture(null);}
                            public void requestStop(){}
                            public boolean control(TickCommand ignored){return false;}
                        };
                    }
                    public void dispose(){}
                },worker);
                var leaseField=BackendRun.class.getDeclaredField("lease");leaseField.setAccessible(true);
                io.github.kelemiao.oleland.kernel.ServerLane.Lease waiting=null;
                long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
                while(waiting==null&&System.nanoTime()-deadline<0){
                    waiting=(io.github.kelemiao.oleland.kernel.ServerLane.Lease)leaseField.get(successor);
                    if(waiting==null)Thread.sleep(5);
                }
                require(waiting!=null&&!waiting.permission().toCompletableFuture().isDone()&&successorLaunch.get()==0,
                        "actual successor lane granted before prior native child exited");
                allowStop.countDown();
                try{failed.awaitRetired(5000);throw new AssertionError("wrapper failure concealed");}
                catch(CompletionException expected){require(!child.get().isAlive()&&failed.isRetired(),"failure published without real retirement");}
                require(successor.awaitRetired(5000)&&successorLaunch.get()==1&&disposed.get()==1,"actual failure lane/disposal");
                System.out.println("PASS actual partial wrapper failure native exit observed before successor, missingTermination="+missingTermination);
            }finally{allowStop.countDown();Process p=child.get();if(p!=null&&p.isAlive()){p.destroyForcibly();p.waitFor(5,TimeUnit.SECONDS);}}
        }
    }
    private static void actualWrapperBarrier()throws Exception{
        var entered=new CountDownLatch(1);var release=new CountDownLatch(1);
        var child=new AtomicReference<Process>();var disposed=new AtomicInteger();
        try(var worker=Executors.newVirtualThreadPerTaskExecutor()){
            ExecutionBackend<ExecutionBackend.Host> backend=new ExecutionBackend<>(){
                public Profile profile(){return new Profile("synthetic-wrapper-barrier",Deployment.PROCESS,Scheduling.SINGLE,Set.of());}
                public void prepare(){}
                public Host launch(){throw new AssertionError("missing native gate");}
                public Host launchOwned(ProcessLaunchGate gate)throws Exception{
                    var p=spawn(gate,"graceful");child.set(p);ready(p);gate.attachStop(()->sendStop(p));
                    var reported=gate.termination().whenComplete((process,error)->{
                        entered.countDown();
                        try{await(release);}catch(InterruptedException interrupted){Thread.currentThread().interrupt();throw new CompletionException(interrupted);}
                    });
                    return new Host(){
                        public boolean readyForLogin(){return p.isAlive();}
                        public CompletionStage<?> termination(){return reported;}
                        public void requestStop(){gate.cancel();}
                        public boolean control(TickCommand ignored){return false;}
                    };
                }
                public void dispose(){disposed.incrementAndGet();}
            };
            var run=BackendRun.start(backend,worker);waitDone(run::isDone);run.close();
            await(entered);
            require(!child.get().isAlive()&&!run.isRetired()&&!run.awaitRetired(25)&&disposed.get()==0,
                    "raw native exit bypassed pending wrapper callback");
            release.countDown();require(run.awaitRetired(5000)&&disposed.get()==1,"native+wrapper combined retirement");
            System.out.println("PASS actual native exit waits for independent wrapper callback before disposal");
        }finally{release.countDown();Process p=child.get();if(p!=null&&p.isAlive()){p.destroyForcibly();p.waitFor(5,TimeUnit.SECONDS);}}
    }
    private static void internalCancellation()throws Exception{
        var disposed=new AtomicInteger();
        try(var worker=Executors.newVirtualThreadPerTaskExecutor()){
            var run=BackendRun.start(new ExecutionBackend<ExecutionBackend.Host>(){
                public Profile profile(){return new Profile("synthetic-internal-cancel",Deployment.EMBEDDED,Scheduling.SINGLE,Set.of());}
                public void prepare(){}
                public Host launch(){throw new CancellationException("synthetic internal failure, no owner cancellation");}
                public void dispose(){disposed.incrementAndGet();}
            },worker);
            try{run.awaitRetired(5000);throw new AssertionError("internal cancellation exception swallowed");}
            catch(CompletionException expected){require(run.isRetired()&&disposed.get()==1,"internal failure cleanup not observed");}
        }
        System.out.println("PASS internally thrown CancellationException not accepted as owner cancellation");
    }
    private static void simulatedPersistentWait()throws Exception{
        var process=new SimulatedProcess(false,true);var gate=new ProcessLaunchGate(30,20,20);
        var log=new ByteArrayOutputStream();var previous=System.err;
        try(var captured=new PrintStream(log,true,java.nio.charset.StandardCharsets.UTF_8)){
            System.setErr(captured);
            gate.claim();gate.register(process);
            waitDone(()->process.waitFailures.get()>=9);gate.cancel();await(process.forceAttempt);
            require(process.isAlive()&&!gate.termination().toCompletableFuture().isDone(),"persistent simulated wait failure released an unknown exit");
            process.finish(0);
            try{gate.termination().toCompletableFuture().get(5,TimeUnit.SECONDS);throw new AssertionError("first wait failure concealed");}
            catch(ExecutionException expected){
                require(gate.stopFailure().getMessage().contains("wait failure 1")&&gate.stopFailure().getSuppressed().length<=4
                        &&!gate.successfulExit(),"first failure or bounded suppressed records lost");
            }
            waitDone(()->Thread.getAllStackTraces().keySet().stream().noneMatch(t->t.getName().equals("Oleland native process ownership")));
        }finally{
            System.setErr(previous);
            if(process.isAlive())process.finish(137);
        }
        require(log.toString(java.nio.charset.StandardCharsets.UTF_8).lines().filter(line->line.contains("retirement pending")).count()==1,
                "pending diagnostics were not genuinely rate-limited");
        System.out.println("PASS SIMULATED persistent wait failure: first+bounded suppressed, rate-limited diagnostic, no premature release");
    }
    public static void main(String[] args)throws Exception{
        require(args.length==0,"pure lifecycle test does not open any server template or world");
        physicalPreparation();backendPreparation();earlyNativePublication();exactPublisherGap();partialWrapperFailure();
        actualWrapperBarrier();internalCancellation();registrationWithoutHost();simulatedFailure();simulatedPersistentWait();nativeStop();
    }
}
