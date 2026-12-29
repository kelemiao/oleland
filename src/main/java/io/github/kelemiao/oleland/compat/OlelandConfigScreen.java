package io.github.kelemiao.oleland.compat;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.ui.FieldCanvas;
import io.github.kelemiao.oleland.ui.FieldMotion;
import io.github.kelemiao.oleland.ui.FieldScreen;
import io.github.kelemiao.oleland.ui.BadgeScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static io.github.kelemiao.oleland.ui.FieldCanvas.*;
import static org.lwjgl.glfw.GLFW.*;

/** 04 / 05 share a single live model. Mod Menu and the client command can open it outside a world. */
public final class OlelandConfigScreen extends FieldScreen {
    private record Option(String name, String hint, BooleanSupplier read, Consumer<Boolean> write,
                          boolean initial, boolean caution) {
        String value() {
            if(read!=null)return read.getAsBoolean()?"ON":"OFF";
            String key=this==SOURCE?"content_source."+OlelandConfig.contentSource().name():
                    "animation."+OlelandConfig.animation().name();
            return Component.translatable("oleland.config."+key.toLowerCase(java.util.Locale.ROOT)).getString();
        }
        void reset() {
            if(read!=null)write.accept(initial);
            else if(this==SOURCE)OlelandConfig.setContentSource(OlelandConfig.ContentSource.WORLD);
            else OlelandConfig.setAnimation(OlelandConfig.Animation.SURGE);
        }
    }
    private static final Option SOURCE=new Option("","",null,null,false,false);
    private final Option[][] groups={
        {SOURCE,
        new Option(tr("切换动画","Transition"),tr("切换前后播放，界潮无音效。","Surge is silent. Applies on entry and return."),null,null,false,false),
        new Option(tr("沙盒标识","Sandbox HUD"),tr("显示沙盒状态与模组版本。","Display the session badge and version."),OlelandConfig::sandboxHud,OlelandConfig::setSandboxHud,true,false)},
        {new Option(tr("服务器消息同步","Server chat"),tr("接收原服消息，普通聊天会发往原服。","Send and receive real server chat."),OlelandConfig::chatSync,OlelandConfig::setChatSync,true,true),
        new Option(tr("同步服务器指令","Server commands"),tr("仅多人游戏。允许的指令可能改变原服。","Multiplayer only. Allowed commands may change the server."),OlelandConfig::syncServerCommands,OlelandConfig::setSyncServerCommands,false,true),
        new Option(tr("同步其他玩家","Other players"),tr("只显示原服玩家的位置与动作。","Show remote players and their movements."),OlelandConfig::syncOtherPlayers,OlelandConfig::setSyncOtherPlayers,false,false),
        new Option(tr("同步真实世界改动","World updates"),tr("接收原服方块改动，保留本地实验改动。","Mirror block changes while keeping local edits."),OlelandConfig::syncRealWorldChanges,OlelandConfig::setSyncRealWorldChanges,false,false),
        new Option(tr("沙盒中可攻击其他玩家","Local hit feedback"),tr("仅显示击打反馈，不伤害原服玩家。","Visual only. No damage to real players."),OlelandConfig::attackPlayers,OlelandConfig::setAttackPlayers,true,false)},
        {new Option(tr("强制加载沙盒","Keep chunks loaded"),tr("所有快照区块持续模拟，可能降低性能。","Tick all captured chunks. May reduce performance."),OlelandConfig::forceLoadSandbox,OlelandConfig::setForceLoadSandbox,false,true),
        new Option(tr("本体受伤时离开","Leave on damage"),tr("原服本体受伤时立即返回，放弃改动。","Return immediately and discard edits on damage."),OlelandConfig::leaveWhenHurt,OlelandConfig::setLeaveWhenHurt,false,true)}
    };
    private final String[] tabs={tr("沙盒与显示","Sandbox"),tr("服务器同步","Network"),tr("加载与保护","Protection")};
    private static final String[] TITLES={"SANDBOX","NETWORK","PROTECTION"};
    private static final String[] PLATES={"plate-sandbox","plate-sync","plate-guard"};
    private int group, selection, dialog, choice;

