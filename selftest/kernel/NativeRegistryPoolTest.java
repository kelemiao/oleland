import io.github.kelemiao.oleland.kernel.NativeRegistryPool;
import java.nio.file.*;
import java.util.*;
import java.io.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.*;

public final class NativeRegistryPoolTest {
    static int checks;static void ok(boolean value){if(!value)throw new AssertionError("pack check "+(checks+1));checks++;}
    static Path pack(Path owned){return owned.resolve("oleland-real-registries");}
    static void export(Path dir,String value)throws IOException{
        var pack=pack(dir);
        NativeRegistryPool.writeUtf8(pack,pack.resolve("data/test/registry/generated.json"),value);
        NativeRegistryPool.writeUtf8(pack,pack.resolve("pack.mcmeta"),"metadata");
    }
    static String data(Path dir)throws IOException{return Files.readString(pack(dir).resolve("data/test/registry/generated.json"));}
    static Object v(){return new String("equal, not identically owned");}
    static void peer(String[] args)throws Exception{
        Path root=Path.of(args[1]),other=Path.of(args[2]),proof=Path.of(args[3]);
        var pool=new NativeRegistryPool(0);var use=pool.acquire(root,v(),v(),v(),p->export(p,"peer"));
        if(!data(other).equals("primary")||!data(use.path()).equals("peer")||use.path().equals(other))throw new AssertionError("cross-process pack lost");
        Files.writeString(proof,use.path().toString());
        // Deliberately end this isolated JVM without handing back use: the operating system, not the
        // in-memory pool, releases its native lock. The next pool may recover this one owned directory.
    }
    public static void main(String[] args)throws Exception{
        if(args.length>0 && args[0].equals("peer")){peer(args);return;}
        Path root=Files.createTempDirectory(Path.of(args[0]).toAbsolutePath(),"registry-lease-proof-");
        Path legacy=root.resolve("real-registries-cache");Files.createDirectory(legacy);
        Path unknown=legacy.resolve("do-not-adopt.dat");Files.writeString(unknown,"unowned");
        var pool=new NativeRegistryPool(1);Object source=v(),regs=v(),generation=v();var writes=new AtomicInteger();
        var primary=pool.acquire(root,source,regs,generation,d->{writes.incrementAndGet();export(d,"primary");});
        var same=pool.acquire(root,source,regs,generation,d->{throw new AssertionError("duplicated same generation");});
        ok(primary.path().equals(same.path()) && writes.get()==1);same.close();same.close();ok(data(primary.path()).equals("primary"));
        var scratch=Files.createDirectory(root.resolve("ordinary-output-test"));
        var overlay=scratch.resolve("layout-pack");
        String[][] invalid={{"","entry"},{"..","entry"},{"mod/name","entry"},{"mod",""},{"mod","."},{"mod",".."},
                {"mod","maps//cave"},{"mod","cave/"},{"mod","/cave"},{"mod","maps/../cave"},{"mod","a\\b"},
                {"mod","a:b"},{"mod","aux"},{"con.txt","entry"},{"mod","a/lpt1.json"},{"mod","trailing."},{"mod","Case"},
                {"mod","a".repeat(251)}};
        for(String[] bad:invalid) {
            try {NativeRegistryPool.writeUtf8(scratch,NativeRegistryPool.jsonFile(overlay,bad[0],"dimension_type",bad[1],false),"never");throw new AssertionError();}
            catch(IllegalArgumentException expected){ok(!Files.exists(overlay));}
        }
        Path ordinary=NativeRegistryPool.jsonFile(overlay,"test.mod","dimension_type","caves/deep_blue-2",false);
        ok(ordinary.equals(overlay.resolve("data/test.mod/dimension_type/caves/deep_blue-2.json")));
        Path tags=NativeRegistryPool.jsonFile(overlay,"test.mod","worldgen/biome","caves/deep_blue-2",true);
        ok(tags.equals(overlay.resolve("data/test.mod/tags/worldgen/biome/caves/deep_blue-2.json")));
        NativeRegistryPool.writeUtf8(scratch,ordinary,"verified");
        ok(Files.readString(ordinary).equals("verified") && !Files.exists(tags));
        var sharedFile=scratch.resolve("safe-data");Files.createLink(sharedFile,unknown);
        NativeRegistryPool.writeUtf8(scratch,sharedFile,"replacement inside owned root");
        ok(Files.readString(unknown).equals("unowned")&&Files.readString(sharedFile).startsWith("replacement"));
        var proof=root.resolve("peer-output");String java=Path.of(System.getProperty("java.home"),"bin","java").toString();
        var child=new ProcessBuilder(java,"-cp",System.getProperty("java.class.path"),
                NativeRegistryPoolTest.class.getName(),"peer",root.toString(),primary.path().toString(),proof.toString()).inheritIO().start();
        if(!child.waitFor(20,TimeUnit.SECONDS)) {child.destroyForcibly();throw new AssertionError("isolated peer JVM did not end");}
        ok(child.exitValue()==0);Path abandoned=Path.of(Files.readString(proof));ok(Files.exists(abandoned)&&data(primary.path()).equals("primary"));
        var recovery=new NativeRegistryPool(0);var repaired=recovery.acquire(root,v(),v(),v(),d->export(d,"recovery"));
        ok(!Files.exists(abandoned));ok(data(primary.path()).equals("primary")&&Files.readString(unknown).equals("unowned"));repaired.close();ok(!Files.exists(repaired.path()));
        var successor=pool.acquire(root,source,regs,v(),d->export(d,"new tags"));ok(!primary.path().equals(successor.path()));
        ok(data(primary.path()).equals("primary")&&data(successor.path()).equals("new tags")); successor.close();
        var differentNative=pool.acquire(root,source,v(),generation,d->export(d,"other registry"));ok(!differentNative.path().equals(primary.path()));differentNative.close();
        ok(!Files.exists(successor.path()));ok(Files.exists(primary.path()));
        var otherSource=pool.acquire(root,v(),regs,generation,d->export(d,"other source"));ok(!otherSource.path().equals(primary.path()));otherSource.close();
        var otherRoot=Files.createDirectory(root.resolve("second-root"));
        var differentRoot=pool.acquire(otherRoot,source,regs,generation,d->export(d,"different-root"));ok(!differentRoot.path().equals(primary.path()));differentRoot.close();
        primary.close();pool.releaseIdle();ok(!Files.exists(primary.path()) && !Files.exists(differentRoot.path()));
        var failed=new AtomicReference<Path>();
        try {pool.acquire(root,source,regs,generation,d->{failed.set(d);throw new IOException("injected encoder failure");});throw new AssertionError();}
        catch(IOException expected){ok(!Files.exists(failed.get()) && Files.readString(unknown).equals("unowned"));}
        try {pool.acquire(root,source,regs,generation,d->{failed.set(d);});throw new AssertionError();}
        catch(IOException expected){ok(!Files.exists(failed.get()));}
        var unclear=pool.acquire(root,source,regs,generation,d->export(d,"still native"));unclear.uncertain();
        pool.releaseIdle();ok(data(unclear.path()).equals("still native"));
        var afterUncertain=pool.acquire(root,source,regs,generation,d->export(d,"separate"));ok(!afterUncertain.path().equals(unclear.path()));
        afterUncertain.close();pool.releaseIdle();ok(Files.exists(unclear.path()) && !Files.exists(afterUncertain.path()) && Files.exists(unknown));
        var epoch=new NativeRegistryPool.Epoch();Object original=epoch.capture();ok(epoch.current(original));
        epoch.update(()->{ok(!epoch.current(original));try{epoch.capture();throw new AssertionError();}catch(IllegalStateException expected){ok(true);}
            epoch.update(()->ok(!epoch.current(original)));ok(!epoch.current(original));});
        Object next=epoch.capture();ok(!epoch.current(original)&&epoch.current(next));
        try{epoch.update(()->{throw new IllegalStateException("native apply failed");});throw new AssertionError();}
        catch(IllegalStateException expected){ok(!epoch.current(next));}
        epoch.update(()->{});try{epoch.capture();throw new AssertionError();}catch(IllegalStateException expected){ok(true);}
        System.out.println("Native registry pool: "+checks+" checks PASS, 2 actual JVMs, live OS lease protected, only proven abandoned pack recovered");
    }
}
