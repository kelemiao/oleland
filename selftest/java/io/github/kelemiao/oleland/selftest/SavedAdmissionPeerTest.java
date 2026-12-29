package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.kernel.nativeplay.NativePlayerData;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.nbt.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;

/** A second real offline SYNTHETIC client; the production online copy is already retired.
 * Never changes authentication or injects profiles in production. */
final class SavedAdmissionPeerTest implements SelfTestRun.Stage {
    private enum Step{TITLE,START,LOGIN,BEFORE,FENCE,AFTER,APPROVE,DROP,EDIT,RETIRE,DONE}
    private Step step=Step.TITLE;
    private final Path lab=Path.of(System.getProperty("oleland.fork.lab"));
    private final ExecutorService tasks=Executors.newVirtualThreadPerTaskExecutor();
    private BackendRun<FabricProcessBackend.Link> run;
    private FabricProcessBackend.Link host;
    private CompletableFuture<?> pending;
    private PlayerSnapshot expected,initial;
    private long tick;
    private int wait,port;
    private BlockPos marker;
    private String variant;
    private net.minecraft.client.multiplayer.ClientPacketListener nativeWire;
    public String name(){return "saved-player-admission/"+step;}
    public long timeoutMillis(){return 180000;}
    private PlayerSnapshot readExpected(UUID id)throws IOException{
        var p=new Properties();try(var in=Files.newInputStream(lab.resolve("expected-player.properties"))){p.load(in);}
        return new PlayerSnapshot(id,Long.parseLong(p.getProperty("gt")),Double.parseDouble(p.getProperty("x")),Double.parseDouble(p.getProperty("y")),
                Double.parseDouble(p.getProperty("z")),Float.parseFloat(p.getProperty("yaw")),Float.parseFloat(p.getProperty("pitch")),
                Integer.parseInt(p.getProperty("slot")),Base64.getDecoder().decode(p.getProperty("inventory")));
    }
    private static CompoundTag tag(byte[] bytes)throws IOException{
        try(var in=new DataInputStream(new ByteArrayInputStream(bytes))){return NbtIo.read(in,NbtAccounter.create(4L<<20));}
    }
    public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun r){
        try{switch(step){
            case TITLE->{
                if(mc.level!=null||mc.screen==null||mc.getOverlay()!=null)break;
                variant=Files.readString(lab.resolve("saved-admission")).trim();
                var dir=lab.resolve("receiver").toRealPath();
                if(!Files.readString(dir.resolve("server.properties")).contains("online-mode=false")||!dir.getParent().equals(lab.toRealPath())
                        ||!Files.isRegularFile(dir.resolve("world/level.dat")))throw new IOException("Not the independent synthetic replay receiver");
                port=Integer.parseInt(Files.readString(lab.resolve("port")).trim());
                int[] xy=Arrays.stream(Files.readString(lab.resolve("saved-marker")).trim().split(" ")).mapToInt(Integer::parseInt).toArray();
                marker=new BlockPos(xy[0],xy[1],xy[2]);
                expected=readExpected(mc.getUser().getProfileId());
                var java=Path.of(System.getProperty("java.home"),"bin","java.exe");
                var unreviewed=new DedicatedBackend(java,dir,System.out::println);
                boolean refused=false;
                try{unreviewed.prepare();}
                catch(IOException rejected){refused=rejected.getMessage().contains("unused test directory without a world");}
                r.check("saved-strict-unreviewed-existing-world-refused",refused,"normal raw backend still rejects an existing world; it was never launched");
                var reviewed=SavedWorldFixture.strictStage(lab,java,expected.id());
                new DedicatedBackend(reviewed,System.out::println).prepare();
                r.check("saved-strict-reviewed-synthetic-stage",reviewed.savedWorld()&&reviewed.directory().equals(dir)&&reviewed.port()==port,
                        "reviewed runtime and byte-verified saved-world manifest with explicit test-only offline settings; ordinary launch claim unchanged");
                run=BackendRun.start(FabricProcessBackend.savedWorldProfile(reviewed,System.out::println,expected.id()),tasks,ExecutionBackend.Capability.PLAYER_ADMISSION);
                step=Step.START;
            }
            case START->{
                if(!run.isDone())break;
                host=run.host();if(host.failure()!=null||run.isRetired())throw new IOException("Native receiver failed",host.failure());
                if(!host.readyForLogin())break;
                r.check("saved-strict-ready",true,"strict bridge negotiated on separate offline runtime; no game credential injected");
                var addr="127.0.0.1:"+port;
                ConnectScreen.startConnecting(new TitleScreen(),mc,ServerAddress.parseString(addr),new ServerData("saved admission fixture",addr,ServerData.Type.OTHER),false,null);
                step=Step.LOGIN;
            }
            case LOGIN->{
                if(run.isRetired())throw new IOException("Admission retired before login");
                if(mc.player==null||mc.level==null||mc.screen!=null||!mc.level.getBlockState(marker).is(Blocks.REDSTONE_BLOCK))break;
                nativeWire=mc.getConnection();
                pending=host.observePlayer().toCompletableFuture();step=Step.BEFORE;
            }
            case BEFORE->{
                if(!pending.isDone())break;
                var o=(PlayerSnapshot.Observation)pending.join();
                if(o.status()!=PlayerSnapshot.Status.CAPTURED){pending=host.observePlayer().toCompletableFuture();break;}
                initial=o.snapshot();
                r.check("saved-strict-source-parity",expected.gameTime()==initial.gameTime()&&expected.x()==initial.x()&&expected.y()==initial.y()&&expected.z()==initial.z()
                        &&expected.yaw()==initial.yaw()&&expected.pitch()==initial.pitch()&&expected.selected()==initial.selected()&&
                        NativePlayerData.matches(NativePlayerData.decode(expected.inventory(),mc.level.registryAccess()),tag(initial.inventory())),
                        "real vanilla persisted player GT="+initial.gameTime()+" and original pose, inventory, native state");
                r.check("saved-strict-join-wire",mc.getSingleplayerServer()==null&&nativeWire.getConnection().isConnected()&&
                        mc.player.getInventory().getItem(8).getCount()==7,"actual second native client and original item");
                pending=host.apply(TickCommand.RESUME).toCompletableFuture();step=Step.FENCE;
            }
            case FENCE->{
                if(!pending.isDone())break;
                var premature=(ClockBridge.State)pending.join();r.check("saved-strict-no-early-resume",!premature.accepted()&&premature.frozen(),
                        "old RESUME request cannot advance an observed but unapproved player");
                // Deliberately send valid gameplay packets while the real client is loaded.
                nativeWire.send(new ServerboundSetCarriedItemPacket((initial.selected()+1)%9));
                nativeWire.send(new ServerboundMovePlayerPacket.PosRot(initial.x()+0.25,initial.y(),initial.z(),initial.yaw()+10,initial.pitch(),true,false));
                nativeWire.send(new ServerboundPlayerActionPacket(ServerboundPlayerActionPacket.Action.DROP_ITEM,BlockPos.ZERO,Direction.DOWN));
                pending=null;wait=0;step=Step.AFTER;
            }
            case AFTER->{
                if(++wait<20)break;
                if(pending==null){pending=host.observePlayer().toCompletableFuture();break;}
                if(!pending.isDone())break;
                var o=(PlayerSnapshot.Observation)pending.join();
                r.check("saved-strict-input-fence",o.status()==PlayerSnapshot.Status.CAPTURED&&java.security.MessageDigest.isEqual(initial.receipt(),o.snapshot().receipt()),
                        "actual attempted slot, movement/rotation and drop input blocked after initial observation");
                if("timeout".equals(variant)){pending=null;step=Step.RETIRE;break;}
                PlayerSnapshot chosen=initial;
                if("reject".equals(variant))chosen=new PlayerSnapshot(initial.id(),initial.gameTime(),initial.x(),initial.y(),initial.z(),
                        initial.yaw(),initial.pitch(),(initial.selected()+1)%9,initial.inventory());
                pending=host.approveSavedPlayer(chosen).toCompletableFuture();step=Step.APPROVE;
            }
            case APPROVE->{
                if(!pending.isDone())break;
                if("reject".equals(variant)){
                    if(!pending.isCompletedExceptionally()&&((ClockBridge.State)pending.join()).accepted())throw new AssertionError("wrong digest admitted");
                    step=Step.RETIRE;break;
                }
                var state=(ClockBridge.State)pending.join();
                r.check("saved-strict-native-approved",state.accepted()&&!state.frozen()&&state.gameTime()==initial.gameTime(),"same native owner accepted receipt and restored game clock");
                tick=state.gameTime();mc.player.getInventory().setSelectedSlot(8);nativeWire.send(new ServerboundSetCarriedItemPacket(8));step=Step.DROP;
            }
            case DROP->{mc.player.drop(false);step=Step.EDIT;}
            case EDIT->{
                if(mc.player==null||run.isRetired())throw new IOException("Native target quit after approval");
                boolean seen=!mc.level.getEntitiesOfClass(ItemEntity.class,new AABB(mc.player.blockPosition()).inflate(7),e->e.getItem().is(Items.BRICK)).isEmpty();
                if(!seen||mc.player.getInventory().getItem(8).getCount()!=6)break;
                r.check("saved-strict-real-gameplay-after-ack",true,"7→6 bricks + genuine item entity only after receipt acknowledgement");
                pending=host.readClock().toCompletableFuture();step=Step.RETIRE;
            }
            case RETIRE->{
                if("approve".equals(variant)){
                    if(!pending.isDone())break;
                    r.check("saved-strict-clock-continues",((ClockBridge.State)pending.join()).gameTime()>tick,"vanilla simulation resumes");
                    if(mc.level!=null)mc.disconnectFromWorld(Component.literal("synthetic strict fixture complete"));run.close();step=Step.DONE;
                }else if(run.isRetired()&&mc.level==null){
                    r.check("saved-strict-refused-connection",!nativeWire.getConnection().isConnected(),"native wrong-receipt or deadline rejection also retired owning process");
                    step=Step.DONE;
                }
            }
            case DONE->{if(!run.isRetired()||mc.level!=null)break;tasks.shutdown();return null;}
        }}catch(Exception e){
            if(run!=null)run.close();tasks.shutdown();
            e.printStackTrace(System.err);
            Throwable cause=e;while(cause.getCause()!=null&&cause.getCause()!=cause)cause=cause.getCause();
            throw new IllegalStateException(name()+": "+cause,cause);
        }return this;
    }
}
