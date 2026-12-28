package io.github.kelemiao.oleland.sandbox;

import io.github.kelemiao.oleland.OlelandClient;
import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.mixin.session.BossOverlayAccessor;
import io.github.kelemiao.oleland.mixin.session.ChatComponentAccessor;
import io.github.kelemiao.oleland.ui.FieldCanvas;
import io.github.kelemiao.oleland.ui.FieldScreen;
import io.github.kelemiao.oleland.ui.FieldMotion;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.world.scores.DisplaySlot;

import java.util.ArrayList;

import static io.github.kelemiao.oleland.ui.FieldCanvas.*;

/** The preferred anchor never changes as other HUD elements appear or disappear. */
public final class SandboxHud {
    private static long returnedUntil;
    private SandboxHud() {}
    static void returned() { returnedUntil=System.nanoTime()+2_600_000_000L; }

    public static void render(GuiGraphics graphics) {
        var mc=Minecraft.getInstance();
        if(mc.options.hideGui||mc.player==null||mc.level==null||mc.screen instanceof FieldScreen) return;
        var state=SandboxManager.state();
        if(state==SandboxManager.State.IDLE && (System.nanoTime()>returnedUntil||!OlelandConfig.sandboxHud()))return;
        if(state==SandboxManager.State.ACTIVE&&!OlelandConfig.sandboxHud()) return;
        // No FieldType atlas creation, image decoding or texture uploads during world handoff.
        long now=System.nanoTime();
        if(state==SandboxManager.State.IDLE) {
            long left=returnedUntil-now;
            float t=OlelandConfig.reduceMotion()?1:Math.min(FieldMotion.out((2_600_000_000L-left)/370_000_000f),
                    1-FieldMotion.out(1-left/260_000_000f));
            if(t>.02f)message(graphics,tr("已返回原世界","Returned to world"),MINT,12-Math.round(10*(1-t)),t);
        } else if(state!=SandboxManager.State.ACTIVE) {
            boolean leaving=state==SandboxManager.State.RETURNING;
            message(graphics,leaving?tr("正在返回","Returning"):tr("正在准备世界快照","Preparing snapshot"),
                    MINT,graphics.guiHeight()-66);
        } else {
            var session=SandboxSession.current();
            if(session==null)return;
            int position=OlelandConfig.hudPosition(),size=OlelandConfig.hudSize();
            if(position==0 && size==1)classic(graphics,6,6,1);
            else try(var c=new FieldCanvas(graphics)) {badge(c,position,size,false);}
            int waiting=session.inFull().waiting();
            if(session.isSimulationFrozenForTakeIn() || waiting>0)
                message(graphics,session.isSimulationFrozenForTakeIn()?tr("等待接管 · 正在恢复机器状态","Restoring machine state"):
                        (session.integratedInputs()==null ? tr("等待 Servux 数据  ","Servux requests  ")
                                : tr("等待本地数据  ","Local requests  "))+waiting,WARN,graphics.guiHeight()-75);
        }
    }

    private static void message(GuiGraphics g,String text,int color,int y) {
        message(g,text,color,y,1);
    }

    private static void message(GuiGraphics g,String text,int color,int y,float opacity) {
        var font=Minecraft.getInstance().font;
        int width=font.width(text),x=(g.guiWidth()-width)/2;
        g.fill(x-5,y-3,x+width+5,y+font.lineHeight+3,FieldMotion.mix(0x00081512,0xb0081512,opacity));
        g.drawString(font,text,x,y,FieldMotion.mix(color&0xffffff,color,opacity));
    }

    private static void classic(GuiGraphics g,int x,int y,float zoom) {
        var font=Minecraft.getInstance().font;
        var label=Component.translatable("oleland.hud.in_sandbox");
        g.pose().pushMatrix();
        g.pose().translate(x,y);
        g.pose().scale(zoom);
        g.fill(-3,-3,font.width(label)+3,font.lineHeight+3,0x88000000);
        g.drawString(font,label,0,0,MINT);
        g.pose().popMatrix();
        String version="Oleland "+OlelandClient.VERSION;
        int vx=g.guiWidth()-font.width(version)-6;
        g.drawString(font,version,vx,y<20 && x+zoom*font.width(label)>=vx-4?22:6,0xaaffffff);
    }
    private record Zone(int x,int y,int w,int h) {
        boolean overlaps(Zone a){
            return x<a.x+a.w && x+w>a.x && y<a.y+a.h && y+h>a.y;
        }
    }

