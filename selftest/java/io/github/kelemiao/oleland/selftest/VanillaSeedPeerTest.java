package io.github.kelemiao.oleland.selftest;

import java.nio.file.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;

/** A real synthetic player on a separate ORIGINAL Vanilla offline origin.
 * The test's operator-only native console provides test markers/items. */
final class VanillaSeedPeerTest implements SelfTestRun.Stage{
    private final Path lab=Path.of(System.getProperty("oleland.fork.lab"));
    private enum Step{TITLE,LOGIN,ITEMS,DONE}
    private Step step=Step.TITLE;
    static final BlockPos LOCAL=new BlockPos(2,-57,1);
    public String name(){return "vanilla-closed-origin-seed/"+step;}
    public long timeoutMillis(){return 180000;}
    public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun r){
        try{switch(step){
            case TITLE->{
                if(mc.screen==null||mc.getOverlay()!=null||mc.level!=null)break;
                var addr="127.0.0.1:"+Files.readString(lab.resolve("origin-port")).trim();
                ConnectScreen.startConnecting(new TitleScreen(),mc,ServerAddress.parseString(addr),new ServerData("pure synthetic Vanilla origin",addr,ServerData.Type.OTHER),false,null);
                step=Step.LOGIN;
            }
            case LOGIN->{
                if(mc.player==null||mc.level==null||mc.screen!=null)break;
                var a=(java.net.InetSocketAddress)mc.getConnection().getConnection().getRemoteAddress();
                r.check("vanilla-origin-actual-native-player",a.getAddress().isLoopbackAddress()&&a.getPort()==Integer.parseInt(Files.readString(lab.resolve("origin-port")).trim())
                        &&mc.player.getUUID().equals(mc.getUser().getProfileId())&&mc.getSingleplayerServer()==null,"real synthetic login into unmodified official Vanilla engine");
                Files.writeString(lab.resolve("seed-present"),"native player present",StandardOpenOption.CREATE_NEW);
                step=Step.ITEMS;
            }
            case ITEMS->{
                if(mc.player==null||mc.level==null)throw new AssertionError("Native source disconnected prematurely");
                if(!Files.exists(lab.resolve("seed-release"))||!mc.player.getInventory().getItem(8).is(Items.BRICK)
                        ||mc.player.getInventory().getItem(8).getCount()!=7||!mc.level.getBlockState(LOCAL).is(Blocks.REDSTONE_BLOCK))break;
                r.check("vanilla-origin-native-items",true,"actual source native redstone marker and seven bricks before normal save/quit");
                mc.disconnectFromWorld(Component.literal("Pure native origin fixture saves the real synthetic player"));
                step=Step.DONE;
            }
            case DONE->{if(mc.level==null&&mc.getConnection()==null)return null;}
        }}catch(Exception e){throw new IllegalStateException(name(),e);}return this;
    }
}
