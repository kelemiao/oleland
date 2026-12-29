package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.mixin.session.LevelRendererAccessor;
import io.github.kelemiao.oleland.sandbox.SandboxEdges;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.netty.buffer.Unpooled;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.ChunkSectionLayer;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher.RenderSection;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.game.ClientboundLightUpdatePacket;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.BitSet;
import java.util.Set;

/** Opt-in native renderer acceptance fixture. No production hook, no renderer mocks or fake draw. */
final class NativeEdgeProbe {
    private int stage, timer, x, z, nx, nz, initialIndices;
    private BlockPos marker, targetLight;
    private ClientLevel source;
    private SectionMesh previous;
    private volatile int sent;
    private volatile ClientboundLightUpdatePacket orphanInput;
    private int originalSample, listenerStep;
    private net.minecraft.world.level.chunk.DataLayer restoreLight;
    private BlockPos receiptMarker() {return marker.offset(1,-3,-3);}
    private volatile String invalid;

    private boolean noTerrain(ClientLevel level) {
        return level.getChunkSource().getChunk(nx,nz,ChunkStatus.FULL,false)==null;
    }
    private RenderSection visible(Minecraft mc) {
        long key=SectionPos.asLong(x,marker.getY()>>4,z);
        var area=((LevelRendererAccessor)mc.levelRenderer).oleland$viewArea();
        if(area==null)return null;
        for(var section:mc.levelRenderer.getVisibleSections()) {
            if(section.getSectionNode()!=key || !section.hasAllNeighbors())continue;
            var mesh=section.getSectionMesh();
            if(mesh==CompiledSectionMesh.UNCOMPILED || !mesh.hasRenderableLayers())continue;
            var solid=mesh.getBuffers(ChunkSectionLayer.SOLID);
            if(solid!=null && solid.getVertexBuffer()!=null && solid.getIndexCount()>0)return section;
        }
        return null;
    }
    private int sampled(ClientLevel level) {
        var data=level.getLightEngine().getLayerListener(LightLayer.BLOCK)
                .getDataLayerData(SectionPos.of(targetLight));
        return data==null ? -1 : data.get(targetLight.getX()&15,targetLight.getY()&15,targetLight.getZ()&15);
    }
    private void next(){stage++;timer=0;}
    boolean tick(Minecraft mc, SelfTestRun run, ClientLevel real) {
        if(stage==6)return true;
        var ss=SandboxSession.current();
        if(ss==null || !ss.inCharge() || mc.level==null || mc.player==null)throw new IllegalStateException("native probe not in sandbox");
        if(invalid!=null)throw new IllegalStateException(invalid);
        if(++timer>240)throw new IllegalStateException("native edge timeout at stage "+stage+" marker="+marker+" sent block light="+sent+" neighbor sample="+(targetLight==null?-2:sampled(mc.level))+" absent="+noTerrain(mc.level)+" visible="+(marker!=null && visible(mc)!=null));
        var local=ss.server(); var copy=ss.snapshot();
        if(stage==0) {
            if(timer<45)return false;
            if(FabricLoader.getInstance().isModLoaded("sodium"))throw new IllegalStateException("native renderer required, Sodium loaded");
            int best=Integer.MAX_VALUE;
            var origin=mc.player.chunkPosition();
            int floor=(mc.player.getBlockY()+31)&~15;
            for(int dx=-16;dx<=16;dx++)for(int dz=-16;dz<=16;dz++){
                int cx=origin.x+dx,cz=origin.z+dz,d=dx*dx+dz*dz;
                if(d>=best || !copy.hasChunk(cx,cz) || real.getChunkSource().getChunk(cx,cz,ChunkStatus.FULL,false)==null)continue;
                var probe=new BlockPos(cx*16+8,floor+1,cz*16+8);
                if(!real.getBlockState(probe).isAir() || !mc.level.getBlockState(probe).isAir())continue;
                for(int[] n:new int[][]{{1,0},{-1,0},{0,1},{0,-1},{1,-1},{-1,-1},{1,1},{-1,1}}) {
                    int tx=cx+n[0],tz=cz+n[1];
                    if(!SandboxEdges.outside(null,cx,cz,tx,tz))continue;
                    x=cx;z=cz;nx=tx;nz=tz;marker=probe;best=d;break;
                }
            }
            if(marker==null)return false;
            targetLight=new BlockPos(nx*16+(marker.getX()&15),marker.getY(),nz*16+(marker.getZ()&15));
            source=real;
            run.check("native-edge-original",mc.level==real && noTerrain(mc.level),"shared vanilla client view; source marker="+marker.getX()+","+marker.getY()+","+marker.getZ()+" loaded/air; actual missing terrain "+nx+","+nz+" beside "+x+","+z);
            local.execute(()->{
                var sl=local.sandboxLevel();
                sl.setBlockAndUpdate(marker.offset(0,-2,-4),Blocks.STONE.defaultBlockState());
                sl.setBlockAndUpdate(marker,Blocks.DISPENSER.defaultBlockState());
                var host=local.getPlayerList().getPlayers().getFirst();
                host.teleportTo(sl,marker.getX()+.5,marker.getY()-1,marker.getZ()-3.5,Set.of(),0,0,false);
            });
            next();return false;
        }
        if(!noTerrain(mc.level) || !SandboxEdges.outside(null,x,z,nx,nz))throw new IllegalStateException("uncaptured neighbour acquired terrain "+nx+","+nz+" stage "+stage);
        var section=visible(mc);
        if(stage==1) {
            if(section==null || !mc.level.getBlockState(marker).is(Blocks.DISPENSER) || mc.player.blockPosition().distSqr(marker)>55)return false;
            int initialLight=mc.level.getBrightness(LightLayer.BLOCK,marker);
            if(initialLight!=0 || sampled(mc.level)>=15)throw new IllegalStateException("wrong control light source");
            originalSample=sampled(mc.level);
            previous=section.getSectionMesh();initialIndices=previous.getBuffers(ChunkSectionLayer.SOLID).getIndexCount();
            run.check("native-edge-initial-geometry",true,"visible section "+section.getSectionNode()+" solid GPU indices="+initialIndices+" blockLight="+initialLight);
            local.execute(()->local.sandboxLevel().setBlockAndUpdate(marker,Blocks.GLOWSTONE.defaultBlockState()));
            next();return false;
        }
        if(stage==2) {
            if(section==null || section.getSectionMesh()==previous || !mc.level.getBlockState(marker).is(Blocks.GLOWSTONE)
                    || mc.level.getBrightness(LightLayer.BLOCK,marker)!=15)return false;
            previous=section.getSectionMesh();
            run.check("native-edge-relit-geometry",true,"new visible GPU mesh; actual emitter=15, neighbor before="+sampled(mc.level));
            // Deliberate light-only network input, not a claim the server normally sends such a neighbor.
            // Copy *actual native source-engine block light* at the same local position in an absent column.
            local.execute(()->{
                try{
                    var engine=local.sandboxLevel().getLightEngine();
                    int sy=marker.getY()>>4; BitSet mask=new BitSet();mask.set(sy-engine.getMinLightSection());
                    var donor=new ClientboundLightUpdatePacket(new ChunkPos(x,z),engine,new BitSet(),mask);
                    var data=donor.getLightData();
                    if(data.getBlockYMask().cardinality()!=1 || data.getBlockUpdates().size()!=1)throw new IllegalStateException("native donor did not supply one block-light section");
                    var light=new net.minecraft.world.level.chunk.DataLayer(data.getBlockUpdates().getFirst());
                    int amount=light.get(marker.getX()&15,marker.getY()&15,marker.getZ()&15);
                    if(amount!=15)throw new IllegalStateException("actual donor light "+amount);
                    var buf=new FriendlyByteBuf(Unpooled.buffer());
                    try{
                        buf.writeVarInt(nx);buf.writeVarInt(nz);data.write(buf);
                        var packet=ClientboundLightUpdatePacket.STREAM_CODEC.decode(buf);
                        if(buf.isReadable() || packet.getX()!=nx || packet.getZ()!=nz)throw new IllegalStateException("wrong native fixture packet");
                        var host=local.getPlayerList().getPlayers().getFirst();
                        orphanInput=packet;host.connection.send(packet);
                        // A following real sandbox block update is a receipt fence on this ordered game channel.
                        var world=local.sandboxLevel();
                        world.setBlockAndUpdate(receiptMarker(),Blocks.LAPIS_BLOCK.defaultBlockState());
                        host.connection.send(new net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket(world,receiptMarker()));
                        sent=amount;
                    }finally{buf.release();}
                }catch(RuntimeException ex){invalid=ex.toString();}
            });
            next();return false;
        }
        if(stage==3) {
            if(sent!=15 || !mc.level.getBlockState(receiptMarker()).is(Blocks.LAPIS_BLOCK) || section==null)return false;
            if(listenerStep==0){
                if(timer<16)return false;
                int untouched=sampled(mc.level);
                run.check("native-edge-sandbox-light-fenced",untouched==originalSample && untouched!=15,
                        "native server sent light and then confirmed block on ordered connection; uncaptured neighbor's light stayed "+untouched);
                var old=mc.level.getLightEngine().getLayerListener(LightLayer.BLOCK).getDataLayerData(SectionPos.of(targetLight));
                restoreLight=old==null?null:old.copy();
                // Independent synthetic adversarial renderer fixture, analogous to receiving an orphan
                // update from the legitimate SOURCE server, not an assertion sandbox policy delivered it.
                // Execute vanilla's real public light handler + queue + engine; never touch any mesh field.
                mc.getConnection().handleLightUpdatePacket(orphanInput);
                listenerStep=1;
                return false;
            }
            if(sampled(mc.level)!=15)return false;
            run.check("native-edge-light-only-neighbor",true,"controlled native vanilla listener input: actual orphan layer sampled 15 in "+nx+","+nz+"; no terrain; current GPU indices="+section.getSectionMesh().getBuffers(ChunkSectionLayer.SOLID).getIndexCount());
            previous=section.getSectionMesh();
            mc.levelRenderer.allChanged(); // genuine client renderer reload, never compile the mesh by hand
            next();return false;
        }
        if(stage==4) {
            if(section==null || section.getSectionMesh()==previous || !mc.level.getBlockState(marker).is(Blocks.GLOWSTONE)
                    || mc.level.getBrightness(LightLayer.BLOCK,marker)!=15 || sampled(mc.level)!=15)return false;
            run.check("native-edge-reloaded-geometry",true,"fresh visible nonempty GPU geometry after renderer reload; neighbor remains light-only");
            previous=section.getSectionMesh();
            local.execute(()->local.sandboxLevel().setBlockAndUpdate(marker,Blocks.DISPENSER.defaultBlockState()));
            next();return false;
        }
        if(section==null || section.getSectionMesh()==previous || !mc.level.getBlockState(marker).is(Blocks.DISPENSER)
                || mc.level.getBrightness(LightLayer.BLOCK,marker)!=0)return false;
        run.check("native-edge-darkened-geometry",true,"emitter removed; block light 0; rebuilt visible nonempty GPU geometry");
        mc.level.getLightEngine().queueSectionData(LightLayer.BLOCK,SectionPos.of(targetLight),restoreLight);
        next();return true;
    }
    void returned(Minecraft mc,SelfTestRun run) {
        boolean sourceLoaded=mc.level==source && source.getChunkSource().getChunk(x,z,ChunkStatus.FULL,false)!=null;
        run.check("native-edge-source-restored",stage==6 && sourceLoaded && source.getBlockState(marker).isAir()
                && source.getBrightness(LightLayer.BLOCK,marker)==0 && sampled(source)!=15 && !SandboxEdges.outside(null,x,z,nx,nz),
                "original loaded source has no marker, light, or sandbox renderer eligibility");
    }
}