    public static void badge(FieldCanvas c,int position,int size,boolean preview) {
        var mc=Minecraft.getInstance();
        int w=c.w,h=c.h,mid=w/2;
        float unit=1f/c.scale;
        ArrayList<Zone> zones=new ArrayList<>(7);
        int notices=toastHeight();
        if(notices>0)zones.add(new Zone(w-Math.round(242*unit),0,Math.round(242*unit),Math.round(notices*unit)));
        int hot=Math.round(96*unit);
        zones.add(new Zone(mid-hot,h-Math.round(72*unit),2*hot,Math.round(72*unit)));
        zones.add(new Zone(mid-34,h/2-36,68,72));
        if(mc.gui!=null) {
            int bars=((BossOverlayAccessor)mc.gui.getBossOverlay()).oleland$events().size();
            if(bars>0)zones.add(new Zone(mid-hot,0,2*hot,Math.min(h/3+20,Math.round((bars*19+14)*unit))));
            var messages=((ChatComponentAccessor)mc.gui.getChat()).oleland$allMessages();
            if(mc.gui.getChat().isChatFocused() || (!messages.isEmpty()&&mc.gui.getGuiTicks()-messages.getFirst().addedTime()<200)){
                int cw=ChatComponent.getWidth(mc.options.chatWidth().get());
                zones.add(new Zone(0,h-Math.round(175*unit),Math.round((cw+15)*unit),Math.round(175*unit)));
            }
        }
        if(mc.player!=null&&!mc.player.getActiveEffects().isEmpty()) {
            int sw=Math.min(w,Math.round(26*(mc.player.getActiveEffects().size()+1)*unit));
            zones.add(new Zone(w-sw,0,sw,Math.round(58*unit)));
        }
        if(mc.level!=null&&mc.level.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR)!=null)
            zones.add(new Zone(w-Math.round(172*unit),h/4,Math.round(172*unit),h/2));
        if(mc.options.showSubtitles().get())zones.add(new Zone(w-Math.round(205*unit),h-Math.round(117*unit),Math.round(205*unit),Math.round(117*unit)));
        float zoom=.75f+.25f*size;
        int bw=Math.round((mc.font.width(Component.translatable("oleland.hud.in_sandbox"))+6)*zoom*unit);
        int bh=Math.round((mc.font.lineHeight+6)*zoom*unit);
        int x=position%3==0?Math.round(3*unit):position%3==1?(w-bw)/2:w-Math.round(3*unit)-bw;
        int y=position<3?Math.round(3*unit):h-Math.round(3*unit)-bh;
        if(position!=0 || size!=1) {
            Zone best=null;
            double cost=Double.MAX_VALUE;
            int[] xs=new int[zones.size()*2+3],ys=new int[xs.length];
            xs[0]=x;xs[1]=9;xs[2]=w-bw-9;ys[0]=y;ys[1]=10;ys[2]=h-bh-10;
            int index=3;
            for(Zone z:zones){
                xs[index]=z.x-bw-5;ys[index++]=z.y-bh-5;
                xs[index]=z.x+z.w+5;ys[index++]=z.y+z.h+5;
            }
            for(int a:xs) for(int b:ys) {
                if(a<4||a+bw>w-4||b<4||b+bh>h-4)continue;
                double distance=Math.hypot(x-a,y-b);
                if(distance>=cost)continue;
                var trial=new Zone(a,b,bw,bh);
                boolean free=true;
                for(var z:zones) if(trial.overlaps(z)){free=false;break;}
                if(free){best=trial;cost=distance;}
            }
            if(best!=null) { x=best.x; y=best.y; }
        }
        c.g.pose().pushMatrix();
        c.g.pose().scale(unit);
        classic(c.g,Math.round(x*c.scale+3*zoom),Math.round(y*c.scale+3*zoom),zoom);
        c.g.pose().popMatrix();
        if(preview)c.border(x-2,y-2,bw+4,bh+4,SUN);
    }
}
