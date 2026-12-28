import io.github.kelemiao.oleland.kernel.DisposableWorldStore;
import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.Comparator;
import java.util.concurrent.TimeUnit;

/** Pure JDK plus an actual second JVM owning the durable lock. */
public final class DisposableWorldStoreTest {
    private static void require(boolean ok,String what) {
        if (!ok) throw new AssertionError(what);
    }
    public static void main(String[] args) throws Exception {
        if(args.length==2 && args[0].equals("redirected-sweep")) {
            var report = DisposableWorldStore.sweep(Path.of(args[1]));
            require(report.removed()==0 && !report.errors().isEmpty(),"redirected directory was not refused");
            System.out.println("PASS actual redirected world refused before deletion: " + report.errors().size());
            return;
        }
        if(args.length==2 && args[0].equals("child")) {
            try(var lease=DisposableWorldStore.create(Path.of(args[1]))) {
                Files.writeString(lease.path().resolve("level.dat"),"other process");
                System.out.println("READY " + lease.path());
                System.out.flush();
                System.in.read(); // exits with record intact, equivalent to a stale native-free lease
            }
            return;
        }
        Path root=Files.createTempDirectory("oleland-owned-world-test-").toRealPath();
        Process child=null;
        try {
            Path unknown=Files.createDirectory(root.resolve("sandbox-unknown-legacy"));
            Files.writeString(unknown.resolve("keep"),"unknown, preserve");
            Path one;
            try(var lease=DisposableWorldStore.create(root)) {
                one=lease.path();
                Files.writeString(one.resolve("level.dat"),"live");
                var live=DisposableWorldStore.sweep(root);
                require(live.busy()==1 && live.removed()==0 && Files.exists(one.resolve("level.dat")),"live lease touched");
                lease.retire();
            }
            require(Files.notExists(one),"retired world not deleted");

            // A stale Oleland lease must not override the native runtime's session.lock.
            Path stale;
            try(var lease=DisposableWorldStore.create(root)) {
                stale=lease.path();
                Files.writeString(stale.resolve("data"),"still live");
                Files.writeString(stale.resolve("session.lock"),"native");
            }
            try(var nativeChannel=FileChannel.open(stale.resolve("session.lock"),StandardOpenOption.WRITE);
                var nativeLock=nativeChannel.lock()) {
                var sweep=DisposableWorldStore.sweep(root);
                require(sweep.busy()==1 && sweep.removed()==0 && Files.exists(stale.resolve("data")),"native lock ignored");
            }
            require(DisposableWorldStore.sweep(root).removed()==1 && Files.notExists(stale),"stale record not recovered");

            String java=Path.of(System.getProperty("java.home"),"bin",
                    System.getProperty("os.name").startsWith("Windows")?"java.exe":"java").toString();
            child=new ProcessBuilder(java,"-cp",System.getProperty("java.class.path"),
                    "DisposableWorldStoreTest","child",root.toString()).redirectErrorStream(true).start();
            var read=new BufferedReader(new InputStreamReader(child.getInputStream()));
            String location;
            do { location=read.readLine(); } while(location!=null&&!location.startsWith("READY "));
            require(location!=null,"second JVM failed");
            Path remote=Path.of(location.substring("READY ".length()));
            require(remote.getParent().equals(root),"unexpected child path");
            require(DisposableWorldStore.sweep(root).busy()==1
                    && Files.readString(remote.resolve("level.dat")).equals("other process"),"cross-process lock ignored");
            child.getOutputStream().write(1);child.getOutputStream().flush();
            require(child.waitFor(10,TimeUnit.SECONDS)&&child.exitValue()==0,"second JVM did not retire");
            require(DisposableWorldStore.sweep(root).removed()==1 && Files.notExists(remote),"cross-process stale not recovered");

            Path tampered;
            try(var lease=DisposableWorldStore.create(root)) {
                tampered=lease.path();
                Files.writeString(tampered.resolve("keep"),"record changed");
            }
            Path marker=root.resolve(DisposableWorldStore.OWNER_DIRECTORY).resolve(tampered.getFileName()+".lease");
            Files.writeString(marker,"not Oleland ownership");
            require(DisposableWorldStore.sweep(root).invalid()==1 && Files.exists(tampered.resolve("keep")),"tampered marker accepted");
            require(Files.readString(unknown.resolve("keep")).equals("unknown, preserve"),"unowned old directory touched");
            Path linked;
            try(var lease=DisposableWorldStore.create(root)) {
                linked=lease.path();
                Files.writeString(linked.resolve("untouched"),"validate before delete");
                try {
                    Files.createSymbolicLink(linked.resolve("redirect"),unknown);
                } catch(IOException | UnsupportedOperationException unavailable) {
                    System.out.println("NOTE symbolic-link fixture unavailable on this host");
                    linked=null;
                }
            }
            if(linked!=null){
                var report=DisposableWorldStore.sweep(root);
                require(!report.errors().isEmpty() && Files.exists(linked.resolve("untouched"))
                        && Files.readString(unknown.resolve("keep")).equals("unknown, preserve"),
                        "redirected tree not refused before deletion");
                System.out.println("PASS redirected disposable tree refused before deletion");
            }
            System.out.println("PASS DisposableWorldStore: live and second-JVM lease, native session.lock, stale recovery, tamper and unknown refusal");
        } finally {
            if(child!=null && child.isAlive()){child.destroy();child.waitFor(5,TimeUnit.SECONDS);}
            // This temporary directory was created by this test; no following links.
            try(var files=Files.walk(root)){
                for(Path file:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(file);
            }
        }
    }
}
