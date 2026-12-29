package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.sandbox.NativeLayoutProof;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.selftest.SelfTestRun.Stage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import java.util.concurrent.CompletableFuture;

/** Runs after the ordinary dimension return, against a fresh actual loopback with the layout datapack. */
final class SourceDimensionTest implements Stage {
    private enum Phase { TRAVEL, CHOICE, ENTER, CHANGE, RETURN, HOME }
    private Phase phase=Phase.TRAVEL;
    private int ticks;private final double x,y,z;
    private ClientLevel original;private ClientPacketListener real;
    private BlockState before,edit;private BlockPos pos;private CompletableFuture<NativeLayoutProof.Result> proof;
    private CompletableFuture<Integer> entityProof;
    private final boolean typed;private final String sourceKey,typeKey,prefix;
    SourceDimensionTest(double x,double y,double z){this(x,y,z,false);}
    private SourceDimensionTest(double x,double y,double z,boolean typed){
        this.x=x;this.y=y;this.z=z;this.typed=typed;
        sourceKey=typed?"oleland:typed_layout_probe":"oleland:layout_probe";
        typeKey=typed?"oleland:fixture_caves":"minecraft:overworld_caves";
        prefix=typed?"registered-type-":"custom-source-";
    }
    private void go(Phase next){phase=next;ticks=0;}
    public String name(){return "dimension/"+prefix+phase;}
    public long timeoutMillis(){return 180_000L;}
    public Stage tick(Minecraft mc,SelfTestRun run) {
        if(++ticks>900)throw new AssertionError("Timed out in "+name()+", source="+(mc.level==null?null:mc.level.dimension())+", native failure="+SandboxSession.lastFailure());
        switch(phase) {
            case TRAVEL -> {
                if(ticks==1)mc.player.connection.sendCommand("execute in "+sourceKey+" run tp @s 0.5 -59 0.5");
                if(mc.level!=null && mc.player!=null && mc.level.dimension().identifier().toString().equals(sourceKey))go(Phase.CHOICE);
            }
            case CHOICE -> {
                if(ticks<30 || mc.player==null || mc.level==null || !mc.level.isLoaded(mc.player.blockPosition()))return this;
                if(!typed) {
                    int actual=io.github.kelemiao.oleland.snapshot.NativeSnapshotProof.live(mc.level,mc.player.chunkPosition());
                    run.check("native-snapshot-exact-registry-palette-and-source-publication",actual>=20,
                            actual+" actual native data and source ownership checks, including two separate generations and true wrong-biome registry");
                }
                original=mc.level;real=mc.getConnection();pos=mc.player.blockPosition().offset(1,0,0);before=mc.level.getBlockState(pos);
                edit=(before.is(Blocks.GOLD_BLOCK)?Blocks.LAPIS_BLOCK:Blocks.GOLD_BLOCK).defaultBlockState();
                run.check(prefix+"original-registered-caves",original.dimensionTypeRegistration().unwrapKey().orElseThrow().identifier().toString().equals(typeKey) && original.dimensionType().logicalHeight()==(typed?320:384),
                        "actual loopback datapack registered a non-default native type on its own source key");
                run.check(prefix+"no-unrequested-warm-or-entry",!SandboxManager.enter()&&SandboxSession.current()==null&&SandboxSession.parked()==null,
                        "ordinary entry refuses unverifiable remote worldgen; unchanged source connection");
                mc.player.connection.sendCommand("oleland dimension-snapshot");go(Phase.ENTER);
            }
            case ENTER -> {
                var owner=SandboxSession.current();
                if(owner!=null && owner.entryReady()){
                    run.check(prefix+"command-borrowed-original-view",mc.level==original&&mc.getConnection()==real,
                            "real typed client command took over on the original native view and listener");
                    entityProof=io.github.kelemiao.oleland.sandbox.NativeEntityProof.run(original,owner.server(),pos);
                    proof=NativeLayoutProof.run(original,owner.server(),pos,edit);go(Phase.CHANGE);
                }
            }
            case CHANGE -> {
                if(!proof.isDone()||!entityProof.isDone())return this;
                var result=proof.join();
                if(ticks>600 || mc.level.getBlockState(pos)==edit) {
                    int entities=entityProof.join();
                    run.check(prefix+"native-entity-incarnation-refusal-and-actual-removal",entities>=18,
                            entities+" native same-id/different-uuid add/resolve/discard and cross-dimension proofs");
                    run.check(prefix+"exact-world-and-type",result.actualKey().equals(sourceKey)&&result.actualType().equals(typeKey) && result.height()==(typed?320:384),result.toString());
                    run.check(prefix+"wrong-actual-world-refused",result.keyRejected(),"different actual native dimension rejected");
                    run.check(prefix+"wrong-actual-generator-refused",result.generatorRejected(),"unowned native generator rejected");
                    run.check(prefix+"native-edit-visible",result.changed()&&mc.level.getBlockState(pos)==edit,"local server changed real test block and native wire showed it");
                    SandboxManager.requestReturn();go(Phase.RETURN);
                }
            }
            case RETURN -> {
                if(SandboxSession.current()!=null || SandboxManager.state()!=SandboxManager.State.IDLE)return this;
                run.check(prefix+"original-block-and-connection",mc.level==original&&mc.getConnection()==real&&mc.level.getBlockState(pos)==before,
                        "exact source dimension, original native connection and pre-edit block restored");
                run.check(prefix+"grant-consumed",!SandboxManager.enter() && SandboxSession.current()==null,"one command was not authority for a second entry");
                mc.player.connection.sendCommand("execute in minecraft:overworld run tp @s "+x+" "+y+" "+z);go(Phase.HOME);
            }
            case HOME -> {
                if(mc.level!=null&&mc.level.dimension().equals(Level.OVERWORLD)&&mc.player!=null&&mc.player.distanceToSqr(x,y,z)<4) {
                    run.check(prefix+"fresh-instance-back-home",mc.getConnection()==real,"isolated player returned through the original native wire");return typed?new ReturnLeaseTest():new SourceDimensionTest(x,y,z,true);
                }
            }
        }
        return this;
    }
}