    public OlelandConfigScreen(Screen parent) { super(parent,tr("沙盒设置","Sandbox settings")); }
    @Override protected boolean blur() { return !OlelandConfig.matrix() && dialog==0; }
    @Override protected boolean reserveNotifications() { return true; }
    private String name(Option o) { return o==SOURCE?tr("内容来源","Source"):o.name; }
    private String info(Option o) {
        if(o!=SOURCE)return o.hint;
        return OlelandConfig.contentSource()==OlelandConfig.ContentSource.WORLD
                ?Component.translatable("oleland.compat.snapshot.link").getString()
                :tr("投影模式需要启用 Litematica 放置。","Projection needs an enabled Litematica placement.");
    }
    private final PageTrack<Integer> pages=new PageTrack<>();
    private final PageTrack<Integer> groupRows=new PageTrack<>(), groupArt=new PageTrack<>();
    private float tabPosition;
    private long previousFrame;
    private void tab(int i) {
        int next=Math.floorMod(i,3);
        if(next==group)return;
        group=next; selection=0;
        refresh();
    }
    private void layout() { OlelandConfig.setMatrix(!OlelandConfig.matrix()); refresh(); }
    private void fit() { minecraft.setScreen(new BadgeScreen(this)); }
    private void resetGroup() { for(Option option:groups[group])option.reset(); dialog=0; refresh(); }
    private void edit(int index) {
        selection=index;
        Option o=groups[group][index];
        if(o.read!=null)o.write.accept(!o.read.getAsBoolean());
        else {
            dialog=o==SOURCE?1:2;
            choice=o==SOURCE?OlelandConfig.contentSource().ordinal():OlelandConfig.animation().ordinal();
            refresh();
        }
    }
    private void apply(int n) {
        if(dialog==1)OlelandConfig.setContentSource(OlelandConfig.ContentSource.values()[n]);
        if(dialog==2)OlelandConfig.setAnimation(OlelandConfig.Animation.values()[n]);
        dialog=0;
        refresh();
    }
    private void cycle(int dir) {
        if(dialog!=0)choice=Math.floorMod(choice+dir,dialog==1?2:OlelandConfig.Animation.values().length);
        else selection=Math.floorMod(selection+dir,groups[group].length);
    }
    @Override public void onClose() {
        if(dialog!=0){dialog=0;refresh();} else super.onClose();
    }
    @Override protected boolean wheel(int dir) { if(dialog!=3)cycle(dir);return true; }
    @Override protected boolean key(int k) {
        if(dialog==3){ if(k==GLFW_KEY_ENTER||k==GLFW_KEY_M)onClose();return true; }
        if(k==GLFW_KEY_ENTER||k==GLFW_KEY_SPACE) { if(dialog!=0)apply(choice);else edit(selection); }
        else if(k==GLFW_KEY_UP||k==GLFW_KEY_LEFT)cycle(-1);
        else if(k==GLFW_KEY_DOWN||k==GLFW_KEY_RIGHT)cycle(1);
        else if(dialog==0)switch(k){
            case GLFW_KEY_Q -> tab(group-1);
            case GLFW_KEY_E -> tab(group+1);
            case GLFW_KEY_V -> layout();
            case GLFW_KEY_R -> resetGroup();
            case GLFW_KEY_H -> fit();
            case GLFW_KEY_T -> minecraft.setScreen(new io.github.kelemiao.oleland.ui.ToolScreen(this,true));
            case GLFW_KEY_M -> { if(group==1){dialog=3;choice=0;refresh();} }
            default -> {return false;}
        }
        return true;
    }
    @Override protected void draw(FieldCanvas c) {
        long now=FieldMotion.now();
        float follow=FieldMotion.follow(previousFrame,now,63);
        tabPosition+=(group-tabPosition)*follow;
        previousFrame=now;
        pages.draw(c,dialog==0 && OlelandConfig.matrix()?-1:dialog,current->{
            if(current==3)route(c);
            else if(current>0)picker(c,current);
            else settings(c,current==-1);
        });
    }
    private void settings(FieldCanvas c,boolean dark) {
        int w=c.w,h=c.h;
        boolean split=w>=732 && w>h*1.25;
        int paper=split?Math.max(w*51/100,w-c.left-540):0;
        int x=dark?c.left:paper+c.pad;
        int span=dark&&split?(c.right-x)*60/100:w-x-c.pad;
        int ink=dark?WHITE:INK,accent=dark?MINT:BLUE;
        if(dark) {
            c.part(Part.GROUND);
            c.box(0,0,w,h,NIGHT);c.grid(false);
            c.part(Part.HEADER);
            c.brand("P R E F E R E N C E S",x,18,false);
            hit(x,13,85,31,()->key(GLFW_KEY_T));
        } else {
            if(split) {
                backdrop(c);
                c.part(Part.HEADER);
                c.brand("P R E F E R E N C E S",c.left,25,false);
                hit(c.left,18,85,31,()->key(GLFW_KEY_T));
                groupArt.draw(c,group,shown->{
                    c.part(Part.HEADER);
                    c.label("///     0"+(shown+1)+"     /     03",c.left+9,h/6,10,WHITE,paper-x+span+c.pad);
                    c.bold(tabs[shown],c.left+8,h/6+20,Math.min(39,h/13),WHITE,paper-c.left-28);
                    c.label(TITLES[shown],c.left+9,h/6+24+Math.min(39,h/13),10,WHITE,165);
                    int size=Math.min(paper-24,(int)(h*.73f));
                    int px=(paper-size)/2;
                    c.part(Part.ART);
                    c.plate(PLATES[shown],px,h*39/100,size,1,1);
                });
            }
            c.part(Part.GROUND);
            c.box(paper,0,w-paper,h,PAPER); c.box(paper,0,4,h/5,BLUE);
            c.part(Part.HEADER);
            c.label("O L E L A N D     /     C O N F I G",x,14,8,BLUE,span);
            c.end(tr("[T]  沙盒工具","[T]  Tools"),x+span,11,11,BLUE,span/3);
            hit(x+span*2/3,4,span/3,22,()->key(GLFW_KEY_T));
        }
        c.part(Part.HEADER);
        int tabY=dark?53:Math.clamp(h/6,65,96);
        if(!dark)c.bold(title.getString(),x,tabY-39,30,ink,span);
        for(int i=0;i<3;i++) {
            int n=i;
            button(c,tabs[i],x+span*i/3,tabY,span*(i+1)/3-span*i/3,27,i==group?(dark?WHITE:BLUE):0,
                    i==group?(dark?INK:WHITE):ink,()->tab(n));
        }
        c.box(x,tabY+27,span,1,dark?WHITE:INK);
        c.box(x+Math.round(tabPosition*span/3),tabY+27,span/3,3,dark?MINT:BLUE);
        int y=tabY+35;
        int actionY=h-59;
        if(dark&&!split)actionY-=33;
        final int rowStart=y, actions=actionY;
        groupRows.draw(c,group,shown->rows(c,shown,dark,split,ink,accent,x,span,rowStart,actions));
        c.part(Part.CONTROLS);
        int end=dark?c.right:x+span;
        int aw=Math.min(164,span*39/100);
        primary(c,tr("完成","Done"),"DONE",end-aw,actionY,aw,38,accent,dark?INK:WHITE,this::onClose);
        int room=(dark&&split?x+span:end-aw)-x;
        button(c,tr("还原本组","Reset group"),x,actionY+3,room/2-3,31,0,dark?MUTED:GREY,this::resetGroup);
        button(c,group==1?tr("消息去向","Routing"):tr("尺寸与标识","Scale & HUD"),x+room/2,actionY+3,room/2-5,31,0,accent,()->{
            if(group==1){dialog=3;choice=0;refresh();}else fit();
        });
        c.part(Part.FOOT);
        int barX=split&&!dark?c.left:x;
        int barY=dark&&!split?h-38:split&&!dark?h-40:h-20;
        int barW=split&&!dark?paper-c.left-12:dark&&split?0:span;
        if(dark&&split){barY=h-20;barW=span;}
        boolean light=!split&&!dark;
        int tint=light?INK:WHITE;
        button(c,"Esc",barX,barY,34,17,tint,light?WHITE:INK,this::onClose);
        button(c,tr("Q / E  分组","Q / E  Group"),barX+38,barY,barW/3-12,17,0,tint,()->tab(group+1));
        button(c,tr("V  切换布局","V  Layout"),barX+barW/3+30,barY,barW/3-20,17,0,tint,this::layout);
        button(c,tr("H  尺寸","H  Scale"),barX+barW*2/3+14,barY,barW/3-18,17,0,tint,this::fit);
    }
    private void rows(FieldCanvas c,int group,boolean dark,boolean split,int ink,int accent,int x,int span,int y,int actionY) {
        int available=actionY-y-13;
        int count=groups[group].length;
        boolean tiles=dark&&span>=425&&available>=173;
        if(tiles) {
            int extra=Math.clamp(available-185,0,50);
            if(extra>=29)c.bold(tabs[group],x,y+1,20,WHITE,span);
            y+=extra;available-=extra;
        }
        c.part(Part.BODY);
        int rowH=Math.min(69,available/count);
        for(int i=0;i<count;i++) {
            Option o=groups[group][i];
            int a=x,b=y+rowH*i,ww=span,hh=rowH;
            if(tiles) {
                int cols=count<=3?count:i<2?2:3;
                int col=i<2||count<=3?i:i-2;
                a=x+span*col/cols;ww=span*(col+1)/cols-span*col/cols-5;
                hh=Math.min(147,available/(count>3?2:1))-5;
                b=y+(count>3&&i>=2?hh+5:0);
            }
            c.part(Part.BODY,Math.min(.13f,i*.033f));
            int n=i;
            boolean hover=hit(a,b,ww,hh,()->edit(n));
            if(hover&&moved)selection=i;
            boolean chosen=selection==i;
            int color=chosen?accent:ink;
            int text=dark?MUTED:GREY;
            c.box(a,b,ww,hh,dark?(chosen?0xff173830:0xff121d1a):chosen?0xffffffff:0x08ffffff);
            if(tiles) {
                if(chosen)c.border(a,b,ww,hh,MINT);
                c.box(a+10,b+13,10,5,o.caution?WARN:color);
                c.bold(name(o),a+25,b+8,12,WHITE,ww-32);
                if(hh>=90)c.wrap(info(o),a+10,b+29,ww-20,10,2,text);
                c.end(o.value(),a+ww-10,b+hh-31,23,color,ww-20);
            } else {
                if(chosen)c.box(a,b,3,hh,accent);
                c.box(a,b+hh-1,ww,1,LINE);
                int reserved=o.read==null?Math.min(155,ww*43/100):63;
                c.bold(name(o),a+11,b+hh/2-13,12,ink,ww-reserved-17);
                c.label(info(o),a+11,b+hh/2+3,10,text,ww-23);
                c.end(o.value()+(o.read==null?"   ▾":""),a+ww-(o.read==null?11:36),b+hh/2-12,12,color,reserved-12);
                if(o.read!=null){
                    boolean on=o.read.getAsBoolean();
                    c.border(a+ww-29,b+hh/2-10,19,10,on?accent:text);
                    float toggle=highlight("toggle"+group+"."+i,on);
                    c.box(a+ww-28+Math.round(9*toggle),b+hh/2-9,8,8,FieldMotion.mix(text,accent,toggle));
                }
            }
        }
        if(dark&&split) {
            int start=x+span+20,width=c.right-start;
            c.part(Part.HEADER);
            var o=groups[group][Math.min(selection,count-1)];
            c.end(TITLES[group]+"   /   0"+(selection+1),c.right,52,11,accent,width);
            c.end(name(o),c.right,76,22,WHITE,width);
            c.end(info(o),c.right,108,11,MUTED,width);
            int size=Math.min(width,(actionY-134)*3/2);
            c.part(Part.ART);
            c.plate(PLATES[group],c.right-size,132,size,1,1);
        }
    }

