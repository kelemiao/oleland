package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.sandbox.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Actual ViaFabricPlus client -> official newer vanilla loopback server.
 * No copied NBT fixture: the new sulfur block must come across the real translated network.
 */
final class Via26Test implements SelfTestRun.Stage {
    private enum Part{CONNECT,JOIN,OP,ITEM,ENTER,PLACE,LEAVE,VERIFY}
    private Part part=Part.CONNECT;
    private int ticks;
    private Object targetProtocol;
    private int playerIdAtJoin;
    private ItemStack translated;
    private BlockPos base,pos;
    private volatile String nativeResult;
    private static final String BLOCK_OK="OLELAND-VIA26-REAL-BLOCK-UNCHANGED";
    private static final String ITEM_OK="OLELAND-VIA26-REAL-SULFUR-UNCHANGED";
    @Override public String name(){return "via26/"+part;}
    @Override public long timeoutMillis(){return 180000L;}
    private void go(Part next){part=next;ticks=0;}

    private static Class<?> translator()throws ReflectiveOperationException{
        return Class.forName("com.viaversion.viafabricplus.protocoltranslator.ProtocolTranslator");
    }
    private static Class<?> version()throws ReflectiveOperationException{
        return Class.forName("com.viaversion.viaversion.api.protocol.version.ProtocolVersion");
    }
    private void select26()throws ReflectiveOperationException{
        targetProtocol=version().getField("v26_2").get(null);
        translator().getMethod("setTargetVersion",version()).invoke(null,targetProtocol);
    }
    private boolean realProtocol()throws ReflectiveOperationException{
        Object user=translator().getMethod("getPlayNetworkUserConnection").invoke(null);
        if(user==null)return false;
        Object info=Class.forName("com.viaversion.viaversion.api.connection.UserConnection").getMethod("getProtocolInfo").invoke(user);
        var type=Class.forName("com.viaversion.viaversion.api.connection.ProtocolInfo");
        Object server=type.getMethod("serverProtocolVersion").invoke(info);
        Object client=type.getMethod("protocolVersion").invoke(info);
        return targetProtocol.equals(server)&&!targetProtocol.equals(client);
    }
    @Override public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun run){
        ticks++;
        try{
            switch(part){
                case CONNECT -> {
                    if(mc.level==null&&mc.player==null&&mc.getOverlay()==null&&mc.screen!=null&&ticks>=60){
                        select26();
                        run.check("actual-via-target-selected",targetProtocol.equals(translator().getMethod("getTargetVersion").invoke(null)),targetProtocol.toString());
                        String address=run.address();
                        ConnectScreen.startConnecting(mc.screen,mc,ServerAddress.parseString(address),
                                new ServerData("Oleland actual Via 26.2",address,ServerData.Type.OTHER),false,null);
                        go(Part.JOIN);
                    }
                }
                case JOIN -> {
                    if(mc.player!=null&&mc.level!=null&&ticks>=35){
                        run.check("actual-via-protocol-pipeline",realProtocol(),"real connection reports server 26.2 and a different client protocol");
                        playerIdAtJoin=mc.player.getId();
                        base=mc.player.blockPosition().offset(2,4,0);pos=base.above();
                        run.check("via-original-marker-air",mc.level.getBlockState(base).isAir()&&mc.level.getBlockState(pos).isAir(),base.toString());
                        run.state("VIA_CONNECTED","player",mc.player.getName().getString());
                        go(Part.OP);
                    }else if(mc.screen instanceof DisconnectedScreen screen)run.check("via-login",false,JoinWorld.disconnectReason(screen));
                    else if(ticks>300)run.check("via-login",false,"newer server login timed out");
                }
                case OP -> {
                    if(mc.player.connection.getCommands().getRoot().getChild("give")!=null){
                        // Real server operator permissions, not a sandbox-only grant.
                        mc.player.connection.sendCommand("give @s minecraft:sulfur 1");
                        go(Part.ITEM);
                    }else if(ticks>150)run.check("via-real-operator",false,"actual source did not grant fixture operator");
                }
                case ITEM -> {
                    for(int i=0;i<mc.player.getInventory().getContainerSize();i++){
                        var candidate=mc.player.getInventory().getItem(i);
                        if(ViaBlocks.translated(candidate)&&candidate.getItem() instanceof BlockItem){translated=candidate.copy();break;}
                    }
                    if(translated!=null){
                        run.check("via-sulfur-native-translated-block",true,"actual received "+translated.getItem()+" with translated components");
                        run.check("via-enter",SandboxManager.enter(),"entry requested on translated connection");
                        go(Part.ENTER);
                    }else if(ticks>150)run.check("via-sulfur-native-translated-block",false,"no translated BlockItem arrived from actual server");
                }
                case ENTER -> {
                    SandboxSession session=SandboxSession.current();
                    if(session!=null&&session.entryReady()){
                        SandboxServer local=session.server();
                        run.check("via-local-native-world",local!=null&&local.sandboxLevel()!=null,"local native 1.21.11 sandbox ready");
                        local.execute(()->verifyPlacement(local));
                        go(Part.PLACE);
                    }else if(ticks>400)run.check("via-enter",false,String.valueOf(SandboxSession.lastFailure()));
                }
                case PLACE -> {
                    if(nativeResult!=null){
                        run.check("via-pick-and-drops-preserve-identity","ok".equals(nativeResult),nativeResult);
                        SandboxManager.requestReturn();go(Part.LEAVE);
                    }else if(ticks>200)run.check("via-native-placement",false,"native sandbox operation did not respond");
                }
                case LEAVE -> {
                    if(SandboxManager.state()==SandboxManager.State.IDLE&&SandboxSession.current()==null){
                        run.check("via-return-to-original-protocol",mc.player.getId()==playerIdAtJoin&&realProtocol(),"native source connection retained");
                        String coords=pos.getX()+" "+pos.getY()+" "+pos.getZ();
                        mc.player.connection.sendCommand("execute if block "+coords+" minecraft:air run tellraw @s {\"text\":\""+BLOCK_OK+"\"}");
                        for(String slots:new String[]{"hotbar.*","inventory.*"})
                            mc.player.connection.sendCommand("execute if items entity @s "+slots+" minecraft:sulfur run tellraw @s {\"text\":\""+ITEM_OK+"\"}");
                        go(Part.VERIFY);
                    }else if(ticks>220)run.check("via-return",false,"could not leave isolated sandbox");
                }
                case VERIFY -> {
                    var messages=((ChatComponentAccessor)(Object)mc.gui.getChat()).oleland$allMessages();
                    boolean block=messages.stream().anyMatch(m->BLOCK_OK.equals(m.content().getString()));
                    boolean item=messages.stream().anyMatch(m->ITEM_OK.equals(m.content().getString()));
                    if(block&&item||ticks>120){
                        run.check("via-actual-real-world-unchanged",block&&item&&mc.level.getBlockState(pos).isAir(),
                                "original 26.2 server confirms air="+block+", sulfur inventory="+item);
                        return null;
                    }
                }
            }
        }catch(ReflectiveOperationException ex){throw new IllegalStateException("ViaFabricPlus release API unavailable",ex);}
        return this;
    }

    private void verifyPlacement(SandboxServer server){
        var level=server.sandboxLevel();
        var player=server.getPlayerList().getPlayers().getFirst();
        var held=player.getItemInHand(InteractionHand.MAIN_HAND);
        try{
            boolean same=false;
            for(int i=0;i<player.getInventory().getContainerSize();i++)
                if(ItemStack.isSameItemSameComponents(translated,player.getInventory().getItem(i))){same=true;break;}
            if(!same){nativeResult="translated stack lost during native sandbox loadout";return;}
            if(!level.isEmptyBlock(base)||!level.isEmptyBlock(pos)){nativeResult="sandbox marker not empty";return;}
            level.setBlockAndUpdate(base,Blocks.STONE.defaultBlockState());
            var item=translated.copyWithCount(1);
            player.setItemInHand(InteractionHand.MAIN_HAND,item);
            item.useOn(new UseOnContext(player,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(base),Direction.UP,base,false)));
            var state=level.getBlockState(pos);
            if(state.isAir()){nativeResult="original BlockItem did not place";return;}
            var pick=state.getCloneItemStack(level,pos,false);
            level.removeBlock(pos,false);
            var drops=Block.getDrops(state,level,pos,null,player,new ItemStack(Items.DIAMOND_PICKAXE));
            nativeResult=ItemStack.isSameItemSameComponents(translated,pick)&&drops.size()==1
                    &&drops.getFirst().getCount()==1&&ItemStack.isSameItemSameComponents(translated,drops.getFirst())
                    ?"ok":"native fallback "+state+", pick="+pick+", drops="+drops;
        }catch(RuntimeException problem){nativeResult=problem.toString();}
        finally{player.setItemInHand(InteractionHand.MAIN_HAND,held);level.removeBlock(pos,false);level.removeBlock(base,false);}
    }
}
