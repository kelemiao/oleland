package io.github.kelemiao.oleland.compat;

import io.github.kelemiao.oleland.OlelandConfig;
import io.github.kelemiao.oleland.ui.FieldCanvas;
import io.github.kelemiao.oleland.ui.FieldScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static io.github.kelemiao.oleland.ui.FieldCanvas.*;
import static org.lwjgl.glfw.GLFW.*;

/** A warning about the other player body. The original world and simulation keep running. */
public final class OlelandHurtScreen extends FieldScreen {
    private final Component reason;
    private boolean strip;
    private final PageTrack<Boolean> pages=new PageTrack<>();

    public OlelandHurtScreen(Screen parent, Component reason) {
        super(parent, Component.translatable("oleland.hurt.title").getString());
        this.reason=reason;
    }

    private void leave() { minecraft.setScreen(new OlelandExitScreen(null)); }
    private void autoLeave() { OlelandConfig.setLeaveWhenHurt(!OlelandConfig.leaveWhenHurt()); }
    private void toggle() { strip=!strip; refresh(); }
    @Override protected boolean key(int code) {
        switch(code) {
            case GLFW_KEY_V -> toggle();
            case GLFW_KEY_A -> autoLeave();
            case GLFW_KEY_ENTER -> leave();
            default -> {return false;}
        }
        return true;
    }

    @Override protected void draw(FieldCanvas c) {
        pages.draw(c,strip,mode->warning(c,mode));
    }
    private void warning(FieldCanvas c,boolean strip) {
        c.part(Part.GROUND);
        c.box(0,0,c.w,c.h,strip?0x1a2a0003:0x65290508);
        int width=Math.min(850,c.right-c.left), left=(c.w-width)/2;
        boolean stack=width<490;
        int side=strip||stack?0:Math.min(260,width/3);
        int x=left+side, w=width-side, h=stack?230:176;
        int y=strip?c.pad:(c.h-h)/2-(int)(progress(165)*15);
        c.part(Part.ART);
        if(side>0)c.image("state-hurt",left,y+(h-side)/2,side,side);
        if(stack&&!strip)c.image("state-hurt",c.w/2-54,y-112,108,108);
        c.part(Part.BODY);
        c.box(x,y,w,h,0xfa130f10);
        c.box(x,y,4,h,RED);
        int col=stack?w-36:Math.min(168,w/3), text=stack?w-36:w-col-48;
        c.part(Part.HEADER);
        c.bold("!    W A R N I N G    /    O V E R W O R L D",x+18,y+19,9,RED,text);
        c.bold(tr("本体正在受伤","Player in danger"),x+18,y+38,32,WHITE,text);
        c.part(Part.BODY);
        c.wrap(reason.getString(),x+18,y+80,text,12,2,WHITE);
        c.part(Part.CONTROLS);
        String auto=tr("以后受伤自动离开","Auto-leave on damage")+"    [A]    "+(OlelandConfig.leaveWhenHurt()?"ON":"OFF");
        if(hit(x+15,y+115,text,26,this::autoLeave))c.box(x+15,y+115,text,26,0x33ff3449);
        c.bold(auto,x+18,y+121,11,RED,text);
        int ax=stack?x+18:x+w-col-16, ay=stack?y+148:y+25;
        int span=stack?(col-6)/2:col;
        primary(c,tr("离开沙盒…","Leave…"),"EXIT OPTIONS",ax,ay,span,42,0xffd90c39,WHITE,this::leave);
        button(c,tr("留在沙盒","Stay"),stack?ax+span+6:ax,stack?ay:ay+50,span,stack?42:34,0xff292123,WHITE,this::onClose);
        int vy=stack?ay+48:ay+92;
        hit(ax,vy,col,24,this::toggle);
        c.label(strip?tr("[V]   切换弹窗","[V]   Dialog"):tr("[V]   切换窄条","[V]   Banner"),ax,vy+5,11,MUTED,col);
    }
}
