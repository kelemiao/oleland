package io.github.kelemiao.oleland.compat;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.export.LitematicExport;
import io.github.kelemiao.oleland.sandbox.SandboxManager;
import io.github.kelemiao.oleland.sandbox.SandboxSession;
import io.github.kelemiao.oleland.ui.FieldCanvas;
import io.github.kelemiao.oleland.ui.FieldScreen;
import io.github.kelemiao.oleland.ui.ProjectionScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import java.nio.file.Path;
import java.util.Locale;
import static io.github.kelemiao.oleland.ui.FieldCanvas.*;
import static org.lwjgl.glfw.GLFW.*;

public final class OlelandExitScreen extends FieldScreen {
    private enum Page { CHOOSE, PREVIEW, DISCARD, FAILED }
    private final PageTrack<Page> pages=new PageTrack<>();
    private Page page=Page.CHOOSE;
    private boolean whole, writing, scanning;
    private final LitematicExport.Preview[] ranges=new LitematicExport.Preview[2];
    private String error="";
    private final SandboxSession session=SandboxSession.current();

    public OlelandExitScreen(Screen parent) {
        super(parent,tr("离开沙盒","Leave sandbox"));
    }

    @Override protected boolean blur() { return page!=Page.PREVIEW; }
    @Override protected boolean reserveNotifications() { return true; }
    @Override protected void init() {
        super.init();
        if(!scanning && !writing && ranges[1]==null) scan();
    }
    private boolean live() {
        return session!=null && session==SandboxSession.current() && session.server()!=null
                && SandboxManager.state()==SandboxManager.State.ACTIVE;
    }
    private BlockPos centre() { return minecraft.player==null?BlockPos.ZERO:minecraft.player.blockPosition().immutable(); }

    private void scan() {
        if(!live() || scanning)return;
        scanning=true;
        BlockPos pos=centre();
        session.server().execute(()->{
            try {
                var all=LitematicExport.preview(session,true,pos);
                var changes=LitematicExport.preview(session,false,pos);
                minecraft.execute(()->{
                    scanning=false;
                    ranges[0]=changes;
                    ranges[1]=all;
                });
            } catch(Exception e) {
                OlelandClient.LOGGER.warn("Could not preview export",e);
                minecraft.execute(()->scanning=false);
            }
        });
    }

    private void show(Page next) {
        page=next;
        refresh();
        if(next==Page.PREVIEW)scan();
    }

    private void discard() {
        if(page==Page.DISCARD && live() && !writing) SandboxManager.requestReturn();
    }

    private void write() {
        if(writing || !live())return;
        writing=true;
        show(Page.CHOOSE);
        BlockPos pos=centre();
        boolean all=whole;
        session.server().execute(()->{
            try {
                if(session!=SandboxSession.current())return;
                Path path=LitematicExport.write(session,all,pos);
                minecraft.execute(()->{
                    writing=false;
                    if(!live())return;
                    if(path==null) {
                        error=Component.translatable("oleland.message.export_nothing").getString();
                        show(Page.FAILED);
                        return;
                    }
                    if(minecraft.player!=null)minecraft.player.displayClientMessage(
                            Component.translatable("oleland.message.exported",path.toAbsolutePath().toString()),false);
                    // A later warning or world switch must not be dismissed by this completion.
                    if(minecraft.screen==this)SandboxManager.requestReturn();
                });
            } catch(Exception e) {
                OlelandClient.LOGGER.error("Sandbox export failed",e);
                minecraft.execute(()->{
                    writing=false;
                    error=e.toString();
                    show(Page.FAILED);
                });
            }
        });
    }

