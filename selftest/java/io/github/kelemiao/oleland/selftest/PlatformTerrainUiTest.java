package io.github.kelemiao.oleland.selftest;

import io.github.kelemiao.oleland.kernel.execution.*;
import io.github.kelemiao.oleland.sandbox.IndependentExperiment;
import io.github.kelemiao.oleland.ui.IndependentLibraryScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.Difficulty;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.minecraft.world.ticks.TickPriority;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import static org.lwjgl.glfw.GLFW.*;

/** Actual user-facing native-source archive and independently reviewed native
 * Paper/Folia terrain proof. No online auth request: the second confirmation
 * is intentionally declined and the original source remains connected. */
final class PlatformTerrainUiTest implements SelfTestRun.Stage {
    private enum Part{TITLE,LOAD,CONFIG,STATIC_FILE,ACTIVE_SETUP,ACTIVE_FILE,LIBRARY,PAPER_CONFIRM,PAPER_PROOF,
        PAPER_RETIRE,FOLIA_CONFIRM,FOLIA_PROOF,FOLIA_RETIRE,PAPER_AT_CONFIRM,PAPER_AT_PROOF,PAPER_AT_RETIRE,
        UNSAFE_CONFIRM,UNSAFE_RESULT,NEGATIVE_CONFIRM,NEGATIVE_RESULT,BAG_CONFIRM,BAG_PROOF,BAG_RETIRE,FINISH}
    private Part part=Part.TITLE;
    private int ticks,reviewTicks,bagKind;
    private final boolean purpur=Boolean.getBoolean("oleland.test.purpurOnly");
    private final boolean gameplay=purpur||Boolean.getBoolean("oleland.test.gameplayOnly");
    private final boolean bags=gameplay||Boolean.getBoolean("oleland.test.backpackOnly");
    private final String id=UUID.randomUUID().toString().replace("-","");
    private final String archive="static-"+id,active="active-"+id;
    private IntegratedServer source;
    private ClientPacketListener original;
    private UUID profile;
    private BlockPos gold,chest,scheduled;
    private StaticTerrainPlan.Landing landing;
    private CompletableFuture<List<ServerInstallation.Summary>> config;
    private CompletableFuture<Boolean> setup;
    private CompletableFuture<?> retired;
    private int port;
    private String review;
    private boolean staticRequested;
    private Path directory;
    private final ServerInstallation.Kind[] KINDS=purpur?new ServerInstallation.Kind[]{ServerInstallation.Kind.FABRIC,ServerInstallation.Kind.PURPUR}
            :new ServerInstallation.Kind[]{ServerInstallation.Kind.FABRIC,ServerInstallation.Kind.PAPER,ServerInstallation.Kind.FOLIA};