    private final FieldMotion sample=new FieldMotion(310);
    private void sourcePicker(FieldCanvas c) {
        int w=c.right-c.left,h=c.h;
        boolean stack=w<532 || h>w*1.13;
        float t=sample.toward(choice==1);
        float reveal=progress(360);
        int left=c.left+(stack?0:w/25),span=stack?w:Math.max(224,w*33/100);
        int row=Math.clamp(h/10,34,56),y=stack?54:Math.max(57,h/5);
        int top=y+(stack?53:Math.clamp(h*15/100,49,82));
        int stride=row+Math.min(9,h/64);
        c.part(Part.GROUND);
        c.box(0,0,c.w,h,NIGHT);
        c.part(Part.GRID);
        c.grid(false);
        c.part(Part.HEADER);
        c.brand("I N P U T     /     0 2",c.left,Math.min(h/20,27),false);
        c.bold(tr("内容来源","Content source"),left,y,stack?29:Math.min(h*.071f,40),WHITE,span);
        c.bold("S O U R C E    S E L E C T I O N",left,top-26,8,WHITE,span);
        c.part(Part.BODY);
        c.box(left,top+Math.round(stride*t),span,row,MINT);
        for(int i=0;i<2;i++){
            int index=i,b=top+i*stride;
            boolean hot=hit(left,b,span,row,()->choice=index);
            int fg=FieldMotion.mix(WHITE,INK,i==0?1-t:t);
            if(hot)c.border(left,b,span,row,MINT);
            c.bold(i==0?tr("真实世界快照","World snapshot"):tr("Litematica 投影","Litematica projection"),
                    left+12,b+row/2-7,14,fg,span-55);
            c.end(two(i+1),left+span-11,b+row/2-5,10,fg,24);
        }
        int infoY=top+stride+row;
        c.box(left,infoY,span,1,LINE);
        c.wrap(choice==0?tr("使用客户端已收到的区块创建本地副本。原世界仍会继续运行。","Create a copy of loaded chunks. The original world keeps running."):
                tr("优先使用选中的已启用放置。投影中的方块会在沙盒内运行。","Use the selected enabled placement. Its blocks run inside the sandbox."),
                left,infoY+Math.min(16,h/35),span,11,3,MUTED);
        c.part(Part.CONTROLS);
        int actionY=Math.min(h-84,infoY+Math.clamp(h*14/100,58,78));
        int bw=Math.min(172,span*59/100);
        primary(c,tr("使用此来源","Use source"),"SELECT",left,actionY,bw,Math.min(45,h/10),MINT,INK,()->apply(choice));
        var session=io.github.kelemiao.oleland.sandbox.SandboxSession.current();
        if(choice==1 && session!=null && session.inCharge()) {
            button(c,tr("预览分层 ↗","Layers ↗"),left+bw+5,actionY,span-bw-5,Math.min(45,h/10),PANEL,MINT,
                    ()->minecraft.setScreen(new io.github.kelemiao.oleland.ui.ProjectionScreen(this,true)));
        }
        int space=stack?h-actionY-76:h-40;
        int width=Math.min(stack?w:w*56/100,space*136/108);
        int x=stack?(c.w-width)/2:c.right-width;
        int dy=stack?actionY+43:(h-width*108/136)/2;
        c.part(Part.ART);
        c.layer("source-orbits",x,dy,width,width*108/136,reveal,0,-.22f,1);
        float lift=4*t*(1-t);
        for(int i=0;i<2;i++) {
            float weight=i==0?1-t:t;
            if(weight<.002f)continue;
            c.layer(i==0?"source-snapshot":"source-projection",x,dy-Math.round(lift*width*.05f),
                    width,width*108/136,reveal*(.88f+.12f*weight),15,(i-t)*.19f,weight);
        }
        footer(c,tr("取消      ◀ ▶   切换来源       Enter   确认","Cancel      ◀ ▶   Source       Enter   Confirm"),false);
    }

