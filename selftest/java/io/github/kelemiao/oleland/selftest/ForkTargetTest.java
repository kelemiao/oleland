package io.github.kelemiao.oleland.selftest;

import java.nio.file.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** Second independent, fully rendered vanilla client, not a fake GameProfile or a wire simulator. */
final class ForkTargetTest implements SelfTestRun.Stage {
    private enum Step{TITLE,PLAY,DROP,OBSERVE,EXIT,DONE}
    private Step step=Step.TITLE;private final Path lab=Path.of(System.getProperty("oleland.fork.lab"));
    private int port;private BlockPos marker;
    public String name(){return "fabricfork-peer/"+step;}
    public long timeoutMillis(){return 240000L;}
    public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun r){
        try{switch(step){
            case TITLE->{
                if(mc.level!=null||mc.screen==null||mc.getOverlay()!=null||!Files.exists(lab.resolve("join.txt")))break;
                var values=Files.readString(lab.resolve("join.txt")).trim().split(" ");if(values.length!=4)break;
                port=Integer.parseInt(values[0]);marker=new BlockPos(Integer.parseInt(values[1]),Integer.parseInt(values[2]),Integer.parseInt(values[3]));
                String address="127.0.0.1:"+port;
                ConnectScreen.startConnecting(new TitleScreen(),mc,ServerAddress.parseString(address),new ServerData("fork receiver",address,ServerData.Type.OTHER),false,null);
                step=Step.PLAY;
            }
            case PLAY->{
                if(mc.level==null||mc.player==null||!Files.exists(lab.resolve("edit")))break;
                if(Files.exists(lab.resolve("saved-peer"))&&(mc.screen!=null||!mc.level.getBlockState(marker).is(Blocks.REDSTONE_BLOCK)
                        ||!mc.player.getInventory().getItem(8).is(Items.BRICK)))break;
                var addr=(java.net.InetSocketAddress)mc.getConnection().getConnection().getRemoteAddress();
                r.check("fork-peer-real-native-game",addr.getAddress().isLoopbackAddress()&&addr.getPort()==port&&mc.getSingleplayerServer()==null&&mc.player.getUUID().equals(mc.getUser().getProfileId()),"second actual Minecraft instance and dedicated server socket");
                r.check("fork-peer-real-world-player",mc.level.getBlockState(marker).is(Blocks.REDSTONE_BLOCK)&&mc.player.getInventory().getItem(8).is(Items.BRICK)&&mc.player.getInventory().getItem(8).getCount()==7,"dedicated instance restored native source terrain + player inventory");
                mc.player.getInventory().setSelectedSlot(8);mc.player.connection.send(new ServerboundSetCarriedItemPacket(8));step=Step.DROP;
            }
            case DROP->{mc.player.drop(false);step=Step.OBSERVE;}
            case OBSERVE->{
                boolean seen=!mc.level.getEntitiesOfClass(ItemEntity.class,new AABB(mc.player.blockPosition()).inflate(7),e->e.getItem().is(Items.BRICK)).isEmpty();
                if(!seen||mc.player.getInventory().getItem(8).getCount()!=6)break;
                r.check("fork-peer-native-edit",true,"7→6 bricks plus genuine spawned item packet");
                Files.writeString(lab.resolve("edited"),"native spawned item",StandardOpenOption.CREATE_NEW);step=Step.EXIT;
            }
            case EXIT->{if(Files.exists(lab.resolve("leave"))){mc.disconnectFromWorld(Component.literal("secondary fixture player leaves"));step=Step.DONE;}}
            case DONE->{if(mc.level==null&&mc.getConnection()==null){r.check("fork-peer-disconnected",true,"native disconnect");return null;}}
        }}catch(Exception e){throw new IllegalStateException(name(),e);}return this;
    }
}