    @Override public String name(){return "platformterrainui/"+part;}
    @Override public long timeoutMillis(){return 200000L;}
    private void next(Part p){part=p;ticks=0;reviewTicks=0;}
    private static Path property(String key){return Path.of(System.getProperty("oleland.test."+key));}
    private static Path bridge(ServerInstallation.Kind kind){return property(kind==ServerInstallation.Kind.FABRIC?"fabricBridge":"platformBridge");}
    private static Path template(ServerInstallation.Kind kind){return property(kind.name().toLowerCase(Locale.ROOT)+"Template");}
    private static Path java(){return Path.of(System.getProperty("java.home"),"bin","java.exe");}
    private static Object field(String name)throws Exception{
        var f=IndependentExperiment.class.getDeclaredField(name);f.setAccessible(true);return f.get(null);
    }
    private static void press(Minecraft mc,boolean yes,SelfTestRun run,String check){
        run.check(check,mc.screen instanceof ConfirmScreen,"actual native confirmation");
        var label=Component.translatable(yes?"gui.yes":"gui.no").getString();
        Button b=null;
        for(var child:mc.screen.children())if(child instanceof Button candidate&&candidate.getMessage().getString().equals(label)){b=candidate;break;}
        run.check(check+"-button",b!=null,"actual native "+label+" button");
        b.onPress(new KeyEvent(GLFW_KEY_ENTER,0,0));
    }
    private boolean sourceUnchanged(Minecraft mc){
        return mc.getConnection()==original&&mc.getSingleplayerServer()==source&&original.getConnection().isConnected()
                &&mc.level!=null&&mc.player!=null&&mc.player.getUUID().equals(profile);
    }
    private boolean nativeUnchanged(){
        var level=source.overworld();
        if(bags){
            var player=source.getPlayerList().getPlayer(profile);
            if(player==null||!player.getInventory().getItem(5).is(Items.QUARTZ)||player.getInventory().getItem(5).getCount()!=12
                    ||player.getInventory().getSelectedSlot()!=5)return false;
        }
        return level.getBlockState(gold).is(Blocks.GOLD_BLOCK)&&level.getBlockEntity(chest) instanceof ChestBlockEntity box
                &&box.getItem(2).is(Items.COPPER_INGOT)&&box.getItem(2).getCount()==5;
    }
    private static void capture(Minecraft mc,String name){
        var file=mc.gameDirectory.toPath().resolve("field-captures").resolve(name+".png");
        Screenshot.takeScreenshot(mc.getMainRenderTarget(),image->{
            try(image){Files.createDirectories(file.getParent());image.writeToFile(file);}
            catch(IOException failure){throw new UncheckedIOException(failure);}
        });
    }
    private void proof(Minecraft mc,SelfTestRun run,String kind,String label,StaticTerrainPlan.Landing expected)throws Exception{
        run.check(label+"-source-connected",sourceUnchanged(mc),"same original native integrated server still connected");
        var plan=field("plan");var accessor=plan.getClass().getDeclaredMethod("backend");accessor.setAccessible(true);
        var platform=(PlatformProcessBackend)accessor.invoke(plan);
        run.check(label+"-fresh-spawn-scope",Objects.equals(expected,platform.freshLanding()),
                expected==null?"preview only; no spawn promise":"actual native target proof and explicit fresh spawn "+expected);
        var host=(PlatformProcessBackend.Link)field("host");
        var backendRun=(BackendRun<?>)field("run");
        port=(Integer)field("port");
        retired=host.termination().toCompletableFuture();
        run.check(label+"-target-native-proof",host.readyForLogin()&&backendRun.profile().capabilities()
                .contains(ExecutionBackend.Capability.STATIC_TERRAIN_IMPORT),
                "actual isolated authenticated target verified all native terrain before second modal; no login yet");
        run.check(label+"-second-modal",mc.screen.getTitle().getString().contains(kind.toUpperCase(Locale.ROOT)),
                "actual verified "+kind+" confirmation is distinct from preparation");
        capture(mc,"static-"+label+"-verified");
        press(mc,false,run,label+"-decline-native-login");
    }
    private void checkRetired(Minecraft mc,SelfTestRun run,String kind)throws Exception{
        var value=retired.join();
        run.check(kind+"-actual-process-retired",value instanceof Process process&&process.exitValue()==0,
                "actual process clean exit after declining fresh login");
        try(var socket=new java.net.ServerSocket(port,1,java.net.InetAddress.getByName("127.0.0.1"))){
            run.check(kind+"-listener-closed",true,"own target port is reusable");
        }
        run.check(kind+"-original-intact",sourceUnchanged(mc),"original source was never disconnected");
    }