    private void picker(FieldCanvas c,int dialog) {
        if(dialog==1){sourcePicker(c);return;}
        c.part(Part.GROUND);
        c.box(0,0,c.w,c.h,NIGHT); c.grid(false);
        int x=c.left, w=c.right-x, n=OlelandConfig.Animation.values().length;
        c.part(Part.HEADER);
        c.brand("S A N D B O X",x,20,false);
        int y=Math.min(c.h/4,100);
        c.bold(name(groups[group][selection]),x,y-30,24,WHITE,w);
        c.part(Part.CONTROLS);
        int rowH=Math.min((c.h-y-56)/n,60);
        for(int i=0;i<n;i++){
            int id=i,b=y+rowH*i,hh=rowH-4;
            if(hit(x,b,w,hh,()->apply(id))&&moved)choice=i;
            c.box(x,b,w,hh,choice==i?PAPER:0xff14211f);
            String k="animation."+OlelandConfig.Animation.values()[i];
            int fg=choice==i?INK:WHITE;
            c.label("0"+(i+1),x+12,b+hh/2-6,12,choice==i?LEAF:MINT,32);
            c.bold(Component.translatable("oleland.config."+k.toLowerCase(java.util.Locale.ROOT)).getString(),
                    x+49,b+hh/2-8,16,fg,w-68);

        }
        footer(c,tr("返回     ↑ ↓  选择     Enter  应用","Back     ↑ ↓  Select     Enter  Apply"),false);
    }
    private void route(FieldCanvas c) {
        c.part(Part.GROUND);
        c.box(0,0,c.w,c.h,PAPER);c.grid(true);
        int x=c.left,w=c.right-x;
        c.part(Part.HEADER);
        c.brand("R O U T I N G",x,22,true);
        c.bold(tr("消息去向","Message routing"),x,55,26,INK,w);
        c.part(Part.BODY);
        String[] samples={tr("普通聊天","Chat"),"/setblock","/advancement"};
        for(int i=0;i<3;i++){
            boolean enabled=i==0?OlelandConfig.chatSync():i==1&&!minecraft.hasSingleplayerServer()&&OlelandConfig.syncServerCommands();
            int y=102+i*49;
            c.box(x,y,w,44,WHITE);
            c.bold(samples[i],x+9,y+14,13,INK,w*2/5-12);
            c.end(!enabled?tr("仅沙盒","Local only"):i==0?tr("发往原服","Real server"):tr("原服允许时同步，按本体位置执行","If allowed on server, at real position"),
                    x+w-10,y+14,12,enabled?0xff9b3600:LEAF,w*3/5-6);
        }
        c.label(tr("仅预览路由，不会发送消息。","Preview only. Nothing is sent."),x,255,12,GREY,w);
        button(c,tabs[1],x,280,164,32,BLUE,WHITE,this::onClose);
        footer(c,tr("返回","Back"),true);
    }
}
