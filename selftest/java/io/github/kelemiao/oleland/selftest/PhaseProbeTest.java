package io.github.kelemiao.oleland.selftest;

import java.io.*;
import java.security.*;
import java.util.HexFormat;
import io.github.kelemiao.oleland.sandbox.PhaseProbeClient;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePhaseWire;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;

final class PhaseProbeTest implements SelfTestRun.Stage {
    private final NativePhaseWire.Status expected;
    private int ticks,sent,repeated;
    private NativePhaseWire.Reply first;
    PhaseProbeTest(NativePhaseWire.Status status){expected=status;}
    public String name(){return "phaseprobe/"+(expected==null?"disabled":expected);}
    public long timeoutMillis(){return 120_000;}
    public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun run){
        JoinWorld.requireInWorld(mc,run);ticks++;
        if(expected==null){
            run.check("default-dormant",PhaseProbeClient.request()==0&&PhaseProbeClient.observation()==null,"server without opt-in");
            return null;
        }
        if(ticks==1)mc.player.connection.sendCommand("tick freeze");
        if(sent==0){
            if(!mc.level.getBlockState(new BlockPos(-2,-59,-12)).is(Blocks.EMERALD_BLOCK)){
                if(ticks>200)run.check("real-owner-fixture",false,"no source-native marker");
                return this;
            }
            run.check("real-source-bound-request",PhaseProbeClient.request()==1,"actual client Fabric play request");
            run.check("local-single-inflight",PhaseProbeClient.request()==0,"second in-flight request blocked");
            sent=ticks;return this;
        }
        if(ticks-sent>150&&PhaseProbeClient.observation()==null)
            run.check("real-source-response",false,"no source-native response");
        var actual=PhaseProbeClient.observation();
        if(first==null&&actual!=null){
            run.check("source-auth-status",actual.status()==expected,PhaseProbeClient.describe(actual));
            if(expected!=NativePhaseWire.Status.OK){
                run.check("unauthorized-no-data",actual.gameTime()==-1&&actual.digest().isEmpty()&&actual.blocks()==0
                        &&actual.fluids()==0&&actual.events()==0,"no source observation leaked");return null;
            }
            run.check("native-source-counts",actual.blocks()==2&&actual.fluids()==1&&actual.events()==1&&actual.centerX()==-1&&actual.centerZ()==-1
                    &&actual.missing()==0&&actual.inactive()==0,PhaseProbeClient.describe(actual));
            run.check("independent-native-order-oracle",actual.digest().equals(digest(actual.gameTime())),actual.digest());
            run.check("existing-kernel-source-evidence",PhaseProbeClient.diagnostic().getString().contains(actual.digest()),
                    "kernel diagnostic consumes the same authoritative source report");
            mc.player.connection.sendCommand("oleland kernel");
            first=actual;run.note("source fixture gt="+actual.gameTime()+" digest="+actual.digest());
        }
        if(first!=null&&repeated==0&&ticks-sent>=80){
            run.check("repeat-authorized",PhaseProbeClient.request()==1,"repeat same frozen native source");
            repeated=ticks;return this;
        }
        if(repeated>0&&actual!=null){
            run.check("read-only-no-state-drift",actual.gameTime()==first.gameTime()&&actual.digest().equals(first.digest())
                    &&actual.nonce()!=first.nonce(),"second independently requested actual frozen observation");
            mc.player.connection.sendCommand("tick unfreeze");return null;
        }
        if(repeated>0&&ticks-repeated>150)run.check("second-source-response",false,"repeat timed out");
        return this;
    }
    private static String digest(long gt){
        try{
            var h=MessageDigest.getInstance("SHA-256");
            try(var out=new DataOutputStream(new DigestOutputStream(OutputStream.nullOutputStream(),h))){
                out.writeUTF("oleland-live-phase-v1");out.writeLong(gt);out.writeUTF("minecraft:overworld");out.writeInt(-1);out.writeInt(-1);
                row(out,"block","minecraft:observer",new BlockPos(0,64,-8),gt+6000,-1,10001);
                row(out,"block","minecraft:observer",new BlockPos(-1,64,-8),gt+6000,-1,10002);
                row(out,"fluid","minecraft:water",new BlockPos(-3,64,-9),gt+7000,0,10003);
                row(out,"event","minecraft:piston",new BlockPos(-5,64,-10),0,5,0);
            }
            return HexFormat.of().formatHex(h.digest());
        }catch(Exception e){throw new AssertionError(e);}
    }
    private static void row(DataOutputStream out,String kind,String id,BlockPos pos,long when,int priority,long order)throws IOException{
        out.writeUTF(kind);out.writeUTF(id);out.writeLong(pos.asLong());out.writeLong(when);out.writeInt(priority);out.writeLong(order);
    }
}