    @Override public void onClose() {
        if(writing)return;
        if(page==Page.CHOOSE)super.onClose();
        else show(Page.CHOOSE);
    }
    @Override protected boolean key(int k) {
        if(writing)return true;
        if(page==Page.DISCARD) {
            if(k==GLFW_KEY_Y)discard();
            if(k==GLFW_KEY_ENTER)super.onClose();
            return true;
        }
        if(k==GLFW_KEY_ENTER) {
            if(page==Page.PREVIEW)show(Page.CHOOSE); else write();
        } else if(page!=Page.FAILED) {
            switch(k) {
                case GLFW_KEY_UP, GLFW_KEY_1 -> whole=false;
                case GLFW_KEY_DOWN, GLFW_KEY_2 -> whole=true;
                case GLFW_KEY_D -> show(Page.DISCARD);
                case GLFW_KEY_V -> show(page==Page.PREVIEW?Page.CHOOSE:Page.PREVIEW);
                case GLFW_KEY_Q -> minecraft.setScreen(new ProjectionScreen(this));
                default -> {return false;}
            }
        }
        return true;
    }
    private static String dimensions(LitematicExport.Preview preview) {
        if(preview==null)return "—";
        var b=preview.actual();
        return b.sizeX()+" × "+b.sizeY()+" × "+b.sizeZ();
    }
    private void dialog(FieldCanvas c,Page page) {
        boolean discard=page==Page.DISCARD;
        int w=Math.min(c.w-2*c.pad,615), h=245, x=(c.w-w)/2,y=(c.h-h)/2+Math.round(12*(1-progress(245)));
        int side=w<460?0:w/3, a=x+side+18, span=w-side-36;
        int fg=discard?INK:WHITE, accent=discard?BLUE:WARN;
        c.part(Part.BODY);
        c.box(x,y,w,h,discard?0xfff7f8fb:NIGHT);
        c.box(x+side,y,w-side,3,accent);
        c.part(Part.ART);
        if(side>0)c.image(discard?"state-discard":"state-failed",x+8,y+(h-side+10)/2,side-10,side-10);
        c.part(Part.HEADER);
        c.bold(discard?"///    D I S C A R D    /    02":"///    E X P O R T    /    ERROR",a,y+25,9,accent,span);
        c.bold(discard?tr("放弃本次改动？","Discard changes?"):tr("导出失败","Export failed"),a,y+50,30,fg,span);
        c.part(Part.BODY);
        c.wrap(discard?tr("未导出的改动会随沙盒一起清除，无法恢复。原世界继续运行，已发送的聊天和指令不会撤销。",
                "Unsaved edits will be lost. Chat and commands already sent to the original server cannot be undone."):
                tr("沙盒仍在运行，编辑现场已保留。","The sandbox is still open. Your edits are intact.")+"  "+error,
                a,y+96,span,12,4,fg);
        c.part(Part.CONTROLS);
        button(c,discard?tr("[Y] 确认放弃并离开","[Y] Discard"):tr("返回导出选项","Options"),
                a,y+181,span/2-12,36,discard?0xffe1e4e6:PANEL,fg,discard?this::discard:this::onClose);
        primary(c,discard?tr("继续编辑","Keep editing"):tr("重试导出","Retry"),
                discard?"CONTINUE":"RETRY",a+span/2,y+178,span-span/2,42,accent,discard?WHITE:INK,
                discard?super::onClose:this::write);
    }
    private void boundingBox(FieldCanvas c,LitematicExport.Box b,int x,int y,int w,int h) {
        float f=Math.min(w/(1f+b.sizeX()+b.sizeZ()),h/(1f+b.sizeY()+.35f*(b.sizeX()+b.sizeZ())));
        float dx=b.sizeX()*f,dz=b.sizeZ()*f,dy=Math.max(2,b.sizeY()*f);
        float u=x+(w-dx+dz)/2,v=y+(h-dy-.35f*(dx+dz))/2;
        float[] ax={u,u+dx,u+dx-dz,u-dz}, ay={v,v+.35f*dx,v+.35f*(dx+dz),v+.35f*dz};
        for(int i=0;i<4;i++){
            int j=(i+1)%4;
            c.line(ax[i],ay[i],ax[j],ay[j],1.2f,WARN);
            c.line(ax[i],ay[i]+dy,ax[j],ay[j]+dy,1.2f,WARN);
            c.line(ax[i],ay[i],ax[i],ay[i]+dy,1.1f,WARN);
            c.dot(Math.round(ax[i]),Math.round(ay[i]),3,WHITE);
        }
    }
    @Override protected void draw(FieldCanvas c) {
        backdrop(c);
        pages.draw(c,page,current->paintPage(c,current));
    }
    private void paintPage(FieldCanvas c,Page page) {
        if(page==Page.DISCARD||page==Page.FAILED) { dialog(c,page); return; }
        var selected=ranges[whole?1:0];
        boolean light=page==Page.PREVIEW, portrait=c.w<568, compact=c.h<440;
        int panel=Math.min(480,Math.max(318,c.w*43/100)), split=portrait?0:c.w-panel;
        int top=portrait?Math.min(175,c.h-356):0;
        int fg=light?INK:WHITE, sub=light?GREY:MUTED, pad=Math.min(32,Math.max(16,panel/15));
        int x=split+pad, span=c.w-split-pad*2, body=c.h-top;
        int vx=portrait?c.w:split, vy=portrait?top:c.h;
        c.part(Part.ART);
        if(light && selected!=null)boundingBox(c,selected.actual(),vx/10,portrait?10:56,vx*8/10,vy-(portrait?20:186));
        else {
            int iw=Math.min(vx,Math.min(800,(vy-(portrait?0:100))*3/2));
            c.image("exit-dark",(vx-iw)/2,(vy-iw*2/3)/2-(portrait?0:22),iw,iw*2/3);
        }
        c.part(Part.HEADER);
        if(!portrait) {
            int l=Math.max(18,(vx-760)/2);
            c.brand("E X P O R T",l,18,false);
            c.bold(light?"///   B O U N D I N G    B O X":"///   L I T E M A T I C A     /    01",l,c.h-120,9,WARN,vx-l-5);
            c.bold(light?dimensions(selected):tr("保存实验结果","Save your build"),l,c.h-102,29,light?WARN:WHITE,vx-l-5);
            c.label("schematics/oleland-*.litematic",l,c.h-63,11,WHITE,vx-l-5);
            footer(c,light?tr("返回","Back"):tr("继续编辑","Keep editing"),false);
        }
        c.part(Part.GROUND);
        c.box(split,top,c.w-split,body,light?PAPER:0xff101714);
        c.part(Part.HEADER);
        int y=top+Math.max(12,(body-476)/2);
        c.label(light?"S C H E M A T I C    /    PREVIEW":"O U T P U T    /    RANGE",x,y,9,light?LEAF:WARN,span);
        c.bold(light?tr("导出范围","Export bounds"):tr("离开沙盒","Leave sandbox"),x,y+17,compact?24:32,fg,span);
        y+=body<440?57:76;
        c.part(Part.BODY);
        int rh=body<440?34:46;
        for(int i=0;i<2;i++){
            boolean all=i==1, on=whole==all;
            int color=on?INK:fg;
            c.box(x,y,span,rh,on?WARN:light?0xffdce0d9:0xff1c2421);
            if(!writing && hit(x,y,span,rh,()->whole=all))c.border(x,y,span,rh,fg);
            c.bold(all?tr("导出整个快照区域","Whole snapshot"):tr("仅导出改动","Changes only"),x+10,y+rh/2-7,14,color,span-120);
            c.end(scanning?"…":dimensions(ranges[i]),x+span-9,y+rh/2-5,10,color,100);
            y+=rh+5;
        }
        y+=5;
        if(light && selected!=null) {
            var b=selected.actual();
            c.bold(String.format(Locale.ROOT,"%,d",b.volume())+tr(" 格"," blocks"),x,y,16,LEAF,span);
            c.label("XYZ   "+b.minX()+" "+b.minY()+" "+b.minZ()+"   →   "+b.maxX()+" "+b.maxY()+" "+b.maxZ(),x,y+23,11,fg,span);
        } else {
            c.wrap(tr("投影包含方块和方块实体，不含普通实体及完整时序。改动不会写回原世界。",
                    "Saves blocks and block entities, not mobs or timing. Never changes the original world."),x,y,span,11,3,fg);
        }
        y+=44;
        String note=selected!=null&&selected.clipped()?tr("▲  已按体积上限裁切，检查边界后再导出。","Clipped to size limit. Check the bounds."):
                tr("▲  只改动箱内物品时，请选整个快照区域。","Inventory-only edits require the whole snapshot.");
        c.label(note,x,y,11,light?0xff964200:WARN,span);
        c.part(Part.CONTROLS);
        if(writing) {
            c.bold(tr("正在写入投影…","Writing schematic…"),x,y+32,17,WARN,span);
            return;
        }
        if(!light) {
            button(c,tr("[V] 预览导出边界","[V] Preview bounds"),x,y+20,span/2,27,0xff232b28,WHITE,()->show(Page.PREVIEW));
            button(c,tr("[D] 放弃改动并离开…","[D] Discard…"),x,y+53,span/2,25,0xff241a1c,0xffff9da7,()->show(Page.DISCARD));
        } else {
            button(c,tr("[Q] 投影核对","[Q] Check layer"),x,y+22,span/2,28,INK,WHITE,()->minecraft.setScreen(new ProjectionScreen(this)));
        }
        c.part(Part.FOOT);
        int bot=c.h-Math.max(12,(body-476)/2)-42;
        button(c,tr("继续编辑","Keep editing"),x,bot+4,span*36/100,34,light?INK:PANEL,WHITE,super::onClose);
        primary(c,light?tr("确认范围","Review"):tr("导出并离开","Export & leave"),
                light?"REVIEW EXIT":"EXPORT",x+span*43/100,bot,span-span*43/100,42,WARN,INK,
                light?this::onClose:this::write);
    }
}
