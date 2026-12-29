package io.github.kelemiao.oleland.ui;

import io.github.kelemiao.oleland.kernel.execution.ServerInstallation;
import io.github.kelemiao.oleland.sandbox.IndependentExperiment;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import static io.github.kelemiao.oleland.ui.FieldCanvas.*;
import static org.lwjgl.glfw.GLFW.*;

/** A bounded local archive index. It never reads a player's stored world or
 * opens archive contents before the reviewed native launch is confirmed. */
public final class IndependentLibraryScreen extends FieldScreen {
    private record Archive(String name,long bytes){}
    private volatile List<Archive> archives=List.of();
    private volatile boolean loading=true;
    private int index,offset;
    private boolean paper,folia,fabric,vanilla;
    public IndependentLibraryScreen(Screen parent){
        super(parent,tr("独立实验库","INDEPENDENT LAB"));
        var mc=Minecraft.getInstance();var root=IndependentExperiment.directory(mc);
        Thread.startVirtualThread(()->{
            var found=new ArrayList<Archive>();
            try{
                if(Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))
                    try(var entries=Files.newDirectoryStream(root,"*.oleland")){
                        int scanned=0;
                        for(var file:entries){
                            if(++scanned>2048||found.size()>=128)break;
                            var name=file.getFileName().toString().replaceFirst("[.]oleland$","");
                            if(name.matches("[A-Za-z0-9_-]{1,48}")&&Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS))
                                found.add(new Archive(name,Files.size(file)));
                        }
                    }
            }catch(java.io.IOException ignored){/* A missing/unreadable index has no launchable entry. */}
            found.sort(Comparator.comparing(Archive::name));
            boolean f=IndependentExperiment.profileExists(mc,ServerInstallation.Kind.FABRIC),
                    p=IndependentExperiment.profileExists(mc,ServerInstallation.Kind.PAPER),
                    l=IndependentExperiment.profileExists(mc,ServerInstallation.Kind.FOLIA),
                    v=IndependentExperiment.profileExists(mc,ServerInstallation.Kind.VANILLA);
            mc.execute(()->{
                archives=List.copyOf(found);loading=false;fabric=f;paper=p;folia=l;vanilla=v;
            });
        });
    }
    public List<String> archiveNames(){return archives.stream().map(Archive::name).toList();}
    public String selectedArchive(){return archives.isEmpty()?null:archives.get(Math.clamp(index,0,archives.size()-1)).name();}
    private void select(int next){
        if(archives.isEmpty())return;
        index=Math.clamp(next,0,archives.size()-1);
        offset=Math.max(0,Math.min(offset,index));
        if(index>=offset+6)offset=index-5;
    }
    private static boolean mcLocalSource(){var s=Minecraft.getInstance().getSingleplayerServer();return s!=null&&!s.isPublished();}
    private void launch(){
        var name=selectedArchive();
        if(name!=null&&!IndependentExperiment.busy())IndependentExperiment.launch(name);
    }
    private void terrain(String kind){
        var name=selectedArchive();
        if(name!=null&&IndependentExperiment.canReviewTerrain(Minecraft.getInstance()))
            IndependentExperiment.terrain(name,kind);
    }
    @Override protected boolean wheel(int direction){select(index+direction);return true;}
    @Override protected boolean key(int code){
        if(code==GLFW_KEY_DOWN){select(index+1);return true;}
        if(code==GLFW_KEY_UP){select(index-1);return true;}
        if(code==GLFW_KEY_L&&vanilla&&Minecraft.getInstance().level==null){io.github.kelemiao.oleland.sandbox.VanillaExperiment.chooseClosed();return true;}
        if(code==GLFW_KEY_V&&vanilla){io.github.kelemiao.oleland.sandbox.VanillaExperiment.open(mcLocalSource());return true;}
        if(code==GLFW_KEY_ENTER){launch();return true;}
        if(code==GLFW_KEY_P){if(paper)terrain("paper");return true;}
        if(code==GLFW_KEY_F){if(folia)terrain("folia");return true;}
        return false;
    }
    @Override protected void draw(FieldCanvas c){
        int x=c.left,w=c.right-c.left,top=14;
        c.part(FieldCanvas.Part.GROUND);c.box(0,0,c.w,c.h,NIGHT);
        c.part(FieldCanvas.Part.GRID);c.grid(false);
        c.part(FieldCanvas.Part.HEADER);
        c.box(x,top,4,42,SUN);
        c.bold(tr("独立实验库","Independent lab"),x+14,top+2,26,WHITE,w-28);
        c.label(tr("本机档案 / 明确审核 / 原版登录","LOCAL ARCHIVES / REVIEWED NATIVE LOGIN"),x+14,top+32,11,MUTED,w-28);
        c.part(FieldCanvas.Part.BODY);
        int y=top+58;
        c.box(x,y,w,25,PANEL);
        String phase=IndependentExperiment.status();
        String ready=(fabric?tr("Fabric 已审核","Fabric reviewed"):tr("Fabric 缺审核配置","Fabric review missing"))
                +"  /  "+phase;
        boolean sourceFork=mcLocalSource()&&fabric&&!IndependentExperiment.busy();
        boolean returnable=io.github.kelemiao.oleland.sandbox.NativeSavedReturn.available(Minecraft.getInstance());
        int forkWidth=Math.min(128,w/3);
        c.label(ready,x+10,y+6,12,fabric?MINT:WARN,w-20-(sourceFork||returnable?forkWidth:0));
        if(sourceFork)button(c,tr("双窗口 · 保留原服","Keep source · fork"),x+w-forkWidth,y,forkWidth,25,
                PANEL,MINT,()->io.github.kelemiao.oleland.sandbox.PreservedFabricFork.open(1));
        if(returnable)button(c,tr("重开原单人存档","Reopen original save"),x+w-forkWidth,y,forkWidth,25,
                PANEL,MINT,io.github.kelemiao.oleland.sandbox.NativeSavedReturn::ask);
        y+=33;
        if(vanilla&&!IndependentExperiment.busy()&&(Minecraft.getInstance().level==null||mcLocalSource())){
            boolean local=mcLocalSource();
            button(c,local?tr("V  原版单人档副本（三维持久化）","V  Vanilla saved world (3 dimensions)"):tr("V  新建官方原版","V  Fresh official Vanilla"),
                    x,y,w,23,PANEL,MINT,()->io.github.kelemiao.oleland.sandbox.VanillaExperiment.open(local));
            y+=27;
        }
        if(vanilla&&!IndependentExperiment.busy()&&Minecraft.getInstance().level==null){
            button(c,tr("L  已关闭纯原版档副本","L  Copy a closed pure Vanilla save"),x,y,w,23,PANEL,MINT,
                    io.github.kelemiao.oleland.sandbox.VanillaExperiment::chooseClosed);
            y+=27;
        }
        boolean live=Minecraft.getInstance().level!=null;
        int rows=Math.max(1,Math.min(6,(c.h-y-(live?111:81))/28));
        if(index>=offset+rows)offset=Math.max(0,index-rows+1);
        if(archives.isEmpty())c.label(loading?tr("读取本机档案…","Reading local archives…"):tr("暂无档案。先从单人或暂停沙盒导出。","No archive. Export from singleplayer or paused sandbox."),
                x+10,y+8,13,MUTED,w-20);
        else for(int row=0;row<rows&&offset+row<archives.size();row++){
            int at=offset+row;var archive=archives.get(at);int yy=y+row*28;
            boolean selected=at==index;
            if(hit(x,yy,w,26,()->select(at)))c.box(x,yy,w,26,0xff20322b);
            else c.box(x,yy,w,26,selected?0xff254237:PANEL);
            if(selected)c.box(x,yy,4,26,MINT);
            c.bold(two(at+1)+"   "+archive.name(),x+10,yy+6,13,selected?MINT:WHITE,w-100);
            c.label((archive.bytes()/1024)+" KB",x+w-84,yy+7,11,MUTED,76);
        }
        c.part(FieldCanvas.Part.CONTROLS);
        int by=c.h-65,bw=(w-6)/3;
        if(live){
            boolean eligible=fabric&&selectedArchive()!=null&&!IndependentExperiment.busy();
            int half=(w-3)/2;
            button(c,tr("P  Paper 静态地形","P  Paper terrain only"),x,by-30,half,26,
                    PANEL,eligible&&paper?WARN:MUTED,()->{if(eligible&&paper)terrain("paper");});
            button(c,tr("F  Folia 静态地形","F  Folia terrain only"),x+half+3,by-30,w-half-3,26,
                    PANEL,eligible&&folia?WARN:MUTED,()->{if(eligible&&folia)terrain("folia");});
        }
        button(c,tr("打开选中档案","Open archive"),x,by,bw,26,
                selectedArchive()!=null&&!IndependentExperiment.busy()?MINT:PANEL,
                selectedArchive()!=null&&!IndependentExperiment.busy()?INK:MUTED,this::launch);
        button(c,paper?tr("新建 Paper","Fresh Paper"):tr("Paper 未审核","Paper not reviewed"),x+bw+3,by,bw,26,PANEL,paper?WHITE:MUTED,
                ()->{if(paper)IndependentExperiment.fresh("paper");});
        button(c,folia?tr("新建 Folia","Fresh Folia"):tr("Folia 未审核","Folia not reviewed"),x+(bw+3)*2,by,bw,26,PANEL,folia?WHITE:MUTED,
                ()->{if(folia)IndependentExperiment.fresh("folia");});
        c.part(FieldCanvas.Part.FOOT);
        if(IndependentExperiment.busy()){
            button(c,tr("取消等待","Cancel"),x,c.h-32,94,24,WARN,INK,IndependentExperiment::exit);
            c.label(IndependentExperiment.lastMessage(),x+103,c.h-24,10,MUTED,w-110);
        }else{
            String msg=IndependentExperiment.lastMessage();
            c.label(msg.isBlank()?tr("↑↓ 选择 · Enter 打开 · Esc 返回；不会自动连接原服。","↑↓ Select · Enter Open · Esc Back; never auto-rejoins."):msg,
                    x,c.h-27,10,MUTED,w);
        }
    }
}
