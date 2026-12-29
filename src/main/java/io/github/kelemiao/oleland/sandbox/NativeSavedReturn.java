package io.github.kelemiao.oleland.sandbox;

import java.io.IOException;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.*;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.UUIDUtil;
import net.minecraft.nbt.*;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.storage.LevelResource;

/** A return ADDRESS for one explicitly departed unshared singleplayer save, not a
 * connection, token, account session or universal "last server". Memory only. */
public final class NativeSavedReturn {
    record Ticket(Path saves,Path world,String folder,String levelName,UUID profile,long seed,
                  Object directoryKey,FileTime creation){}
    private static Ticket last;
    private static long offerUntil;
    private static boolean validating;
    private NativeSavedReturn(){}
    private static BasicFileAttributes readDirectory(Path path)throws IOException{
        var attr=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!attr.isDirectory()||attr.isOther()||attr.isSymbolicLink())throw new IOException("原存档目录已替换或链接");
        return attr;
    }
    private static void path(Path p)throws IOException{for(var x=p;x!=null;x=x.getParent())readDirectory(x);}
    static Ticket capture(IntegratedServer s,Path game,UUID id)throws IOException{
        if(!s.isSameThread()||!s.isPaused()||s.isPublished()||s.isShutdown()||s.getPlayerList().getPlayers().size()!=1||s.getPlayerList().getPlayer(id)==null)
            throw new IOException("原版单人身份或暂停状态已变化");
        var base=game.toAbsolutePath().normalize().resolve("saves");var world=s.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        if(!base.equals(world.getParent()))throw new IOException("不是此游戏的直接本地单人存档");
        path(world);var a=readDirectory(world);var data=s.getWorldData();
        return new Ticket(base,world,world.getFileName().toString(),data.getLevelName(),id,data.worldGenOptions().seed(),a.fileKey(),a.creationTime());
    }
    private static CompoundTag read(Path p)throws IOException{
        if(!Files.isRegularFile(p,LinkOption.NOFOLLOW_LINKS)||Files.isSymbolicLink(p))throw new IOException("原版保存文件缺失或为链接");
        try(var in=Files.newInputStream(p,LinkOption.NOFOLLOW_LINKS)){return NbtIo.readCompressed(in,NbtAccounter.create(32L<<20));}
    }
    static void verify(Ticket t,Path game,UUID id)throws IOException{
        if(!id.equals(t.profile())||!game.toAbsolutePath().normalize().resolve("saves").equals(t.saves())
                ||!t.world().getParent().equals(t.saves())||!t.world().equals(t.saves().resolve(t.folder())))
            throw new IOException("原身份或游戏目录不同");
        path(t.world());var a=readDirectory(t.world());
        if((t.directoryKey()!=null&&!Objects.equals(t.directoryKey(),a.fileKey()))||!a.creationTime().equals(t.creation()))
            throw new IOException("原存档目录身份不符，拒绝自动选择");
        var data=read(t.world().resolve("level.dat")).getCompoundOrEmpty("Data");
        if(!data.getStringOr("LevelName","").equals(t.levelName())||data.getCompoundOrEmpty("WorldGenSettings").getLong("seed").orElseThrow()!=t.seed())
            throw new IOException("原世界名称/种子不符，请手动确认存档");
        var folder=t.world().resolve("playerdata");readDirectory(folder);
        var player=read(folder.resolve(id+".dat"));var bytes=player.getIntArray("UUID").orElseThrow();
        if(bytes.length!=4||!UUIDUtil.uuidFromIntArray(bytes).equals(id))throw new IOException("原玩家的持久身份不符");
    }
    static void remember(Ticket t){last=t;offerUntil=0;validating=false;}
    static void offer(Ticket t,boolean allowed){if(last==t&&allowed)offerUntil=System.nanoTime()+TimeUnit.SECONDS.toNanos(12);}
    private static boolean titleState(Minecraft mc){return mc.level==null&&mc.player==null&&mc.getConnection()==null&&mc.getSingleplayerServer()==null;}
    public static boolean available(Minecraft mc){return last!=null&&last.profile().equals(mc.getUser().getProfileId())&&titleState(mc)&&!validating&&!IndependentExperiment.busy();}
    static void tick(Minecraft mc){
        if(offerUntil==0)return;
        if(System.nanoTime()-offerUntil>=0){offerUntil=0;return;}
        if(available(mc)&&mc.getOverlay()==null&&(mc.screen instanceof TitleScreen||mc.screen instanceof DisconnectedScreen)){
            offerUntil=0;ask();
        }
    }
    public static int ask(){
        var mc=Minecraft.getInstance();if(!available(mc))return 0;
        var t=last;var back=mc.screen;
        mc.setScreen(new ConfirmScreen(yes->{
            if(last!=t||!titleState(mc))return;
            mc.setScreen(back);
            if(!yes)return;
            validating=true;var game=mc.gameDirectory.toPath();var id=mc.getUser().getProfileId();
            CompletableFuture.runAsync(()->{try{verify(t,game,id);}catch(Exception e){throw new CompletionException(e);}})
                    .whenComplete((unused,error)->mc.execute(()->{
                if(last!=t)return;validating=false;
                if(error!=null){IndependentExperiment.message("无法确认原存档："+error.getCause());return;}
                if(!available(mc)||mc.screen!=back)return;
                last=null;
                mc.createWorldOpenFlows().openWorld(t.folder(),()->{
                    // Vanilla may refuse a locked/unavailable world. Keep the address only; no retries.
                    if(last==null)last=t;
                    IndependentExperiment.message("原版未打开该单人存档。可在标题菜单的实验库重试。");
                });
            }));
        },Component.translatable("oleland.here.return_title"),Component.translatable("oleland.here.return_body",t.folder())));
        return 1;
    }
}