    @Override public SelfTestRun.Stage tick(Minecraft mc,SelfTestRun run){
        ticks++;
        try{
            switch(part){
                case TITLE -> {
                    if(mc.level!=null||mc.player!=null||mc.getOverlay()!=null||mc.screen==null)break;
                    directory=IndependentExperiment.directory(mc);
                    for(String file:List.of("profile.properties","paper.properties","folia.properties","purpur.properties"))
                        if(Files.exists(directory.resolve(file)))throw new IOException("Use a clean isolated UI fixture, profile already exists: "+file);
                    mc.options.renderDistance().set(6);mc.options.simulationDistance().set(5);
                    String world="oleland-static-ui-"+id;
                    var settings=new LevelSettings(world,GameType.SURVIVAL,false,Difficulty.PEACEFUL,false,
                            new GameRules(WorldDataConfiguration.DEFAULT.enabledFeatures()),WorldDataConfiguration.DEFAULT);
                    mc.createWorldOpenFlows().createFreshLevel(world,settings,new WorldOptions(1995544L,false,false),
                            WorldPresets::createFlatWorldDimensions,null);
                    next(Part.LOAD);
                }
                case LOAD -> {
                    if(mc.getSingleplayerServer()==null||mc.level==null||mc.player==null||mc.getOverlay()!=null||mc.screen!=null||ticks<30)break;
                    source=mc.getSingleplayerServer();original=mc.getConnection();profile=mc.player.getUUID();
                    run.check("static-source-actual-profile",profile.equals(mc.getUser().getProfileId()),"current native integrated synthetic test profile");
                    gold=mc.player.blockPosition().offset(3,3,0);chest=gold.west();scheduled=gold.east();
                    int bx=(mc.player.blockPosition().getX()>>4)*16,bz=(mc.player.blockPosition().getZ()>>4)*16,y=mc.player.blockPosition().getY();
                    for(int lx:new int[]{3,12})for(int lz:new int[]{3,12}){
                        if(landing==null&&Math.max(Math.abs(bx+lx-gold.getX()),Math.abs(bz+lz-gold.getZ()))>2
                                &&Math.max(Math.abs(bx+lx-chest.getX()),Math.abs(bz+lz-chest.getZ()))>2)
                            landing=new StaticTerrainPlan.Landing(bx+lx,y,bz+lz);
                    }
                    if(landing==null)throw new IllegalStateException("Fixture safe spawn selection failed");
                    setup=source.submit(()->{
                        var level=source.overworld();
                        level.getGameRules().set(GameRules.SPAWN_MOBS,false,source);
                        level.getGameRules().set(GameRules.RANDOM_TICK_SPEED,0,source);
                        level.getGameRules().set(GameRules.ADVANCE_WEATHER,false,source);
                        var fixtures=new ArrayList<net.minecraft.world.entity.Entity>();
                        for(var entity:level.getAllEntities())if(!(entity instanceof net.minecraft.world.entity.player.Player))fixtures.add(entity);
                        fixtures.forEach(net.minecraft.world.entity.Entity::discard);
                        level.setBlockAndUpdate(gold,Blocks.GOLD_BLOCK.defaultBlockState());
                        level.setBlockAndUpdate(chest,Blocks.CHEST.defaultBlockState());
                        ((ChestBlockEntity)level.getBlockEntity(chest)).setItem(2,new ItemStack(Items.COPPER_INGOT,5));
                        if(bags){
                            var inv=Objects.requireNonNull(source.getPlayerList().getPlayer(profile)).getInventory();
                            inv.setItem(5,new ItemStack(Items.QUARTZ,12));inv.setSelectedSlot(5);
                        }
                        return nativeUnchanged();
                    });
                    config=CompletableFuture.supplyAsync(()->{
                        try{
                            var list=new ArrayList<ServerInstallation.Summary>();
                            for(var kind:KINDS)list.add(ServerInstallation.inspect(kind,java(),template(kind),bridge(kind),1024).summary());
                            return list;
                        }catch(IOException err){throw new CompletionException(err);}
                    });
                    next(Part.CONFIG);
                }
                case CONFIG -> {
                    if(!setup.isDone()||!config.isDone())break;
                    run.check("static-native-source",setup.join(),"native original blocks and chest in isolated test world");
                    var summaries=config.join();
                    review=summaries.getFirst().digest();
                    for(var summary:summaries){
                        int requested=summary.kind()==ServerInstallation.Kind.FABRIC?
                                IndependentExperiment.configure(template(summary.kind()).toString(),bridge(summary.kind()).toString(),summary.digest(),1024):
                                IndependentExperiment.configurePlatform(summary.kind().name(),template(summary.kind()).toString(),bridge(summary.kind()).toString(),summary.digest(),1024);
                        run.check("static-reviewed-"+summary.kind(),requested==1,"reviewed isolated native installation request");
                    }
                    next(Part.STATIC_FILE);
                }
                case STATIC_FILE -> {
                    if(!staticRequested&&ticks%10==0&&Arrays.stream(KINDS).allMatch(k->IndependentExperiment.profileExists(mc,k))){
                        staticRequested=true;
                        mc.player.connection.sendCommand("oleland independent export-integrated "+archive+" "+review+" 1");
                    }
                    var file=directory.resolve(archive+".oleland");
                    if(!Files.isRegularFile(file))break;
                    FrozenSession frame;
                    try{frame=SessionArchive.read(file,review,profile);}catch(IOException partial){break;}
                    run.check("static-native-archive",frame.positions().size()==9&&frame.context()!=null,"actual 9-chunk V2 original source archive");
                    if(bags){
                        mc.player.connection.sendCommand("oleland independent terrain "+archive+(purpur?" purpur at ":" paper at ")+landing.x()+" "+landing.y()+" "+landing.z()+(gameplay?" gameplay":" backpack"));
                        next(Part.BAG_CONFIRM);break;
                    }
                    setup=source.submit(()->{
                        var level=source.overworld();
                        level.setBlockAndUpdate(scheduled,Blocks.GLASS.defaultBlockState());
                        level.scheduleTick(scheduled,Blocks.GLASS,12000,TickPriority.HIGH);
                        return nativeUnchanged()&&level.getBlockTicks().hasScheduledTick(scheduled,Blocks.GLASS);
                    });
                    next(Part.ACTIVE_SETUP);
                }
                case ACTIVE_SETUP -> {
                    if(!setup.isDone())break;
                    run.check("static-negative-source-prepared",setup.join(),"actual original source pending native scheduled tick");
                    mc.player.connection.sendCommand("oleland independent export-integrated "+active+" "+review+" 1");
                    next(Part.ACTIVE_FILE);
                }
                case ACTIVE_FILE -> {
                    var file=directory.resolve(active+".oleland");
                    if(!Files.isRegularFile(file))break;
                    try{SessionArchive.read(file,review,profile);}catch(IOException partial){break;}
                    mc.setScreen(new PauseScreen(true));
                    var shortcut=mc.screen.children().stream().filter(c->c instanceof Button b&&b.getMessage().getString()
                            .equals(Component.translatable("oleland.independent.library").getString())).map(c->(Button)c).findFirst().orElse(null);
                    run.check("static-native-pause-library",shortcut!=null,"actual pause menu independent library shortcut");
                    shortcut.onPress(new KeyEvent(GLFW_KEY_ENTER,0,0));next(Part.LIBRARY);
                }
                case LIBRARY -> {
                    if(!(mc.screen instanceof IndependentLibraryScreen library)||!library.archiveNames().contains(archive)||ticks<14)break;
                    int index=library.archiveNames().indexOf(archive);
                    while(!archive.equals(library.selectedArchive())&&index-->0)library.keyPressed(new KeyEvent(GLFW_KEY_DOWN,0,0));
                    run.check("static-library-select",archive.equals(library.selectedArchive()),"actual library keyboard selection");
                    capture(mc,"static-library");
                    library.keyPressed(new KeyEvent(GLFW_KEY_P,0,0));next(Part.PAPER_CONFIRM);
                }
                case PAPER_CONFIRM -> {
                    if(!(mc.screen instanceof ConfirmScreen))break;
                    press(mc,true,run,"paper-prepare");next(Part.PAPER_PROOF);
                }
                case PAPER_PROOF -> {
                    if("AWAITING_TERRAIN_LOGIN".equals(IndependentExperiment.status())&&mc.screen instanceof ConfirmScreen){
                        if(++reviewTicks>=14){proof(mc,run,"paper","paper-preview",null);next(Part.PAPER_RETIRE);}
                    }else if(!IndependentExperiment.busy()&&ticks>20)run.check("paper-native-proof",false,IndependentExperiment.lastMessage());
                }
                case PAPER_RETIRE -> {
                    if(IndependentExperiment.busy()||!retired.isDone())break;
                    checkRetired(mc,run,"paper-preview");mc.setScreen(null);
                    mc.player.connection.sendCommand("oleland independent terrain "+archive+" folia at "+landing.x()+" "+landing.y()+" "+landing.z());next(Part.FOLIA_CONFIRM);
                }
                case FOLIA_CONFIRM -> {
                    if(!(mc.screen instanceof ConfirmScreen))break;
                    press(mc,true,run,"folia-prepare");next(Part.FOLIA_PROOF);
                }
                case FOLIA_PROOF -> {
                    if("AWAITING_TERRAIN_LOGIN".equals(IndependentExperiment.status())&&mc.screen instanceof ConfirmScreen){
                        if(++reviewTicks>=14){proof(mc,run,"folia","folia-landing",landing);next(Part.FOLIA_RETIRE);}
                    }else if(!IndependentExperiment.busy()&&ticks>20)run.check("folia-native-proof",false,IndependentExperiment.lastMessage());
                }
                case FOLIA_RETIRE -> {
                    if(IndependentExperiment.busy()||!retired.isDone())break;
                    checkRetired(mc,run,"folia-landing");mc.setScreen(null);
                    mc.player.connection.sendCommand("oleland independent terrain "+archive+" paper at "+landing.x()+" "+landing.y()+" "+landing.z());
                    next(Part.PAPER_AT_CONFIRM);
                }
                case PAPER_AT_CONFIRM -> {
                    if(!(mc.screen instanceof ConfirmScreen))break;
                    press(mc,true,run,"paper-landing-prepare");next(Part.PAPER_AT_PROOF);
                }
                case PAPER_AT_PROOF -> {
                    if("AWAITING_TERRAIN_LOGIN".equals(IndependentExperiment.status())&&mc.screen instanceof ConfirmScreen){
                        if(++reviewTicks>=14){proof(mc,run,"paper","paper-landing",landing);next(Part.PAPER_AT_RETIRE);}
                    }else if(!IndependentExperiment.busy()&&ticks>20)run.check("paper-landing-native-proof",false,IndependentExperiment.lastMessage());
                }
                case PAPER_AT_RETIRE -> {
                    if(IndependentExperiment.busy()||!retired.isDone())break;
                    checkRetired(mc,run,"paper-landing");mc.setScreen(null);
                    mc.player.connection.sendCommand("oleland independent terrain "+archive+" paper at "+landing.x()+" 65 "+landing.z());
                    next(Part.UNSAFE_CONFIRM);
                }
                case UNSAFE_CONFIRM -> {
                    if(!(mc.screen instanceof ConfirmScreen))break;
                    press(mc,true,run,"unsafe-landing-prepare");next(Part.UNSAFE_RESULT);
                }
                case UNSAFE_RESULT -> {
                    if("AWAITING_TERRAIN_LOGIN".equals(IndependentExperiment.status()))
                        run.check("unsafe-landing-refusal",false,"unsafe source landing admitted");
                    if(!IndependentExperiment.busy()&&ticks>10){
                        run.check("unsafe-landing-refusal",IndependentExperiment.lastMessage().contains("Unsafe archived landing support"),
                                IndependentExperiment.lastMessage());
                        run.check("unsafe-original-intact",sourceUnchanged(mc),"unsafe source landing did not disconnect original");
                        mc.setScreen(null);mc.player.connection.sendCommand("oleland independent terrain "+active+" paper");next(Part.NEGATIVE_CONFIRM);
                    }
                }
                case NEGATIVE_CONFIRM -> {
                    if(!(mc.screen instanceof ConfirmScreen))break;
                    press(mc,true,run,"active-negative-prepare");next(Part.NEGATIVE_RESULT);
                }
                case NEGATIVE_RESULT -> {
                    if("AWAITING_TERRAIN_LOGIN".equals(IndependentExperiment.status()))
                        run.check("active-negative-refusal",false,"active archive reached native admission");
                    if(!IndependentExperiment.busy()&&ticks>10){
                        run.check("active-negative-refusal",IndependentExperiment.lastMessage().contains("Pending scheduled ticks"),
                                IndependentExperiment.lastMessage());
                        run.check("static-original-remains",sourceUnchanged(mc),"original source was not disconnected by refusal");
                        setup=source.submit(this::nativeUnchanged);next(Part.FINISH);
                    }
                }
                case BAG_CONFIRM -> {
                    if(!(mc.screen instanceof ConfirmScreen))break;
                    press(mc,true,run,"backpack-prepare-"+bagKind);next(Part.BAG_PROOF);
                }
                case BAG_PROOF -> {
                    if("AWAITING_TERRAIN_LOGIN".equals(IndependentExperiment.status())&&mc.screen instanceof ConfirmScreen){
                        var backend=(BackendRun<?>)field("run");run.check("actual-negotiated-backpack-"+bagKind,
                                backend.profile().capabilities().contains(gameplay?ExecutionBackend.Capability.VERIFIED_GAMEPLAY:ExecutionBackend.Capability.VERIFIED_BACKPACK),"actual native verified player transfer");
                        if(++reviewTicks>=14){proof(mc,run,purpur?"purpur":bagKind==0?"paper":"folia","backpack-"+bagKind,landing);next(Part.BAG_RETIRE);}
                    }else if(!IndependentExperiment.busy()&&ticks>20)run.check("backpack-preflight-"+bagKind,false,IndependentExperiment.lastMessage());
                }
                case BAG_RETIRE -> {
                    if(IndependentExperiment.busy()||!retired.isDone())break;
                    checkRetired(mc,run,"backpack-"+bagKind);mc.setScreen(null);
                    if(++bagKind==1&&!purpur){
                        mc.player.connection.sendCommand("oleland independent terrain "+archive+" folia at "+landing.x()+" "+landing.y()+" "+landing.z()+(gameplay?" gameplay":" backpack"));
                        next(Part.BAG_CONFIRM);
                    }else{setup=source.submit(this::nativeUnchanged);next(Part.FINISH);}
                }
                case FINISH -> {
                    if(!setup.isDone())break;
                    run.check("static-source-native-preserved",setup.join()&&sourceUnchanged(mc),"actual original native blocks/container still unchanged");
                    return null;
                }
            }
        }catch(Exception failure){throw new IllegalStateException("Actual static terrain UI",failure);}
        return this;
    }
}
