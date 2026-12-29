package io.github.kelemiao.oleland.sandbox;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import java.util.concurrent.CompletableFuture;

/** Both refusals use actual native worlds and actual generators in the already-booted isolated
 * server. Do not mutate any registry or install alternate dimensions to fake a successful launch. */
public final class NativeLayoutProof {
    public record Result(boolean keyRejected,boolean generatorRejected,String actualKey,String actualType,int height,boolean changed) {}
    public static CompletableFuture<Result> run(ClientLevel original,SandboxServer host,BlockPos pos,BlockState replacement) {
        var plan=new NativeDimensionPlan(original);
        return host.submit(()->{
            var actual=host.sandboxLevel();
            plan.verifyLive(actual,host.generator());
            var other=host.getLevel(Level.NETHER);
            if(other==null || other==actual)throw new AssertionError("Distinct real staging realm required");
            boolean wrongKey=false,wrongGenerator=false;
            try {plan.verifyLive(other,host.generator());}
            catch(IllegalStateException e){wrongKey="Native source dimension key mismatch".equals(e.getMessage());}
            try {plan.verifyLive(actual,other.getChunkSource().getGenerator());}
            catch(IllegalStateException e){wrongGenerator="Native source generator ownership mismatch".equals(e.getMessage());}
            return new Result(wrongKey,wrongGenerator,actual.dimension().identifier().toString(),
                    actual.dimensionTypeRegistration().unwrapKey().orElseThrow().identifier().toString(),actual.dimensionType().logicalHeight(),
                    actual.setBlock(pos,replacement,3) && actual.getBlockState(pos)==replacement);
        });
    }
    private NativeLayoutProof(){}
}
